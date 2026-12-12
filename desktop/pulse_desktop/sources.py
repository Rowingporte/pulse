"""Music sources: local files (mutagen) and YouTube (yt-dlp CLI; no API key, unofficial)."""
from __future__ import annotations

import hashlib
import json
import shutil
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request
from pathlib import Path

import mutagen

from .model import Track

AUDIO_EXT = {".mp3", ".flac", ".ogg", ".oga", ".opus", ".m4a", ".aac", ".wav", ".wma"}


class SourceError(Exception):
    """User-facing source failure."""


def _first(tags, *keys) -> str:
    for k in keys:
        v = tags.get(k) if tags else None
        if v:
            v = v[0] if isinstance(v, list) else v
            s = str(getattr(v, "text", [v])[0] if hasattr(v, "text") else v).strip()
            if s:
                return s
    return ""


def read_local(path: Path, cover_dir: Path | None = None) -> Track | None:
    try:
        f = mutagen.File(path, easy=True)
    except Exception:
        return None
    if f is None or f.info is None:
        return None
    tags = f.tags or {}
    title = _first(tags, "title") or path.stem
    artist = _first(tags, "artist", "albumartist") or "Artiste inconnu"
    album = _first(tags, "album")
    genre = _first(tags, "genre")
    tid = Track.local_id(str(path))
    art = _extract_cover(path, tid, cover_dir) if cover_dir else ""
    return Track(tid, "local", title, artist, album, float(getattr(f.info, "length", 0) or 0), art, str(path), genre)


def _extract_cover(path: Path, tid: str, cover_dir: Path) -> str:
    try:
        raw = mutagen.File(path)
        data = None
        if raw is not None:
            if getattr(raw, "pictures", None):  # flac
                data = raw.pictures[0].data
            elif raw.tags:
                for k in raw.tags.keys():
                    if str(k).startswith("APIC"):
                        data = raw.tags[k].data
                        break
                else:
                    covr = raw.tags.get("covr")  # m4a
                    if covr:
                        data = bytes(covr[0])
        if data:
            cover_dir.mkdir(parents=True, exist_ok=True)
            out = cover_dir / (hashlib.sha1(tid.encode()).hexdigest()[:20] + ".img")
            out.write_bytes(data)
            return str(out)
    except Exception:
        pass
    return ""


def scan_paths(paths: list[Path], cover_dir: Path | None = None) -> tuple[list[Track], int]:
    """Recursively reads audio files. Returns (tracks, unreadable_count)."""
    files: list[Path] = []
    for p in paths:
        if p.is_dir():
            files += [x for x in p.rglob("*") if x.suffix.lower() in AUDIO_EXT and x.is_file()]
        elif p.suffix.lower() in AUDIO_EXT:
            files.append(p)
    tracks, bad = [], 0
    for f in sorted(files):
        t = read_local(f, cover_dir)
        if t:
            tracks.append(t)
        else:
            bad += 1
    return tracks, bad


_NO_WINDOW = {"creationflags": 0x08000000} if sys.platform == "win32" else {}


# -- YouTube ---------------------------------------------------------------------------
def _ytdlp() -> list[str]:
    from . import FROZEN
    if FROZEN:
        return [str(Path(sys.executable).with_name("pulse-tool.exe")), "--yt-dlp"]
    exe = shutil.which("yt-dlp")
    if not exe:
        raise SourceError("yt-dlp est introuvable (pip install yt-dlp)")
    return [exe]


def _run(args: list[str], timeout: int) -> str:
    try:
        r = subprocess.run([*_ytdlp(), *args], capture_output=True, text=True, timeout=timeout, **_NO_WINDOW)
    except subprocess.TimeoutExpired:
        raise SourceError("YouTube ne répond pas (délai dépassé)")
    if r.returncode != 0:
        err = (r.stderr or "").lower()
        if "unable to download" in err or "urlopen" in err or "name resolution" in err or "network" in err:
            raise SourceError("Pas de connexion internet")
        if "429" in err:
            raise SourceError("YouTube limite temporairement les requêtes, réessayez plus tard")
        raise SourceError("Titre indisponible (restriction, âge ou région)")
    return r.stdout


def parse_search(raw_json: str) -> list[Track]:
    out: list[Track] = []
    for e in json.loads(raw_json).get("entries") or []:
        vid = e.get("id")
        dur = e.get("duration") or 0
        if not vid or (dur and dur > 15 * 60):  # skip mixes / long videos
            continue
        thumbs = e.get("thumbnails") or []
        art = thumbs[-1]["url"] if thumbs else f"https://i.ytimg.com/vi/{vid}/mqdefault.jpg"
        artist = (e.get("channel") or e.get("uploader") or "").removesuffix(" - Topic")
        out.append(Track(Track.youtube_id(vid), "youtube", e.get("title") or "?", artist, "", float(dur), art,
                         f"https://www.youtube.com/watch?v={vid}"))
    return out


def youtube_search(query: str, n: int = 20) -> list[Track]:
    return parse_search(_run(["--flat-playlist", "-J", "--no-warnings", f"ytsearch{n}:{query}"], 40))


def web_source_of(url: str) -> str:
    return "bandcamp" if "bandcamp.com" in url.lower() else "web"


def is_web_url(text: str) -> bool:
    t = text.strip().lower()
    if not t.startswith(("http://", "https://")) or " " in t:
        return False
    return not any(h in t for h in ("youtube.com", "youtu.be")) or "list=" in t


def web_track_id(url: str) -> str:
    return "bc:" + hashlib.sha1(url.encode()).hexdigest()[:16]


def parse_web_entries(raw_json: str, fallback_url: str) -> list[Track]:
    d = json.loads(raw_json)
    entries = d.get("entries") if d.get("_type") == "playlist" else [d]
    album = (d.get("title") or "") if d.get("_type") == "playlist" else ""
    out = []
    for e in entries or []:
        url = e.get("webpage_url") or e.get("url") or fallback_url
        title = e.get("track") or e.get("title")
        if not title:
            continue
        art = e.get("thumbnail") or ((e.get("thumbnails") or [{}])[-1].get("url")) or ""
        artist = e.get("artist") or e.get("uploader") or d.get("uploader") or ""
        out.append(Track(web_track_id(url), web_source_of(url), title, artist, e.get("album") or album,
                         float(e.get("duration") or 0), art, url))
    return out


def web_import(url: str) -> list[Track]:
    """Any page yt-dlp understands (Bandcamp track/album, SoundCloud…): its tracks, playable via the same stream resolver."""
    return parse_web_entries(_run(["-J", "--no-warnings", url], 120), url)


STREAM_TTL = 15 * 60
EXPIRY_MARGIN = 600
_stream_cache: dict[str, tuple[float, str]] = {}
_stream_lock = threading.Lock()
_ydl_locks: dict[str, threading.Lock] = {}
_ydl_instances: dict[str, object] = {}
_disk_path: Path | None = None
_disk_dirty = False
_playing_resolves = 0


def _expiry_of(url: str) -> float:
    for part in url.split("?", 1)[-1].split("&"):
        if part.startswith("expire="):
            try:
                return min(float(part[7:]) - EXPIRY_MARGIN, time.time() + STREAM_TTL)
            except ValueError:
                break
    return time.time() + STREAM_TTL


def use_disk_cache(path: Path) -> None:
    global _disk_path
    _disk_path = path
    try:
        stored = json.loads(path.read_text())
    except (OSError, ValueError):
        return
    now = time.time()
    with _stream_lock:
        for watch_url, (until, url) in stored.items():
            if until > now:
                _stream_cache.setdefault(watch_url, (until, url))


def save_disk_cache() -> None:
    global _disk_dirty
    if _disk_path is None or not _disk_dirty:
        return
    now = time.time()
    with _stream_lock:
        alive = {k: v for k, v in _stream_cache.items() if v[0] > now}
        _disk_dirty = False
    try:
        _disk_path.parent.mkdir(parents=True, exist_ok=True)
        _disk_path.write_text(json.dumps(alive))
    except OSError:
        pass


def forget_stream_url(watch_url: str) -> None:
    global _disk_dirty
    with _stream_lock:
        _stream_cache.pop(watch_url, None)
        _disk_dirty = True


def cached_stream_url(watch_url: str) -> str | None:
    with _stream_lock:
        hit = _stream_cache.get(watch_url)
    return hit[1] if hit and hit[0] > time.time() else None


def _remember(watch_url: str, url: str) -> None:
    global _disk_dirty
    with _stream_lock:
        _stream_cache[watch_url] = (_expiry_of(url), url)
        _disk_dirty = True


def _extract_with_library(kind: str, watch_url: str) -> str | None:
    try:
        import yt_dlp
    except ImportError:
        return None
    with _ydl_locks.setdefault(kind, threading.Lock()):
        ydl = _ydl_instances.get(kind)
        if ydl is None:
            ydl = _ydl_instances[kind] = yt_dlp.YoutubeDL({
                "quiet": True, "no_warnings": True, "format": "bestaudio/best", "noplaylist": True, "skip_download": True,
                "socket_timeout": 15,
            })
        try:
            info = ydl.extract_info(watch_url, download=False)
        except Exception:
            return None
    return (info or {}).get("url")


def youtube_stream_url(watch_url: str, kind: str = "play") -> str:
    """Direct audio URL: memory/disk cache, then a long-lived in-process yt-dlp (warm player data), then the CLI.
    Links are valid ~6 h (read from their `expire` field), so playback started from a warmed cache is instant."""
    global _playing_resolves
    cached = cached_stream_url(watch_url)
    if cached:
        return cached
    if kind == "play":
        _playing_resolves += 1
    try:
        url = _extract_with_library(kind, watch_url)
        if not url:
            lines = _run(["-f", "bestaudio/best", "-g", "--no-playlist", "--no-warnings", watch_url], 40).strip().splitlines()
            if not lines:
                raise SourceError("Aucun flux audio disponible pour ce titre")
            url = lines[0]
    finally:
        if kind == "play":
            _playing_resolves -= 1
    _remember(watch_url, url)
    return url


def playback_resolving() -> bool:
    return _playing_resolves > 0


class StreamWarmer(threading.Thread):
    """Resolves stream links ahead of time (next queue items, visible rows, favourites) so a click starts playing at once."""

    GAP_S = 1.5
    WORKERS = 2

    def __init__(self, index: int = 0, shared: "StreamWarmer | None" = None):
        super().__init__(daemon=True)
        self.index = index
        self.shared = shared
        self._items: list[tuple[int, int, str]] = []
        self._counter = 0
        self._cond = threading.Condition()

    def want(self, watch_url: str, priority: int = 5) -> None:
        if self.shared is not None:
            return self.shared.want(watch_url, priority)
        if not watch_url or cached_stream_url(watch_url):
            return
        with self._cond:
            if any(u == watch_url for _p, _c, u in self._items):
                self._items = [(min(p, priority) if u == watch_url else p, c, u) for p, c, u in self._items]
            else:
                self._counter += 1
                self._items.append((priority, self._counter, watch_url))
            self._items.sort()
            del self._items[400:]
            self._cond.notify()

    def clear_below(self, priority: int) -> None:
        with self._cond:
            self._items = [it for it in self._items if it[0] < priority]

    def run(self) -> None:
        while True:
            queue = self.shared or self
            with queue._cond:
                while not queue._items:
                    queue._cond.wait()
                _p, _c, url = queue._items.pop(0)
            if cached_stream_url(url):
                continue
            while playback_resolving():
                time.sleep(0.3)
            try:
                resolve_stream(url, kind=f"warm{self.index}")
            except Exception:
                pass
            save_disk_cache()
            time.sleep(self.GAP_S)


WARMER = StreamWarmer()
_WORKERS = [StreamWarmer(i, WARMER) for i in range(1, StreamWarmer.WORKERS)]


def start_warmers() -> None:
    for w in [WARMER, *_WORKERS]:
        if not w.is_alive():
            w.start()


AUDIUS_API = "https://api.audius.co/v1"
AUDIUS_APP = "Pulse"


def _audius_get(path: str, timeout: float = 8.0) -> dict:
    sep = "&" if "?" in path else "?"
    req = urllib.request.Request(f"{AUDIUS_API}{path}{sep}app_name={AUDIUS_APP}", headers={"User-Agent": "Pulse"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return json.load(r)
    except Exception as e:
        raise SourceError(f"Audius indisponible : {e}")


def audius_search(query: str, limit: int = 10) -> list[Track]:
    data = _audius_get(f"/tracks/search?query={urllib.parse.quote(query)}&limit={limit}").get("data") or []
    out = []
    for d in data:
        if not d.get("is_streamable", True) or d.get("is_delete"):
            continue
        art = (d.get("artwork") or {})
        out.append(Track("au:" + d["id"], "audius", d.get("title") or "?", (d.get("user") or {}).get("name", ""), "",
                         float(d.get("duration") or 0), art.get("480x480") or art.get("150x150") or "", f"audius://{d['id']}",
                         d.get("genre") or ""))
    return out


def audius_stream_url(track_id: str) -> str:
    url = _audius_get(f"/tracks/{track_id}/stream?no_redirect=true").get("data")
    if not url:
        raise SourceError("Aucun flux Audius pour ce titre")
    return url


def soundcloud_search(query: str, limit: int = 8) -> list[Track]:
    raw = _run(["--flat-playlist", "-J", "--no-warnings", f"scsearch{limit}:{query}"], 30)
    out = []
    for e in json.loads(raw).get("entries") or []:
        url = e.get("url") or e.get("webpage_url")
        if not url or not e.get("title"):
            continue
        thumbs = e.get("thumbnails") or []
        out.append(Track("sc:" + hashlib.sha1(url.encode()).hexdigest()[:16], "soundcloud", e["title"], e.get("uploader") or "",
                         "", float(e.get("duration") or 0), thumbs[-1]["url"] if thumbs else "", url))
    return out


def resolve_stream(uri: str, kind: str = "play") -> str:
    """Playable URL for any remote track uri (cached; Audius ids use their API, everything else goes through yt-dlp)."""
    if uri.startswith("audius://"):
        cached = cached_stream_url(uri)
        if cached:
            return cached
        url = audius_stream_url(uri.removeprefix("audius://"))
        _remember(uri, url)
        return url
    return youtube_stream_url(uri, kind=kind)


def youtube_radio(video_id: str, n: int = 25) -> list[Track]:
    """YouTube's own auto-generated mix for a seed video (their 'related' recommendations)."""
    url = f"https://www.youtube.com/watch?v={video_id}&list=RD{video_id}"
    raw = _run(["--flat-playlist", "-J", "--no-warnings", "--playlist-end", str(n + 1), url], 45)
    return [t for t in parse_search(raw) if t.id != Track.youtube_id(video_id)]


def youtube_find(artist: str, title: str) -> Track | None:
    """Best YouTube match for a local track (used to seed radios)."""
    res = youtube_search(f"{artist} {title}".strip(), 3)
    return res[0] if res else None


# -- Album lookup (YouTube Music, no API key) ----------------------------------------------
def _norm(s: str) -> str:
    return "".join(ch for ch in s.casefold() if ch.isalnum())


def find_album(title: str, artist: str, album_hint: str = "") -> dict:
    """Album a track belongs to: {"name","artist","year","tracks":[Track]}. Raises SourceError when none is found.
    The playing video is usually a clip or an upload with no album metadata, so we ask YouTube Music instead."""
    try:
        from ytmusicapi import YTMusic
    except ImportError:
        raise SourceError("ytmusicapi est introuvable (pip install ytmusicapi)")
    try:
        ym = YTMusic()
        album_id = ""
        if album_hint:
            for r in ym.search(f"{artist} {album_hint}", filter="albums", limit=5):
                if _norm(album_hint) in _norm(r.get("title", "")) or _norm(r.get("title", "")) in _norm(album_hint):
                    album_id = r["browseId"]
                    break
        if not album_id:
            want = _norm(artist)
            for r in ym.search(f"{artist} {title}", filter="songs", limit=8):
                names = [_norm(a["name"]) for a in r.get("artists") or []]
                if r.get("album") and r["album"].get("id") and (not want or any(want in n or n in want for n in names if n)):
                    album_id = r["album"]["id"]
                    break
        if not album_id:
            raise SourceError("Album introuvable pour ce titre")
        al = ym.get_album(album_id)
    except SourceError:
        raise
    except Exception as e:
        raise SourceError(f"YouTube Music indisponible : {e}")
    thumbs = al.get("thumbnails") or []
    art = thumbs[-1]["url"] if thumbs else ""
    main_artist = ((al.get("artists") or [{}])[0].get("name")) or artist
    out = []
    for t in al.get("tracks") or []:
        vid = t.get("videoId")
        if not vid:
            continue
        who = ((t.get("artists") or [{}])[0].get("name")) or main_artist
        out.append(Track(Track.youtube_id(vid), "youtube", t.get("title") or "?", who, al.get("title", ""),
                         float(t.get("duration_seconds") or 0), art, f"https://www.youtube.com/watch?v={vid}"))
    if not out:
        raise SourceError("Album vide")
    return {"name": al.get("title", ""), "artist": main_artist, "year": al.get("year") or "", "tracks": out}
