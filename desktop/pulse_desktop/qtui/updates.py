"""Mises à jour (QML UI): daily check of the GitHub release, banner, download + install in a worker, restart."""
from __future__ import annotations

import logging
import os
import shutil
import sys
import tempfile
import threading
import time
from pathlib import Path

from PyQt6.QtCore import QCoreApplication, QObject, QRunnable, QUrl, pyqtProperty, pyqtSignal, pyqtSlot

from .. import __version__, jobs
from .. import updater as U
from .props import prop
from .tasks import emit_safely

log = logging.getLogger(__name__)

IDLE = ""
AVAILABLE = "available"
DOWNLOADING = "downloading"
INSTALLING = "installing"
READY = "ready"
ERROR = "error"
STARTUP_DELAY_MS = 4000


def open_url(url: str) -> bool:
    from PyQt6.QtGui import QDesktopServices
    return bool(QDesktopServices.openUrl(QUrl(url)))


def quit_app() -> None:
    QCoreApplication.quit()


def launch_installer(path: Path) -> None:
    if hasattr(os, "startfile"):
        os.startfile(str(path))
    else:
        import subprocess
        subprocess.Popen([str(path)], close_fds=True)


class UpdateJob(QRunnable):
    class _Sig(QObject):
        progress = pyqtSignal(int, int)
        stage = pyqtSignal(str)
        done = pyqtSignal(object, str)

    def __init__(self, fn):
        super().__init__()
        self.fn, self.sig = fn, UpdateJob._Sig()
        self._percent = -1

    def report(self, received: int, total: int) -> None:
        percent = int(received * 100 / total) if total > 0 else -1
        if total > 0 and percent == self._percent:
            return
        self._percent = percent
        emit_safely(self.sig, "progress", int(received), int(total))

    def stage(self, name: str) -> None:
        emit_safely(self.sig, "stage", name)

    def run(self):
        try:
            result = self.fn(self)
        except U.UpdateError as e:
            emit_safely(self.sig, "done", e, str(e))
        except Exception as e:
            log.exception("mise à jour : erreur inattendue")
            emit_safely(self.sig, "done", e, f"erreur inattendue : {e}")
        else:
            emit_safely(self.sig, "done", result, "")


class UpdatesBridge(QObject):
    changed = pyqtSignal()

    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core
        self.clock = time.time
        self.platform = sys.platform
        self.root = U.install_root()
        self._enabled = True
        self._checking = False
        self._state = IDLE
        self._release: U.Release | None = None
        self._progress = 0.0
        self._banner = False
        self._status = ""
        self._error = ""
        self._folder: Path | None = None
        self._cancel = threading.Event()
        self.restart_requested = False
        app = QCoreApplication.instance()
        if app is not None:
            app.aboutToQuit.connect(self._cancel.set)
        self.reload()

    version = pyqtProperty(str, fget=lambda self: __version__, constant=True)
    latestVersion = pyqtProperty(str, fget=lambda self: self._get_latest(), notify=changed)
    enabled = prop(bool, "_enabled", changed)
    checking = prop(bool, "_checking", changed)
    state = prop(str, "_state", changed)
    progress = prop(float, "_progress", changed)
    bannerVisible = prop(bool, "_banner", changed)
    status = prop(str, "_status", changed)
    error = prop(str, "_error", changed)

    def _get_latest(self) -> str:
        return self._release.version if self._release else ""

    def _today(self) -> str:
        return time.strftime("%Y-%m-%d", time.localtime(self.clock()))

    @pyqtSlot()
    def reload(self) -> None:
        self._enabled = self.core.db.get(U.KEY_ENABLED, "1") == "1"
        self.changed.emit()

    @pyqtSlot(bool)
    def setEnabled(self, on: bool) -> None:
        self.core.db.set(U.KEY_ENABLED, "1" if on else "0")
        self.reload()

    def on_started(self) -> None:
        try:
            removed = U.clean_backups(self.root)
        except OSError as e:
            log.warning("ancienne version non supprimée : %s", e)
        else:
            if removed:
                log.info("ancienne version supprimée : %s", ", ".join(removed))
        self.core.later(STARTUP_DELAY_MS, self.startup_check)

    def startup_check(self) -> bool:
        if not self._enabled or not U.due(self.core.db.get(U.KEY_LAST_CHECK, ""), self.clock()):
            return False
        return self._check(manual=False)

    @pyqtSlot()
    def checkNow(self) -> None:
        self._check(manual=True)

    def _busy(self) -> bool:
        return self._checking or self._state in (DOWNLOADING, INSTALLING)

    def _check(self, manual: bool) -> bool:
        if self._busy():
            return False
        self.core.db.set(U.KEY_LAST_CHECK, str(int(self.clock())))
        self._checking = True
        if manual:
            self._status = "Recherche d'une mise à jour…"
        self.changed.emit()
        platform = self.platform
        job = UpdateJob(lambda _job: U.check(__version__, platform))
        job.sig.done.connect(lambda result, error: self._on_checked(manual, result, error))
        jobs.start(job)
        return True

    def _on_checked(self, manual: bool, release, error: str) -> None:
        self._checking = False
        if error:
            log.info("vérification des mises à jour : %s", error)
            if manual:
                self._status = f"Vérification impossible : {error}"
                self.core.toast(self._status, 6000)
        elif release is None:
            if self._state == IDLE:
                self._status = f"Pulse est à jour (version {__version__})"
                if manual:
                    self.core.toast(self._status, 4000)
        elif self._state in (IDLE, AVAILABLE, ERROR):
            self._release = release
            self._state = AVAILABLE
            self._error = ""
            self._status = f"Version {release.version} disponible"
            stored = self.core.db.get(U.KEY_DISMISSED, "")
            self._banner = manual or not U.is_dismissed(stored, release.version, self._today())
        self.changed.emit()

    @pyqtSlot()
    def dismiss(self) -> None:
        if self._state in (DOWNLOADING, INSTALLING):
            return
        if self._release is not None and self._state == AVAILABLE:
            self.core.db.set(U.KEY_DISMISSED, U.dismissal(self._release.version, self._today()))
        self._banner = False
        self.changed.emit()

    def _open_page(self, why: str) -> None:
        url = self._release.page_url if self._release else U.RELEASES_PAGE
        opened = U.allowed_url(url) and open_url(url)
        self._banner = False
        if opened:
            self.core.toast(f"{why} : la page de téléchargement s'ouvre dans le navigateur", 8000)
        else:
            self.core.toast(f"{why} : télécharge la nouvelle version sur {url}", 12000)
        self.changed.emit()

    @pyqtSlot()
    def download(self) -> None:
        release = self._release
        if release is None or self._busy() or self._state == READY:
            return
        if not release.downloadable:
            self._open_page("Pas de fichier pour cet ordinateur dans cette version")
            return
        windows = release.asset_name == U.WINDOWS_ASSET
        if not windows:
            blocker = U.self_update_blocker(self.root)
            if blocker:
                self._open_page(f"Mise à jour automatique impossible ({blocker})")
                return
        try:
            self._folder = Path(tempfile.mkdtemp(prefix="pulse-update-"))
        except OSError as e:
            self._fail(f"dossier temporaire impossible : {e}")
            return
        self._cancel.clear()
        self._state, self._progress, self._error, self._banner = DOWNLOADING, 0.0, "", True
        self._status = f"Téléchargement de la version {release.version}…"
        self.changed.emit()
        folder, root, cancel = self._folder, self.root, self._cancel

        def work(job: UpdateJob):
            path = U.download(release.asset_url, folder, release.asset_name, job.report, cancel, release.asset_size)
            if windows:
                return path
            job.stage(INSTALLING)
            staged = U.extract_release(path, folder / "extract")
            if cancel.is_set():
                raise U.Cancelled("installation annulée")
            return U.replace_install(root, staged)

        job = UpdateJob(work)
        job.sig.progress.connect(self._on_progress)
        job.sig.stage.connect(self._on_stage)
        job.sig.done.connect(lambda result, error: self._on_downloaded(windows, result, error))
        jobs.start(job)

    def _on_progress(self, received: int, total: int) -> None:
        if self._state != DOWNLOADING:
            return
        self._progress = min(1.0, received / total) if total > 0 else 0.0
        self.changed.emit()

    def _on_stage(self, name: str) -> None:
        if name == INSTALLING and self._state == DOWNLOADING:
            self._state, self._progress = INSTALLING, 1.0
            self._status = f"Installation de la version {self._get_latest()}…"
            self.changed.emit()

    def _discard_folder(self) -> None:
        folder, self._folder = self._folder, None
        if folder is not None:
            shutil.rmtree(folder, ignore_errors=True)

    def _fail(self, message: str) -> None:
        self._state, self._error, self._banner = ERROR, message, True
        self._status = f"Mise à jour impossible : {message}"
        self.changed.emit()

    def _on_downloaded(self, windows: bool, result, error: str) -> None:
        if error:
            self._discard_folder()
            if isinstance(result, U.Cancelled):
                log.info("mise à jour annulée")
                return
            log.warning("mise à jour : %s", error)
            self._fail(error)
            return
        if windows:
            try:
                launch_installer(result)
            except OSError as e:
                self._discard_folder()
                self._fail(f"installateur impossible à lancer : {e}")
                return
            self._state = INSTALLING
            self._status = "Installateur lancé : Pulse se ferme pour la mise à jour"
            self.changed.emit()
            self.core.later(300, lambda: quit_app())
            return
        self._discard_folder()
        self._state, self._banner, self._progress = READY, True, 1.0
        self._status = f"Version {self._get_latest()} installée : redémarre Pulse pour l'utiliser"
        if result:
            self._status += " (dépendances mises à jour)"
        self.changed.emit()

    @pyqtSlot()
    def restart(self) -> None:
        if self._state != READY:
            return
        self.restart_requested = True
        quit_app()

    def restart_now(self, argv: list[str]) -> None:
        command = U.restart_command(self.root, argv)
        log.info("redémarrage : %s", " ".join(command))
        os.chdir(self.root)
        os.execv(command[0], command)
