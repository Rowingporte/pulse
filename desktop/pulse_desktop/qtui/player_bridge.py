"""Playback state for QML (bottom bar, Now Playing, queue)."""
from __future__ import annotations

from PyQt6.QtCore import QObject, pyqtProperty, pyqtSignal, pyqtSlot

from .. import APP_NAME, offline
from ..model import fmt_time
from .display import display_artist


class PlayerBridge(QObject):
    trackChanged = pyqtSignal()
    stateChanged = pyqtSignal()
    positionChanged = pyqtSignal()
    volumeChanged = pyqtSignal()
    modesChanged = pyqtSignal()
    favChanged = pyqtSignal()
    qualityChanged = pyqtSignal()
    downloadChanged = pyqtSignal()

    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core
        self.player = core.player
        self._position = 0.0
        self._duration = 0.0
        self._shown_second = -1
        self._shown_duration = -1.0
        self._quality = ""
        self._fav = False
        self._download = "none"
        self._autoplay = core.db.get("autoplay", "1") == "1"
        p = self.player
        p.track_changed.connect(self._on_track)
        p.state_changed.connect(lambda *_a: self.stateChanged.emit())
        p.position.connect(self._on_position)
        p.modes_changed.connect(lambda *_a: self.modesChanged.emit())
        p.quality_changed.connect(self._on_quality)
        core.favoritesChanged.connect(self._sync_fav)
        core.downloadsChanged.connect(self._sync_download)
        core.nav.windowShownChanged.connect(self._publish_position)
        self._sync_fav()
        self._sync_download()

    def _current(self):
        return self.player.queue.current

    def _on_track(self, _t) -> None:
        self._sync_fav()
        self._sync_download()
        self.trackChanged.emit()

    def _on_position(self, pos: float, dur: float) -> None:
        self._position, self._duration = pos, dur
        self._publish_position()

    def _publish_position(self) -> None:
        if not self.core.nav.windowShown:
            return
        second = int(self._position)
        if second == self._shown_second and self._duration == self._shown_duration:
            return
        self._shown_second, self._shown_duration = second, self._duration
        self.positionChanged.emit()

    def _on_quality(self, text: str) -> None:
        self._quality = text
        self.qualityChanged.emit()

    def _sync_fav(self) -> None:
        t = self._current()
        fav = bool(t) and self.core.db.is_favorite(t.id)
        if fav != self._fav:
            self._fav = fav
            self.favChanged.emit()

    def _sync_download(self) -> None:
        t = self._current()
        if not t:
            state = "none"
        elif t.source == "local":
            state = "local"
        elif offline.path_for(t.uri):
            state = "done"
        elif t.uri in self.core.downloads.pending:
            state = "pending"
        else:
            state = "none"
        if state != self._download:
            self._download = state
            self.downloadChanged.emit()

    @pyqtProperty(bool, notify=trackChanged)
    def hasTrack(self) -> bool:
        return self._current() is not None

    def _field(self, name: str) -> str:
        t = self._current()
        return getattr(t, name) if t else ""

    @pyqtProperty(str, notify=trackChanged)
    def title(self) -> str:
        return self._field("title")

    @pyqtProperty(str, notify=trackChanged)
    def artist(self) -> str:
        return display_artist(self._field("artist"))

    @pyqtProperty(str, notify=trackChanged)
    def album(self) -> str:
        return self._field("album")

    @pyqtProperty(str, notify=trackChanged)
    def art(self) -> str:
        return self._field("art")

    @pyqtProperty(str, notify=trackChanged)
    def trackId(self) -> str:
        return self._field("id")

    @pyqtProperty(bool, notify=trackChanged)
    def isLocal(self) -> bool:
        return self._field("source") == "local"

    @pyqtProperty(bool, notify=favChanged)
    def isFav(self) -> bool:
        return self._fav

    @pyqtProperty(bool, notify=stateChanged)
    def playing(self) -> bool:
        return self.player._playing

    @pyqtProperty(bool, notify=stateChanged)
    def loading(self) -> bool:
        return self.player._loading

    @pyqtProperty(float, notify=positionChanged)
    def position(self) -> float:
        return self._position

    @pyqtProperty(float, notify=positionChanged)
    def duration(self) -> float:
        return self._duration

    @pyqtProperty(str, notify=positionChanged)
    def positionText(self) -> str:
        return fmt_time(self._position)

    @pyqtProperty(str, notify=positionChanged)
    def durationText(self) -> str:
        return fmt_time(self._duration)

    @pyqtProperty(int, notify=volumeChanged)
    def volume(self) -> int:
        return self.player.volume

    @pyqtProperty(bool, notify=modesChanged)
    def shuffle(self) -> bool:
        return bool(self.player.queue.shuffle)

    @pyqtProperty(int, notify=modesChanged)
    def repeat(self) -> int:
        return int(self.player.queue.repeat)

    @pyqtProperty(bool, notify=modesChanged)
    def autoplay(self) -> bool:
        return self._autoplay

    @pyqtProperty(str, notify=qualityChanged)
    def quality(self) -> str:
        return self._quality

    @pyqtProperty(str, notify=downloadChanged)
    def downloadState(self) -> str:
        return self._download

    @pyqtProperty(str, notify=trackChanged)
    def windowTitle(self) -> str:
        t = self._current()
        return f"{t.title} — {display_artist(t.artist)} · {APP_NAME}" if t else APP_NAME

    @pyqtSlot()
    def toggle(self) -> None:
        self.player.toggle()

    @pyqtSlot()
    def next(self) -> None:
        self.core.smart_next()

    @pyqtSlot()
    def plainNext(self) -> None:
        self.player.next()

    @pyqtSlot()
    def prev(self) -> None:
        self.player.prev()

    @pyqtSlot(float)
    def seekFraction(self, f: float) -> None:
        self.player.seek_fraction(max(0.0, min(1.0, f)))

    @pyqtSlot(int)
    def setVolume(self, v: int) -> None:
        if int(v) != self.player.volume:
            self.player.set_volume(int(v))
            self.volumeChanged.emit()

    @pyqtSlot(bool)
    def setShuffle(self, on: bool) -> None:
        self.player.set_shuffle(on)

    @pyqtSlot()
    def cycleRepeat(self) -> None:
        self.player.cycle_repeat()

    @pyqtSlot(bool)
    def setAutoplay(self, on: bool) -> None:
        self.core.db.set("autoplay", "1" if on else "0")
        self._autoplay = on
        self.modesChanged.emit()
        self.core.toast("∞ Radio infinie " + ("activée" if on else "désactivée"), 3000)
        if on:
            self.player._check_low()

    @pyqtSlot()
    def newTail(self) -> None:
        self.core.radio.reshuffle()

    @pyqtSlot(int)
    def jump(self, index: int) -> None:
        self.player.jump(index)

    @pyqtSlot(int)
    def removeAt(self, index: int) -> None:
        q = self.player.queue
        if not 0 <= index < len(q.tracks):
            return
        if self.core.party is not None:
            self.core.party.requests.remove(q.tracks[index].id)
        self.player.remove(index)

    @pyqtSlot(int, int)
    def moveQueue(self, src: int, dst: int) -> None:
        q = self.player.queue
        n = len(q.tracks)
        if src == dst or not (0 <= src < n and 0 <= dst < n):
            return
        positions = list(range(n))
        positions.insert(dst, positions.pop(src))
        new_index = {old: new for new, old in enumerate(positions)}
        q.tracks = [q.tracks[old] for old in positions]
        q.index = new_index.get(q.index, q.index)
        q._order = [new_index[i] for i in q._order] if q.shuffle else list(range(n))
        self.player._persist_queue()

    @pyqtSlot()
    def toggleFav(self) -> None:
        t = self._current()
        if t:
            self.core.toggle_fav(t)

    @pyqtSlot()
    def dislike(self) -> None:
        t = self._current()
        if t:
            self.core.feedback(t, -1)

    @pyqtSlot()
    def download(self) -> None:
        t = self._current()
        if t:
            self.core.download([t])

    @pyqtSlot()
    def openAlbum(self) -> None:
        if self._current():
            self.core.nav.closeNowPlaying()
            self.core.library.openPlayingAlbum()

    @pyqtSlot()
    def searchArtist(self) -> None:
        t = self._current()
        if t and t.artist:
            self.core.search_online(t.artist)

    def volume_from_remote(self, fraction: float) -> None:
        self.setVolume(int(fraction * 100))
