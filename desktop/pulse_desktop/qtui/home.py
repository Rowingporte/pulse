"""Accueil (package A): greeting, Mix du jour, Découvertes and À redécouvrir rows, discovery refresh."""
from __future__ import annotations

import datetime
import os
import random
import time

from PyQt6.QtCore import QObject, pyqtSignal, pyqtSlot

from .. import reco as R
from .. import sources as S
from ..model import Track
from . import tasks
from .models import TrackListModel
from .props import prop

COLD_START_PLAYS = 8
DISCOVERY_STALE_SECONDS = 3 * 3600
DISCOVERIES_KEPT = 60
ROW_LIMIT = 40
RESHUFFLE_TEMPERATURE = 0.6
REDISCOVER_PREFIXES = ("À redécouvrir", "Pas encore écouté")
ROWS = ("mix", "discoveries", "rediscover")


def current_hour() -> int:
    return datetime.datetime.now().hour


def greeting_for(hour: int) -> str:
    if 5 <= hour < 12:
        return "Bonjour"
    if 12 <= hour < 18:
        return "Bon après-midi"
    if 18 <= hour < 23:
        return "Bonsoir"
    return "Bonne nuit"


class HomeBridge(QObject):
    changed = pyqtSignal()

    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core
        self._greeting = "Bonjour"
        self._subtitle = ""
        self._mix = TrackListModel(core, "home", self)
        self._discoveries = TrackListModel(core, "home", self)
        self._rediscover = TrackListModel(core, "home", self)
        self._discovery_busy = False
        self._empty_text = "Importe de la musique ou écoutes-en : les suggestions apparaîtront ici."
        self._discoveries_subtitle = ""
        self._discoveries_empty = ""
        self._rediscover_subtitle = "Dans ta bibliothèque : ce que tu aimes mais n'as pas écouté depuis longtemps"
        self._rediscover_empty = "Rien à redécouvrir pour l'instant."
        self._is_empty = True
        self._dirty = False
        self._profile: R.Profile | None = None
        self._library: list[Track] = []
        core.favoritesChanged.connect(self._on_data)
        core.dataChanged.connect(self._on_data)
        core.nav.changed.connect(self._on_nav)
        self.reload()

    greeting = prop(str, "_greeting", changed)
    subtitle = prop(str, "_subtitle", changed)
    mix = prop(QObject, "_mix", constant=True)
    discoveries = prop(QObject, "_discoveries", constant=True)
    rediscover = prop(QObject, "_rediscover", constant=True)
    discoveryBusy = prop(bool, "_discovery_busy", changed)
    emptyText = prop(str, "_empty_text", changed)
    discoveriesSubtitle = prop(str, "_discoveries_subtitle", changed)
    discoveriesEmptyText = prop(str, "_discoveries_empty", changed)
    rediscoverSubtitle = prop(str, "_rediscover_subtitle", changed)
    rediscoverEmptyText = prop(str, "_rediscover_empty", changed)
    isEmpty = prop(bool, "_is_empty", changed)

    def _shown(self) -> bool:
        return self.core.nav.kind == "home"

    def _on_data(self) -> None:
        if self._shown():
            self.reload()
        else:
            self._dirty = True

    def _on_nav(self) -> None:
        if not self._shown():
            return
        if self._dirty:
            self.reload()
        elif self._profile is not None:
            self._maybe_refresh_discovery(force=False)

    def _reco_inputs(self) -> tuple[R.Profile, list[Track]]:
        db = self.core.db
        favs = db.favorite_ids()
        every = db.all_tracks()
        by_id = {t.id: t for t in every}
        library = [t for t in every if (t.source == "local" and os.path.exists(t.uri)) or t.id in favs]
        profile = R.build_profile(db.history_rows(), favs, by_id, db.playlist_members(), db.feedback())
        return profile, library

    def _discovery_recs(self) -> list[R.Rec]:
        items, _fetched = self.core.db.load_discoveries()
        feedback = self.core.db.feedback()
        return [R.Rec(t, score, why) for t, why, score in items if t.id not in feedback or feedback[t.id][1] > 0]

    @staticmethod
    def _fill(model: TrackListModel, recs: list[R.Rec]) -> None:
        model.set_tracks([r.track for r in recs], {r.track.id: r.reason for r in recs})

    def _mix_recs(self, library_recs: list[R.Rec], discoveries: list[R.Rec], reshuffle: bool) -> list[R.Rec]:
        profile = self._profile
        if profile.total_plays < COLD_START_PLAYS:
            library = random.sample(self._library, len(self._library)) if reshuffle else self._library
            return R.cold_start(library)
        if reshuffle:
            library_recs = R.sample_diverse(library_recs, len(library_recs), temperature=RESHUFFLE_TEMPERATURE)
        return R.blend(library_recs, discoveries)

    def _rediscover_recs(self, library_recs: list[R.Rec], reshuffle: bool) -> list[R.Rec]:
        candidates = [r for r in library_recs if r.reason.startswith(REDISCOVER_PREFIXES)]
        if reshuffle:
            return R.sample_diverse(candidates, ROW_LIMIT, per_artist=ROW_LIMIT, temperature=RESHUFFLE_TEMPERATURE)
        return candidates[:ROW_LIMIT]

    @pyqtSlot()
    def reload(self) -> None:
        self._dirty = False
        self._profile, self._library = self._reco_inputs()
        plays = self._profile.total_plays
        library_recs = R.score_library(self._profile, self._library)
        discoveries = self._discovery_recs()
        self._greeting = greeting_for(current_hour())
        if plays < COLD_START_PLAYS:
            self._subtitle = f"Mix du jour — écoute un peu de musique ({plays}/8 écoutes) pour que les suggestions te ressemblent"
        else:
            self._subtitle = f"Mix du jour — d'après {plays} écoutes (durée, skips, favoris, playlists, heure)"
        self._fill(self._mix, self._mix_recs(library_recs, discoveries, reshuffle=False))
        shown_discoveries = R.diversify(discoveries, ROW_LIMIT)
        self._fill(self._discoveries, shown_discoveries)
        self._fill(self._rediscover, self._rediscover_recs(library_recs, reshuffle=False))
        self._discoveries_subtitle = "Nouveautés pour toi : radios YouTube lancées depuis tes artistes préférés" if shown_discoveries else ""
        self._discoveries_empty = ("Écoute quelques titres : les découvertes se basent sur tes artistes préférés." if plays < COLD_START_PLAYS
                                   else "Recherche de découvertes en cours… (clic sur ⟳ si rien n'apparaît)")
        self._update_empty()
        self.changed.emit()
        self._maybe_refresh_discovery(force=False)

    def _update_empty(self) -> None:
        self._is_empty = self._mix.count == 0 and self._discoveries.count == 0 and self._rediscover.count == 0

    @pyqtSlot(str)
    def refreshRow(self, row: str) -> None:
        if row not in ROWS:
            raise ValueError(f"rangée inconnue : {row}")
        if row == "discoveries":
            self.refreshDiscoveries(True)
            return
        if self._profile is None:
            self.reload()
        library_recs = R.score_library(self._profile, self._library)
        if row == "mix":
            self._fill(self._mix, self._mix_recs(library_recs, self._discovery_recs(), reshuffle=True))
        else:
            self._fill(self._rediscover, self._rediscover_recs(library_recs, reshuffle=True))
        self._update_empty()
        self.changed.emit()

    @pyqtSlot()
    @pyqtSlot(bool)
    def refreshDiscoveries(self, force: bool = False) -> None:
        if force or self._profile is None:
            self._profile, self._library = self._reco_inputs()
        self._maybe_refresh_discovery(force)

    def _maybe_refresh_discovery(self, force: bool) -> None:
        db = self.core.db
        profile, library = self._profile, self._library
        if profile.total_plays < COLD_START_PLAYS or self._discovery_busy or db.get("source_youtube", "1") != "1":
            if force:
                self.core.toast("Découvertes : déjà en cours…" if self._discovery_busy
                                else "Découvertes : active la source YouTube et écoute quelques titres d'abord", 5000)
            return
        _items, fetched = db.load_discoveries()
        if not force and time.time() - fetched < DISCOVERY_STALE_SECONDS:
            return
        self._set_busy(True)
        known = db.favorite_ids() | set(profile.plays)
        yt_map = {t.id: db.yt_id_for(t.id) for t in library}
        by_id = {t.id: t for t in library}
        new_map: dict[str, str] = {}

        def find_id(t: Track) -> str | None:
            if t.source == "youtube":
                return t.video_id
            if yt_map.get(t.id):
                return yt_map[t.id]
            try:
                hit = S.youtube_find(t.artist, t.title)
            except S.SourceError:
                return None
            if hit:
                new_map[t.id] = hit.video_id
                return new_map[t.id]
            return None

        def radio(video_id: str) -> list[Track]:
            try:
                return S.youtube_radio(video_id, 25)
            except S.SourceError:
                return []

        self.core.toast("✦ Recherche de découvertes… (une à deux minutes)", 90000)
        tasks.start(lambda: (R.discover(profile, library, by_id, known, find_id, radio), new_map), self._on_discovery)

    def _set_busy(self, busy: bool) -> None:
        if busy != self._discovery_busy:
            self._discovery_busy = busy
            self.changed.emit()

    def _on_discovery(self, result, error: str) -> None:
        self._set_busy(False)
        if error or not result:
            self.core.toast(f"Découvertes : {error or 'aucun résultat'}", 6000)
            return
        recs, new_map = result
        if not recs:
            self.core.toast("Découvertes : rien de nouveau trouvé cette fois, réessaie dans un moment", 6000)
            return
        db = self.core.db
        for track_id, video_id in new_map.items():
            db.set_yt_id(track_id, video_id)
        db.save_discoveries([(r.track, r.reason, r.score) for r in recs[:DISCOVERIES_KEPT]])
        self.core.toast(f"✦ {len(recs)} découverte(s) prête(s)", 5000)
        if self._shown():
            self.reload()
        else:
            self._dirty = True
