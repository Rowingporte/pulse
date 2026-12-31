"""Bibliothèque views (Favoris, Sur cet appareil, Historique, playlists, albums) and their actions (package B)."""
from __future__ import annotations

import logging
import time
from dataclasses import replace
from pathlib import Path

from PyQt6.QtCore import QObject, pyqtSignal, pyqtSlot

from .. import backup as BK
from .. import offline
from .. import sources as S
from ..db import default_path
from ..model import Track
from . import dialogs, tasks
from .models import LIST_VIEWS, RowsModel, TrackListModel, row_kind
from .props import prop

log = logging.getLogger(__name__)

HERO_KINDS = ("favorites", "playlist", "album", "fav_album")
NO_FILTER = "Aucun titre ne correspond."
DOWNLOADS_HINT = " — Ctrl ou Maj + clic pour en sélectionner plusieurs"


def _plain(arg):
    if hasattr(arg, "toVariant"):
        arg = arg.toVariant()
    if isinstance(arg, list):
        return tuple(arg)
    return arg


def _rows(rows) -> list[int]:
    rows = rows.toVariant() if hasattr(rows, "toVariant") else rows
    return sorted({int(r) for r in (rows or [])})


def _total_minutes(tracks: list[Track]) -> str:
    seconds = sum(t.duration for t in tracks if t.duration)
    if seconds <= 0:
        return ""
    minutes = round(seconds / 60)
    return f"{minutes // 60} h {minutes % 60:02d} min" if minutes >= 60 else f"{minutes} min"


class LibraryBridge(QObject):
    changed = pyqtSignal()

    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core
        self._kind = ""
        self._arg = None
        self._title = ""
        self._subtitle = ""
        self._base_subtitle = ""
        self._empty_text = ""
        self._base_empty = ""
        self._model = TrackListModel(core, "", self)
        self._albums = RowsModel(("artist", "name", "art", "count"), self)
        self._fav_albums: list[dict] = []
        self._album: dict | None = None
        self._album_gen = 0
        self._downloading = 0
        self._batch = False
        self._can_play = False
        self._show_import = False
        self._show_album_like = False
        self._album_liked = False
        self._album_art = ""
        self._hero = False
        self._meta = ""
        self._artist = ""
        self._detail = ""
        self._cover_arts: list[str] = []
        self._model.filterChanged.connect(self._on_filter)
        core.favoritesChanged.connect(self._on_favorites)
        core.dataChanged.connect(self._on_data)
        core.playlistsChanged.connect(self._on_playlists)
        core.downloadsChanged.connect(self._on_downloads)

    kind = prop(str, "_kind", changed)
    title = prop(str, "_title", changed)
    subtitle = prop(str, "_subtitle", changed)
    emptyText = prop(str, "_empty_text", changed)
    model = prop(QObject, "_model", constant=True)
    albums = prop(QObject, "_albums", constant=True)
    canPlay = prop(bool, "_can_play", changed)
    showImport = prop(bool, "_show_import", changed)
    showAlbumLike = prop(bool, "_show_album_like", changed)
    albumLiked = prop(bool, "_album_liked", changed)
    albumArt = prop(str, "_album_art", changed)
    hero = prop(bool, "_hero", changed)
    meta = prop(str, "_meta", changed)
    artist = prop(str, "_artist", changed)
    detail = prop(str, "_detail", changed)
    coverArts = prop(list, "_cover_arts", changed)

    def _active(self) -> bool:
        return bool(self._kind) and self.core.nav.kind == self._kind

    @pyqtSlot(str, "QVariant")
    def load(self, kind: str, arg=None) -> None:
        arg = _plain(arg)
        if kind == "fav_albums":
            self.loadAlbums()
            return
        keep = (kind, arg) == (self._kind, self._arg) and kind in LIST_VIEWS
        if kind != "album" or (kind, arg) != (self._kind, self._arg):
            self._album_gen += 1
        self._kind, self._arg = kind, arg
        self._model.viewKind = kind
        self._fill(keep)

    def _fill(self, keep: bool) -> None:
        kind, arg = self._kind, self._arg
        self._show_import = kind == "library"
        self._show_album_like = False
        self._album_liked = False
        self._album_art = ""
        self._hero = kind in HERO_KINDS
        self._meta = self._artist = self._detail = ""
        self._cover_arts = []
        if kind != "fav_album" and kind != "album":
            self._album = None
        reasons = None
        tracks: list[Track] = []
        if kind == "favorites":
            tracks = self.core.db.favorites()
            self._title = "Favoris"
            self._base_subtitle = f"{len(tracks)} titres"
            self._base_empty = "Pas encore de favoris.\nClic droit sur un titre → Ajouter aux favoris (ou ♡ dans le lecteur)."
            self._meta = "PLAYLIST"
            self._detail = " · ".join(x for x in (f"{len(tracks)} titres", _total_minutes(tracks)) if x)
        elif kind == "library":
            tracks = self.core.db.local_tracks(existing_only=True)
            self._title = "Sur cet appareil"
            self._base_subtitle = f"{len(tracks)} titres locaux"
            self._base_empty = "Aucun fichier local.\nCliquez sur « Importer » pour ajouter un dossier ou des fichiers audio."
        elif kind == "downloads":
            tracks = [t for t in self.core.db.all_tracks() if t.source != "local" and offline.path_for(t.uri)]
            self._downloading = len(self.core.downloads.pending)
            self._title = "Sur cet appareil"
            self._base_subtitle = self._downloads_subtitle(len(tracks))
            self._base_empty = "Aucun titre téléchargé.\nClic droit sur un titre → Télécharger."
        elif kind == "history":
            tracks = self.core.db.history()
            self._title = "Historique"
            self._base_subtitle = "Vos dernières écoutes"
            self._base_empty = "Historique vide."
        elif kind == "recognized":
            tracks, reasons = self._recognized()
            self._title = "Historique"
            self._base_subtitle = f"{len(tracks)} titres reconnus avec Shazam"
            self._base_empty = "Aucun titre reconnu pour l'instant.\nUtilise le bouton Shazam en bas de la fenêtre."
        elif kind == "playlist":
            name = next((n for i, n, _c in self.core.db.playlists() if i == arg), "Playlist")
            tracks = self.core.db.playlist_tracks(arg) if isinstance(arg, int) else []
            self._title = name
            self._base_subtitle = f"Playlist · {len(tracks)} titres — glisser ⠿ pour réordonner, clic droit : renommer, supprimer"
            self._base_empty = "Playlist vide.\nClic droit sur un titre → Ajouter à une playlist."
            self._meta = "PLAYLIST"
            self._detail = " · ".join(x for x in (f"{len(tracks)} titres", _total_minutes(tracks)) if x)
        elif kind == "fav_album":
            tracks = self._load_fav_album(arg)
        elif kind == "album":
            tracks = self._load_album(arg)
        else:
            self._title = ""
            self._base_subtitle = ""
            self._base_empty = ""
        if kind in ("favorites", "playlist"):
            self._cover_arts = self._arts(tracks)
        unchanged = keep and [t.id for t in tracks] == [t.id for t in self._model.base_tracks()] and (reasons or {}) == self._model._reasons
        if not unchanged:
            self._model.set_tracks(tracks, reasons, keep_filter=keep)
        self._apply_filter_texts()
        self.changed.emit()

    @staticmethod
    def _arts(tracks: list[Track]) -> list[str]:
        seen: list[str] = []
        for t in tracks:
            if t.art and t.art not in seen:
                seen.append(t.art)
            if len(seen) == 4:
                break
        return seen if len(seen) == 4 else seen[:1]

    def _recognized(self) -> tuple[list[Track], dict[str, str]]:
        tracks, reasons = [], {}
        for at, title, artist, album, found in self.core.db.recognized():
            t = found or Track(f"rec:{at}", "search", title, artist, album, 0, "", f"search:{artist} {title}")
            when = time.strftime("%d/%m à %H:%M", time.localtime(at))
            tracks.append(t)
            reasons[t.id] = f"Reconnu le {when}" + ("" if found else " · introuvable sur YouTube, double-clic pour chercher")
        return tracks, reasons

    def _load_fav_album(self, arg) -> list[Track]:
        artist, name = (arg[0], arg[1]) if isinstance(arg, tuple) and len(arg) == 2 else ("", "")
        found = next((a for a in self.core.db.favorite_albums() if (a["artist"], a["name"]) == (artist, name)), None)
        tracks = list(found["tracks"]) if found else []
        self._album = {"name": name, "artist": artist, "tracks": tracks}
        self._title = name
        self._base_subtitle = f"{artist} · {len(tracks)} titres"
        self._base_empty = "Plus aucun titre de cet album dans les favoris."
        self._meta = "ALBUM"
        self._artist = artist
        self._detail = " · ".join(x for x in (f"{len(tracks)} titres", _total_minutes(tracks)) if x)
        self._album_art = (found or {}).get("art", "") or next((t.art for t in tracks if t.art), "")
        self._cover_arts = [self._album_art] if self._album_art else []
        self._show_album_like = True
        self._album_liked = self._album_is_liked()
        return tracks

    def _load_album(self, track_id) -> list[Track]:
        if self._album is not None and self._album.get("for") == track_id:
            return self._show_found_album(self._album)
        current = self.core.player.queue.current
        t = current if current is not None and current.id == track_id else next(iter(self.core.db.tracks_by_ids([str(track_id)])), None)
        self._album = None
        self._meta = "ALBUM"
        if t is None:
            self._title = "Album"
            self._base_subtitle = self._base_empty = "Album introuvable"
            self._detail = self._base_subtitle
            return []
        self._title = f"Album de « {t.title} »"
        self._base_subtitle = "Recherche de l'album…"
        self._base_empty = "Recherche de l'album…"
        self._artist = t.artist
        self._detail = self._base_subtitle
        self._album_art = t.art
        self._cover_arts = [t.art] if t.art else []
        gen = self._album_gen
        tasks.start(lambda: S.find_album(t.title, t.artist, t.album if t.source == "local" else ""),
                    lambda res, err, g=gen, tid=track_id: self._on_album(g, tid, res, err))
        return []

    def _on_album(self, gen: int, track_id, res, err: str) -> None:
        if gen != self._album_gen or self._kind != "album" or self._arg != track_id:
            return
        if err or not res:
            self._base_subtitle = self._base_empty = err or "Album introuvable"
            self._detail = self._base_subtitle
            self._apply_filter_texts()
            self.changed.emit()
            return
        self._album = dict(res, **{"for": track_id})
        self.core.db.set_album_info(res["artist"], res["name"], len(res["tracks"]))
        tracks = self._show_found_album(self._album)
        self._model.set_tracks(tracks)
        self._apply_filter_texts()
        self.changed.emit()

    def _show_found_album(self, album: dict) -> list[Track]:
        tracks = list(album["tracks"])
        self._title = album["name"]
        self._base_subtitle = " · ".join(x for x in (album["artist"], str(album.get("year") or ""), f"{len(tracks)} titres") if x)
        self._base_empty = "Album introuvable"
        self._meta = " · ".join(x for x in ("ALBUM", str(album.get("year") or "")) if x)
        self._artist = album["artist"]
        self._detail = " · ".join(x for x in (f"{len(tracks)} titres", _total_minutes(tracks)) if x)
        self._album_art = next((t.art for t in tracks if t.art), "")
        self._cover_arts = [self._album_art] if self._album_art else []
        self._show_album_like = bool(tracks)
        self._album_liked = self._album_is_liked()
        return tracks

    def _album_is_liked(self) -> bool:
        a = self._album
        if not a or not a["tracks"]:
            return False
        info = self.core.db.album_infos().get((a["artist"], a["name"]))
        favs = self.core.db.favorite_ids()
        return bool(info and info.liked) or all(t.id in favs for t in a["tracks"])

    def _downloads_subtitle(self, count: int) -> str:
        status = self.core.downloads.status()
        return f"{count} titres" + (f"\n{status}" if status else DOWNLOADS_HINT)

    def _apply_filter_texts(self) -> None:
        filtered = bool(self._model.filterText.split())
        if filtered:
            self._subtitle = f"{self._model.count} sur {self._model.baseCount} titres"
            self._empty_text = NO_FILTER
        else:
            self._subtitle = self._base_subtitle
            self._empty_text = self._base_empty
        if self._hero and self._kind != "album":
            self._detail = self._subtitle if filtered else self._hero_detail()
        self._can_play = self._kind != "fav_albums" and any(row_kind(t) == "track" for t in self._model.tracks())

    def _hero_detail(self) -> str:
        tracks = self._model.base_tracks()
        return " · ".join(x for x in (f"{len(tracks)} titres", _total_minutes(tracks)) if x)

    def _on_filter(self) -> None:
        if self._kind:
            self._apply_filter_texts()
            self.changed.emit()

    def _on_favorites(self) -> None:
        if self._batch or not self._active():
            return
        if self._kind in ("favorites", "fav_album"):
            self._fill(True)
        elif self._kind == "fav_albums":
            self._load_albums()
        elif self._kind == "album":
            self._album_liked = self._album_is_liked()
            self.changed.emit()

    def _on_data(self) -> None:
        if self._batch or not self._active():
            return
        if self._kind == "fav_albums":
            self._load_albums()
        elif self._kind in LIST_VIEWS:
            self._fill(True)

    def _on_playlists(self) -> None:
        if self._active() and self._kind == "playlist":
            self._fill(True)

    def _on_downloads(self) -> None:
        if not self._active() or self._kind != "downloads":
            return
        remaining = len(self.core.downloads.pending)
        if remaining != self._downloading or not remaining:
            self._fill(True)
            return
        self._base_subtitle = self._downloads_subtitle(self._model.baseCount)
        self._apply_filter_texts()
        self.changed.emit()

    @pyqtSlot()
    def loadAlbums(self) -> None:
        self._kind, self._arg = "fav_albums", None
        self._model.viewKind = "fav_albums"
        self._album = None
        self._load_albums()

    def _load_albums(self) -> None:
        self._fav_albums = list(self.core.db.favorite_albums())
        self._albums.set_rows([{"artist": a["artist"], "name": a["name"], "art": a["art"], "count": len(a["tracks"])} for a in self._fav_albums])
        self._title = "Albums"
        self._base_subtitle = f"{len(self._fav_albums)} albums — clic pour l'ouvrir"
        self._base_empty = "Aucun album dans les favoris.\nOuvre l'album d'un titre (clic sur son titre dans la barre du bas) puis « Liker l'album »."
        self._subtitle, self._empty_text = self._base_subtitle, self._base_empty
        self._hero = self._show_import = self._show_album_like = self._can_play = False
        self.changed.emit()

    @pyqtSlot(bool)
    def playAll(self, shuffle: bool) -> None:
        playable = [t for t in self._model.tracks() if row_kind(t) == "track"]
        if playable:
            self.core.player.play_tracks(playable, 0, shuffle=shuffle)

    @pyqtSlot(str)
    def setFilter(self, text: str) -> None:
        self._model.setFilter(text)

    @pyqtSlot()
    def downloadList(self) -> None:
        tracks = [t for t in self._model.base_tracks() if row_kind(t) == "track"]
        if tracks:
            self.core.download(tracks)

    @pyqtSlot()
    def importFolder(self) -> None:
        folder = dialogs.pick_folder()
        if folder:
            self._import([Path(folder)])

    @pyqtSlot()
    def importFiles(self) -> None:
        files = dialogs.pick_files()
        if files:
            self._import([Path(f) for f in files])

    def _import(self, paths: list[Path]) -> None:
        cover_dir = default_path().parent / "covers"
        self.core.toast("Analyse des fichiers…", 60000)
        tasks.start(lambda: S.scan_paths(paths, cover_dir), self._import_done)

    def _import_done(self, res, err: str) -> None:
        if err or res is None:
            self.core.toast(err or "Import impossible", 6000)
            return
        tracks, bad = res
        self.core.db.remember(tracks)
        linked = BK.relink_after_import(self.core.db, tracks)
        if tracks or bad:
            msg = f"{len(tracks)} titre(s) ajouté(s)" + (f", {bad} illisible(s)" if bad else "") + (f", {linked} relié(s) à ta sauvegarde" if linked else "")
        else:
            msg = "Aucun fichier audio trouvé"
        self.core.toast(msg, 6000)
        self.core.dataChanged.emit()

    def _playlist_id(self) -> int | None:
        return self._arg if self._kind == "playlist" and isinstance(self._arg, int) else None

    @pyqtSlot(int, int)
    def move(self, src: int, dst: int) -> None:
        pid = self._playlist_id()
        if pid is None or self._model.filterText.split() or src == dst:
            return
        if not (0 <= src < self._model.count and 0 <= dst < self._model.count):
            return
        self.core.db.move_in_playlist(pid, src, dst)
        self._fill(True)
        self._model.select(dst, 0)

    @pyqtSlot("QVariant")
    def removeFromPlaylist(self, rows) -> None:
        pid = self._playlist_id()
        if pid is None:
            return
        picked = [t for t in (self._model.track(r) for r in _rows(rows)) if t is not None]
        for t in picked:
            self.core.db.remove_from_playlist(pid, t.id)
        if picked:
            self.core.playlistsChanged.emit()

    @pyqtSlot(int)
    def removeFromLibrary(self, row: int) -> None:
        t = self._model.track(row)
        if t is None or t.source != "local" or self._kind != "library":
            return
        self.core.db.remove_local(t.id)
        self._fill(True)

    @pyqtSlot("QVariant")
    def removeFavorites(self, rows) -> None:
        picked = [t for t in (self._model.track(r) for r in _rows(rows)) if t is not None and row_kind(t) == "track"]
        liked = [t for t in picked if self.core.db.is_favorite(t.id)]
        if not liked:
            return
        self._batch = True
        try:
            for t in liked:
                self.core.toggle_fav(t)
        finally:
            self._batch = False
        self._on_favorites()

    @pyqtSlot(result="QVariantMap")
    def selectionInfo(self) -> dict:
        chosen = [t for t in (self._model.track(r) for r in self._model.selectedRows()) if t is not None]
        remote = [t for t in chosen if row_kind(t) == "track" and t.source != "local"]
        saved = [t for t in remote if offline.path_for(t.uri)]
        return {"count": len(chosen), "toDownload": len(remote) - len(saved), "saved": len(saved), "viewKind": self._kind}

    @pyqtSlot()
    def toggleAlbumLike(self) -> None:
        a = self._album
        if not a or not a["tracks"]:
            return
        liked = self._album_is_liked()
        tracks = [replace(t, album=a["name"], artist=a["artist"] or t.artist) for t in a["tracks"]]
        self.core.db.set_favorites(tracks, not liked)
        self.core.db.set_album_info(a["artist"], a["name"], len(tracks), not liked)
        self.core.lan.notify_data_changed()
        self.core.toast("Album retiré des favoris" if liked else f"♥ Album ajouté aux favoris ({len(tracks)} titres)", 5000)
        if self._kind == "fav_album" and liked:
            self.core.nav.go("fav_albums")
        else:
            self._album_liked = self._album_is_liked()
            self.changed.emit()
        self.core.favoritesChanged.emit()

    def _album_at(self, row: int) -> dict | None:
        return self._fav_albums[row] if 0 <= row < len(self._fav_albums) else None

    @pyqtSlot(int)
    def openAlbum(self, row: int) -> None:
        a = self._album_at(row)
        if a is not None:
            self.core.nav.go("fav_album", [a["artist"], a["name"]])

    @pyqtSlot(int)
    def playAlbum(self, row: int) -> None:
        a = self._album_at(row)
        if a is not None and a["tracks"]:
            self.core.player.play_tracks(list(a["tracks"]), 0)

    @pyqtSlot(int)
    def downloadAlbum(self, row: int) -> None:
        a = self._album_at(row)
        if a is not None:
            self.core.download(list(a["tracks"]))

    @pyqtSlot(int)
    def unlikeAlbum(self, row: int) -> None:
        a = self._album_at(row)
        if a is None:
            return
        self.core.db.set_favorites(a["tracks"], False)
        self.core.db.set_album_info(a["artist"], a["name"], len(a["tracks"]), False)
        self.core.lan.notify_data_changed()
        self._batch = True
        try:
            self.core.favoritesChanged.emit()
        finally:
            self._batch = False
        if self._kind == "fav_albums":
            self._load_albums()

    @pyqtSlot()
    def searchArtist(self) -> None:
        if self._artist:
            self.core.search_online(self._artist)

    @pyqtSlot()
    def openPlayingAlbum(self) -> None:
        t = self.core.player.queue.current
        if t is not None:
            self.core.nav.go("album", t.id)
