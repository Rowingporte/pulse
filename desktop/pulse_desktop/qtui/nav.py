"""Navigation state shared by every QML view."""
from __future__ import annotations

from PyQt6.QtCore import QObject, pyqtProperty, pyqtSignal, pyqtSlot

KINDS = ("home", "search", "favorites", "fav_albums", "fav_album", "album", "downloads", "library", "history", "recognized",
         "playlist", "settings", "soiree")
HISTORY_LIMIT = 50


class Nav(QObject):
    changed = pyqtSignal()
    nowPlayingChanged = pyqtSignal()
    queueChanged = pyqtSignal()
    textFocusChanged = pyqtSignal()
    windowShownChanged = pyqtSignal()

    def __init__(self, has_track=lambda: False, parent=None):
        super().__init__(parent)
        self._has_track = has_track
        self._kind = "home"
        self._arg = None
        self._history: list[tuple[str, object]] = []
        self._now_playing = False
        self._queue = False
        self._text_focus = False
        self._window_shown = True

    @pyqtProperty(str, notify=changed)
    def kind(self) -> str:
        return self._kind

    @pyqtProperty("QVariant", notify=changed)
    def arg(self):
        return list(self._arg) if isinstance(self._arg, tuple) else self._arg

    @pyqtProperty(bool, notify=changed)
    def canGoBack(self) -> bool:
        return bool(self._history)

    @pyqtProperty(bool, notify=nowPlayingChanged)
    def nowPlayingOpen(self) -> bool:
        return self._now_playing

    @pyqtProperty(bool, notify=queueChanged)
    def queueOpen(self) -> bool:
        return self._queue

    def _get_text_focus(self) -> bool:
        return self._text_focus

    def _set_text_focus(self, on: bool) -> None:
        if on != self._text_focus:
            self._text_focus = on
            self.textFocusChanged.emit()

    textFocus = pyqtProperty(bool, fget=_get_text_focus, fset=_set_text_focus, notify=textFocusChanged)

    def _get_window_shown(self) -> bool:
        return self._window_shown

    def _set_window_shown(self, on: bool) -> None:
        if on != self._window_shown:
            self._window_shown = on
            self.windowShownChanged.emit()

    windowShown = pyqtProperty(bool, fget=_get_window_shown, fset=_set_window_shown, notify=windowShownChanged)

    @pyqtSlot(str)
    @pyqtSlot(str, "QVariant")
    def go(self, kind: str, arg=None) -> None:
        if kind not in KINDS:
            raise ValueError(f"vue inconnue : {kind}")
        arg = self._plain(arg)
        self.closeNowPlaying()
        if (kind, arg) == (self._kind, self._arg):
            return
        self._history.append((self._kind, self._arg))
        del self._history[:-HISTORY_LIMIT]
        self._kind, self._arg = kind, arg
        self.changed.emit()

    @pyqtSlot()
    def back(self) -> None:
        self.closeNowPlaying()
        if not self._history:
            return
        self._kind, self._arg = self._history.pop()
        self.changed.emit()

    def forget(self, kind: str, arg) -> None:
        arg = self._plain(arg)
        self._history = [entry for entry in self._history if entry != (kind, arg)]
        self.changed.emit()

    @pyqtSlot()
    @pyqtSlot(bool)
    def openNowPlaying(self, queue: bool = False) -> None:
        if not self._has_track():
            return
        if not self._now_playing:
            self._now_playing = True
            self.nowPlayingChanged.emit()
        if queue != self._queue:
            self._queue = queue
            self.queueChanged.emit()

    @pyqtSlot()
    def closeNowPlaying(self) -> None:
        if self._queue:
            self._queue = False
            self.queueChanged.emit()
        if self._now_playing:
            self._now_playing = False
            self.nowPlayingChanged.emit()

    @pyqtSlot()
    def toggleNowPlaying(self) -> None:
        if self._now_playing:
            self.closeNowPlaying()
        else:
            self.openNowPlaying()

    @pyqtSlot(bool)
    def setQueueOpen(self, on: bool) -> None:
        if on and not self._now_playing:
            self.openNowPlaying(True)
            return
        if on != self._queue:
            self._queue = on
            self.queueChanged.emit()

    @staticmethod
    def _plain(arg):
        if hasattr(arg, "toVariant"):
            arg = arg.toVariant()
        if isinstance(arg, list):
            return tuple(arg)
        return arg
