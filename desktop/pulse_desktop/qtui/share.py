"""Playlist sharing (package C): copy the list and links, save a small web page."""
from __future__ import annotations

from PyQt6.QtCore import QObject, pyqtSignal, pyqtSlot

from .. import party as P
from . import dialogs
from .props import prop

PAGE_FILTER = "Page web (*.html)"


class ShareBridge(QObject):
    changed = pyqtSignal()

    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core
        self._title = ""
        self._count = 0
        self._lines: list[str] = []
        self._has_links = False
        self._message = ""
        self._tracks = []

    title = prop(str, "_title", changed)
    count = prop(int, "_count", changed)
    lines = prop(list, "_lines", changed)
    hasLinks = prop(bool, "_has_links", changed)
    message = prop(str, "_message", changed)

    def _set(self, title: str, tracks) -> None:
        self._title = title
        self._tracks = list(tracks)
        self._count = len(self._tracks)
        self._lines = [f"{t.title} — {t.artist}" for t in self._tracks]
        self._has_links = bool(P.youtube_links(self._tracks))
        self._message = ""
        self.changed.emit()

    @pyqtSlot(int)
    def prepare(self, pid: int) -> None:
        db = self.core.db
        name = next((n for i, n, _c in db.playlists() if i == pid), "Playlist")
        self._set(name, db.playlist_tracks(pid))

    @pyqtSlot(str, "QVariant")
    def prepareTracks(self, title: str, ids) -> None:
        wanted = [str(i) for i in (ids or [])]
        known = {t.id: t for t in self.core.db.tracks_by_ids(wanted)}
        self._set(title, [known[i] for i in wanted if i in known])

    def _say(self, text: str) -> None:
        self._message = text
        self.changed.emit()

    @pyqtSlot()
    def copyText(self) -> None:
        dialogs.set_clipboard_text(P.share_text(self._title, self._tracks))
        self._say("Copié : colle-le dans ton message")

    @pyqtSlot()
    def copyLinks(self) -> None:
        links = P.youtube_links(self._tracks)
        if not links:
            return
        dialogs.set_clipboard_text("\n".join(links))
        self._say("Lien copié")

    @pyqtSlot()
    def savePage(self) -> None:
        path = dialogs.save_file("Enregistrer", self._title.replace("/", "-") + ".html", PAGE_FILTER)
        if not path:
            return
        try:
            with open(path, "w", encoding="utf-8") as f:
                f.write(P.share_html(self._title, self._tracks))
        except OSError as e:
            self._say(f"Écriture impossible : {e}")
            return
        self._say("Page enregistrée : envoie ce fichier à tes potes")
