"""Headphones / Bluetooth awareness: pause when the personal output disappears, resume when it returns."""
from __future__ import annotations

import json

from PyQt6.QtCore import QObject, QProcess, QTimer, pyqtSignal

FALLBACK_POLL_MS = 1500
COALESCE_MS = 150
RESUBSCRIBE_MS = 2000
DEVICE_EVENTS = (" on sink #", " on card #", " on server")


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
        self._timer = QTimer(self, interval=FALLBACK_POLL_MS, timeout=self._poll)
        self._coalesce = QTimer(self, singleShot=True, interval=COALESCE_MS, timeout=self._poll)
        self._resubscribe = QTimer(self, singleShot=True, interval=RESUBSCRIBE_MS, timeout=self._start_sub)
        self._sub = QProcess(self)
        self._sub.readyReadStandardOutput.connect(self._on_event)
        self._sub.started.connect(self._timer.stop)
        self._sub.finished.connect(self._sub_ended)
        self._sub.errorOccurred.connect(self._sub_error)
        self._running = False
        self._again = False
        self._default = ""
        self._personal_name = ""   # last personal sink we saw as default
        self._lost = False
        self._stage = 0
        self._sinks: list[dict] = []

    def start(self):
        self._running = True
        self._start_sub()
        self._poll()

    def stop(self):
        self._running = False
        for timer in (self._timer, self._coalesce, self._resubscribe):
            timer.stop()
        if self._sub.state() != QProcess.ProcessState.NotRunning:
            self._sub.kill()
            self._sub.waitForFinished(1000)

    def _start_sub(self):
        if self._running and self._sub.state() == QProcess.ProcessState.NotRunning:
            self._sub.start("pactl", ["subscribe"])

    def _sub_ended(self, *_):
        if self._running:
            self._timer.start()
            self._resubscribe.start()

    def _sub_error(self, error):
        if error == QProcess.ProcessError.FailedToStart and self._running:
            self._timer.start()

    def _on_event(self):
        out = bytes(self._sub.readAllStandardOutput()).decode(errors="ignore")
        if any(hint in out for hint in DEVICE_EVENTS):
            self._coalesce.start()

    def _poll(self):
        if self._proc.state() == QProcess.ProcessState.NotRunning:
            self._stage = 0
            self._proc.start("pactl", ["-f", "json", "list", "sinks"])
        else:
            self._again = True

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
        if self._again:
            self._again = False
            self._poll()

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
