"""Deterministic, explainable recommendation engine (no AI, no account, everything local).

Signals: how long/completely you listened (skips hurt), favorites, playlist membership, explicit 👍/👎,
recency (exponential decay), time-of-day habits, and artist co-listening (artists you play in the same
session are "similar" for you). Discovery beyond the library uses YouTube's own radio mixes seeded with
your taste. Every recommendation carries a human-readable reason."""
from __future__ import annotations

import math
import random
import time
from collections import defaultdict
from dataclasses import dataclass, field

from .dedupe import LocalIndex, norm
from .model import Track

HALF_LIFE_DAYS = 30.0
SESSION_GAP = 45 * 60
SKIP_SECONDS = 30.0


def hour_bucket(ts: float) -> str:
    h = time.localtime(ts).tm_hour
    return "night" if h < 6 else "morning" if h < 12 else "afternoon" if h < 18 else "evening"


def play_weight(listened: float, duration: float, completed: bool) -> float:
    """+1 for a finished play, small + for a long partial, strongly negative for an early skip.
    Plays recorded before v3 (listened unknown = 0, not completed) are treated as a neutral +0.5."""
    if completed:
        return 1.0
    if listened <= 0:
        return 0.5
    if listened < SKIP_SECONDS and (duration <= 0 or duration > 60):
        return -0.8
    frac = listened / duration if duration > 0 else 0.5
    return 0.2 + 0.6 * min(1.0, frac)


@dataclass
class Profile:
    artist: dict[str, float] = field(default_factory=dict)
    genre: dict[str, float] = field(default_factory=dict)
    hour_artist: dict[tuple[str, str], float] = field(default_factory=dict)
    plays: dict[str, int] = field(default_factory=dict)
    last_play: dict[str, float] = field(default_factory=dict)
    skips: dict[str, int] = field(default_factory=dict)
    disliked: set[str] = field(default_factory=set)
    cooc: dict[str, dict[str, float]] = field(default_factory=dict)
    trans: dict[str, dict[str, float]] = field(default_factory=dict)  # directed: what you really play after an artist
    artist_plays: dict[str, int] = field(default_factory=dict)
    total_plays: int = 0

    def top_artists(self, n: int = 8) -> list[str]:
        return [a for a, v in sorted(self.artist.items(), key=lambda kv: -kv[1]) if v > 0][:n]


def build_profile(rows: list[tuple], favorites: set[str], by_id: dict[str, Track], playlist_members: list[Track],
                  feedback: dict[str, tuple[str, int]], now: float | None = None) -> Profile:
    """rows: (track_id, artist, genre, played_at, listened, duration, completed) ordered by played_at."""
    now = now or time.time()
    p = Profile()
    art, gen, ha = defaultdict(float), defaultdict(float), defaultdict(float)
    for tid, artist, genre, at, listened, dur, done in rows:
        decay = 0.5 ** (max(0.0, now - at) / 86400 / HALF_LIFE_DAYS)
        w = play_weight(listened or 0.0, dur or 0.0, bool(done)) * decay
        if artist:
            art[artist] += w
            ha[(artist, hour_bucket(at))] += max(w, 0)
        if genre:
            for g in {x.strip().lower() for x in genre.replace("/", ";").split(";") if x.strip()}:
                gen[g] += w
        p.plays[tid] = p.plays.get(tid, 0) + 1
        p.last_play[tid] = max(p.last_play.get(tid, 0.0), at)
        if (listened or 0) > 0 and w < 0:
            p.skips[tid] = p.skips.get(tid, 0) + 1
    p.total_plays = len(rows)
    for tid in favorites:
        t = by_id.get(tid)
        if t:
            art[t.artist] += 3.0
            for g in {x.strip().lower() for x in t.genre.replace("/", ";").split(";") if x.strip()}:
                gen[g] += 1.5
    for t in playlist_members:
        art[t.artist] += 1.2
    for tid, (artist, value) in feedback.items():
        if value > 0:
            art[artist] += 2.5
        else:
            art[artist] -= 3.0
            p.disliked.add(tid)
    # co-listening: artists played in the same session (gap < 45 min) are linked
    co: dict[str, dict[str, float]] = defaultdict(lambda: defaultdict(float))
    tr: dict[str, dict[str, float]] = defaultdict(lambda: defaultdict(float))
    aplays: dict[str, int] = defaultdict(int)
    session: list[str] = []
    last_at = None
    prev = None
    for row in rows:
        _tid, artist, _g, at, listened, dur, done = row
        if artist:
            aplays[artist] += 1
        if (prev and prev[1] and artist and prev[1] != artist and at - prev[3] <= 15 * 60
                and play_weight(prev[4] or 0.0, prev[5] or 0.0, bool(prev[6])) > 0 and play_weight(listened or 0.0, dur or 0.0, bool(done)) > 0):
            tr[prev[1]][artist] += 0.5 ** (max(0.0, now - at) / 86400 / HALF_LIFE_DAYS)
        prev = row
    for _tid, artist, _g, at, _l, _d, _c in rows:
        if last_at is not None and at - last_at > SESSION_GAP:
            session = []
        for other in set(session[-6:]):
            if other != artist and artist:
                co[artist][other] += 1
                co[other][artist] += 1
        if artist:
            session.append(artist)
        last_at = at
    p.artist, p.genre, p.hour_artist = dict(art), dict(gen), dict(ha)
    p.cooc = {a: dict(b) for a, b in co.items()}
    p.trans = {a: dict(b) for a, b in tr.items()}
    p.artist_plays = dict(aplays)
    return p


@dataclass
class Rec:
    track: Track
    score: float
    reason: str


@dataclass
class Context:
    """What is playing now and who was heard recently: drives continuity (transitions) and cooldown (drift)."""
    current: Track | None = None
    recent_artists: list[str] = field(default_factory=list)


def score_library(p: Profile, tracks: list[Track], now: float | None = None, rng: random.Random | None = None,
                  boost: dict[str, float] | None = None, context: Context | None = None) -> list[Rec]:
    """`boost`: per-artist session adjustments (recent likes/skips, current track) added on top of the long-term profile."""
    boost = boost or {}
    now = now or time.time()
    rng = rng or random.Random()
    top = max([v for v in p.artist.values()] + [1.0])
    bucket = hour_bucket(now)
    liked = {a for a, v in p.artist.items() if v > 0.5}
    context = context or Context()
    outgoing = p.trans.get(context.current.artist, {}) if context.current else {}
    max_out = max(outgoing.values(), default=0.0) or 1e-9
    recent_count: dict[str, int] = defaultdict(int)
    for ra in context.recent_artists:
        recent_count[ra] += 1
    out: list[Rec] = []
    for t in tracks:
        if t.id in p.disliked:
            continue
        a = p.artist.get(t.artist, 0.0) / top
        if a < -0.2:
            continue
        gs = [p.genre.get(g.strip().lower(), 0.0) for g in t.genre.replace("/", ";").split(";") if g.strip()]
        gtop = max([abs(v) for v in p.genre.values()] + [1.0])
        s = 2.0 * a + 0.8 * (max(gs, default=0.0) / gtop)
        reason = f"Tu écoutes souvent {t.artist}" if a > 0.3 else "Dans ta bibliothèque"
        n = p.plays.get(t.id, 0)
        days = (now - p.last_play[t.id]) / 86400 if t.id in p.last_play else None
        if n == 0 and a > 0.15:
            s += 1.0
            reason = f"Pas encore écouté — tu aimes {t.artist}"
        elif days is not None and days < 1.5:
            s -= 2.5  # just heard it
        elif days is not None and days > 20 and a > 0.25:
            s += 0.9
            reason = f"À redécouvrir — plus écouté depuis {int(days)} j"
        s -= 0.9 * p.skips.get(t.id, 0)
        if t.artist in boost:
            s += boost[t.artist]
            if boost[t.artist] >= 1.0:
                reason = f"Dans l'élan : tu viens d'aimer {t.artist}" if boost[t.artist] >= 1.5 else f"Comme ce que tu écoutes ({t.artist})"
        if p.hour_artist.get((t.artist, bucket), 0) > 0:
            s += 0.4
            if a > 0.2:
                reason += f" · souvent le {'matin' if bucket == 'morning' else 'soir' if bucket == 'evening' else 'après-midi' if bucket == 'afternoon' else 'soir tard'}"
        if t.artist not in liked and t.artist in p.cooc:  # similar to what you play together
            sim = sum(w for other, w in p.cooc[t.artist].items() if other in liked)
            if sim:
                s += min(0.8, 0.25 * sim)
                best = max((o for o in p.cooc[t.artist] if o in liked), key=lambda o: p.cooc[t.artist][o])
                reason = f"Souvent écouté avec {best}"
        # session continuity: artists you really play after the current one (directed next-item model)
        w = outgoing.get(t.artist)
        if w:
            s += 1.2 * (w / max_out)
            if w / max_out > 0.5:
                reason = f"Souvent enchaîné après {context.current.artist}"
        # drift: an artist heard a lot in the last plays cools down, so the mix moves on instead of piling up
        if recent_count.get(t.artist):
            s -= 0.9 * min(recent_count[t.artist], 3)
        # exploration (UCB-style): little-known artists you lean towards get a bonus that shrinks with evidence
        if a > 0.1:
            s += 0.6 / math.sqrt(1.0 + p.artist_plays.get(t.artist, 0))
        out.append(Rec(t, s + rng.random() * 0.15, reason))
    out.sort(key=lambda r: -r.score)
    return out


def diversify(recs: list[Rec], limit: int, per_artist: int = 2) -> list[Rec]:
    """Greedy: best first, but at most `per_artist` tracks per artist so the mix stays varied."""
    out, count = [], defaultdict(int)
    for r in recs:
        if count[r.track.artist] >= per_artist:
            continue
        count[r.track.artist] += 1
        out.append(r)
        if len(out) >= limit:
            break
    return out


def sample_diverse(recs: list[Rec], n: int, per_artist: int = 2, temperature: float = 0.0, rng: random.Random | None = None) -> list[Rec]:
    """Softmax sampling over the best candidates (0 = greedy): taste dominates but each batch explores a bit,
    at most `per_artist` per artist."""
    if temperature <= 0:
        return diversify(recs, n, per_artist)
    rng = rng or random.Random()
    pool = list(recs[: n * 4])
    out, count = [], defaultdict(int)
    while len(out) < n and pool:
        top = max(r.score for r in pool)
        weights = [math.exp((r.score - top) / temperature) for r in pool]
        pick = rng.choices(range(len(pool)), weights)[0]
        c = pool.pop(pick)
        if count[c.track.artist] >= per_artist:
            continue
        count[c.track.artist] += 1
        out.append(c)
    return out


def blend(library: list[Rec], discovery: list[Rec], limit: int = 30, discovery_share: float = 0.4) -> list[Rec]:
    """Interleave library picks and discoveries (~40 % new music when available)."""
    lib, dis = diversify(library, limit), diversify(discovery, limit)
    n_dis = min(len(dis), round(limit * discovery_share)) if dis else 0
    n_lib = min(len(lib), limit - n_dis)
    lib, dis = lib[:n_lib], dis[:n_dis]
    out: list[Rec] = []
    i = j = 0
    while i < len(lib) or j < len(dis):
        for _ in range(3):  # 3 library, then 2 discoveries
            if i < len(lib):
                out.append(lib[i]); i += 1
        for _ in range(2):
            if j < len(dis):
                out.append(dis[j]); j += 1
    return out[:limit]


def discover(p: Profile, library: list[Track], by_id: dict[str, Track], known_ids: set[str], find_id, radio,
             seeds: int = 5, now: float | None = None, rng: random.Random | None = None) -> list[Rec]:
    """Radio-based discovery. `find_id(track)->video_id|None` and `radio(video_id)->list[Track]` are injected
    (yt-dlp in the app, fakes in tests). Candidates proposed by several seeds score higher (agreement)."""
    rng = rng or random.Random()
    top = p.top_artists(seeds * 3)
    liked = rng.sample(top, min(seeds, len(top)))
    seed_tracks: list[tuple[Track, float]] = []
    for artist in liked:
        cands = [t for t in library if t.artist == artist and t.id not in p.disliked]
        if cands:
            # seed = the artist's most played track (what you actually like), not a random one
            cands.sort(key=lambda t: -p.plays.get(t.id, 0))
            seed_tracks.append((rng.choice(cands[:3]), p.artist.get(artist, 0.0)))
    index = LocalIndex([t for t in library if t.source == "local"])
    bad_artists = {a for a, v in p.artist.items() if v < -1.0}
    pool: dict[str, Rec] = {}
    for seed, weight in seed_tracks:
        vid = find_id(seed)
        if not vid:
            continue
        for t in radio(vid):
            if t.id in known_ids or t.id in p.disliked or t.artist in bad_artists or index.find(t) is not None:
                continue
            key = f"{norm(t.artist)}|{norm(t.title)}"
            r = pool.get(key)
            gain = 1.0 + 0.3 * min(weight, 5)
            if r:
                r.score += gain
                r.reason = f"Proposé par plusieurs de tes goûts (dont {seed.artist})"
            else:
                pool[key] = Rec(t, gain + 0.4 * (p.artist.get(t.artist, 0.0) > 0), f"Dans la radio de {seed.artist} — {seed.title[:40]}")
    return sorted(pool.values(), key=lambda r: -r.score)


def cold_start(library: list[Track], limit: int = 30) -> list[Rec]:
    """Not enough listening yet: be honest about it instead of pretending to know your taste."""
    return [Rec(t, 0.0, "Dans ta bibliothèque — écoute un peu pour affiner") for t in library[:limit]]
