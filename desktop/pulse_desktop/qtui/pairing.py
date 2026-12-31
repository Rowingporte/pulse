"""Phone pairing (package C): one-time code, certificate fingerprint, linked devices."""
from __future__ import annotations

import logging

from PyQt6.QtCore import QObject, pyqtSignal, pyqtSlot

from .. import lan as LAN
from .models import RowsModel
from .props import prop

log = logging.getLogger(__name__)


class PairingBridge(QObject):
    changed = pyqtSignal()
    paired = pyqtSignal(str)

    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core
        self._code = ""
        self._fingerprint = ""
        self._addresses = ""
        self._message = ""
        self._active = False
        self._peers = RowsModel(("deviceId", "name"), self)
        core.lan.paired.connect(self._on_paired)

    code = prop(str, "_code", changed)
    fingerprint = prop(str, "_fingerprint", changed)
    addresses = prop(str, "_addresses", changed)
    message = prop(str, "_message", changed)
    peers = prop(QObject, "_peers", constant=True)

    @pyqtSlot()
    def open(self) -> None:
        lan = self.core.lan
        self._code = self._fingerprint = self._addresses = self._message = ""
        try:
            if not lan.running:
                self.core.db.set("lan_enabled", "1")
                lan.start()
        except Exception as e:
            log.warning("liaison téléphone : %s", e)
            self._message = f"Liaison avec le téléphone impossible : {e}"
        if lan.running:
            code, fingerprint = lan.start_pairing()
            self._active = True
            self._code = f"{code[:3]} {code[3:]}"
            self._fingerprint = fingerprint
            self._addresses = ", ".join(f"{ip}:{lan.port}" for ip in LAN.local_ips()) or f"port {lan.port}"
        elif not self._message:
            self._message = "Liaison avec le téléphone impossible : aucun port réseau libre"
        self._reload_peers()
        self.changed.emit()
        self.core.refresh_phone()

    def _reload_peers(self) -> None:
        try:
            peers = list(self.core.lan.peers())
        except Exception as e:
            log.warning("appareils liés illisibles : %s", e)
            peers = []
        self._peers.set_rows([{"deviceId": did, "name": name} for did, name in peers])

    @pyqtSlot(str)
    def removePeer(self, device_id: str) -> None:
        try:
            self.core.lan.remove_peer(device_id)
        except Exception as e:
            log.warning("retrait de l'appareil impossible : %s", e)
            self._message = f"Retrait impossible : {e}"
            self.changed.emit()
        self._reload_peers()
        self.core.refresh_phone()

    @pyqtSlot()
    def close(self) -> None:
        if self._active:
            self._active = False
            self.core.lan.stop_pairing()

    def _on_paired(self, name: str) -> None:
        self._reload_peers()
        if self._active:
            self.paired.emit(name)
