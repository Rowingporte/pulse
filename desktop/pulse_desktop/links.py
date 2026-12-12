"""Links from other music apps: what a Spotify / Deezer / Shazam / YouTube link points to, and its tracks found on YouTube.
Only public pages and APIs, no account."""
from __future__ import annotations

import html
import json
import re
import urllib.parse
import urllib.request
from dataclasses import dataclass

from .model import Track
from .sources import SourceError, parse_search, _run


@dataclass(frozen=True)
class Wanted:
    title: str
    artist: str
    album: str = ""
    duration: float = 0.0

    @property
    def query(self) -> str:
        return f"{self.artist} {self.title}".strip()


@dataclass
class LinkContent:
    name: str
    wanted: list[Wanted]
    tracks: list[Track]
    playlist: bool


def kind(url: str) -> str | None:
    u = url.lower()
    if "spotify.com/" in u or "spotify.link/" in u:
        return "spotify"
    if "deezer.com/" in u or "deezer.page.link/" in u or "link.deezer.com/" in u:
        return "deezer"
    if "shazam.com/" in u:
        return "shazam"
    if ("youtube.com/" in u or "youtu.be/" in u) and "list=" in u:
        return "youtube-playlist"
    return None


def _get(url: str, accept: str = "text/html") -> tuple[str, str]:
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0 (X11; Linux x86_64)", "Accept": accept})
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return r.geturl(), r.read().decode("utf-8", "replace")
    except Exception as e:
        raise SourceError(f"Lien illisible : {e}")


def _clean(text: str) -> str:
    return html.unescape(text).replace("\xa0", " ").strip()


def _first_artist(text: str) -> str:
    return _clean(text).split(",")[0].strip()


def spotify(url: str) -> LinkContent:
    final, page = _get(url)
    m = re.search(r"open\.spotify\.com/(?:intl-[a-z]+/)?(track|album|playlist)/([A-Za-z0-9]+)", final)
    if not m:
        raise SourceError("Lien Spotify non reconnu")
    what, ident = m.groups()
    if what == "track":
        og = dict(re.findall(r'<meta property="og:(title|description)" content="([^"]*)"', page))
        parts = [p.strip() for p in _clean(og.get("description", "")).split("·")]
        artist = parts[0] if parts else ""
        album = parts[1] if len(parts) > 2 else ""
        title = _clean(og.get("title", ""))
        if not title:
            raise SourceError("Titre Spotify introuvable")
        return LinkContent(title, [Wanted(title, artist, album)], [], False)
    _, embed = _get(f"https://open.spotify.com/embed/{what}/{ident}")
    data = re.search(r'<script id="__NEXT_DATA__" type="application/json">(.*?)</script>', embed, re.S)
    if not data:
        raise SourceError("Playlist Spotify illisible")
    entity = json.loads(data.group(1))["props"]["pageProps"]["state"]["data"]["entity"]
    wanted = [Wanted(_clean(t.get("title", "")), _first_artist(t.get("subtitle", "")), _clean(entity.get("name", "")) if what == "album" else "",
                     (t.get("duration") or 0) / 1000) for t in entity.get("trackList") or [] if t.get("title")]
    return LinkContent(_clean(entity.get("name", "Playlist Spotify")), wanted, [], True)


def deezer(url: str) -> LinkContent:
    final, _ = _get(url) if "page.link" in url or "link.deezer" in url else (url, "")
    m = re.search(r"deezer\.com/(?:[a-z]{2}/)?(track|album|playlist)/(\d+)", final)
    if not m:
        raise SourceError("Lien Deezer non reconnu")
    what, ident = m.groups()
    _, raw = _get(f"https://api.deezer.com/{what}/{ident}", "application/json")
    data = json.loads(raw)
    if data.get("error"):
        raise SourceError("Contenu Deezer introuvable")
    if what == "track":
        w = Wanted(data["title"], data["artist"]["name"], (data.get("album") or {}).get("title", ""), float(data.get("duration") or 0))
        return LinkContent(w.title, [w], [], False)
    items = list(data["tracks"]["data"])
    following = data["tracks"].get("next")
    while following and len(items) < 1000:
        _, raw = _get(following, "application/json")
        page = json.loads(raw)
        items += page.get("data") or []
        following = page.get("next")
    album = data.get("title", "") if what == "album" else ""
    wanted = [Wanted(t["title"], t["artist"]["name"], album or (t.get("album") or {}).get("title", ""), float(t.get("duration") or 0)) for t in items]
    return LinkContent(data.get("title", "Playlist Deezer"), wanted, [], True)


def shazam(url: str) -> LinkContent:
    _, page = _get(url)
    og = dict(re.findall(r'<meta property="og:(title|description)" content="([^"]*)"', page))
    title = _clean(og.get("title", ""))
    m = re.match(r"(.+?)\s*[-–]\s*(.+?)(?::\s.*)?$", title)
    if not m:
        raise SourceError("Titre Shazam introuvable")
    w = Wanted(m.group(1).strip(), m.group(2).strip())
    return LinkContent(w.title, [w], [], False)


def youtube_playlist(url: str) -> LinkContent:
    raw = _run(["--flat-playlist", "-J", "--no-warnings", url], 120)
    tracks = parse_search(raw)
    name = json.loads(raw).get("title") or "Playlist YouTube"
    return LinkContent(name, [], tracks, True)


def read(url: str) -> LinkContent:
    return {"spotify": spotify, "deezer": deezer, "shazam": shazam, "youtube-playlist": youtube_playlist}[kind(url)](url)


def from_text(text: str) -> tuple[str | None, Wanted | None]:
    """A shared text: the link it contains, or else a "title by artist" sentence (as Shazam shares)."""
    link = re.search(r"https?://\S+", text)
    if link:
        return link.group(0).rstrip(").,"), None
    m = re.search(r"(?:discover|découvrir)\s+(.+?)\s+(?:by|de|par)\s+(.+?)(?:\s+(?:with|avec)\b|$)", text, re.I)
    return None, (Wanted(m.group(1), m.group(2)) if m else None)


def match(w: Wanted, search) -> Track | None:
    """The YouTube upload for a track known by title and artist, with that clean title, artist and album."""
    from dataclasses import replace
    results = search(w.query, 5)
    if not results:
        return None
    best = results[0]
    if w.duration:
        close = [t for t in results if t.duration and abs(t.duration - w.duration) <= 15]
        best = close[0] if close else best
    return replace(best, title=w.title, artist=w.artist or best.artist, album=w.album or best.album)
