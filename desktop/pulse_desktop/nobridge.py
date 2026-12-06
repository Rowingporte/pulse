"""Stand-in for the D-Bus bridge where there is no MPRIS (Windows): same signals, never emits."""
from __future__ import annotations

from PyQt6.QtCore import QObject, pyqtSignal


class Bridge(QObject):
    play = pyqtSignal(); pause = pyqtSignal(); play_pause = pyqtSignal(); stop = pyqtSignal()
    next = pyqtSignal(); previous = pyqtSignal()
    seek = pyqtSignal(int)
    set_position = pyqtSignal(int)
    set_volume = pyqtSignal(float)
    raise_window = pyqtSignal()
    locked = pyqtSignal(bool)

    def start(self):
        pass

    def stop_bridge(self):
        pass

    def update(self, *args, **kwargs):
        pass

    def set_pos(self, pos_us: int):
        pass
