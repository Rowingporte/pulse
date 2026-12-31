"""Recherche and pasted links (package A): local + online search by source, link reading and playlist import."""
from __future__ import annotations

from PyQt6.QtCore import QObject, pyqtSignal, pyqtSlot

from .. import jobs, links
from .. import sources as S
from ..dedupe import LocalIndex
from . import tasks
from .models import TrackListModel
from .props import prop

SCOPES = ("Tout", "Local", "YouTube", "Audius", "SoundCloud")
SOURCES_BY_SCOPE = {"Tout": ("audius", "youtube", "soundcloud"), "YouTube": ("youtube",), "Audius": ("audius",), "SoundCloud": ("soundcloud",)}
MERGE_ORDER = ("audius", "youtube", "soundcloud")
SOURCE_LABELS = {"audius": "Audius", "youtube": "YouTube", "soundcloud": "SoundCloud"}
ONLINE_MIN_CHARS = 2
WARMED_RESULTS = 6
IMPORT_REFRESH_EVERY = 10


def online_search(source: str, query: str):
    return {"audius": S.audius_search, "youtube": S.youtube_search, "soundcloud": S.soundcloud_search}[source](query)


class SearchBridge(QObject):
    changed = pyqtSignal()
    queryChanged = pyqtSignal()
    importQuestion = pyqtSignal(str, str)

    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core
        self._query = ""
        self._scope = "Tout"
        self._title = "Recherche"
        self._subtitle = ""
        self._results = TrackListModel(core, "search", self)
        self._error_text = ""
        self._empty_text = ""
        self._is_link = False
        self._busy = False
        self._can_import = False
        self._generation = 0
        self._local: list = []
        self._parts: dict[str, list] = {}
        self._errors: dict[str, str] = {}
        self._wanted: tuple[str, ...] = ()
        self._linked = None
        self._imports: list = []

    query = prop(str, "_query", queryChanged)
    scope = prop(str, "_scope", changed)
    title = prop(str, "_title", changed)
    subtitle = prop(str, "_subtitle", changed)
    results = prop(QObject, "_results", constant=True)
    errorText = prop(str, "_error_text", changed)
    emptyText = prop(str, "_empty_text", changed)
    isLink = prop(bool, "_is_link", changed)
    busy = prop(bool, "_busy", changed)
    canImport = prop(bool, "_can_import", changed)

    def _set_query(self, text: str) -> None:
        if text != self._query:
            self._query = text
            self.queryChanged.emit()

    def _current(self, generation: int) -> bool:
        return generation == self._generation and self.core.nav.kind == "search"

    @pyqtSlot(str)
    @pyqtSlot(str, str)
    def run(self, text: str, scope: str = "") -> None:
        if scope:
            if scope not in SCOPES:
                raise ValueError(f"portée de recherche inconnue : {scope}")
            self._scope = scope
        self._set_query(text)
        query = text.strip()
        if not query:
            self.clear()
            if self.core.nav.kind == "search":
                self.core.nav.back()
            return
        self._generation += 1
        self._linked = None
        self._can_import = False
        if S.is_web_url(query):
            self._read_link(query, self._generation)
        else:
            self._search(query, self._generation)

    @pyqtSlot(str)
    def setScope(self, scope: str) -> None:
        if scope not in SCOPES:
            raise ValueError(f"portée de recherche inconnue : {scope}")
        if scope == self._scope:
            return
        self._scope = scope
        self.changed.emit()
        if self._query.strip() and not self._is_link:
            self.run(self._query)

    @pyqtSlot()
    def clear(self) -> None:
        self._generation += 1
        self._set_query("")
        self._title, self._subtitle, self._error_text, self._empty_text = "Recherche", "", "", ""
        self._is_link = self._busy = self._can_import = False
        self._linked = None
        self._show([])
        self.changed.emit()

    def _show(self, tracks: list, link_results: bool = False) -> None:
        self._results.link_results = link_results
        self._results.set_tracks(tracks)

    def _search(self, query: str, generation: int) -> None:
        scope = self._scope
        self._is_link = False
        self._title = f"Résultats pour « {query} »"
        self._local = self.core.db.search_local(query) if scope in ("Tout", "Local") else []
        online = scope != "Local" and len(query) >= ONLINE_MIN_CHARS
        self._subtitle = f"{len(self._local)} titre(s) local(aux)" + (" · recherche en ligne…" if online else "")
        self._error_text = ""
        self._empty_text = "Aucun résultat local."
        self._parts, self._errors = {}, {}
        self._wanted = SOURCES_BY_SCOPE[scope] if online else ()
        self._busy = online
        self._show(self._local)
        self.changed.emit()
        for source in self._wanted:
            tasks.start(lambda source=source: online_search(source, query),
                        lambda result, error, g=generation, n=source: self._on_remote(g, n, result, error))

    def _on_remote(self, generation: int, source: str, result, error: str) -> None:
        if not self._current(generation):
            return
        found = list(result or [])
        if found and self.core.db.get("prefer_local", "1") == "1":
            index = LocalIndex(self.core.db.local_tracks())
            found = [t for t in found if index.find(t) is None]
        self._parts[source] = found
        for rank, t in enumerate(found[:WARMED_RESULTS]):
            S.WARMER.want(t.uri, rank)
        if error:
            self._errors[source] = error
        merged = [t for name in MERGE_ORDER for t in self._parts.get(name, [])]
        done = " · ".join(f"{len(self._parts[n])} {SOURCE_LABELS[n]}" if n not in self._errors else f"{SOURCE_LABELS[n]} indisponible"
                          for n in self._wanted if n in self._parts)
        waiting = [SOURCE_LABELS[n] for n in self._wanted if n not in self._parts]
        self._subtitle = f"{len(self._local)} local(aux) · {done}" + (f" · recherche {', '.join(waiting)}…" if waiting else "")
        first_error = next(iter(self._errors.values()), "")
        self._error_text = "" if merged or self._local or not first_error else f"YouTube : {first_error}"
        self._empty_text = "Aucun résultat."
        self._busy = bool(waiting)
        self._show(self._local + merged)
        self.changed.emit()

    def _read_link(self, url: str, generation: int) -> None:
        self._is_link = True
        self._title = "Lien collé"
        self._subtitle = "Lecture du lien…"
        self._error_text = ""
        self._empty_text = "Lecture du lien…"
        self._busy = True
        self._show([], link_results=True)
        self.changed.emit()
        if links.kind(url):
            tasks.start(lambda: links.read(url), lambda content, error, g=generation: self._on_link_content(g, content, error))
        else:
            tasks.start(lambda: S.web_import(url), lambda result, error, g=generation: self._on_link(g, result, error))

    def _on_link_content(self, generation: int, content, error: str) -> None:
        if not self._current(generation):
            return
        if error or not content:
            self._on_link(generation, [], error or "Lien illisible")
            return
        if not content.playlist:
            self._subtitle = "Recherche du titre sur YouTube…"
            self.changed.emit()
            wanted = content.wanted[0]
            tasks.start(lambda: [t for t in [links.match(wanted, S.youtube_search)] if t],
                        lambda result, e, g=generation: self._on_link(g, result, e or ("" if result else f"« {wanted.title} » introuvable sur YouTube")))
            return
        count = len(content.tracks or content.wanted)
        self._linked = content
        self._can_import = True
        self._busy = False
        self._title = content.name
        self._subtitle = f"Playlist · {count} titres"
        self._empty_text = f"{count} titres à chercher sur YouTube"
        self._show(list(content.tracks), link_results=True)
        self.changed.emit()
        estimate = "" if content.tracks else f"\n\nPulse cherche chaque titre sur YouTube : compte environ {max(1, count // 40)} minute(s)."
        self.importQuestion.emit("Importer la playlist", f"Importer « {content.name} » ({count} titres) dans une nouvelle playlist Pulse ?" + estimate)

    def _on_link(self, generation: int, result, error: str) -> None:
        if not self._current(generation):
            return
        tracks = list(result or [])
        self._busy = False
        self._subtitle = f"{len(tracks)} titre(s) — double-clic pour lire, ♥ pour ajouter aux favoris" if not error else "Lien illisible"
        self._empty_text = error or "Aucun titre trouvé à cette adresse."
        self._show(tracks, link_results=True)
        self.changed.emit()

    @pyqtSlot()
    def importLinkedPlaylist(self) -> None:
        content = self._linked
        if content is None:
            return
        self._linked = None
        self._can_import = False
        self.changed.emit()
        core, db = self.core, self.core.db
        pid = db.create_playlist(content.name)
        core.playlistsChanged.emit()
        if content.tracks:
            for t in content.tracks:
                db.add_to_playlist(pid, t)
            core.playlistsChanged.emit()
            core.toast(f"Playlist « {content.name} » importée : {len(content.tracks)} titres", 8000)
            core.nav.go("playlist", pid)
            return
        found = {"count": 0}
        job = tasks.ImportJob(content.wanted)

        def progress(i: int, total: int, track) -> None:
            if track is not None:
                found["count"] += 1
                db.add_to_playlist(pid, track)
            core.toast(f"Import de « {content.name} » : {i}/{total} ({found['count']} trouvés)…", 5000)
            if i % IMPORT_REFRESH_EVERY == 0 or i == total:
                core.playlistsChanged.emit()

        def finished(*_args) -> None:
            if job in self._imports:
                self._imports.remove(job)
            core.toast(f"Playlist « {content.name} » importée : {found['count']}/{len(content.wanted)} titres trouvés sur YouTube", 10000)

        job.sig.found.connect(progress)
        job.sig.done.connect(finished)
        self._imports.append(job)
        jobs.start(job)
        core.nav.go("playlist", pid)
