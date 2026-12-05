"""Headphones / Bluetooth awareness: pause when the personal output disappears, resume when it returns."""
from __future__ import annotations

import json

from PyQt6.QtCore import QObject, QProcess, QTimer, pyqtSignal


def is_personal(sink: dict) -> bool:
    """Headphones, headsets, Bluetooth speakers — i.e. outputs you do not want to suddenly blast on speakers."""
    name = (sink.get("name") or "").lower()
    props = sink.get("properties", {})
    port = (sink.get("active_port") or "").lower()
    form = (props.get("device.form_factor") or "").lower()
    return (name.startswith("bluez") or "headphone" in port or "headset" in port
            or form in ("headphone", "headset", "hands-free", "handsfree"))


class OutputWatcher(QObject):
    """Emits lost(name) when the default personal output vanishes/changes to a non-personal one, back(name) when it returns."""
    lost = pyqtSignal(str)
    back = pyqtSignal(str)

    def __init__(self, parent=None):
        super().__init__(parent)
        self._proc = QProcess(self)
        self._proc.finished.connect(self._done)
        self._timer = QTimer(self, interval=1500, timeout=self._poll)
        self._default = ""
        self._personal_name = ""   # last personal sink we saw as default
        self._lost = False
        self._stage = 0
        self._sinks: list[dict] = []

    def start(self):
        self._timer.start()

    def _poll(self):
        if self._proc.state() == QProcess.ProcessState.NotRunning:
            self._stage = 0
            self._proc.start("pactl", ["-f", "json", "list", "sinks"])

    def _done(self, *_):
        out = bytes(self._proc.readAllStandardOutput()).decode()
        if self._stage == 0:
            try:
                self._sinks = json.loads(out or "[]")
            except json.JSONDecodeError:
                return
            self._stage = 1
            self._proc.start("pactl", ["get-default-sink"])
            return
        self._evaluate(out.strip(), self._sinks)

    def _evaluate(self, default: str, sinks: list[dict]) -> None:
        by_name = {s.get("name"): s for s in sinks}
        cur = by_name.get(default)
        if cur is not None and is_personal(cur):
            if self._lost and default == self._personal_name:
                self._lost = False
                self.back.emit(default)
            self._personal_name = default
        elif self._personal_name and not self._lost:
            self._lost = True
            self.lost.emit(self._personal_name)
