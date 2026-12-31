"""Startup of the Qt Quick UI: environment checks, AppCore + bridges, QML engine, image providers."""
from __future__ import annotations

import logging
import os
import sys
import time
from pathlib import Path

log = logging.getLogger(__name__)

QML_DIR = Path(__file__).resolve().parent.parent / "qml"
MIN_QT = (6, 5)
BRIDGES = (("home", ".home", "HomeBridge"), ("search", ".search", "SearchBridge"), ("library", ".library", "LibraryBridge"),
           ("settings", ".settings", "SettingsBridge"), ("soiree", ".soiree", "SoireeBridge"), ("pairing", ".pairing", "PairingBridge"),
           ("recognition", ".recognition", "RecognitionBridge"), ("share", ".share", "ShareBridge"),
           ("onboarding", ".onboarding", "OnboardingBridge"), ("updates", ".updates", "UpdatesBridge"))


def prepare_environment() -> None:
    for name in ("QML_IMPORT_PATH", "QML2_IMPORT_PATH"):
        os.environ.pop(name, None)


def environment_problem() -> str | None:
    """Why the QML UI cannot run here (old Qt, missing modules), or None."""
    try:
        from PyQt6.QtCore import QLibraryInfo, QT_VERSION_STR
    except ImportError as e:
        return f"PyQt6 introuvable : {e}"
    version = tuple(int(x) for x in QT_VERSION_STR.split(".")[:2])
    if version < MIN_QT:
        return f"Qt {QT_VERSION_STR} trop ancien (il faut {MIN_QT[0]}.{MIN_QT[1]} ou plus)"
    try:
        from PyQt6 import QtQml, QtQuick, QtQuickControls2  # noqa: F401
    except ImportError as e:
        return f"modules Qt Quick absents : {e}"
    qml_root = Path(QLibraryInfo.path(QLibraryInfo.LibraryPath.QmlImportsPath))
    for module in ("QtQuick/Controls", "QtQuick/Effects", "QtQuick/Shapes", "QtQuick/Layouts"):
        if not (qml_root / module).is_dir():
            return f"module QML {module.replace('/', '.')} absent de {qml_root}"
    if not (QML_DIR / "Main.qml").exists():
        return f"interface introuvable : {QML_DIR / 'Main.qml'}"
    return None


def set_style() -> None:
    from PyQt6.QtQuickControls2 import QQuickStyle
    QQuickStyle.setStyle("Basic")


def create_core(db):
    import importlib
    from .core import AppCore
    core = AppCore(db)
    for name, module, cls in BRIDGES:
        bridge_cls = getattr(importlib.import_module(module, __package__), cls)
        core.attach(name, bridge_cls(core, core))
    return core


def create_engine(core, window_visible: bool = True):
    from PyQt6.QtCore import QUrl
    from PyQt6.QtQml import QQmlApplicationEngine
    from .core import PulseContext
    from .covers import CoverProvider, PulseProvider
    engine = QQmlApplicationEngine()
    context = PulseContext(core, core)
    engine.pulse_context = context
    engine.cover_provider = CoverProvider(core.covers)
    engine.pulse_provider = PulseProvider(core.covers)
    engine.addImageProvider("cover", engine.cover_provider)
    engine.addImageProvider("pulse", engine.pulse_provider)
    engine.rootContext().setContextProperty("pulse", context)
    engine.rootContext().setContextProperty("startVisible", window_visible)
    engine.load(QUrl.fromLocalFile(str(QML_DIR / "Main.qml")))
    return engine


def _probe_first_frame(window, started: float) -> None:
    def report():
        print(f"premier rendu : {(time.perf_counter() - started) * 1000:.0f} ms", flush=True)
        window.frameSwapped.disconnect(report)
    window.frameSwapped.connect(report)


def run(argv: list[str], started: float | None = None) -> int | None:
    """Runs the QML UI and returns the exit code, or None when it cannot start here (the caller falls back to the old UI)."""
    started = started or time.perf_counter()
    prepare_environment()
    problem = environment_problem()
    if problem:
        _log_fallback(problem)
        return None
    from PyQt6.QtCore import QTimer
    from PyQt6.QtWidgets import QApplication
    from .. import APP_NAME, app_icon, crashlog
    from ..db import Database
    prior = crashlog.previous_crash()
    set_style()
    app = QApplication.instance() or QApplication(argv)
    app.setApplicationName(APP_NAME)
    app.setWindowIcon(app_icon())
    app.setDesktopFileName("pulse-desktop")
    core = create_core(Database())
    engine = create_engine(core)
    if not engine.rootObjects():
        _log_fallback("Main.qml ne se charge pas")
        abandon(core, engine)
        return None
    crashlog.install()
    window = engine.rootObjects()[0]
    if os.environ.get("PULSE_STARTUP_PROBE") == "1":
        _probe_first_frame(window, started)
    core.start()
    core.updates.on_started()
    if prior:
        QTimer.singleShot(0, lambda: core.notify_previous_crash(prior))
    app.aboutToQuit.connect(core.shutdown)
    code = app.exec()
    restart = core.updates.restart_requested
    drain_background_jobs()
    dispose(engine)
    if restart:
        try:
            core.updates.restart_now(argv[1:])
        except OSError as e:
            log.error("redémarrage impossible : %s", e)
            print(f"Redémarrage impossible : {e}", file=sys.stderr)
    return code


BACKGROUND_DRAIN_MS = 2000


def drain_background_jobs() -> bool:
    """Drops queued jobs and waits (bounded) for running ones so none reports to a destroyed core."""
    from PyQt6.QtCore import QThreadPool
    pool = QThreadPool.globalInstance()
    pool.clear()
    finished = pool.waitForDone(BACKGROUND_DRAIN_MS)
    if not finished:
        log.warning("tâches de fond encore actives à l'arrêt (%d)", pool.activeThreadCount())
    return finished


def abandon(core, engine) -> None:
    from PyQt6.QtCore import QCoreApplication, QEvent
    core.shutdown()
    drain_background_jobs()
    core.release_system()
    dispose(engine)
    core.deleteLater()
    QCoreApplication.sendPostedEvents(None, QEvent.Type.DeferredDelete.value)


def dispose(engine) -> None:
    from PyQt6.QtCore import QCoreApplication, QEvent
    for root in engine.rootObjects():
        root.deleteLater()
    engine.deleteLater()
    QCoreApplication.sendPostedEvents(None, QEvent.Type.DeferredDelete.value)


def _log_fallback(reason: str) -> None:
    from ..crashlog import paths
    log, _native = paths()
    try:
        log.parent.mkdir(parents=True, exist_ok=True)
        with open(log, "a") as f:
            f.write(f"=== {time.strftime('%Y-%m-%d %H:%M:%S')} · interface QML indisponible\n{reason}\n")
    except OSError as e:
        print(f"journal impossible : {e}", file=sys.stderr)
    print(f"Interface QML indisponible ({reason}) : ancienne interface.", file=sys.stderr)
