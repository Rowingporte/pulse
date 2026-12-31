"""Row and menu actions called from QML with (model, row) or (model, rows)."""
from __future__ import annotations

from PyQt6.QtCore import QObject, pyqtSlot

from .. import offline
from .. import sources as S
from .models import LIST_VIEWS, row_kind

REFRESH_AFTER_PLAY_MS = 1500


class Actions(QObject):
    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core

    @staticmethod
    def _track(model, row):
        return model.track(row) if model is not None and hasattr(model, "track") else None

    def _tracks(self, model, rows) -> list:
        rows = rows.toVariant() if hasattr(rows, "toVariant") else rows
        picked = [self._track(model, int(r)) for r in (rows or [])]
        return [t for t in picked if t is not None and row_kind(t) == "track"]

    @staticmethod
    def _view(model) -> str:
        return getattr(model, "viewKind", "") or ""

    @pyqtSlot(QObject, result="QVariantMap")
    def selectionInfo(self, model) -> dict:
        """Counts behind the multi-selection menu, for any track list model."""
        rows = model.selectedRows() if model is not None and hasattr(model, "selectedRows") else []
        chosen = [t for t in (self._track(model, r) for r in rows) if t is not None]
        remote = [t for t in chosen if row_kind(t) == "track" and t.source != "local"]
        saved = [t for t in remote if offline.path_for(t.uri)]
        return {"count": len(chosen), "toDownload": len(remote) - len(saved), "saved": len(saved), "viewKind": self._view(model)}

    @pyqtSlot(QObject, int)
    def activate(self, model, row: int) -> None:
        t = self._track(model, row)
        if t is None:
            return
        view = self._view(model)
        if t.source == "album":
            self.core.nav.go("fav_album", [t.artist, t.title])
            return
        if t.source == "search":
            self.core.search_online(t.uri.removeprefix("search:"))
            return
        single = view == "search" and not getattr(model, "link_results", False) and self.core.db.get("autoplay", "1") == "1"
        visible = model.tracks()
        playable = [x for x in visible if row_kind(x) == "track"]
        start = sum(1 for x in visible[:row] if row_kind(x) == "track")
        self.core.play(playable, start, single=single)
        if view in ("history", "home"):
            self.core.later(REFRESH_AFTER_PLAY_MS, self.core.dataChanged.emit)

    @pyqtSlot(QObject, int)
    def playNext(self, model, row: int) -> None:
        t = self._track(model, row)
        if t is not None and row_kind(t) == "track":
            self.core.player.add(t, next_=True)
            self.core.toast(f"⏭ « {t.title} » sera lu ensuite", 4000)

    @pyqtSlot(QObject, int)
    def enqueue(self, model, row: int) -> None:
        t = self._track(model, row)
        if t is not None and row_kind(t) == "track":
            self.core.player.add(t)

    @pyqtSlot(QObject, int)
    def toggleFav(self, model, row: int) -> None:
        t = self._track(model, row)
        if t is not None and row_kind(t) == "track":
            self.core.toggle_fav(t)

    @pyqtSlot(QObject, int, int)
    def feedback(self, model, row: int, value: int) -> None:
        t = self._track(model, row)
        if t is not None and row_kind(t) == "track":
            self.core.feedback(t, value)

    @pyqtSlot(QObject, "QVariant")
    def download(self, model, rows) -> None:
        self.core.download(self._tracks(model, rows))

    @pyqtSlot(QObject, "QVariant")
    def deleteDownloads(self, model, rows) -> None:
        self.core.delete_downloads([t for t in self._tracks(model, rows) if offline.path_for(t.uri)])

    @pyqtSlot(QObject, int, int)
    def addToPlaylist(self, model, row: int, pid: int) -> None:
        t = self._track(model, row)
        if t is not None and row_kind(t) == "track":
            self.core.add_to_playlist(pid, t)

    @pyqtSlot(QObject, int, str)
    def newPlaylistWith(self, model, row: int, name: str) -> None:
        t = self._track(model, row)
        if t is not None and row_kind(t) == "track":
            self.core.new_playlist(name, then=t)

    @pyqtSlot(int)
    def addCurrentToPlaylist(self, pid: int) -> None:
        t = self.core.player.queue.current
        if t is not None:
            self.core.add_to_playlist(pid, t)

    @pyqtSlot(str)
    def newPlaylistWithCurrent(self, name: str) -> None:
        t = self.core.player.queue.current
        if t is not None:
            self.core.new_playlist(name, then=t)

    @pyqtSlot(QObject, int)
    def searchArtist(self, model, row: int) -> None:
        t = self._track(model, row)
        if t is not None and t.artist:
            self.core.search_online(t.artist)

    @pyqtSlot(QObject, int)
    def searchPlaceholder(self, model, row: int) -> None:
        t = self._track(model, row)
        if t is not None:
            self.core.search_online(t.uri.removeprefix("search:") if t.source == "search" else f"{t.artist} {t.title}")

    @pyqtSlot(QObject, int)
    def filterArtist(self, model, row: int) -> None:
        t = self._track(model, row)
        if t is not None and t.artist:
            self.core.filter_here(t.artist)

    @pyqtSlot(QObject, int)
    def artistClicked(self, model, row: int) -> None:
        t = self._track(model, row)
        if t is None or not t.artist:
            return
        if self._view(model) in LIST_VIEWS:
            self.core.filter_here(t.artist)
        else:
            self.core.search_online(t.artist)

    @pyqtSlot(QObject)
    def downloadAll(self, model) -> None:
        if model is not None:
            self.core.download([t for t in model.tracks() if row_kind(t) == "track"])

    @pyqtSlot(QObject, int, int)
    def warm(self, model, row: int, prio: int) -> None:
        t = self._track(model, row)
        if t is not None and t.source not in ("local", "album", "search"):
            S.WARMER.want(t.uri, prio)

    @pyqtSlot(QObject, int, result="QVariantMap")
    def menuState(self, model, row: int) -> dict:
        t = self._track(model, row)
        view = self._view(model)
        nav = self.core.nav
        playlist_id = nav._arg if view == "playlist" and isinstance(nav._arg, int) else -1
        if t is None:
            return {"valid": False, "viewKind": view, "playlistId": playlist_id}
        feedback = self.core.db.feedback().get(t.id, ("", 0))[1]
        filtered = bool(getattr(model, "filterText", ""))
        return {"valid": True, "title": t.title, "artist": t.artist, "isFav": self.core.db.is_favorite(t.id), "feedback": int(feedback),
                "downloaded": t.source != "local" and bool(offline.path_for(t.uri)), "isLocal": t.source == "local",
                "isPlaceholder": t.source == "search", "isAlbum": t.source == "album", "viewKind": view,
                "inListView": view in LIST_VIEWS, "canUp": not filtered and row > 0,
                "canDown": not filtered and row < model.rowCount() - 1, "playlistId": playlist_id}
