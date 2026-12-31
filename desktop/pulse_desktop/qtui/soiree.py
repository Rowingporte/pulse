"""Soirée (party) and multi-speaker output (package C). The speakers are driven from the bottom-bar output popover."""
from __future__ import annotations

import json
import logging
from urllib.parse import quote

from PyQt6.QtCore import QObject, QTimer, pyqtProperty, pyqtSignal, pyqtSlot

from .. import speakers as SP
from . import dialogs
from .models import RowsModel
from .props import prop

log = logging.getLogger(__name__)

DELAY_DEBOUNCE_MS = 500
DEFAULT_VOLUME = 80


class SoireeBridge(QObject):
    changed = pyqtSignal()
    speakersChanged = pyqtSignal()
    ended = pyqtSignal(str, "QVariant")

    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core
        self._running = False
        self._url = ""
        self._title = ""
        self._qr_source = ""
        self._requests = RowsModel(("trackId", "title", "artist", "guest"), self)
        self._speakers = RowsModel(("name", "label", "on", "volume", "delay"), self)
        self._speakers_active = False
        self._speakers_message = ""
        self._saved: dict[str, dict] = {}
        self._options: dict[str, dict] = {}
        self._delay_timers: dict[str, QTimer] = {}
        self._watched = None
        self._multi_wired = None

    running = prop(bool, "_running", changed)
    url = prop(str, "_url", changed)
    title = prop(str, "_title", changed)
    qrSource = prop(str, "_qr_source", changed)
    requests = prop(QObject, "_requests", constant=True)
    speakers = prop(QObject, "_speakers", constant=True)
    speakersActive = prop(bool, "_speakers_active", speakersChanged)
    speakersMessage = prop(str, "_speakers_message", speakersChanged)
    maxDelay = pyqtProperty(int, fget=lambda self: SP.MAX_DELAY_MS, constant=True)

    def _party(self):
        party = self.core.ensure_party()
        if self._watched is not party:
            party.changed.connect(self.refresh)
            self._watched = party
        return party

    @pyqtSlot()
    def refresh(self) -> None:
        party = self.core.party
        running = bool(party is not None and party.running)
        self._running = running
        self._url = party.url if running else ""
        self._title = party.title if running else ""
        self._qr_source = "image://pulse/qr/" + quote(party.url, safe="") if running else ""
        rows = []
        if running:
            for _guest, name, t in party.requests.ordered():
                rows.append({"trackId": t.id, "title": t.title, "artist": t.artist, "guest": name})
        self._requests.set_rows(rows)
        self.changed.emit()

    @pyqtSlot()
    def start(self) -> None:
        party = self._party()
        try:
            party.start()
        except OSError as e:
            self.core.toast(f"Soirée impossible : {e}", 8000)
        self.refresh()

    @pyqtSlot()
    def stop(self) -> None:
        party = self.core.party
        if party is None or not party.running:
            self.refresh()
            return
        title, tracks = party.title, party.tracks()
        party.stop()
        self.refresh()
        if tracks:
            self.ended.emit(title, [t.id for t in tracks])

    @pyqtSlot(str)
    def veto(self, track_id: str) -> None:
        party = self.core.party
        if party is not None and party.running:
            party.veto(track_id)

    @pyqtSlot()
    def copyUrl(self) -> None:
        if self._url:
            dialogs.set_clipboard_text(self._url)
            self.core.toast("Adresse de la soirée copiée", 3000)

    def _multi(self):
        multi = self.core.ensure_multi()
        if self._multi_wired is not multi:
            multi.changed.connect(lambda _on: self._speakers_state())
            self._multi_wired = multi
        return multi

    def _speakers_state(self, message: str | None = None) -> None:
        multi = self.core.multi
        self._speakers_active = bool(multi is not None and multi.active)
        if message is not None:
            self._speakers_message = message
        self.speakersChanged.emit()

    @pyqtSlot()
    def refreshSpeakers(self) -> None:
        multi = self._multi()
        try:
            self._saved = json.loads(self.core.db.get("speakers", "{}"))
        except ValueError:
            self._saved = {}
        if not isinstance(self._saved, dict):
            self._saved = {}
        message = ""
        try:
            outputs = multi.outputs()
        except (OSError, ValueError) as e:
            message = f"Sorties audio introuvables : {e}"
            outputs = []
        self._options = {}
        rows = []
        for name, label in outputs:
            saved = self._saved.get(name, {})
            on = name in multi.loops if multi.active else bool(saved.get("on", False))
            options = {"on": on, "volume": int(saved.get("volume", DEFAULT_VOLUME)), "delay": int(saved.get("delay", 0))}
            self._options[name] = options
            rows.append({"name": name, "label": label, **options})
        self._speakers.set_rows(rows)
        self._speakers_state(message)

    @pyqtSlot(str, bool, int, int)
    def setSpeaker(self, name: str, on: bool, volume: int, delay: int) -> None:
        before = self._options.get(name)
        if before is None:
            return
        options = {"on": bool(on), "volume": max(0, min(100, int(volume))), "delay": max(0, min(SP.MAX_DELAY_MS, int(delay)))}
        self._options[name] = options
        self._saved[name] = dict(options)
        self.core.db.set("speakers", json.dumps(self._saved))
        if options["on"] != before["on"]:
            self._stop_delay_timer(name)
            self._apply(name, reload=True)
        elif options["delay"] != before["delay"]:
            self._delay_timer(name).start()
        elif options["volume"] != before["volume"]:
            self._apply(name, reload=False)

    def _delay_timer(self, name: str) -> QTimer:
        timer = self._delay_timers.get(name)
        if timer is None:
            timer = QTimer(self, singleShot=True, interval=DELAY_DEBOUNCE_MS)
            timer.timeout.connect(lambda n=name: self._apply(n, reload=True))
            self._delay_timers[name] = timer
        return timer

    def _stop_delay_timer(self, name: str) -> None:
        timer = self._delay_timers.get(name)
        if timer is not None:
            timer.stop()

    def _apply(self, name: str, reload: bool) -> None:
        multi = self.core.multi
        options = self._options.get(name)
        if multi is None or not multi.active or options is None:
            return
        try:
            if not options["on"]:
                multi.remove(name)
            elif reload:
                multi.add(name, options["volume"], options["delay"])
            else:
                multi.set_volume(name, options["volume"])
            self._speakers_state("")
        except (OSError, ValueError) as e:
            self._speakers_state(str(e))

    @pyqtSlot()
    def toggleSpeakers(self) -> None:
        multi = self._multi()
        try:
            if multi.active:
                multi.stop()
            else:
                chosen = {n: dict(o) for n, o in self._options.items() if o["on"]}
                if not chosen:
                    self._speakers_state("Coche au moins une sortie")
                    return
                multi.start(chosen)
            self._speakers_state("")
        except (OSError, ValueError) as e:
            self._speakers_state(str(e))
