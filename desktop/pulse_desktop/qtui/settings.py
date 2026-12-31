"""Réglages (package C): every change is written to the db at once and applied (D3)."""
from __future__ import annotations

import datetime
import logging
import time
from pathlib import Path

from PyQt6.QtCore import QObject, pyqtSignal, pyqtSlot

from .. import backup as BK
from . import core as core_module
from . import dialogs
from .props import prop

log = logging.getLogger(__name__)

FLAGS = {"focus_pause": "_focus_pause", "focus_duck": "_focus_duck", "norm": "_norm", "prefer_local": "_prefer_local",
         "lock_pause": "_lock_pause", "device_pause": "_device_pause", "lan_enabled": "_lan_enabled"}
FADE_CHOICES = ("0", "2", "3", "5", "8")
DEFAULT_FADE = "3"
TEXT_KEYS = ("fade", "ignore_apps")


class SettingsBridge(QObject):
    changed = pyqtSignal()
    alert = pyqtSignal(str, str)
    confirmRestore = pyqtSignal(str, str)

    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core
        self._focus_pause = True
        self._focus_duck = True
        self._norm = True
        self._prefer_local = True
        self._lock_pause = True
        self._device_pause = True
        self._fade = DEFAULT_FADE
        self._ignore_apps = ""
        self._lan_enabled = False
        self._lan_running = False
        self._lan_port = 0
        self._pending_restore: dict | None = None
        core.phoneChanged.connect(self.reload)
        core.dataChanged.connect(self.reload)
        self.reload()

    focusPause = prop(bool, "_focus_pause", changed)
    focusDuck = prop(bool, "_focus_duck", changed)
    norm = prop(bool, "_norm", changed)
    preferLocal = prop(bool, "_prefer_local", changed)
    lockPause = prop(bool, "_lock_pause", changed)
    devicePause = prop(bool, "_device_pause", changed)
    fade = prop(str, "_fade", changed)
    ignoreApps = prop(str, "_ignore_apps", changed)
    lanEnabled = prop(bool, "_lan_enabled", changed)
    lanRunning = prop(bool, "_lan_running", changed)
    lanPort = prop(int, "_lan_port", changed)

    def _default(self, key: str) -> str:
        return core_module.LAN_DEFAULT if key == "lan_enabled" else "1"

    @pyqtSlot()
    def reload(self) -> None:
        db = self.core.db
        for key, attr in FLAGS.items():
            setattr(self, attr, db.get(key, self._default(key)) == "1")
        fade = db.get("fade", DEFAULT_FADE)
        self._fade = fade if fade in FADE_CHOICES else DEFAULT_FADE
        self._ignore_apps = db.get("ignore_apps", "")
        self._lan_running = bool(self.core.lan.running)
        self._lan_port = int(self.core.lan.port) if self._lan_running else 0
        self.changed.emit()

    @pyqtSlot(str, bool)
    def setFlag(self, key: str, on: bool) -> None:
        if key not in FLAGS:
            log.warning("réglage inconnu : %s", key)
            return
        self.core.db.set(key, "1" if on else "0")
        if key == "lan_enabled":
            self._apply_lan(on)
            self.core.refresh_phone()
        self.reload()

    def _apply_lan(self, on: bool) -> None:
        lan = self.core.lan
        try:
            if on and not lan.running:
                lan.start()
                if not lan.running:
                    self.core.toast("Liaison avec le téléphone impossible : aucun port réseau libre", 6000)
            elif not on and lan.running:
                lan.stop()
        except Exception as e:
            log.warning("liaison téléphone : %s", e)
            self.core.toast(f"Liaison avec le téléphone impossible : {e}", 6000)

    @pyqtSlot(str, str)
    def setValue(self, key: str, value: str) -> None:
        if key not in TEXT_KEYS:
            log.warning("réglage inconnu : %s", key)
            return
        if key == "fade" and value not in FADE_CHOICES:
            log.warning("fondu invalide : %s", value)
            return
        self.core.db.set(key, value)
        self.reload()

    @pyqtSlot()
    def backup(self) -> None:
        name = time.strftime("pulse-backup-%Y%m%d.json")
        path = dialogs.save_file("Sauvegarder", str(Path.home() / name), dialogs.BACKUP_FILTER)
        if not path:
            return
        try:
            BK.write_backup(self.core.db, path)
        except OSError as e:
            self.alert.emit("Sauvegarde", f"Écriture impossible : {e}")
            return
        self.core.toast(f"⤓ Sauvegarde enregistrée : {path}", 8000)

    @pyqtSlot()
    def restore(self) -> None:
        path = dialogs.open_file("Restaurer une sauvegarde", str(Path.home()), dialogs.BACKUP_FILTER)
        if not path:
            return
        try:
            data = BK.read_backup(path)
        except BK.BackupError as e:
            self.alert.emit("Restauration", str(e))
            return
        when = datetime.datetime.fromtimestamp(data.get("exportedAt", 0) / 1000).strftime("%d/%m/%Y %H:%M")
        info = (f"Sauvegarde du {when} ({data.get('app', '?')}) : {len(data.get('favorites', []))} favoris, "
                f"{len(data.get('playlists', []))} playlists, {len(data.get('history', []))} écoutes.\n\n"
                "Elle sera FUSIONNÉE avec tes données actuelles (rien n'est supprimé). Continuer ?")
        self._pending_restore = data
        self.confirmRestore.emit("Restaurer", info)

    @pyqtSlot()
    def confirmPendingRestore(self) -> None:
        data, self._pending_restore = self._pending_restore, None
        if data is None:
            return
        try:
            summary = BK.import_backup(self.core.db, data)
        except BK.BackupError as e:
            self.alert.emit("Restauration", str(e))
            return
        self.core.playlistsChanged.emit()
        self.core.favoritesChanged.emit()
        self.core.dataChanged.emit()
        self.core.toast("♻ " + summary.text(), 12000)
        self.alert.emit("Restauration terminée", summary.text())

    @pyqtSlot()
    def cancelPendingRestore(self) -> None:
        self._pending_restore = None
