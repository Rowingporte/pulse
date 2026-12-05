"""Titles kept on disk, downloaded only when the user asks."""
from __future__ import annotations

import hashlib
import urllib.request
from pathlib import Path

from PyQt6.QtCore import QObject, QRunnable, QThreadPool, pyqtSignal

from . import jobs
from .db import default_path
from .model import Track
from .sources import SourceError, audius_stream_url


def folder() -> Path:
    return default_path().parent / "offline"


def _stem(uri: str) -> str:
    return hashlib.sha1(uri.encode()).hexdigest()[:20]


def path_for(uri: str) -> Path | None:
    for p in folder().glob(_stem(uri) + ".*"):
        if p.suffix not in (".part", ".ytdl") and p.stat().st_size > 0:
            return p
    return None


def remove(uri: str) -> None:
    for p in folder().glob(_stem(uri) + ".*"):
        p.unlink(missing_ok=True)


def fetch(uri: str, progress=lambda percent: None) -> Path:
    folder().mkdir(parents=True, exist_ok=True)
    if uri.startswith("audius://"):
        part = folder() / (_stem(uri) + ".part")
        with urllib.request.urlopen(audius_stream_url(uri.removeprefix("audius://")), timeout=30) as r, part.open("wb") as f:
            total, done = int(r.headers.get("Content-Length") or 0), 0
            while chunk := r.read(65536):
                f.write(chunk)
                done += len(chunk)
                if total:
                    progress(done * 100 // total)
        part.rename(part.with_suffix(".mp3"))
    else:
        import yt_dlp
        options = {"quiet": True, "no_warnings": True, "noplaylist": True, "format": "bestaudio/best",
                   "socket_timeout": 20, "noprogress": True, "outtmpl": str(folder() / (_stem(uri) + ".%(ext)s")),
                   "progress_hooks": [lambda d: progress(_percent(d))]}
        with yt_dlp.YoutubeDL(options) as ydl:
            ydl.download([uri])
    found = path_for(uri)
    if not found:
        raise SourceError("Téléchargement vide")
    return found


def _percent(d: dict) -> int:
    total = d.get("total_bytes") or d.get("total_bytes_estimate") or 0
    if total:
        return int(d.get("downloaded_bytes", 0) * 100 / total)
    return int((d.get("fragment_index") or 0) * 100 / (d.get("fragment_count") or 1))


class _Download(QRunnable):
    class _Sig(QObject):
        done = pyqtSignal(str, str)
        progress = pyqtSignal(str, int)

    def __init__(self, track: Track):
        super().__init__()
        self.track, self.sig = track, _Download._Sig()

    def run(self):
        try:
            last = [-5]

            def report(percent: int) -> None:
                if percent >= last[0] + 5:
                    last[0] = percent
                    self.sig.progress.emit(self.track.uri, min(percent, 100))

            report(0)
            fetch(self.track.uri, report)
            self.sig.done.emit(self.track.uri, "")
        except Exception as e:
            self.sig.done.emit(self.track.uri, str(e) or "erreur")


class Downloads(QObject):
    message = pyqtSignal(str)
    changed = pyqtSignal()

    def __init__(self, parent=None):
        super().__init__(parent)
        self.pool = QThreadPool()
        self.pool.setMaxThreadCount(1)
        self.pending: dict[str, Track] = {}
        self.percent: dict[str, int] = {}
        self.done = self.failed = 0

    def add(self, tracks: list[Track]) -> int:
        wanted = [t for t in tracks if t.source != "local" and t.uri not in self.pending and not path_for(t.uri)]
        if not self.pending:
            self.done = self.failed = 0
        for t in wanted:
            self.pending[t.uri] = t
            job = _Download(t)
            job.sig.done.connect(self._finished)
            job.sig.progress.connect(self._progressed)
            jobs.start(job, self.pool)
        self.message.emit(f"⤓ {len(self.pending)} titre(s) à télécharger" if wanted else "Déjà disponible hors connexion")
        self.changed.emit()
        return len(wanted)

    def _progressed(self, uri: str, percent: int) -> None:
        self.percent[uri] = percent
        self.changed.emit()

    def status(self) -> str:
        if not self.pending:
            return ""
        running = [f"{t.title} {self.percent[u]} %" for u, t in self.pending.items() if u in self.percent]
        waiting = [t.title for u, t in self.pending.items() if u not in self.percent]
        text = "⤓ En cours : " + (", ".join(running) or "…")
        if waiting:
            text += f"\nEn attente ({len(waiting)}) : " + ", ".join(waiting[:4]) + ("…" if len(waiting) > 4 else "")
        return text

    def _finished(self, uri: str, error: str) -> None:
        track = self.pending.pop(uri, None)
        self.percent.pop(uri, None)
        title = track.title if track else ""
        self.done += not error
        self.failed += bool(error)
        if self.pending:
            self.message.emit(f"⤓ {self.done} téléchargé(s), {len(self.pending)} restant(s)")
        else:
            tail = f", {self.failed} échec(s) (dernier : {title})" if self.failed else ""
            self.message.emit(f"Hors connexion : {self.done} titre(s) téléchargé(s){tail}")
        self.changed.emit()
