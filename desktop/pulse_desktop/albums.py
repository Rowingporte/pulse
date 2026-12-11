"""Which albums the favourites list shows: liked as a whole, every track liked, or a one-track release."""
from __future__ import annotations

import re
from dataclasses import dataclass

from .model import Track


@dataclass(frozen=True)
class AlbumInfo:
    total: int = 0
    liked: bool = False


def _norm(text: str) -> str:
    return "".join(c for c in re.sub(r"[(\[]?\s*(single|ep)\s*[)\]]?", "", text.lower()) if c.isalnum())


def looks_like_single(album: str, title: str) -> bool:
    if _norm(album) == _norm(title):
        return True
    return bool(re.search(r"[-(\[]\s*(single|ep)\s*[)\]]?$", album.lower())) and _norm(album).startswith(_norm(title))


def shown_in_favorites(count: int, album: str, sample_title: str, info: AlbumInfo | None) -> bool:
    if count <= 0:
        return False
    if info and info.liked:
        return True
    if info and info.total > 0:
        return count >= info.total
    return count == 1 and looks_like_single(album, sample_title)


def favorite_albums(favorites: list[Track], infos: dict[tuple[str, str], AlbumInfo]) -> list[dict]:
    groups: dict[tuple[str, str], list[Track]] = {}
    for t in favorites:
        if t.source != "local" and t.album:
            groups.setdefault((t.artist, t.album), []).append(t)
    out = []
    for (artist, album), tracks in groups.items():
        if shown_in_favorites(len(tracks), album, min(x.title for x in tracks), infos.get((artist, album))):
            art = next((x.art for x in tracks if x.art), "")
            out.append({"name": album, "artist": artist, "art": art, "tracks": tracks})
    return sorted(out, key=lambda a: a["name"].casefold())
