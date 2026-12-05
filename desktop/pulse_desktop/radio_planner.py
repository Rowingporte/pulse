"""The infinite radio's anti-repetition brain (pure, testable; the memory is persisted by the caller).

- SUGGESTION MEMORY: everything put in the queue is remembered by song identity (artist|title AND the bare title, so other
  uploads of the same song count). Suggested in the last hours = excluded, older = penalised until a day has passed —
  a flushed or skipped suggestion is NOT forgotten, which is what stops "always the same stuff".
- SEED ROTATION: radios start from varied seeds (a random walk through what you finished lately), a seed is not reused for hours.
- Radio candidates are sampled, not taken in YouTube's order."""
from __future__ import annotations

import json
import random
import time

from . import reco as R
from .dedupe import norm
from .model import Track

HARD_S = 6 * 3600
SOFT_S = 24 * 3600
SEED_COOLDOWN_S = 6 * 3600
MAX_MEMORY = 600
RADIO_POOL = 40


def _key_title(t: Track) -> str:
    title, artist = norm(t.title), norm(t.artist)
    return title[len(artist) + 1:] if artist and title.startswith(artist + " ") else title


def identities(t: Track) -> list[str]:
    return [k for k in (f"{norm(t.artist)}|{norm(t.title)}", "t|" + _key_title(t)) if len(k) > 3]


class RadioPlanner:
    def __init__(self, rng: random.Random | None = None, clock=time.time):
        self.rng = rng or random.Random()
        self.clock = clock
        self.suggested: dict[str, float] = {}
        self.seed_used: dict[str, float] = {}

    def _heat(self, t: Track, now: float) -> float:
        last = max((self.suggested[i] for i in identities(t) if i in self.suggested), default=None)
        if last is None:
            return 0.0
        age = now - last
        return 1.0 if age < HARD_S else 0.0 if age >= SOFT_S else 1.0 - (age - HARD_S) / (SOFT_S - HARD_S)

    def plan_batch(self, library: list[R.Rec], radio: list[R.Rec], queued: list[Track], recently_played: list[Track],
                   n: int = 8, temperature: float = 0.45, radio_share: float = 0.5, plan_fn=None) -> list[R.Rec]:
        from .autoplay import plan_batch as base_plan
        now = self.clock()
        ids = {t.id for t in queued + recently_played}
        keys = {i for t in queued + recently_played for i in identities(t)}
        for hard in (HARD_S, 2 * 3600, 20 * 60, 0):   # relax progressively on a small catalogue: never return nothing
            def ok(r: R.Rec) -> bool:
                if r.track.id in ids or any(i in keys for i in identities(r.track)):
                    return False
                last = max((self.suggested[i] for i in identities(r.track) if i in self.suggested), default=None)
                return last is None or now - last >= hard

            def pen(r: R.Rec) -> R.Rec:
                return R.Rec(r.track, r.score - 2.0 * self._heat(r.track, now), r.reason)
            lib = sorted((pen(r) for r in library if ok(r)), key=lambda r: -r.score)
            pool = [r for r in radio if ok(r)]
            self.rng.shuffle(pool)
            rad = sorted((pen(r) for r in pool[:RADIO_POOL]), key=lambda r: -r.score)
            batch = base_plan(lib, rad, set(), set(), n, radio_share, temperature, self.rng)
            if len(batch) >= n // 2 or hard == 0:
                for r in batch:
                    for i in identities(r.track):
                        self.suggested[i] = now
                while len(self.suggested) > MAX_MEMORY:
                    self.suggested.pop(next(iter(self.suggested)))
                return batch
        return []

    def pick_seeds(self, must: list[Track], pool: list[Track], k: int) -> list[Track]:
        now = self.clock()
        out: list[Track] = []
        for t in must:
            if all(o.id != t.id for o in out) and len(out) < k:
                out.append(t)
        fresh = [c for c in pool if all(o.id != c.id for o in out) and (c.id not in self.seed_used or now - self.seed_used[c.id] >= SEED_COOLDOWN_S)]
        candidates = fresh or sorted(pool, key=lambda c: self.seed_used.get(c.id, -1.0))[:5]
        self.rng.shuffle(candidates)
        for t in candidates:
            if len(out) >= k:
                break
            if all(o.id != t.id for o in out):
                out.append(t)
        for t in out:
            self.seed_used[t.id] = now
        while len(self.seed_used) > 200:
            self.seed_used.pop(next(iter(self.seed_used)))
        return out

    def note_discarded(self, tracks: list[Track]) -> None:
        now = self.clock()
        for t in tracks:
            for i in identities(t):
                self.suggested[i] = now

    def export_state(self) -> str:
        return json.dumps(list(self.suggested.items())[-MAX_MEMORY:])

    def import_state(self, raw: str) -> None:
        try:
            now = self.clock()
            for k, ts in json.loads(raw or "[]"):
                if now - ts < SOFT_S:
                    self.suggested[k] = ts
        except (ValueError, TypeError):
            pass
