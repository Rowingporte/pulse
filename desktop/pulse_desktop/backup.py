"""One-click backup / restore of library data (favorites, playlists, feedback, history, settings).

Portable JSON ("pulse-backup" v1, same format as the Android app). Local files are matched back to the
current library by artist+title (+duration), so a backup survives a reinstall or a move to another device;
tracks that cannot be matched yet are re-linked automatically the next time you import your music."""
from __future__ import annotations

import json
import sqlite3
import time
import uuid
from dataclasses import dataclass, field
from pathlib import Path

from .db import Database
from .dedupe import norm
from .model import Track

FORMAT, VERSION = "pulse-backup", 1
HISTORY_CAP = 5000
# Desktop settings worth carrying over (never the volatile queue position).
SETTINGS_KEYS = ("volume", "fade", "norm", "prefer_local", "autoplay", "focus_pause", "focus_duck", "lock_pause",
                 "device_pause", "ignore_apps", "shuffle", "repeat")


class BackupError(Exception):
    """User-facing backup/restore failure."""


def track_key(artist: str, title: str) -> str:
    return f"{norm(artist)}|{norm(title)}"


def _tdict(t: Track) -> dict:
    local = t.source == "local"
    return {"id": t.id, "source": t.source, "title": t.title, "artist": t.artist, "album": t.album,
            "durationMs": int(t.duration * 1000), "artwork": "" if local else t.art, "uri": t.uri, "genre": t.genre}


def export_backup(db: Database) -> dict:
    c = db.c
    used: set[str] = set()
    favorites = [{"trackId": r[0], "at": int(r[1] * 1000)} for r in c.execute("SELECT track_id,added_at FROM favorites WHERE deleted=0")]
    used |= {f["trackId"] for f in favorites}
    playlists = []
    for pid, name, created in [(r[0], r[1], r[2]) for r in c.execute("SELECT id,name,updated_at FROM playlists WHERE deleted=0")]:
        ids = [t.id for t in db.playlist_tracks(pid)]
        used |= set(ids)
        playlists.append({"name": name, "createdAt": int(created * 1000), "updatedAt": int(created * 1000), "tracks": ids})
    feedback = [{"trackId": r[0], "artist": r[1], "value": r[2], "at": int(r[3] * 1000)}
                for r in c.execute("SELECT track_id,artist,value,at FROM feedback")]
    used |= {f["trackId"] for f in feedback}
    history = [{"trackId": r[0], "playedAt": int(r[1] * 1000), "listenedMs": int((r[2] or 0) * 1000), "completed": bool(r[3])}
               for r in c.execute("SELECT track_id,played_at,listened,completed FROM history ORDER BY played_at DESC LIMIT ?", (HISTORY_CAP,))]
    used |= {h["trackId"] for h in history}
    tracks = [_tdict(t) for t in db.all_tracks() if t.id in used]
    settings = {k: db.get(k) for k in SETTINGS_KEYS if db.get(k, "") != ""}
    return {"format": FORMAT, "version": VERSION, "app": "desktop", "exportedAt": int(time.time() * 1000), "settings": settings,
            "tracks": tracks, "favorites": favorites, "playlists": playlists, "feedback": feedback, "history": history}


def write_backup(db: Database, path: Path | str) -> Path:
    path = Path(path)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(export_backup(db), ensure_ascii=False, indent=1), encoding="utf-8")
    tmp.replace(path)  # atomic: a crash never leaves a half-written backup
    return path


@dataclass
class Summary:
    favorites: int = 0
    playlists: int = 0
    playlist_tracks: int = 0
    feedback: int = 0
    history: int = 0
    relinked: int = 0
    pending: int = 0
    settings: int = 0
    notes: list[str] = field(default_factory=list)

    def text(self) -> str:
        s = (f"{self.favorites} favori(s), {self.playlists} playlist(s) ({self.playlist_tracks} titres), "
             f"{self.feedback} avis, {self.history} écoute(s), {self.settings} réglage(s) restaurés")
        if self.pending:
            s += f" — {self.pending} titre(s) local(aux) à relier : importe ta musique, ils se relieront automatiquement"
        return s


def parse(raw: str) -> dict:
    try:
        data = json.loads(raw)
    except json.JSONDecodeError as e:
        raise BackupError(f"Fichier illisible (JSON invalide) : {e.msg}")
    if not isinstance(data, dict) or data.get("format") != FORMAT:
        raise BackupError("Ce fichier n'est pas une sauvegarde Pulse")
    if int(data.get("version", 0)) > VERSION:
        raise BackupError("Sauvegarde créée par une version plus récente de Pulse : mets l'application à jour")
    return data


def read_backup(path: Path | str) -> dict:
    try:
        return parse(Path(path).read_text(encoding="utf-8"))
    except OSError as e:
        raise BackupError(f"Lecture impossible : {e}")


def _ms(v, default=0.0) -> float:
    try:
        return float(v) / 1000.0
    except (TypeError, ValueError):
        return default


def resolve_tracks(db: Database, tracks: list[dict], s: Summary | None = None) -> dict[str, str]:
    """Insert the tracks of a backup / sync changeset and return {foreign id -> local id}.

    Local files are matched to the current library by artist+title(+duration); unmatched ones become
    placeholders recorded in `pending_relink` (re-linked at the next import). Runs inside the caller's transaction."""
    c = db.c
    s = s or Summary()
    local_now: dict = {}
    for t in db.local_tracks():
        local_now.setdefault(track_key(t.artist, t.title), []).append(t)
    remap: dict[str, str] = {}
    pending = json_loads(db.get("pending_relink", "[]"))
    known = {t.id for t in db.all_tracks()}
    for t in tracks:
        tid, src = t["id"], t.get("source", "local")
        dur = _ms(t.get("durationMs"))
        if src == "local":
            cands = [x for x in local_now.get(track_key(t.get("artist", ""), t.get("title", "")), [])
                     if not (x.duration and dur and abs(x.duration - dur) > 30)]
            if cands and tid not in known:
                remap[tid] = cands[0].id
                s.relinked += 1
                continue
            if tid not in known:  # file not in the current library yet: keep metadata, relink on next import
                pending.append({"oldId": tid, "key": track_key(t.get("artist", ""), t.get("title", "")), "duration": dur})
                s.pending += 1
        c.execute("INSERT OR IGNORE INTO tracks(id,source,title,artist,album,duration,art,uri,genre,added_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                  (tid, src, t.get("title", ""), t.get("artist", ""), t.get("album", ""), dur, t.get("artwork", ""), t.get("uri", ""),
                   t.get("genre", ""), time.time()))
    c.execute("INSERT INTO settings VALUES('pending_relink',?) ON CONFLICT(key) DO UPDATE SET value=excluded.value", (json.dumps(pending),))
    return remap


def import_backup(db: Database, data: dict) -> Summary:
    """Merge a backup into the database (nothing is deleted). Atomic: all or nothing."""
    s = Summary()
    c = db.c
    try:
        c.execute("BEGIN")
        remap = resolve_tracks(db, data.get("tracks", []), s)
        m = lambda i: remap.get(i, i)  # noqa: E731
        for f in data.get("favorites", []):
            at = _ms(f.get("at"), time.time())
            cur = c.execute("INSERT INTO favorites(track_id,added_at,updated_at,deleted) VALUES(?,?,?,0) "
                            "ON CONFLICT(track_id) DO UPDATE SET deleted=0, updated_at=? WHERE deleted=1", (m(f["trackId"]), at, at, time.time()))
            s.favorites += cur.rowcount
        by_name = {r[1]: r[0] for r in c.execute("SELECT id,name FROM playlists WHERE deleted=0")}
        for p in data.get("playlists", []):
            pid = by_name.get(p["name"])
            if pid is None:
                pid = c.execute("INSERT INTO playlists(name,updated_at,uuid,deleted) VALUES(?,?,?,0)",
                                (p["name"], _ms(p.get("updatedAt"), time.time()), p.get("uuid") or str(uuid.uuid4()))).lastrowid
                by_name[p["name"]] = pid
                s.playlists += 1
            for tid in p.get("tracks", []):
                nxt = c.execute("SELECT COALESCE(MAX(position),-1)+1 FROM playlist_tracks WHERE playlist_id=?", (pid,)).fetchone()[0]
                cur = c.execute("INSERT OR IGNORE INTO playlist_tracks VALUES(?,?,?)", (pid, m(tid), nxt))
                s.playlist_tracks += cur.rowcount
        for fb in data.get("feedback", []):
            old = c.execute("SELECT at FROM feedback WHERE track_id=?", (m(fb["trackId"]),)).fetchone()
            at = _ms(fb.get("at"), time.time())
            if old is None or old[0] < at:
                c.execute("INSERT INTO feedback VALUES(?,?,?,?) ON CONFLICT(track_id) DO UPDATE SET value=excluded.value,at=excluded.at,artist=excluded.artist",
                          (m(fb["trackId"]), fb.get("artist", ""), int(fb.get("value", 0)), at))
                s.feedback += 1
        for h in data.get("history", [])[:HISTORY_CAP]:
            tid, at = m(h["trackId"]), _ms(h.get("playedAt"))
            if c.execute("SELECT 1 FROM history WHERE track_id=? AND ABS(played_at-?)<1", (tid, at)).fetchone() is None:
                c.execute("INSERT INTO history(track_id,played_at,listened,completed) VALUES(?,?,?,?)",
                          (tid, at, _ms(h.get("listenedMs")), int(bool(h.get("completed")))))
                s.history += 1
        for k, v in (data.get("settings") or {}).items():
            if k in SETTINGS_KEYS:
                c.execute("INSERT INTO settings VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value", (k, str(v)))
                s.settings += 1
        c.commit()
    except (KeyError, TypeError, ValueError, sqlite3.Error) as e:
        c.rollback()
        raise BackupError(f"Sauvegarde invalide ou corrompue ({type(e).__name__}: {e}) — rien n'a été modifié")
    return s


def json_loads(raw: str):
    try:
        v = json.loads(raw or "[]")
        return v if isinstance(v, list) else []
    except json.JSONDecodeError:
        return []


_TABLES = (("favorites", "track_id"), ("playlist_tracks", "track_id"), ("history", "track_id"), ("feedback", "track_id"),
           ("queue_items", "track_id"), ("gains", "track_id"), ("yt_map", "track_id"))


def relink_after_import(db: Database, imported: list[Track]) -> int:
    """Newly imported local files take over the references (playlists, favorites, history…) of the
    placeholder tracks restored from a backup. Returns how many placeholders were re-linked."""
    pending = json_loads(db.get("pending_relink", "[]"))
    if not pending or not imported:
        return 0
    by_key: dict[str, list[Track]] = {}
    for t in imported:
        by_key.setdefault(track_key(t.artist, t.title), []).append(t)
    still, done, c = [], 0, db.c
    for p in pending:
        cands = [t for t in by_key.get(p["key"], []) if not (t.duration and p.get("duration") and abs(t.duration - p["duration"]) > 30)]
        if not cands or cands[0].id == p["oldId"]:
            still.append(p)
            continue
        new, old = cands[0].id, p["oldId"]
        for table, col in _TABLES:
            c.execute(f"UPDATE OR IGNORE {table} SET {col}=? WHERE {col}=?", (new, old))
            c.execute(f"DELETE FROM {table} WHERE {col}=?", (old,))
        c.execute("DELETE FROM tracks WHERE id=?", (old,))
        done += 1
    c.execute("INSERT INTO settings VALUES('pending_relink',?) ON CONFLICT(key) DO UPDATE SET value=excluded.value", (json.dumps(still),))
    c.commit()
    return done


def auto_backup(db: Database, directory: Path, every_days: float = 7, keep: int = 5) -> Path | None:
    """Rolling safety copy next to the database, written at most once per `every_days`."""
    directory.mkdir(parents=True, exist_ok=True)
    existing = sorted(directory.glob("pulse-auto-*.json"))
    if existing and time.time() - existing[-1].stat().st_mtime < every_days * 86400:
        return None
    out = write_backup(db, directory / time.strftime("pulse-auto-%Y%m%d-%H%M%S.json"))
    for old in sorted(directory.glob("pulse-auto-*.json"))[:-keep]:
        old.unlink(missing_ok=True)
    return out
