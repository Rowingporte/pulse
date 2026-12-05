"""Same song in the local library and on YouTube: prefer the local file (better quality, offline)."""
from __future__ import annotations

import re
import unicodedata

from .model import Track

_NOISE = re.compile(
    r"\(.*?\)|\[.*?\]|\b(official|video|audio|lyrics?|lyric video|hd|hq|4k|remaster(ed)?|clip|visuali[sz]er|"
    r"feat\.?|ft\.?|featuring)\b.*$", re.I)


def norm(s: str) -> str:
    s = unicodedata.normalize("NFKD", s).encode("ascii", "ignore").decode().lower()
    s = _NOISE.sub(" ", s)
    return re.sub(r"[^a-z0-9]+", " ", s).strip()


def _key_title(t: Track) -> str:
    """Title without a leading 'Artist - ' (typical YouTube naming)."""
    title, artist = norm(t.title), norm(t.artist)
    if artist and title.startswith(artist + " "):
        title = title[len(artist) + 1:]
    return title


class LocalIndex:
    def __init__(self, local: list[Track]):
        self._by_title: dict[str, list[Track]] = {}
        for t in local:
            self._by_title.setdefault(_key_title(t), []).append(t)

    def find(self, remote: Track) -> Track | None:
        if remote.source == "local":
            return None
        key = _key_title(remote)
        if len(key) < 3:
            return None
        ra = norm(remote.artist)
        for cand in self._by_title.get(key, []):
            ca = norm(cand.artist)
            # artist must match (or be contained: "Daft Punk" in "Daft Punk Official"), or appear in the YT title
            if ca and (ca == ra or ca in ra or ra in ca or ca in norm(remote.title)):
                if cand.duration and remote.duration and abs(cand.duration - remote.duration) > 30:
                    continue  # radio edit vs album version etc.
                return cand
        return None

    def substitute(self, tracks: list[Track]) -> tuple[list[Track], int]:
        out, n = [], 0
        for t in tracks:
            loc = self.find(t)
            if loc:
                n += 1
            out.append(loc or t)
        return out, n
