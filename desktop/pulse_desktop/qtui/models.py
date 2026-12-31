"""List models exposed to QML. QML never holds Track objects: it reads roles and passes (model, row) back to Python."""
from __future__ import annotations

from PyQt6.QtCore import QAbstractListModel, QModelIndex, QObject, Qt, pyqtProperty, pyqtSignal, pyqtSlot

from .. import offline
from ..model import Track, fmt_time
from .display import display_artist

SOURCE_LABELS = {"youtube": "YouTube", "local": "Local", "bandcamp": "Bandcamp", "web": "Web", "audius": "Audius", "soundcloud": "SoundCloud"}
LIST_VIEWS = ("favorites", "library", "playlist", "history", "downloads", "fav_albums", "fav_album", "recognized")
QUEUE_BEHIND, QUEUE_AHEAD = 5, 25

CONTROL = int(Qt.KeyboardModifier.ControlModifier.value)
SHIFT = int(Qt.KeyboardModifier.ShiftModifier.value)


def row_kind(t: Track) -> str:
    return t.source if t.source in ("album", "search") else "track"


class _RoleModel(QAbstractListModel):
    ROLES: tuple[str, ...] = ()

    def __init__(self, parent=None):
        super().__init__(parent)
        self._role_ids = {name: Qt.ItemDataRole.UserRole + 1 + i for i, name in enumerate(self.ROLES)}
        self._role_names = {v: k for k, v in self._role_ids.items()}

    def roleNames(self):
        return {v: k.encode() for k, v in self._role_ids.items()}

    def role(self, name: str) -> int:
        return self._role_ids[name]

    def data(self, index: QModelIndex, role: int = Qt.ItemDataRole.DisplayRole):
        name = self._role_names.get(role)
        if name is None or not index.isValid() or not 0 <= index.row() < self.rowCount():
            return None
        return self.value(index.row(), name)

    def value(self, row: int, name: str):
        raise NotImplementedError

    def emit_roles(self, rows, names: tuple[str, ...]) -> None:
        roles = [self._role_ids[n] for n in names]
        for row in sorted(set(rows)):
            if 0 <= row < self.rowCount():
                i = self.index(row)
                self.dataChanged.emit(i, i, roles)


class TrackListModel(_RoleModel):
    ROLES = ("trackId", "title", "artist", "album", "source", "sourceLabel", "durationText", "art", "reason", "isFav", "isCurrent",
             "isAuto", "downloaded", "downloading", "progress", "playable", "kind", "selected")
    countChanged = pyqtSignal()
    filterChanged = pyqtSignal()
    selectionChanged = pyqtSignal()
    viewKindChanged = pyqtSignal()

    def __init__(self, core=None, view_kind: str = "", parent=None):
        super().__init__(parent)
        self.core = core
        self._view_kind = view_kind
        self.link_results = False
        self._base: list[Track] = []
        self._rows: list[int] = []
        self._reasons: dict[str, str] = {}
        self._filter = ""
        self._favs: set[str] = set()
        self._current = ""
        self._saved: dict[str, bool] = {}
        self._selected: set[int] = set()
        self._keeps_position = False
        self._anchor = -1
        if core is not None:
            core.favoritesChanged.connect(self.refresh_favs)
            core.downloadsChanged.connect(self.refresh_downloads)
            core.player.track_changed.connect(lambda _t: self.refresh_current())
            core.player.queue_changed.connect(self._refresh_auto)

    def _get_view_kind(self) -> str:
        return self._view_kind

    def _set_view_kind(self, kind: str) -> None:
        if kind != self._view_kind:
            self._view_kind = kind
            self.viewKindChanged.emit()

    viewKind = pyqtProperty(str, fget=_get_view_kind, fset=_set_view_kind, notify=viewKindChanged)

    def rowCount(self, parent=QModelIndex()) -> int:
        return 0 if parent.isValid() else len(self._rows)

    @pyqtProperty(int, notify=countChanged)
    def count(self) -> int:
        return len(self._rows)

    @pyqtProperty(int, notify=countChanged)
    def baseCount(self) -> int:
        return len(self._base)

    @pyqtProperty(str, notify=filterChanged)
    def filterText(self) -> str:
        return self._filter

    @pyqtSlot(result=bool)
    def keepsPosition(self) -> bool:
        """True while a reset only refreshes the list on screen (the view keeps its scroll position)."""
        return self._keeps_position

    @pyqtProperty(int, notify=selectionChanged)
    def selectedCount(self) -> int:
        return len(self._selected)

    def set_tracks(self, tracks: list[Track], reasons: dict[str, str] | None = None, keep_filter: bool = False) -> None:
        self._keeps_position = keep_filter and bool(self._base)
        self.beginResetModel()
        self._base = list(tracks)
        self._reasons = dict(reasons or {})
        if not keep_filter:
            self._filter = ""
        self._rows = self._matching(self._filter)
        self._load_state()
        self._selected.clear()
        self._anchor = -1
        self.endResetModel()
        self._keeps_position = False
        self.countChanged.emit()
        self.filterChanged.emit()
        self.selectionChanged.emit()

    def _load_state(self) -> None:
        self._favs = self.core.db.favorite_ids() if self.core is not None else set()
        cur = self.core.player.queue.current if self.core is not None else None
        self._current = cur.id if cur else ""
        self._saved = {}

    def _matching(self, text: str) -> list[int]:
        words = text.casefold().split()
        if not words:
            return list(range(len(self._base)))
        return [i for i, t in enumerate(self._base) if all(w in f"{t.title} {t.artist} {t.album}".casefold() for w in words)]

    @pyqtSlot(str)
    def setFilter(self, text: str) -> None:
        if text == self._filter:
            return
        self.beginResetModel()
        self._filter = text
        self._rows = self._matching(text)
        self._selected.clear()
        self._anchor = -1
        self.endResetModel()
        self.countChanged.emit()
        self.filterChanged.emit()
        self.selectionChanged.emit()

    def track(self, row: int) -> Track | None:
        return self._base[self._rows[row]] if 0 <= row < len(self._rows) else None

    def tracks(self) -> list[Track]:
        return [self._base[i] for i in self._rows]

    def base_tracks(self) -> list[Track]:
        return list(self._base)

    def reason(self, row: int) -> str:
        t = self.track(row)
        return self._reasons.get(t.id, "") if t else ""

    def _is_saved(self, t: Track) -> bool:
        if t.uri not in self._saved:
            self._saved[t.uri] = t.source not in ("local", "album", "search") and bool(offline.path_for(t.uri))
        return self._saved[t.uri]

    def value(self, row: int, name: str):
        t = self._base[self._rows[row]]
        if name == "trackId":
            return t.id
        if name == "artist":
            return display_artist(t.artist)
        if name in ("title", "album", "source", "art"):
            return getattr(t, name)
        if name == "sourceLabel":
            return SOURCE_LABELS.get(t.source, t.source if t.source not in ("album", "search") else "")
        if name == "durationText":
            return fmt_time(t.duration) if t.duration else ""
        if name == "reason":
            return self._reasons.get(t.id, "")
        if name == "isFav":
            return t.id in self._favs
        if name == "isCurrent":
            return bool(self._current) and t.id == self._current
        if name == "isAuto":
            return self.core is not None and t.id in self.core.player._auto_ids
        if name == "downloaded":
            return self._is_saved(t)
        if name == "downloading":
            return self.core is not None and t.uri in self.core.downloads.pending
        if name == "progress":
            return (self.core.downloads.percent.get(t.uri, 0) / 100.0) if self.core is not None else 0.0
        if name == "playable":
            return row_kind(t) == "track"
        if name == "kind":
            return row_kind(t)
        if name == "selected":
            return row in self._selected
        return None

    def _rows_of(self, ids: set[str]) -> list[int]:
        return [r for r, i in enumerate(self._rows) if self._base[i].id in ids]

    @pyqtSlot()
    def refresh_favs(self) -> None:
        if self.core is None:
            return
        new = self.core.db.favorite_ids()
        flipped = (new ^ self._favs)
        self._favs = new
        if flipped:
            self.emit_roles(self._rows_of(flipped), ("isFav",))

    @pyqtSlot()
    def refresh_current(self) -> None:
        if self.core is None:
            return
        cur = self.core.player.queue.current
        new = cur.id if cur else ""
        if new == self._current:
            return
        old, self._current = self._current, new
        self.emit_roles(self._rows_of({old, new} - {""}), ("isCurrent",))

    @pyqtSlot()
    def refresh_downloads(self) -> None:
        if not self._rows:
            return
        self._saved = {}
        self.emit_roles(range(len(self._rows)), ("downloaded", "downloading", "progress"))

    def _refresh_auto(self) -> None:
        if self._rows and self.core is not None and self.core.player._auto_ids:
            self.emit_roles(self._rows_of(set(self.core.player._auto_ids)), ("isAuto",))

    @pyqtSlot(int, int)
    def select(self, row: int, modifiers: int = 0) -> None:
        if not 0 <= row < len(self._rows):
            return
        before = set(self._selected)
        if modifiers & SHIFT and self._anchor >= 0:
            lo, hi = sorted((self._anchor, row))
            self._selected = set(range(lo, hi + 1)) | (before if modifiers & CONTROL else set())
        elif modifiers & CONTROL:
            self._selected ^= {row}
            self._anchor = row
        else:
            self._selected = {row}
            self._anchor = row
        self._selection_changed(before)

    @pyqtSlot()
    def selectAll(self) -> None:
        before = set(self._selected)
        self._selected = set(range(len(self._rows)))
        self._selection_changed(before)

    @pyqtSlot()
    def clearSelection(self) -> None:
        before = set(self._selected)
        self._selected = set()
        self._anchor = -1
        self._selection_changed(before)

    @pyqtSlot(result=list)
    def selectedRows(self) -> list[int]:
        return sorted(self._selected)

    @pyqtSlot(int, result=bool)
    def isSelected(self, row: int) -> bool:
        return row in self._selected

    def _selection_changed(self, before: set[int]) -> None:
        changed = before ^ self._selected
        if changed:
            self.emit_roles(changed, ("selected",))
            self.selectionChanged.emit()


class QueueModel(_RoleModel):
    ROLES = ("index", "queueIndex", "title", "artist", "art", "isCurrent", "isAuto", "kind", "hint")
    countChanged = pyqtSignal()

    def __init__(self, player, parent=None):
        super().__init__(parent)
        self.player = player
        self._items: list[dict] = []
        player.queue_changed.connect(self.reload)
        player.track_changed.connect(lambda _t: self.reload())
        self.reload()

    def rowCount(self, parent=QModelIndex()) -> int:
        return 0 if parent.isValid() else len(self._items)

    @pyqtProperty(int, notify=countChanged)
    def count(self) -> int:
        return len(self._items)

    def value(self, row: int, name: str):
        return self._items[row][name]

    @staticmethod
    def _hint(text: str) -> dict:
        return {"index": -1, "queueIndex": -1, "title": "", "artist": "", "art": "", "isCurrent": False, "isAuto": False, "kind": "hint", "hint": text}

    def build(self) -> list[dict]:
        q, p = self.player.queue, self.player
        n, cur = len(q.tracks), q.index
        lo = max(0, cur - QUEUE_BEHIND) if cur >= 0 else 0
        hi = min(n, (cur if cur >= 0 else 0) + 1 + QUEUE_AHEAD)
        items = []
        if lo > 0:
            items.append(self._hint(f"… {lo} titre(s) déjà joué(s)"))
        for i in range(lo, hi):
            t = q.tracks[i]
            items.append({"index": i, "queueIndex": i, "title": t.title, "artist": display_artist(t.artist), "art": t.art, "isCurrent": i == cur,
                          "isAuto": t.id in p._auto_ids, "kind": "track", "hint": ""})
        if hi < n or p._backlog:
            items.append(self._hint(f"… et {max(0, n - hi) + len(p._backlog)} autre(s) titre(s) à suivre"))
        return items

    @pyqtSlot()
    def reload(self) -> None:
        self.beginResetModel()
        self._items = self.build()
        self.endResetModel()
        self.countChanged.emit()

    @pyqtSlot(int, result=int)
    def rowOfIndex(self, index: int) -> int:
        return next((r for r, it in enumerate(self._items) if it["queueIndex"] == index), -1)


class FlowModel(_RoleModel):
    ROLES = ("index", "queueIndex", "title", "artist", "art", "isCurrent")
    currentRowChanged = pyqtSignal()
    countChanged = pyqtSignal()

    def __init__(self, player, parent=None):
        super().__init__(parent)
        self.player = player
        self._items: list[tuple[int, Track]] = []
        self._current_row = -1
        player.queue_changed.connect(self.reload)
        player.track_changed.connect(lambda _t: self.reload())
        self.reload()

    def rowCount(self, parent=QModelIndex()) -> int:
        return 0 if parent.isValid() else len(self._items)

    @pyqtProperty(int, notify=countChanged)
    def count(self) -> int:
        return len(self._items)

    @pyqtProperty(int, notify=currentRowChanged)
    def currentRow(self) -> int:
        return self._current_row

    def value(self, row: int, name: str):
        index, t = self._items[row]
        if name in ("index", "queueIndex"):
            return index
        if name == "isCurrent":
            return index == self.player.queue.index
        if name == "artist":
            return display_artist(t.artist)
        return getattr(t, name)

    @pyqtSlot()
    def reload(self) -> None:
        q = self.player.queue
        items = [(i, q.tracks[i]) for i in q._order if 0 <= i < len(q.tracks)]
        current_row = next((r for r, (i, _t) in enumerate(items) if i == q.index), -1)
        if [(i, t.id) for i, t in items] != [(i, t.id) for i, t in self._items]:
            self.beginResetModel()
            self._items = items
            self.endResetModel()
            self.countChanged.emit()
        else:
            self._items = items
            self.emit_roles(range(len(items)), ("isCurrent",))
        if current_row != self._current_row:
            self._current_row = current_row
            self.currentRowChanged.emit()

    @pyqtSlot(int, result=int)
    def indexAt(self, row: int) -> int:
        return self._items[row][0] if 0 <= row < len(self._items) else -1


class PlaylistsModel(_RoleModel):
    ROLES = ("pid", "name", "count", "isParty")
    countChanged = pyqtSignal()

    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core
        self._items: list[tuple[int, str, int]] = []
        core.playlistsChanged.connect(self.reload)
        core.dataChanged.connect(self.reload)
        self.reload()

    def rowCount(self, parent=QModelIndex()) -> int:
        return 0 if parent.isValid() else len(self._items)

    @pyqtProperty(int, notify=countChanged)
    def count(self) -> int:
        return len(self._items)

    def value(self, row: int, name: str):
        pid, label, n = self._items[row]
        if name == "pid":
            return pid
        if name == "name":
            return label
        if name == "count":
            return n
        party = self.core.party
        return bool(party is not None and party.running and party.playlist_id == pid)

    @pyqtSlot()
    def reload(self) -> None:
        self.beginResetModel()
        self._items = list(self.core.db.playlists())
        self.endResetModel()
        self.countChanged.emit()

    @pyqtSlot(int, result=str)
    def nameOf(self, pid: int) -> str:
        return next((n for i, n, _c in self._items if i == pid), "")

    def items(self) -> list[tuple[int, str, int]]:
        return list(self._items)


class RowsModel(_RoleModel):
    """Small list of plain dicts (peers, requests, speakers…): set_rows() replaces everything."""
    countChanged = pyqtSignal()

    def __init__(self, roles: tuple[str, ...], parent=None):
        self.ROLES = tuple(roles)
        super().__init__(parent)
        self._items: list[dict] = []

    def rowCount(self, parent=QModelIndex()) -> int:
        return 0 if parent.isValid() else len(self._items)

    @pyqtProperty(int, notify=countChanged)
    def count(self) -> int:
        return len(self._items)

    def value(self, row: int, name: str):
        return self._items[row].get(name)

    def set_rows(self, rows: list[dict]) -> None:
        self.beginResetModel()
        self._items = [dict(r) for r in rows]
        self.endResetModel()
        self.countChanged.emit()

    def rows(self) -> list[dict]:
        return [dict(r) for r in self._items]
