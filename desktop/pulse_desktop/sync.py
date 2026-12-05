"""Two-way sync of favorites, 👍/👎, playlists and history between devices (last-writer-wins per record).

A changeset is plain JSON ("pulse-sync" v1): records carry their own `at` timestamps, removals travel as
tombstones (`deleted` / value 0). Applying a changeset never rewrites the origin timestamp, so exchanging
the same data again is a no-op (no ping-pong). Local files are matched across devices by artist+title
(see backup.resolve_tracks); history is append-only and de-duplicated by (track, play time)."""
from __future__ import annotations

import time
import uuid
from dataclasses import dataclass

from .backup import _ms, resolve_tracks
from .db import Database
from .model import Track

FORMAT, VERSION = "pulse-sync", 1
HISTORY_OVERLAP_MS = 3_600_000  # listen time is filled in after a play starts: re-send the last hour


class SyncError(Exception):
    pass


def device_id(db: Database) -> str:
    did = db.get("device_id")
    if not did:
        did = str(uuid.uuid4())
        db.set("device_id", did)
    return did


def _tdict(t: Track) -> dict:
    return {"id": t.id, "source": t.source, "title": t.title, "artist": t.artist, "album": t.album,
            "durationMs": int(t.duration * 1000), "artwork": "" if t.source == "local" else t.art, "uri": t.uri, "genre": t.genre}


def build_changes(db: Database, since_ms: int) -> dict:
    """Everything changed after `since_ms` (0 = everything)."""
    c = db.c
    since = since_ms / 1000.0
    favs = [{"trackId": r[0], "at": int(r[1] * 1000), "deleted": bool(r[2])}
            for r in c.execute("SELECT track_id,updated_at,deleted FROM favorites WHERE updated_at>?", (since,))]
    fbs = [{"trackId": r[0], "artist": r[1], "value": r[2], "at": int(r[3] * 1000)}
           for r in c.execute("SELECT track_id,artist,value,at FROM feedback WHERE at>?", (since,))]
    lists = []
    for pid, uid, name, upd, deleted in c.execute("SELECT id,uuid,name,updated_at,deleted FROM playlists WHERE updated_at>?", (since,)).fetchall():
        lists.append({"uuid": uid, "name": name, "updatedAt": int(upd * 1000), "deleted": bool(deleted),
                      "tracks": [t.id for t in db.playlist_tracks(pid)]})
    hist = [{"trackId": r[0], "playedAt": int(r[1] * 1000), "listenedMs": int((r[2] or 0) * 1000), "completed": bool(r[3])}
            for r in c.execute("SELECT track_id,played_at,listened,completed FROM history WHERE played_at>? ORDER BY played_at",
                               (max(0.0, since - HISTORY_OVERLAP_MS / 1000.0),))]
    used = {f["trackId"] for f in favs} | {f["trackId"] for f in fbs} | {h["trackId"] for h in hist} | {i for p in lists for i in p["tracks"]}
    tracks = [_tdict(t) for t in db.all_tracks() if t.id in used]
    return {"format": FORMAT, "version": VERSION, "device": device_id(db), "now": int(time.time() * 1000),
            "tracks": tracks, "favorites": favs, "feedback": fbs, "playlists": lists, "history": hist}


@dataclass
class SyncSummary:
    favorites: int = 0
    feedback: int = 0
    playlists: int = 0
    history: int = 0

    @property
    def changed(self) -> bool:
        return bool(self.favorites or self.feedback or self.playlists or self.history)

    def text(self) -> str:
        return f"{self.favorites} favori(s), {self.feedback} avis, {self.playlists} playlist(s), {self.history} écoute(s) synchronisés"


def apply_changes(db: Database, ch: dict) -> SyncSummary:
    """Merge a peer's changeset (all or nothing)."""
    if not isinstance(ch, dict) or ch.get("format") != FORMAT:
        raise SyncError("Changeset invalide")
    if int(ch.get("version", 0)) > VERSION:
        raise SyncError("Version de synchronisation plus récente : mets l'application à jour")
    s, c = SyncSummary(), db.c
    from .backup import Summary
    try:
        c.execute("BEGIN")
        remap = resolve_tracks(db, ch.get("tracks", []), Summary())
        m = lambda i: remap.get(i, i)  # noqa: E731

        for f in ch.get("favorites", []):
            tid, at, dele = m(f["trackId"]), _ms(f.get("at")), 1 if f.get("deleted") else 0
            row = c.execute("SELECT updated_at FROM favorites WHERE track_id=?", (tid,)).fetchone()
            if row is None:
                c.execute("INSERT INTO favorites(track_id,added_at,updated_at,deleted) VALUES(?,?,?,?)", (tid, at, at, dele))
                s.favorites += 1
            elif at > row[0]:
                c.execute("UPDATE favorites SET deleted=?, updated_at=?, added_at=CASE WHEN ?=0 THEN ? ELSE added_at END WHERE track_id=?",
                          (dele, at, dele, at, tid))
                s.favorites += 1

        for fb in ch.get("feedback", []):
            tid, at = m(fb["trackId"]), _ms(fb.get("at"))
            row = c.execute("SELECT at FROM feedback WHERE track_id=?", (tid,)).fetchone()
            if row is None or at > row[0]:
                c.execute("INSERT INTO feedback VALUES(?,?,?,?) ON CONFLICT(track_id) DO UPDATE SET value=excluded.value,at=excluded.at,artist=excluded.artist",
                          (tid, fb.get("artist", ""), int(fb.get("value", 0)), at))
                s.feedback += 1

        for p in ch.get("playlists", []):
            _apply_playlist(db, p, m, s)

        for h in ch.get("history", []):
            tid, at = m(h["trackId"]), _ms(h.get("playedAt"))
            row = c.execute("SELECT id,listened,completed FROM history WHERE track_id=? AND ABS(played_at-?)<1", (tid, at)).fetchone()
            listened, done = _ms(h.get("listenedMs")), int(bool(h.get("completed")))
            if row is None:
                c.execute("INSERT INTO history(track_id,played_at,listened,completed) VALUES(?,?,?,?)", (tid, at, listened, done))
                s.history += 1
            elif listened > (row[1] or 0) or (done and not row[2]):
                c.execute("UPDATE history SET listened=MAX(listened,?), completed=MAX(completed,?) WHERE id=?", (listened, done, row[0]))
        c.commit()
    except (KeyError, TypeError, ValueError) as e:
        c.rollback()
        raise SyncError(f"Changeset corrompu ({type(e).__name__}: {e}) — rien n'a été modifié")
    return s


def _apply_playlist(db: Database, p: dict, m, s: SyncSummary) -> None:
    c = db.c
    uid, name, upd, dele = p["uuid"], p["name"], _ms(p.get("updatedAt")), 1 if p.get("deleted") else 0
    ids = list(dict.fromkeys(m(i) for i in p.get("tracks", [])))  # ordered, de-duplicated
    row = c.execute("SELECT id,updated_at,deleted FROM playlists WHERE uuid=?", (uid,)).fetchone()
    if row is None:
        twin = None if dele else c.execute("SELECT id,updated_at FROM playlists WHERE name=? AND deleted=0 AND uuid!=?", (name, uid)).fetchone()
        if twin:  # same name created independently on both devices: adopt the peer uuid and merge the contents
            pid = twin[0]
            c.execute("UPDATE playlists SET uuid=? WHERE id=?", (uid, pid))
            have = [r[0] for r in c.execute("SELECT track_id FROM playlist_tracks WHERE playlist_id=? ORDER BY position", (pid,))]
            _set_tracks(c, pid, have + [i for i in ids if i not in have])
            c.execute("UPDATE playlists SET updated_at=? WHERE id=?", (time.time(), pid))  # merged result differs from both: send it back
        else:
            pid = c.execute("INSERT INTO playlists(name,updated_at,uuid,deleted) VALUES(?,?,?,?)", (name, upd, uid, dele)).lastrowid
            _set_tracks(c, pid, ids)
        s.playlists += 1
        return
    pid, local_upd, _local_del = row
    if upd > local_upd:  # last writer wins on the whole playlist (name, order, deletion)
        c.execute("UPDATE playlists SET name=?, updated_at=?, deleted=? WHERE id=?", (name, upd, dele, pid))
        _set_tracks(c, pid, ids)
        s.playlists += 1


def _set_tracks(c, pid: int, ids: list[str]) -> None:
    c.execute("DELETE FROM playlist_tracks WHERE playlist_id=?", (pid,))
    for pos, tid in enumerate(ids):
        c.execute("INSERT OR IGNORE INTO playlist_tracks VALUES(?,?,?)", (pid, tid, pos))


# -- peers (paired devices) ------------------------------------------------------------------------
def get_cursor(db: Database, peer_id: str) -> int:
    r = db.c.execute("SELECT cursor FROM peers WHERE device_id=?", (peer_id,)).fetchone()
    return int((r[0] if r else 0) * 1000)


def set_cursor(db: Database, peer_id: str, cursor_ms: int) -> None:
    db.c.execute("UPDATE peers SET cursor=? WHERE device_id=?", (cursor_ms / 1000.0, peer_id))
    db.c.commit()
