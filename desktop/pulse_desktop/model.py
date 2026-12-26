"""Typed track model + pure play-queue logic (no Qt / no audio: unit-testable)."""
from __future__ import annotations

import hashlib
import random
from dataclasses import dataclass, asdict


@dataclass(frozen=True)
class Track:
    id: str
    source: str  # "local" | "youtube"
    title: str
    artist: str
    album: str
    duration: float  # seconds, 0 if unknown
    art: str  # file path or http(s) URL, "" if none
    uri: str  # file path (local) or watch URL (youtube)
    genre: str = ""

    @staticmethod
    def local_id(path: str) -> str:
        return "local:" + hashlib.sha1(path.encode()).hexdigest()[:20]

    @staticmethod
    def youtube_id(video_id: str) -> str:
        return "yt:" + video_id.removeprefix("yt:")

    @property
    def video_id(self) -> str:
        vid = self.id
        while vid.startswith("yt:"):
            vid = vid[3:]
        return vid

    def as_dict(self) -> dict:
        return asdict(self)


def fmt_time(seconds: float) -> str:
    s = int(max(0, seconds))
    h, m, sec = s // 3600, (s % 3600) // 60, s % 60
    return f"{h}:{m:02d}:{sec:02d}" if h else f"{m}:{sec:02d}"


REPEAT_OFF, REPEAT_ALL, REPEAT_ONE = 0, 1, 2


def _artist_key(track) -> str:
    return (getattr(track, "artist", "") or "").split(",")[0].split(" feat")[0].strip().lower()


def spread_shuffle(items: list, rng: random.Random | None = None, key=_artist_key) -> list:
    """Shuffle that keeps the same artist apart: each artist's tracks are spaced evenly across the list."""
    rng = rng or random
    groups: dict = {}
    for item in items:
        groups.setdefault(key(item), []).append(item)
    placed = []
    for group in groups.values():
        rng.shuffle(group)
        step = 1.0 / len(group)
        offset = rng.random() * step
        for i, item in enumerate(group):
            jitter = (rng.random() - 0.5) * step * 0.2
            placed.append((offset + i * step + jitter, rng.random(), item))
    placed.sort(key=lambda p: (p[0], p[1]))
    return [p[2] for p in placed]


class PlayQueue:
    """Ordered queue with shuffle (stable permutation) and repeat modes."""

    def __init__(self, rng: random.Random | None = None):
        self.tracks: list[Track] = []
        self.index = -1  # index into self.tracks
        self.shuffle = False
        self.repeat = REPEAT_OFF
        self._rng = rng or random.Random()
        self._order: list[int] = []  # play order (indices into tracks)

    # -- state -----------------------------------------------------------------
    @property
    def current(self) -> Track | None:
        return self.tracks[self.index] if 0 <= self.index < len(self.tracks) else None

    def set(self, tracks: list[Track], start: int = 0) -> None:
        self.tracks = list(tracks)
        self.index = start if 0 <= start < len(tracks) else (0 if tracks else -1)
        self._rebuild_order()

    def set_shuffle(self, on: bool) -> None:
        self.shuffle = on
        self._rebuild_order()

    def _rebuild_order(self) -> None:
        order = list(range(len(self.tracks)))
        if self.shuffle and order:
            order = spread_shuffle(order, self._rng, key=lambda i: _artist_key(self.tracks[i]))
            if self.index in order:  # current track first so "next" continues from it
                order.remove(self.index)
                order.insert(0, self.index)
        self._order = order

    def _pos(self) -> int:
        return self._order.index(self.index) if self.index in self._order else -1

    # -- navigation --------------------------------------------------------------
    def next(self, auto: bool = False) -> Track | None:
        """Next track. `auto=True` is the natural end of a track (repeat-one loops)."""
        if not self.tracks:
            return None
        if auto and self.repeat == REPEAT_ONE:
            return self.current
        pos = self._pos() + 1
        if pos >= len(self._order):
            if self.repeat in (REPEAT_ALL, REPEAT_ONE):
                pos = 0
            else:
                return None
        self.index = self._order[pos]
        return self.current

    def prev(self) -> Track | None:
        if not self.tracks:
            return None
        pos = self._pos() - 1
        if pos < 0:
            pos = len(self._order) - 1 if self.repeat in (REPEAT_ALL, REPEAT_ONE) else 0
        self.index = self._order[pos]
        return self.current

    def jump(self, index: int) -> Track | None:
        if 0 <= index < len(self.tracks):
            self.index = index
            return self.current
        return None

    # -- editing -------------------------------------------------------------------
    def add(self, track: Track, next_: bool = False) -> None:
        at = (self.index + 1) if (next_ and self.index >= 0) else len(self.tracks)
        self.tracks.insert(at, track)
        if self.index >= at:
            self.index += 1
        self._rebuild_order()

    def extend(self, tracks: list[Track]) -> None:
        """Append at the end of the play order without disturbing what is already ordered (infinite radio)."""
        start = len(self.tracks)
        self.tracks.extend(tracks)
        new = list(range(start, len(self.tracks)))
        if self.shuffle:
            new = spread_shuffle(new, self._rng, key=lambda i: _artist_key(self.tracks[i]))
        self._order.extend(new)
        if self.index < 0 and self.tracks:
            self.index = 0

    def remove_many(self, indices: set[int]) -> None:
        """Remove several tracks keeping current track and the remaining play order intact."""
        drop = {i for i in indices if 0 <= i < len(self.tracks) and i != self.index}
        if not drop:
            return
        remap, keep = {}, []
        for i, t in enumerate(self.tracks):
            if i not in drop:
                remap[i] = len(keep)
                keep.append(t)
        self._order = [remap[i] for i in self._order if i in remap]
        self.index = remap.get(self.index, -1 if not keep else min(self.index, len(keep) - 1))
        self.tracks = keep

    def remove(self, index: int) -> None:
        if not 0 <= index < len(self.tracks):
            return
        del self.tracks[index]
        if index < self.index:
            self.index -= 1
        elif index == self.index:
            self.index = min(self.index, len(self.tracks) - 1)
        self._rebuild_order()


def split_window(tracks: list, start: int, window: int = 30, behind: int = 5, shuffle: bool = False,
                 rng: random.Random | None = None) -> tuple[list, int, list]:
    """Playing a long list (340 favourites) must not queue all of it: returns (window, start index inside it, backlog).
    The backlog is fed to the queue as playback advances. With shuffle the whole list is shuffled first (start track first)."""
    if not tracks:
        return [], -1, []
    start = max(0, min(start, len(tracks) - 1))
    if shuffle:
        rest = spread_shuffle(tracks[:start] + tracks[start + 1:], rng)
        order = [tracks[start]] + rest
        return order[: window + 1], 0, order[window + 1:]
    lo = max(0, start - behind)
    hi = start + 1 + window
    return tracks[lo:hi], start - lo, tracks[hi:]
