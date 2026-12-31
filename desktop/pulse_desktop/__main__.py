import sys
import time


def _run_tool() -> int | None:
    if len(sys.argv) > 1 and sys.argv[1] == "--yt-dlp":
        import yt_dlp
        try:
            yt_dlp.main(sys.argv[2:])
        except SystemExit as e:
            return e.code if isinstance(e.code, int) else 0
        return 0
    if len(sys.argv) > 1 and sys.argv[1] == "--selftest":
        return _selftest()
    return None


def _selftest() -> int:
    import os
    os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
    import tempfile
    import vlc
    from PyQt6.QtWidgets import QApplication
    from .db import Database
    from .ui import MainWindow
    app = QApplication(sys.argv)
    instance = vlc.Instance("--no-video", "--quiet")
    if instance is None:
        print("libvlc introuvable")
        return 2
    qml_problem = _selftest_qml(app)
    if qml_problem:
        print("interface QML :", qml_problem)
        return 5
    win = MainWindow(Database(os.path.join(tempfile.mkdtemp(), "t.db")))
    win.show()
    import subprocess
    import yt_dlp
    from .sources import _ytdlp
    tool = subprocess.run([*_ytdlp(), "--version"], capture_output=True, text=True, timeout=60, creationflags=0x08000000 if sys.platform == "win32" else 0)
    if tool.returncode != 0 or not tool.stdout.strip():
        print("yt-dlp en processus séparé : échec", tool.returncode, tool.stderr[-300:])
        return 3
    if not _plays_a_tone(vlc):
        print("VLC ne décode pas un fichier de test")
        return 4
    print("selftest ok", vlc.libvlc_get_version().decode(), yt_dlp.version.__version__, tool.stdout.strip(), win.windowTitle())
    return 0


def _selftest_qml(app) -> str | None:
    """Loads Main.qml offscreen with a throwaway database; any QML warning or error is a failure."""
    import os
    import tempfile
    from PyQt6.QtCore import QtMsgType, qInstallMessageHandler
    from .db import Database
    from .qtui import app as qml_app
    qml_app.prepare_environment()
    problem = qml_app.environment_problem()
    if problem:
        return problem
    messages: list[str] = []

    def collect(kind, context, message):
        if kind != QtMsgType.QtDebugMsg and (".qml" in message or (context.category or "").startswith(("qt.qml", "qml"))):
            messages.append(message)
    previous = qInstallMessageHandler(collect)
    try:
        qml_app.set_style()
        db = Database(os.path.join(tempfile.mkdtemp(), "qml.db"))
        db.set("lan_enabled", "0")
        core = qml_app.create_core(db)
        engine = qml_app.create_engine(core, window_visible=False)
        for _ in range(20):
            app.processEvents()
        loaded = bool(engine.rootObjects())
        title = engine.rootObjects()[0].title() if loaded else ""
        core.shutdown()
        qml_app.dispose(engine)
    finally:
        qInstallMessageHandler(previous)
    if not loaded:
        return "Main.qml ne se charge pas : " + " | ".join(messages[:5])
    if messages:
        return f"{len(messages)} avertissement(s) : " + " | ".join(messages[:5])
    print("interface QML chargée :", title)
    return None


def _plays_a_tone(vlc) -> bool:
    import math
    import os
    import struct
    import tempfile
    import time
    import wave
    folder = tempfile.mkdtemp()
    source, sink = os.path.join(folder, "tone.wav"), os.path.join(folder, "decoded.wav")
    with wave.open(source, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(44100)
        w.writeframes(b"".join(struct.pack("<h", int(12000 * math.sin(2 * math.pi * 440 * i / 44100))) for i in range(44100 * 2)))
    instance = vlc.Instance("--no-video", "--quiet", "--aout=afile", f"--audiofile-file={sink}")
    player = instance.media_player_new()
    player.set_media(instance.media_new_path(source))
    player.play()
    deadline = time.time() + 15
    while time.time() < deadline and player.get_state() not in (vlc.State.Ended, vlc.State.Error):
        time.sleep(0.2)
    state = player.get_state()
    player.stop()
    size = os.path.getsize(sink) if os.path.exists(sink) else 0
    print("lecture de test :", state, size, "octets")
    return state == vlc.State.Ended and size > 100_000


def _old_ui(started: float) -> int:
    import os
    from PyQt6.QtCore import QTimer
    from PyQt6.QtWidgets import QApplication
    from . import APP_NAME, app_icon
    from . import crashlog
    from .db import Database
    from .onboarding import Onboarding, needs_onboarding
    from .ui import MainWindow
    prior = crashlog.previous_crash()
    crashlog.install()
    app = QApplication.instance() or QApplication(sys.argv)
    app.setApplicationName(APP_NAME)
    app.setWindowIcon(app_icon())
    app.setDesktopFileName("pulse-desktop")
    win = MainWindow(Database())
    win.show()
    if os.environ.get("PULSE_STARTUP_PROBE") == "1":
        QTimer.singleShot(0, lambda: print(f"premier rendu : {(time.perf_counter() - started) * 1000:.0f} ms", flush=True))
    if needs_onboarding(win.db):
        QTimer.singleShot(0, lambda: Onboarding(win).open())
    if prior:
        win.statusBar().showMessage(f"⚠ Un plantage précédent a été enregistré : {prior}", 15000)
    return app.exec()


def main() -> int:
    started = time.perf_counter()
    if "--old" in sys.argv:
        sys.argv.remove("--old")
        return _old_ui(started)
    from .qtui import app as qml_app
    code = qml_app.run(sys.argv, started)
    return _old_ui(started) if code is None else code


if __name__ == "__main__":
    code = _run_tool()
    sys.exit(main() if code is None else code)
