"""Infinite radio: when the queue runs low (or ends) new tracks are generated from your *current* taste —
including likes/skips from the last minutes — and appended, so music never stops. Liking/disliking
re-plans everything that has not played yet."""
from __future__ import annotations

import os
import random
import time

from PyQt6.QtCore import QObject, QRunnable, QThreadPool, QTimer, pyqtSignal

from . import jobs
from . import reco as R
from .dedupe import norm
from .model import REPEAT_OFF, Track
from .radio_planner import RadioPlanner
from .sources import SourceError, youtube_find, youtube_radio

BATCH = 8
LOW_WATER = 3          # refill when this many tracks (or fewer) remain after the current one
SESSION_WINDOW = 3 * 3600
RADIO_TTL = 2 * 3600       # long enough to save requests, short enough that the pool is not stale
PROFILE_TTL = 60
TEMPERATURE = 0.45
UPCOMING_CAP = 12
KEEP_BEHIND = 5
REPLAN_AFTER_PLAYS = 8
REPLAN_AFTER_S = 25 * 60



NOVELTY_SHARE = {"0": 0.35, "1": 0.6, "2": 0.85}


def key_of(t: Track) -> str:
    return f"{norm(t.artist)}|{norm(t.title)}"


def session_boost(db, now: float, current: Track | None) -> dict[str, float]:
    """Short-term mood: recent likes and finished plays push their artists up; recent skips push them down."""
    since = now - SESSION_WINDOW
    boost: dict[str, float] = {}
    for _tid, artist, _g, at, listened, dur, done in db.history_rows(since):
        if not artist:
            continue
        w = R.play_weight(listened or 0.0, dur or 0.0, bool(done))
        if w < 0:
            boost[artist] = boost.get(artist, 0.0) - 1.0
        elif done:
            boost[artist] = boost.get(artist, 0.0) + 0.4
    for t in db.recent_likes(since):
        boost[t.artist] = boost.get(t.artist, 0.0) + 1.6
    if current and current.artist:
        boost[current.artist] = boost.get(current.artist, 0.0) + 1.0  # radio continuity
    return {a: max(-2.5, min(3.0, v)) for a, v in boost.items()}


def plan_batch(library: list[R.Rec], radio: list[R.Rec], exclude_ids: set[str], exclude_keys: set[str],
               n: int = BATCH, radio_share: float = 0.5, temperature: float = 0.0, rng: random.Random | None = None) -> list[R.Rec]:
    """Pure: pick the next batch. Library picks (scored with session boost) and radio picks are interleaved,
    never repeating what is queued / recently played, at most 2 tracks per artist."""
    def ok(r: R.Rec) -> bool:
        return r.track.id not in exclude_ids and key_of(r.track) not in exclude_keys
    lib = R.sample_diverse([r for r in library if ok(r)], n * 2, 2, temperature, rng)
    rad = R.sample_diverse([r for r in radio if ok(r)], n * 2, 2, temperature, rng)
    take_rad = min(len(rad), round(n * radio_share)) if rad else 0
    take_lib = min(len(lib), n - take_rad)
    take_rad = min(len(rad), n - take_lib)  # library short -> radio fills the gap
    lib, rad = lib[:take_lib], rad[:take_rad]
    out, i, j, seen = [], 0, 0, set()
    while i < len(lib) or j < len(rad):
        for src in (lib, rad):
            idx = i if src is lib else j
            if idx < len(src):
                r = src[idx]
                if src is lib:
                    i += 1
                else:
                    j += 1
                if r.track.id not in seen and key_of(r.track) not in seen:
                    seen.update({r.track.id, key_of(r.track)})
                    out.append(r)
    return out[:n]


class _RadioJob(QRunnable):
    class _Sig(QObject):
        done = pyqtSignal(int, object, object)  # generation, {video_id: [Track]}, {track_id: video_id}

    def __init__(self, gen: int, seeds: list[tuple[Track, str | None]], radio_fn, find_fn):
        super().__init__()
        self.gen, self.seeds, self.radio_fn, self.find_fn, self.sig = gen, seeds, radio_fn, find_fn, _RadioJob._Sig()

    def run(self):
        out, new_ids = {}, {}
        for track, vid in self.seeds:
            try:
                if not vid:
                    vid = track.video_id if track.source == "youtube" else self.find_fn(track)
                    if vid and track.source != "youtube":
                        new_ids[track.id] = vid
                if vid and vid not in out:
                    out[vid] = self.radio_fn(vid)
            except (SourceError, Exception):  # never kill the radio because one seed failed
                continue
        self.sig.done.emit(self.gen, out, new_ids)


def _default_find(t: Track):
    hit = youtube_find(t.artist, t.title)
    return hit.video_id if hit else None


class AutoRadio(QObject):
    changed = pyqtSignal(str)   # human message for the status bar

    def __init__(self, db, player, radio_fn=None, find_fn=None, parent=None):
        super().__init__(parent)
        self.db, self.player = db, player
        self.radio_fn = radio_fn or (lambda vid: youtube_radio(vid, 25))
        self.find_fn = find_fn or _default_find
        self._gen = 0
        self._busy = False
        self._cache: dict[str, tuple[float, list[Track]]] = {}
        self._skips_in_a_row = 0
        self._pending = None
        self._seed_reason = ""
        self.rng = random.Random()
        self._plays_since_replan = 0
        self._last_replan = time.time()
        self.planner = RadioPlanner(self.rng)
        self.planner.import_state(db.get("radio_suggested", "[]"))
        self._inputs_cache: tuple[float, tuple] | None = None
        self.party = None
        player.need_more.connect(self.on_need_more)
        player.track_changed.connect(lambda _t: self._on_track())
        player.skipped.connect(self._on_skip)
        player.completed.connect(lambda _t: self.note_completed())

    # -- switches ----------------------------------------------------------------------------
    @property
    def enabled(self) -> bool:
        return self.party is None and self.db.get("autoplay", "1") == "1" and self.player.queue.repeat == REPEAT_OFF

    # -- triggers ----------------------------------------------------------------------------
    def on_need_more(self, urgent: bool) -> None:
        if self.party:
            self.party.fill(urgent)
            return
        if not self.enabled or not self.player.queue.tracks:
            return
        if urgent:  # the queue is empty *now*: instant library batch so playback never stops
            self._append(self._plan([]), "∞ Radio : suite d'après ton goût du moment")
        self._start_radio(self._seeds(None))

    def _on_track(self) -> None:
        """Hygiene + periodic flush: the generated queue is renewed every few plays / minutes with different seeds."""
        if not self.enabled:
            return
        self.player.trim_auto(KEEP_BEHIND, UPCOMING_CAP)
        stale = self._plays_since_replan >= REPLAN_AFTER_PLAYS or time.time() - self._last_replan >= REPLAN_AFTER_S
        if stale and self.player.has_upcoming_auto() and not self._busy:
            self.refresh_upcoming(None, "∞ Radio : je renouvelle la suite")

    def ensure_next(self) -> bool:
        """A "next" with nothing queued generates a track first (never a dead button)."""
        if self.party and self.player.remaining() == 0:
            self.party.fill()
        if self.player.remaining() > 0:
            return True
        if not self.enabled or not self.player.queue.tracks:
            return False
        self._append(self._plan([]), "∞ Radio : suite d'après ton goût du moment")
        return self.player.remaining() > 0

    def refresh_upcoming(self, liked: Track | None = None, reason: str = "") -> None:
        """A like/dislike/skip streak changes the picture: drop generated-but-unplayed tracks and re-plan."""
        if not self.enabled or not self.player.queue.tracks:
            return
        self._inputs_cache = None
        self._plays_since_replan, self._last_replan = 0, time.time()
        removed = self.player.remove_upcoming_auto()
        self._seed_reason = reason
        batch = self._plan(self._cached_radio_recs(liked))
        if batch:
            self._append(batch, reason or "∞ Radio mise à jour")
        elif removed:
            self.changed.emit("∞ Radio : recherche de nouveaux titres…")
        self._start_radio(self._seeds(liked))

    def reshuffle(self) -> None:
        """"Nouvelle suite": replace the generated upcoming tracks by a genuinely different list (what was just thrown away
        stays out, other seeds, looser sampling)."""
        if self.party:
            self.party.reshuffle()
            return
        if not self.player.queue.tracks:
            return
        if self.db.get("autoplay", "1") != "1":
            self.changed.emit("Active la radio ∞ pour générer une nouvelle suite")
            return
        upcoming = self.player.clear_upcoming()  # everything not played yet: list tail, backlog and generated tracks
        self.planner.note_discarded(upcoming)
        self._inputs_cache = None
        self._plays_since_replan, self._last_replan = 0, time.time()
        batch = self._plan(self._cached_radio_recs(None), temperature=1.0)
        if batch:
            self._append(batch, f"⟳ Nouvelle suite : {len(batch)} titres")
        self._start_radio(self._seeds(None))

    def _on_skip(self, _track) -> None:
        self._plays_since_replan += 1
        self._skips_in_a_row += 1
        if self._skips_in_a_row >= 2:
            self._skips_in_a_row = 0
            self.refresh_upcoming(None, "∞ Radio : tu zappes — j'ajuste la suite")

    def note_completed(self) -> None:
        self._skips_in_a_row = 0
        self._plays_since_replan += 1

    # -- planning ------------------------------------------------------------------------------
    def _inputs(self):
        if self._inputs_cache and time.time() - self._inputs_cache[0] < PROFILE_TTL:  # taste changes slowly: recompute at most once a minute
            return self._inputs_cache[1]
        res = self._compute_inputs()
        self._inputs_cache = (time.time(), res)
        return res

    def _compute_inputs(self):
        favs = self.db.favorite_ids()
        every = self.db.all_tracks()
        by_id = {t.id: t for t in every}
        lib = [t for t in every if (t.source == "local" and os.path.exists(t.uri)) or t.id in favs]
        prof = R.build_profile(self.db.history_rows(), favs, by_id, self.db.playlist_members(), self.db.feedback())
        return prof, lib

    def _exclusions(self) -> tuple[set[str], set[str]]:
        q = self.player.queue
        recent = self.db.recent_ids(100)
        ids = {t.id for t in q.tracks} | set(recent)
        by_id = {t.id: t for t in self.db.all_tracks() if t.id in set(recent)}
        keys = {key_of(t) for t in q.tracks} | {key_of(t) for t in by_id.values()}
        return ids, keys

    def _library_recs(self) -> list[R.Rec]:
        prof, lib = self._inputs()
        now = time.time()
        boost = session_boost(self.db, now, self.player.queue.current)
        rows = self.db.history_rows(now - SESSION_WINDOW)
        ctx = R.Context(self.player.queue.current, [r[1] for r in rows[-10:]])
        return R.score_library(prof, lib, None, self.rng, boost=boost, context=ctx)

    def _plan(self, radio: list[R.Rec], temperature: float = TEMPERATURE) -> list[R.Rec]:
        """Library + radio candidates -> next batch (scored with taste, session mood, continuity and drift, then sampled)."""
        prof, _lib = self._inputs()
        now = time.time()
        rows = self.db.history_rows(now - SESSION_WINDOW)
        recent_artists = [r[1] for r in rows[-10:]]
        boost = session_boost(self.db, now, self.player.queue.current)
        rescored = [R.Rec(r.track, r.score + (0.8 if prof.artist.get(r.track.artist, 0.0) > 0 else 0.0) + boost.get(r.track.artist, 0.0)
                          - 0.9 * min(recent_artists.count(r.track.artist), 3), r.reason) for r in radio]
        novelty = self.db.get("novelty", "2")
        if novelty != "0":
            known = self.db.favorite_ids() | set(prof.plays)
            fresh = [r for r in rescored if r.track.id not in known]
            if len(fresh) >= BATCH:
                rescored = fresh
        rescored.sort(key=lambda r: -r.score)
        recent = set(self.db.recent_ids(100))
        recent_tracks = [t for t in self.db.all_tracks() if t.id in recent]
        return self.planner.plan_batch(self._library_recs(), rescored, list(self.player.queue.tracks), recent_tracks, temperature=temperature,
                                       radio_share=NOVELTY_SHARE.get(novelty, 0.85))

    def _seeds(self, liked: Track | None) -> list[tuple[Track, str | None]]:
        seeds: list[Track] = []
        if liked:
            seeds.append(liked)
        cur = self.player.queue.current
        if cur and cur not in seeds:
            seeds.append(cur)
        for t in self.db.recent_likes(time.time() - SESSION_WINDOW)[:2]:
            if t not in seeds:
                seeds.append(t)
        prof, lib = self._inputs()          # varied seeds: a random walk through what you finished lately + favourite artists
        top = [t for artist in prof.top_artists(15) for t in self.rng.sample([x for x in lib if x.artist == artist],
               min(2, len([x for x in lib if x.artist == artist])))]
        pool = list({t.id: t for t in self.db.completed_since(time.time() - 14 * 86400) + top}.values())
        seeds = self.planner.pick_seeds(seeds[:2], pool, 3)
        return [(t, self.db.yt_id_for(t.id)) for t in seeds[:3]]

    def _cached_radio_recs(self, liked: Track | None) -> list[R.Rec]:
        out = []
        now = time.time()
        for vid, (ts, tracks) in self._cache.items():
            if now - ts < RADIO_TTL:
                out += [R.Rec(t, 1.0, "Radio") for t in tracks]
        return out

    def _start_radio(self, seeds) -> None:
        if not seeds:
            return
        if self._busy:
            self._pending = seeds  # a newer taste signal (a like) must not be lost while a fetch is running
            return
        now = time.time()
        # reuse fresh cached radios instead of hitting the network again
        todo = [(t, v) for t, v in seeds if not (v and v in self._cache and now - self._cache[v][0] < RADIO_TTL)]
        if not todo:
            return
        self._busy = True
        self._gen += 1
        job = _RadioJob(self._gen, todo, self.radio_fn, self.find_fn)
        job.sig.done.connect(self._on_radio)
        jobs.start(job)

    def _on_radio(self, gen: int, radios: dict, new_ids: dict) -> None:
        if self.party:
            self._busy = False
            return
        self._busy = False
        pending, self._pending = self._pending, None
        if pending:
            QTimer.singleShot(0, lambda: self._start_radio(pending))
        for tid, vid in new_ids.items():
            self.db.set_yt_id(tid, vid)
        now = time.time()
        for vid, tracks in radios.items():
            self._cache[vid] = (now, tracks)
        if not self.enabled or gen != self._gen or not self.player.queue.tracks:
            return
        # Append only when the queue is still short (or was just re-planned): otherwise the radio waits in cache.
        if self.player.remaining() > LOW_WATER + BATCH:
            return
        rad = [R.Rec(t, 1.0, "Dans la radio de ton titre en cours") for tracks in radios.values() for t in tracks]
        batch = self._plan(rad)
        if batch:
            self._append(batch, f"∞ Radio : {len(batch)} titres ajoutés d'après ton goût du moment")

    def _append(self, batch: list[R.Rec], msg: str) -> None:
        if batch:
            self.player.extend([r.track for r in batch], auto=True)
            self._last_replan = time.time()
            self.db.set("radio_suggested", self.planner.export_state())  # survives restarts
            self.player.trim_auto(KEEP_BEHIND, UPCOMING_CAP)
            self.changed.emit(msg)
