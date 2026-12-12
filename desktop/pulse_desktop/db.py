"""SQLite persistence: library cache, favorites, playlists (ordered), history, queue, settings."""
from __future__ import annotations

import os
import sqlite3
import sys
import time
import uuid
from pathlib import Path

from .model import Track

SCHEMA_VERSION = 4

_SCHEMA = """
CREATE TABLE IF NOT EXISTS tracks(id TEXT PRIMARY KEY, source TEXT, title TEXT, artist TEXT, album TEXT,
  duration REAL, art TEXT, uri TEXT, added_at REAL);
CREATE TABLE IF NOT EXISTS favorites(track_id TEXT PRIMARY KEY, added_at REAL);
CREATE TABLE IF NOT EXISTS playlists(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, updated_at REAL);
CREATE TABLE IF NOT EXISTS playlist_tracks(playlist_id INTEGER REFERENCES playlists(id) ON DELETE CASCADE,
  track_id TEXT, position INTEGER, PRIMARY KEY(playlist_id, track_id));
CREATE TABLE IF NOT EXISTS history(id INTEGER PRIMARY KEY AUTOINCREMENT, track_id TEXT, played_at REAL);
CREATE TABLE IF NOT EXISTS queue_items(position INTEGER PRIMARY KEY, track_id TEXT);
CREATE TABLE IF NOT EXISTS settings(key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE IF NOT EXISTS recognized(at REAL, title TEXT, artist TEXT, album TEXT, track_id TEXT);
CREATE TABLE IF NOT EXISTS album_info(artist TEXT, album TEXT, total INTEGER, liked INTEGER, PRIMARY KEY(artist, album));
"""

_COLS = "t.id,t.source,t.title,t.artist,t.album,t.duration,t.art,t.uri,t.genre"


def default_path() -> Path:
    if sys.platform == "win32":
        base = Path(os.environ.get("APPDATA", Path.home() / "AppData" / "Roaming"))
    else:
        base = Path(os.environ.get("XDG_DATA_HOME", Path.home() / ".local/share"))
    return base / "pulse-desktop" / "pulse.db"


def _row(r) -> Track:
    return Track(*r)


def like(q: str) -> str:
    return "%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"


class Database:
    def __init__(self, path: Path | str | None = None):
        if path is None:
            path = default_path()
        if str(path) != ":memory:":
            Path(path).parent.mkdir(parents=True, exist_ok=True)
        self.c = sqlite3.connect(str(path))
        self.c.execute("PRAGMA foreign_keys=ON")
        self.c.executescript(_SCHEMA)
        self._migrate()

    def _migrate(self) -> None:
        """Add an `if v < N:` block per schema bump; never drop user data silently."""
        v = self.c.execute("PRAGMA user_version").fetchone()[0]
        if v < 2:  # v2: genre tag + measured loudness gains (normalisation)
            cols = {r[1] for r in self.c.execute("PRAGMA table_info(tracks)")}
            if "genre" not in cols:
                self.c.execute("ALTER TABLE tracks ADD COLUMN genre TEXT DEFAULT ''")
            self.c.execute("CREATE TABLE IF NOT EXISTS gains(track_id TEXT PRIMARY KEY, gain_db REAL)")
        if v < 3:  # v3: implicit feedback (listen time / completion), explicit feedback, recommendation caches
            cols = {r[1] for r in self.c.execute("PRAGMA table_info(history)")}
            if "listened" not in cols:
                self.c.execute("ALTER TABLE history ADD COLUMN listened REAL DEFAULT 0")
                self.c.execute("ALTER TABLE history ADD COLUMN completed INTEGER DEFAULT 0")
            self.c.execute("CREATE TABLE IF NOT EXISTS feedback(track_id TEXT PRIMARY KEY, artist TEXT, value INTEGER, at REAL)")
            self.c.execute("CREATE TABLE IF NOT EXISTS reco_cache(track_id TEXT PRIMARY KEY, data TEXT, reason TEXT, score REAL, fetched_at REAL)")
            self.c.execute("CREATE TABLE IF NOT EXISTS yt_map(track_id TEXT PRIMARY KEY, video_id TEXT)")
        if v < 4:  # v4: sync — favorites/playlists become soft-deleted (tombstones travel to the other device), playlist uuids, paired peers
            fcols = {r[1] for r in self.c.execute("PRAGMA table_info(favorites)")}
            if "updated_at" not in fcols:
                self.c.execute("ALTER TABLE favorites ADD COLUMN updated_at REAL DEFAULT 0")
                self.c.execute("ALTER TABLE favorites ADD COLUMN deleted INTEGER DEFAULT 0")
                self.c.execute("UPDATE favorites SET updated_at=added_at")
            pcols = {r[1] for r in self.c.execute("PRAGMA table_info(playlists)")}
            if "uuid" not in pcols:
                self.c.execute("ALTER TABLE playlists ADD COLUMN uuid TEXT")
                self.c.execute("ALTER TABLE playlists ADD COLUMN deleted INTEGER DEFAULT 0")
                for (pid,) in list(self.c.execute("SELECT id FROM playlists")):
                    self.c.execute("UPDATE playlists SET uuid=? WHERE id=?", (str(uuid.uuid4()), pid))
            self.c.execute("CREATE TABLE IF NOT EXISTS peers(device_id TEXT PRIMARY KEY, name TEXT, secret TEXT, cursor REAL DEFAULT 0, "
                           "last_push REAL DEFAULT 0, paired_at REAL)")
        self.c.execute(f"PRAGMA user_version={SCHEMA_VERSION}")
        self.c.commit()

    # -- tracks ---------------------------------------------------------------------
    def remember(self, tracks: list[Track]) -> None:
        now = time.time()
        for t in tracks:
            self.c.execute(
                "INSERT INTO tracks(id,source,title,artist,album,duration,art,uri,genre,added_at) VALUES(?,?,?,?,?,?,?,?,?,?) "
                "ON CONFLICT(id) DO UPDATE SET title=excluded.title,artist=excluded.artist,album=excluded.album,"
                "duration=excluded.duration,art=excluded.art,uri=excluded.uri,genre=excluded.genre",
                (t.id, t.source, t.title, t.artist, t.album, t.duration, t.art, t.uri, t.genre, now),
            )
        self.c.commit()

    def local_tracks(self, existing_only: bool = False) -> list[Track]:
        """existing_only hides placeholders restored from a backup whose file is not on this machine (yet)."""
        q = f"SELECT {_COLS} FROM tracks t WHERE source='local' ORDER BY artist COLLATE NOCASE, album COLLATE NOCASE, title COLLATE NOCASE"
        rows = [_row(r) for r in self.c.execute(q)]
        return [t for t in rows if os.path.exists(t.uri)] if existing_only else rows

    def remove_local(self, track_id: str) -> None:
        self.c.execute("DELETE FROM tracks WHERE id=? AND source='local'", (track_id,))
        self.c.commit()

    def search_local(self, query: str) -> list[Track]:
        p = like(query)
        q = (f"SELECT {_COLS} FROM tracks t WHERE source='local' AND (title LIKE ? ESCAPE '\\' OR artist LIKE ? ESCAPE '\\' "
             "OR album LIKE ? ESCAPE '\\') ORDER BY title COLLATE NOCASE LIMIT 200")
        return [_row(r) for r in self.c.execute(q, (p, p, p))]

    # -- favorites ------------------------------------------------------------------
    def is_favorite(self, track_id: str) -> bool:
        return self.c.execute("SELECT 1 FROM favorites WHERE track_id=? AND deleted=0", (track_id,)).fetchone() is not None

    def toggle_favorite(self, track: Track) -> bool:
        """Returns the new state."""
        if self.is_favorite(track.id):
            self.c.execute("UPDATE favorites SET deleted=1, updated_at=? WHERE track_id=?", (time.time(), track.id))  # tombstone: syncs
            self.c.commit()
            return False
        self.remember([track])
        now = time.time()
        self.c.execute("INSERT INTO favorites(track_id,added_at,updated_at,deleted) VALUES(?,?,?,0) "
                       "ON CONFLICT(track_id) DO UPDATE SET deleted=0, added_at=excluded.added_at, updated_at=excluded.updated_at", (track.id, now, now))
        self.c.commit()
        return True

    def set_favorites(self, tracks: list[Track], on: bool) -> None:
        """Likes or unlikes several tracks at once (an album); an unlike leaves a tombstone so it syncs."""
        if on:
            self.remember(tracks)
        now = time.time()
        for t in tracks:
            liked = self.is_favorite(t.id)
            if on and not liked:
                self.c.execute("INSERT INTO favorites(track_id,added_at,updated_at,deleted) VALUES(?,?,?,0) "
                               "ON CONFLICT(track_id) DO UPDATE SET deleted=0, added_at=excluded.added_at, updated_at=excluded.updated_at", (t.id, now, now))
            elif not on and liked:
                self.c.execute("UPDATE favorites SET deleted=1, updated_at=? WHERE track_id=?", (now, t.id))
        self.c.commit()

    def album_infos(self) -> dict:
        from .albums import AlbumInfo
        return {(a, al): AlbumInfo(total or 0, bool(liked)) for a, al, total, liked in self.c.execute("SELECT artist,album,total,liked FROM album_info")}

    def set_album_info(self, artist: str, album: str, total: int, liked: bool | None = None) -> None:
        old = self.album_infos().get((artist, album))
        keep = old.liked if (liked is None and old) else bool(liked)
        self.c.execute("INSERT INTO album_info(artist,album,total,liked) VALUES(?,?,?,?) "
                       "ON CONFLICT(artist,album) DO UPDATE SET total=excluded.total, liked=excluded.liked", (artist, album, total, int(keep)))
        self.c.commit()

    def favorite_albums(self) -> list[dict]:
        from .albums import favorite_albums
        return favorite_albums(self.favorites(), self.album_infos())

    def add_recognized(self, title: str, artist: str, album: str, track: Track | None) -> None:
        if track:
            self.remember([track])
        self.c.execute("INSERT INTO recognized VALUES(?,?,?,?,?)", (time.time(), title, artist, album, track.id if track else ""))
        self.c.execute("DELETE FROM recognized WHERE rowid NOT IN (SELECT rowid FROM recognized ORDER BY at DESC LIMIT 300)")
        self.c.commit()

    def recognized(self) -> list[tuple[float, str, str, str, Track | None]]:
        rows = list(self.c.execute("SELECT at, title, artist, album, track_id FROM recognized ORDER BY at DESC"))
        known = {t.id: t for t in self.tracks_by_ids([r[4] for r in rows if r[4]])}
        return [(at, title, artist, album, known.get(tid)) for at, title, artist, album, tid in rows]

    def tracks_by_ids(self, ids: list[str]) -> list[Track]:
        if not ids:
            return []
        marks = ",".join("?" * len(ids))
        return [_row(r) for r in self.c.execute(f"SELECT {_COLS} FROM tracks t WHERE t.id IN ({marks})", ids)]

    def favorites(self) -> list[Track]:
        q = f"SELECT {_COLS} FROM favorites f JOIN tracks t ON t.id=f.track_id WHERE f.deleted=0 ORDER BY f.added_at DESC"
        return [_row(r) for r in self.c.execute(q)]

    # -- playlists ------------------------------------------------------------------
    def create_playlist(self, name: str) -> int:
        cur = self.c.execute("INSERT INTO playlists(name,updated_at,uuid,deleted) VALUES(?,?,?,0)",
                             (name.strip() or "Nouvelle playlist", time.time(), str(uuid.uuid4())))
        self.c.commit()
        return cur.lastrowid

    def playlists(self) -> list[tuple[int, str, int]]:
        q = ("SELECT p.id,p.name,(SELECT COUNT(*) FROM playlist_tracks x WHERE x.playlist_id=p.id) "
             "FROM playlists p WHERE p.deleted=0 ORDER BY p.updated_at DESC")
        return list(self.c.execute(q))

    def rename_playlist(self, pid: int, name: str) -> None:
        if name.strip():
            self.c.execute("UPDATE playlists SET name=?,updated_at=? WHERE id=?", (name.strip(), time.time(), pid))
            self.c.commit()

    def delete_playlist(self, pid: int) -> None:
        self.c.execute("UPDATE playlists SET deleted=1, updated_at=? WHERE id=?", (time.time(), pid))  # tombstone: syncs
        self.c.commit()

    def playlist_tracks(self, pid: int) -> list[Track]:
        q = f"SELECT {_COLS} FROM playlist_tracks pt JOIN tracks t ON t.id=pt.track_id WHERE pt.playlist_id=? ORDER BY pt.position"
        return [_row(r) for r in self.c.execute(q, (pid,))]

    def add_to_playlist(self, pid: int, track: Track) -> None:
        self.remember([track])
        nxt = self.c.execute("SELECT COALESCE(MAX(position),-1)+1 FROM playlist_tracks WHERE playlist_id=?", (pid,)).fetchone()[0]
        self.c.execute("INSERT OR IGNORE INTO playlist_tracks VALUES(?,?,?)", (pid, track.id, nxt))
        self.c.execute("UPDATE playlists SET updated_at=? WHERE id=?", (time.time(), pid))
        self.c.commit()

    def _repack(self, pid: int, ids: list[str]) -> None:
        for i, tid in enumerate(ids):
            self.c.execute("UPDATE playlist_tracks SET position=? WHERE playlist_id=? AND track_id=?", (i, pid, tid))
        self.c.execute("UPDATE playlists SET updated_at=? WHERE id=?", (time.time(), pid))
        self.c.commit()

    def remove_from_playlist(self, pid: int, track_id: str) -> None:
        self.c.execute("DELETE FROM playlist_tracks WHERE playlist_id=? AND track_id=?", (pid, track_id))
        self._repack(pid, [t.id for t in self.playlist_tracks(pid)])

    def move_in_playlist(self, pid: int, src: int, dst: int) -> None:
        ids = [t.id for t in self.playlist_tracks(pid)]
        if src == dst or not (0 <= src < len(ids) and 0 <= dst < len(ids)):
            return
        ids.insert(dst, ids.pop(src))
        self._repack(pid, ids)

    # -- history --------------------------------------------------------------------
    def record_play(self, track_id: str) -> int:
        cur = self.c.execute("INSERT INTO history(track_id,played_at) VALUES(?,?)", (track_id, time.time()))
        self.c.commit()
        return cur.lastrowid

    def finish_play(self, history_id: int, listened: float, completed: bool) -> None:
        """Implicit feedback: how long a play lasted and whether it was (almost) finished."""
        self.c.execute("UPDATE history SET listened=?, completed=? WHERE id=?", (listened, int(completed), history_id))
        self.c.commit()

    def history_rows(self, since: float = 0.0) -> list[tuple]:
        """(track_id, artist, genre, played_at, listened, duration, completed)"""
        return list(self.c.execute(
            "SELECT h.track_id,t.artist,t.genre,h.played_at,h.listened,t.duration,h.completed FROM history h "
            "JOIN tracks t ON t.id=h.track_id WHERE h.played_at>=? ORDER BY h.played_at", (since,)))

    def playlist_members(self) -> list[Track]:
        q = (f"SELECT {_COLS} FROM playlist_tracks pt JOIN tracks t ON t.id=pt.track_id "
             "JOIN playlists p ON p.id=pt.playlist_id WHERE p.deleted=0")
        return [_row(r) for r in self.c.execute(q)]

    def all_tracks(self) -> list[Track]:
        return [_row(r) for r in self.c.execute(f"SELECT {_COLS} FROM tracks t")]

    # -- explicit feedback / recommendation caches ------------------------------------------
    def set_feedback(self, track: Track, value: int) -> None:
        self.remember([track])
        if value == 0:
            self.c.execute("INSERT INTO feedback VALUES(?,?,0,?) ON CONFLICT(track_id) DO UPDATE SET value=0, at=excluded.at",
                           (track.id, track.artist, time.time()))  # value 0 = tombstone, so the removal syncs
        else:
            self.c.execute("INSERT INTO feedback VALUES(?,?,?,?) ON CONFLICT(track_id) DO UPDATE SET value=excluded.value,at=excluded.at",
                           (track.id, track.artist, value, time.time()))
        self.c.commit()

    def feedback(self) -> dict[str, tuple[str, int]]:
        return {r[0]: (r[1], r[2]) for r in self.c.execute("SELECT track_id,artist,value FROM feedback WHERE value!=0")}

    def recent_likes(self, since: float) -> list[Track]:
        """Tracks favorited or 👍'd since `since` (most recent first)."""
        q = (f"SELECT {_COLS} FROM tracks t WHERE t.id IN (SELECT track_id FROM favorites WHERE deleted=0 AND added_at>=? "
             "UNION SELECT track_id FROM feedback WHERE value>0 AND at>=?)")
        return [_row(r) for r in self.c.execute(q, (since, since))]

    def yt_id_for(self, track_id: str) -> str | None:
        r = self.c.execute("SELECT video_id FROM yt_map WHERE track_id=?", (track_id,)).fetchone()
        return r[0] if r else None

    def set_yt_id(self, track_id: str, video_id: str) -> None:
        self.c.execute("INSERT OR REPLACE INTO yt_map VALUES(?,?)", (track_id, video_id))
        self.c.commit()

    def save_discoveries(self, items: list[tuple[Track, str, float]]) -> None:
        import json
        self.c.execute("DELETE FROM reco_cache")
        now = time.time()
        for t, reason, score in items:
            self.c.execute("INSERT OR REPLACE INTO reco_cache VALUES(?,?,?,?,?)", (t.id, json.dumps(t.as_dict()), reason, score, now))
        self.c.commit()

    def load_discoveries(self) -> tuple[list[tuple[Track, str, float]], float]:
        import json
        rows = list(self.c.execute("SELECT data,reason,score,fetched_at FROM reco_cache ORDER BY score DESC"))
        return [(Track(**json.loads(r[0])), r[1], r[2]) for r in rows], (rows[0][3] if rows else 0.0)

    def history(self, limit: int = 200) -> list[Track]:
        q = f"SELECT {_COLS} FROM history h JOIN tracks t ON t.id=h.track_id ORDER BY h.played_at DESC, h.id DESC LIMIT ?"
        return [_row(r) for r in self.c.execute(q, (limit,))]

    def clear_history(self) -> None:
        self.c.execute("DELETE FROM history")
        self.c.commit()

    def recommendations(self, limit: int = 12) -> list[Track]:
        """Library tracks by your most played artists, excluding the 10 most recent plays."""
        top = [r[0] for r in self.c.execute(
            "SELECT t.artist FROM history h JOIN tracks t ON t.id=h.track_id WHERE t.artist!='' "
            "GROUP BY t.artist ORDER BY COUNT(*) DESC LIMIT 5")]
        recent = {r[0] for r in self.c.execute("SELECT track_id FROM history ORDER BY played_at DESC, id DESC LIMIT 10")}
        if top:
            marks = ",".join("?" * len(top))
            rows = self.c.execute(f"SELECT {_COLS} FROM tracks t WHERE source='local' AND artist IN ({marks}) ORDER BY RANDOM()", top)
        else:
            rows = self.c.execute(f"SELECT {_COLS} FROM tracks t WHERE source='local' ORDER BY added_at DESC")
        return [t for t in map(_row, rows) if t.id not in recent][:limit]

    # -- loudness / stats -------------------------------------------------------------
    def gain(self, track_id: str) -> float | None:
        r = self.c.execute("SELECT gain_db FROM gains WHERE track_id=?", (track_id,)).fetchone()
        return r[0] if r else None

    def set_gain(self, track_id: str, gain_db: float) -> None:
        self.c.execute("INSERT INTO gains VALUES(?,?) ON CONFLICT(track_id) DO UPDATE SET gain_db=excluded.gain_db", (track_id, gain_db))
        self.c.commit()

    def play_counts(self) -> dict[str, int]:
        return dict(self.c.execute("SELECT track_id,COUNT(*) FROM history GROUP BY track_id"))

    def completed_since(self, since: float) -> list[Track]:
        """Tracks finished (or listened to for 90 s+) since `since`: the pool radio seeds are drawn from."""
        q = (f"SELECT {_COLS} FROM tracks t WHERE t.id IN (SELECT track_id FROM history WHERE played_at>=? AND (completed=1 OR listened>=90))")
        return [_row(r) for r in self.c.execute(q, (since,))]

    def recent_ids(self, n: int = 10) -> list[str]:
        return [r[0] for r in self.c.execute("SELECT track_id FROM history ORDER BY played_at DESC, id DESC LIMIT ?", (n,))]

    def favorite_ids(self) -> set[str]:
        return {r[0] for r in self.c.execute("SELECT track_id FROM favorites WHERE deleted=0")}

    # -- queue + settings -----------------------------------------------------------
    def save_queue(self, ids: list[str]) -> None:
        self.c.execute("DELETE FROM queue_items")
        self.c.executemany("INSERT INTO queue_items VALUES(?,?)", list(enumerate(ids)))
        self.c.commit()

    def load_queue(self) -> list[Track]:
        q = f"SELECT {_COLS} FROM queue_items qi JOIN tracks t ON t.id=qi.track_id ORDER BY qi.position"
        return [_row(r) for r in self.c.execute(q)]

    def set(self, key: str, value) -> None:
        self.c.execute("INSERT INTO settings VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value", (key, str(value)))
        self.c.commit()

    def get(self, key: str, default: str = "") -> str:
        r = self.c.execute("SELECT value FROM settings WHERE key=?", (key,)).fetchone()
        return r[0] if r else default
