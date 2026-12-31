"""Song recognition, « Shazam » (package C): one listening state shared by every button."""
from __future__ import annotations

import threading
from dataclasses import replace

from PyQt6.QtCore import QObject, pyqtSignal, pyqtSlot

from .. import recognize as RZ
from .. import sources as S
from . import tasks
from .props import prop

SOURCES = ("output", "mic")
SAFETY_RESET_MS = 60000
YOUTUBE_RESULTS = 5


class RecognitionBridge(QObject):
    changed = pyqtSignal()
    recognized = pyqtSignal(str, str, str, str, str, bool)

    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core
        self._state = "idle"
        self._consented = core.db.get("recognize_ok", "0") == "1"
        self._detail = ""
        self._cancel: threading.Event | None = None
        self._match = None
        self._track = None

    state = prop(str, "_state", changed)
    consented = prop(bool, "_consented", changed)
    detail = prop(str, "_detail", changed)

    @pyqtSlot()
    def consent(self) -> None:
        self.core.db.set("recognize_ok", "1")
        self._consented = True
        self.changed.emit()

    @pyqtSlot(str)
    def start(self, source: str) -> None:
        if source not in SOURCES or self._cancel is not None:
            return
        if not self._consented:
            return
        cancel = threading.Event()
        self._cancel = cancel
        self._state = "listening"
        self.changed.emit()
        self.core.toast("♪ J'écoute (je m'arrête dès que je trouve, 13 s maximum)…", 15000)
        tasks.start(lambda: RZ.listen_and_recognize(source, cancel=cancel), lambda match, err: self._heard(cancel, match, err))
        self.core.later(SAFETY_RESET_MS, lambda: self._reset(cancel))

    @pyqtSlot()
    def stop(self) -> None:
        cancel = self._cancel
        if cancel is None:
            return
        cancel.set()
        self._reset(cancel)
        self.core.toast("♪ Écoute arrêtée", 4000)

    def _reset(self, cancel: threading.Event) -> None:
        if cancel is self._cancel:
            self._cancel = None
            self._state = "idle"
            self.changed.emit()

    def _heard(self, cancel: threading.Event, match, err: str) -> None:
        if cancel.is_set():
            return
        self._reset(cancel)
        if err or not match:
            self.core.toast(err or "♪ Titre non reconnu", 8000)
            return
        self.core.toast(f"♪ {match.artist} — {match.title}", 8000)
        tasks.start(lambda: next(iter(S.youtube_search(f"{match.artist} {match.title}", YOUTUBE_RESULTS)), None),
                    lambda found, error: self._found(match, found, error))

    def _found(self, match, found, err: str) -> None:
        track = replace(found, title=match.title, artist=match.artist, album=match.album or found.album,
                        art=match.art or found.art) if found else None
        self.core.db.add_recognized(match.title, match.artist, match.album, track)
        self._match, self._track = match, track
        self._detail = "" if track else (err or "Introuvable sur YouTube")
        self.changed.emit()
        self.core.dataChanged.emit()
        self.recognized.emit(match.title, match.artist, match.album, match.year, match.art or (track.art if track else ""),
                             track is not None)

    @pyqtSlot()
    def play(self) -> None:
        if self._track is not None:
            self.core.player.play_tracks([self._track], 0)

    @pyqtSlot()
    def like(self) -> None:
        track = self._track
        if track is None:
            return
        db = self.core.db
        db.set_favorites([track], True)
        if db.feedback().get(track.id, ("", 0))[1] <= 0:
            db.set_feedback(track, 1)
        self.core.lan.notify_data_changed()
        self.core.favoritesChanged.emit()
        self.core.toast(f"♥ Ajouté aux favoris : {self._match.title}", 5000)
