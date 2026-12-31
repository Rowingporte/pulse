"""AppCore: owns the engine objects and the shared actions, wired exactly like the old MainWindow."""
from __future__ import annotations

import logging
from urllib.parse import urlsplit

import vlc
from PyQt6.QtCore import QObject, QTimer, pyqtProperty, pyqtSignal, pyqtSlot

from .. import IS_WINDOWS, offline
from .. import backup as BK
from .. import recognize
from .. import sources as S
from ..autoplay import AutoRadio
from ..db import Database, default_path
from ..extbridge import ExtBridge
from ..lan import LanServer
from ..model import Track
from ..player import Player
from . import dialogs
from .actions import Actions
from .covers import CoverStore
from .models import FlowModel, PlaylistsModel, QueueModel
from .nav import Nav
from .player_bridge import PlayerBridge
from .theme import ThemeBridge

LAN_DEFAULT = "0"
WARM_FAVOURITES_AFTER_MS = 20000
NOW_PLAYING_AFTER_MS = 300
log = logging.getLogger(__name__)


def _bridge_class():
    if IS_WINDOWS:
        from ..nobridge import Bridge
    else:
        from ..dbusbridge import Bridge
    return Bridge


class AppCore(QObject):
    toastRequested = pyqtSignal(str, int)
    favoritesChanged = pyqtSignal()
    playlistsChanged = pyqtSignal()
    dataChanged = pyqtSignal()
    downloadsChanged = pyqtSignal()
    raiseRequested = pyqtSignal()
    phoneChanged = pyqtSignal()

    def __init__(self, db: Database, parent=None):
        super().__init__(parent)
        self.db = db
        self.party = None
        self.multi = None
        self.focus = None
        self.outputs = None
        self._phone_peers: list[tuple[str, str]] = []
        self.player = Player(db, self)
        self.covers = CoverStore(self)
        self._nav = Nav(lambda: self.player.queue.current is not None, self)
        self.player.error.connect(lambda m: self.toast(m, 6000))
        self.player.notice.connect(lambda m: self.toast(m, 8000))
        self.downloads = offline.Downloads(self)
        self.downloads.message.connect(lambda m: self.toast(m, 8000))
        self.downloads.changed.connect(self.downloadsChanged.emit)
        self._wire_system()
        self.radio = AutoRadio(self.db, self.player, parent=self)
        self.radio.changed.connect(lambda m: self.toast(m, 6000))
        self._player_bridge = PlayerBridge(self, self)
        self._queue = QueueModel(self.player, self)
        self._flow = FlowModel(self.player, self)
        self._playlists = PlaylistsModel(self, self)
        self._actions = Actions(self, self)
        self._theme = ThemeBridge(self, self)
        self.player.track_changed.connect(self._on_track)
        self.bridges: dict[str, QObject] = {}

    def _on_track(self, t) -> None:
        if t is None:
            self._nav.closeNowPlaying()

    def _wire_system(self) -> None:
        p = self.player
        if not IS_WINDOWS:
            from ..devices import OutputWatcher
            from ..focus import FocusMonitor
            self.focus = FocusMonitor(self._focus_settings, self)
            self.focus.changed.connect(self._on_focus)
            self.focus.start()
            self.outputs = OutputWatcher(self)
            self.outputs.lost.connect(lambda _n: self._flag("device_pause") and p.hold("device", "🎧 Sortie casque/Bluetooth perdue : pause"))
            self.outputs.back.connect(lambda _n: p.release("device", "🎧 Sortie retrouvée : reprise"))
            self.outputs.start()
        self.mpris = _bridge_class()(self)
        self._wire_mpris(self.mpris)
        self.mpris.start()
        self.lan = LanServer(self.db, self.player, self)
        self.lan.synced.connect(self._on_phone_sync)
        self.lan.paired.connect(self._on_paired)
        self.lan.remote_command.connect(self._on_remote_command)
        if self.db.get("lan_enabled", LAN_DEFAULT) == "1":
            self.lan.start()
        self.ext = ExtBridge(self.db, self)
        self.ext.added.connect(self._on_ext_fav)
        self.ext.start()
        self._refresh_peers()

    def _wire_mpris(self, b) -> None:
        p = self.player
        b.play.connect(p.play)
        b.pause.connect(p.pause)
        b.play_pause.connect(p.toggle)
        b.stop.connect(p.stop)
        b.next.connect(self.smart_next)
        b.previous.connect(p.prev)
        b.seek.connect(lambda us: p.seek_seconds(max(0, p._mp.get_time() / 1000 + us / 1e6)))
        b.set_position.connect(lambda us: p.seek_seconds(us / 1e6))
        b.set_volume.connect(lambda v: self._player_bridge.volume_from_remote(v))
        b.raise_window.connect(self.raiseRequested.emit)
        b.locked.connect(self._on_lock)
        p.track_changed.connect(lambda _t: self._push_mpris())
        p.state_changed.connect(lambda *_a: self._push_mpris())
        p.position.connect(lambda pos, _d: self.mpris.set_pos(int(pos * 1e6)))

    def start(self) -> None:
        try:
            BK.auto_backup(self.db, default_path().parent / "backups")
        except Exception as e:
            log.warning("sauvegarde automatique impossible : %s", e)
        self.player.restore()
        self.later(WARM_FAVOURITES_AFTER_MS, self._warm_favourites)
        self.later(NOW_PLAYING_AFTER_MS, self._open_now_playing_at_start)

    def later(self, ms: int, fn) -> QTimer:
        timer = QTimer(self, singleShot=True, interval=ms)
        timer.timeout.connect(fn)
        timer.timeout.connect(timer.deleteLater)
        timer.start()
        return timer

    def _open_now_playing_at_start(self) -> None:
        if self.player.queue.current is not None and not self._nav.nowPlayingOpen and self._nav.kind == "home" and not self._nav.canGoBack:
            self._nav.openNowPlaying()

    def attach(self, name: str, bridge: QObject) -> None:
        self.bridges[name] = bridge
        setattr(self, name, bridge)

    @property
    def nav(self) -> Nav:
        return self._nav

    @property
    def player_bridge(self) -> PlayerBridge:
        return self._player_bridge

    @property
    def queue_model(self) -> QueueModel:
        return self._queue

    @property
    def flow(self) -> FlowModel:
        return self._flow

    @property
    def playlists(self) -> PlaylistsModel:
        return self._playlists

    @property
    def actions(self) -> Actions:
        return self._actions

    @property
    def theme(self) -> ThemeBridge:
        return self._theme

    @property
    def recognize_available(self) -> bool:
        return not IS_WINDOWS and recognize.available()

    @property
    def speakers_available(self) -> bool:
        return not IS_WINDOWS

    @property
    def phone_paired(self) -> bool:
        return bool(self._phone_peers)

    @property
    def phone_tooltip(self) -> str:
        names = ", ".join(name for _id, name in self._phone_peers)
        if not names:
            return "Aucun téléphone lié"
        state = "liaison active" if self.lan.running else "liaison désactivée"
        return f"Téléphone lié : {names} ({state})"

    def refresh_phone(self) -> None:
        self._refresh_peers()

    def _refresh_peers(self) -> None:
        try:
            peers = list(self.lan.peers())
        except Exception as e:
            log.warning("appareils liés illisibles : %s", e)
            peers = []
        self._phone_peers = peers
        self.phoneChanged.emit()

    def toast(self, text: str, ms: int = 4000) -> None:
        if text:
            self.toastRequested.emit(text, int(ms))

    def notify_previous_crash(self, path: str) -> None:
        self.toast(f"⚠ Un plantage précédent a été enregistré : {path}", 15000)

    def _flag(self, key: str, default: str = "1") -> bool:
        return self.db.get(key, default) == "1"

    def _focus_settings(self):
        ignore = {x.strip() for x in self.db.get("ignore_apps", "").split(",") if x.strip()}
        return self._flag("focus_pause"), self._flag("focus_duck"), ignore

    def _on_focus(self, action: str, app: str) -> None:
        from ..focus import DUCK, PAUSE
        p = self.player
        if action == PAUSE:
            p.set_duck(False)
            p.hold("audio", f"⏸ Pause auto : {app} joue du son")
        elif action == DUCK:
            p.release("audio")
            p.set_duck(True)
            self.toast(f"🔉 Volume réduit pendant « {app} »", 5000)
        else:
            p.set_duck(False)
            p.release("audio", "▶ Reprise : l'autre son s'est arrêté")

    def _on_lock(self, locked: bool) -> None:
        if not self._flag("lock_pause"):
            return
        if locked:
            self.player.hold("lock", "🔒 Session verrouillée : pause")
        else:
            self.player.release("lock", "🔓 Session déverrouillée : reprise")

    def _push_mpris(self) -> None:
        p, t = self.player, self.player.queue.current
        status = "Playing" if p._playing else ("Paused" if t and (p._mp.get_state() == vlc.State.Paused or p.held) else "Stopped")
        meta = {}
        if t:
            art = t.art if t.art.startswith("http") else (f"file://{t.art}" if t.art else "")
            meta = {"id": t.id, "title": t.title, "artist": t.artist, "album": t.album, "length_us": int(t.duration * 1e6), "art": art}
        q = p.queue
        self.mpris.update(status, meta, int(max(0, p._mp.get_time()) * 1000), p.volume / 100, bool(q.tracks), bool(q.tracks))

    def _on_paired(self, name: str) -> None:
        self.toast(f"☎ {name} est maintenant lié à ce PC", 8000)
        self._refresh_peers()

    def _on_phone_sync(self, summary) -> None:
        self.playlistsChanged.emit()
        self.favoritesChanged.emit()
        self.dataChanged.emit()
        self.toast("☎ Synchronisé avec le téléphone : " + summary.text(), 6000)

    def _on_remote_command(self, cmd: str) -> None:
        if cmd == "like":
            current = self.player.queue.current
            if current is not None:
                self._match_feedback_to_favourite(current)
            self.favoritesChanged.emit()

    def _on_ext_fav(self, t: Track, liked: bool) -> None:
        self._match_feedback_to_favourite(t)
        self.lan.notify_data_changed()
        self.toast(("♥ Ajouté aux favoris : " if liked else "Retiré des favoris : ") + t.title, 5000)
        if liked:
            self.radio.refresh_upcoming(t, "∞ Radio : j'ajuste la suite d'après ton like")
        self.favoritesChanged.emit()

    def _warm_favourites(self) -> None:
        for t in self.db.favorites()[:60]:
            if t.source != "local":
                S.WARMER.want(t.uri, 6)

    def _match_feedback_to_favourite(self, t: Track) -> bool:
        """One ♥ = favourite + feedback +1, whichever surface (UI, phone, extension) toggled it."""
        liked = self.db.is_favorite(t.id)
        feedback = self.db.feedback().get(t.id, ("", 0))[1]
        if liked and feedback <= 0:
            self.db.set_feedback(t, 1)
        elif not liked and feedback > 0:
            self.db.set_feedback(t, 0)
        return liked

    def toggle_fav(self, t: Track) -> bool:
        self.db.toggle_favorite(t)
        liked = self._match_feedback_to_favourite(t)
        self.lan.notify_data_changed()
        if liked:
            self.radio.refresh_upcoming(t, "∞ Radio : j'ajuste la suite d'après ton like")
        self.favoritesChanged.emit()
        return liked

    def feedback(self, t: Track, value: int) -> None:
        self.db.set_feedback(t, value)
        self.lan.notify_data_changed()
        if value > 0:
            self.radio.refresh_upcoming(t, "∞ Radio : j'ajuste la suite d'après ton 👍")
        elif value < 0:
            cur = self.player.queue.current
            self.radio.refresh_upcoming(None, "∞ Radio : noté, j'évite ce genre de titres")
            if cur and cur.id == t.id:
                self.player.next()
        self.toast({1: "👍 Noté : plus de titres comme ça", -1: "👎 Noté : ce titre/artiste sera évité", 0: "Avis retiré"}[max(-1, min(1, value))], 4000)
        self.dataChanged.emit()

    def download(self, tracks: list[Track]) -> None:
        remote = [t for t in tracks if t.source != "local"]
        if not remote:
            self.toast("Ce titre est déjà sur l'ordinateur", 4000)
            return
        self.db.remember(remote)
        self.downloads.add(remote)

    def delete_downloads(self, tracks: list[Track]) -> None:
        for t in tracks:
            offline.remove(t.uri)
        self.toast(f"{len(tracks)} téléchargement(s) supprimé(s)", 4000)
        self.downloadsChanged.emit()

    def add_to_playlist(self, pid: int, t: Track) -> None:
        self.db.add_to_playlist(pid, t)
        self.playlistsChanged.emit()
        self.toast("Ajouté à la playlist", 3000)

    def new_playlist(self, name: str, then: Track | None = None) -> int | None:
        if not name or not name.strip():
            return None
        pid = self.db.create_playlist(name.strip())
        if then is not None:
            self.db.add_to_playlist(pid, then)
        self.playlistsChanged.emit()
        return pid

    def rename_playlist(self, pid: int, name: str) -> None:
        if not name or not name.strip():
            return
        self.db.rename_playlist(pid, name)
        self.playlistsChanged.emit()

    def delete_playlist(self, pid: int) -> bool:
        if self.party is not None and self.party.running and self.party.playlist_id == pid:
            self.toast("Termine la soirée avant de supprimer sa playlist", 6000)
            return False
        viewing = (self._nav.kind, self._nav._arg) == ("playlist", pid)
        self.db.delete_playlist(pid)
        if viewing:
            self._nav.go("home")
        self._nav.forget("playlist", pid)
        self.playlistsChanged.emit()
        return True

    def play(self, tracks: list[Track], row: int, single: bool = False) -> None:
        if not tracks or not 0 <= row < len(tracks):
            return
        if single:
            self.player.play_tracks([tracks[row]], 0)
        else:
            self.player.play_tracks(tracks, row)

    def smart_next(self) -> None:
        self.radio.ensure_next()
        self.player.next()

    def search_online(self, text: str) -> None:
        if not text or not text.strip():
            return
        self._nav.go("search")
        self.search.run(text, "Tout")

    def filter_here(self, text: str) -> None:
        self.library.setFilter(text)

    def ensure_party(self):
        if self.party is None:
            from ..party import PartyServer
            self.party = PartyServer(self.db, self.player, self, radio=self.radio)
            self.party.changed.connect(self.playlistsChanged.emit)
        return self.party

    def ensure_multi(self):
        if self.multi is None:
            from ..speakers import SINK, MultiOutput
            self.multi = MultiOutput(self)
            self.multi.changed.connect(lambda on: self.player.set_output(SINK if on else ""))
        return self.multi

    def paste_link(self) -> bool:
        text = dialogs.clipboard_text().strip()
        if not is_pasted_link(text):
            return False
        self.search_online(text)
        return True

    def shutdown(self) -> None:
        steps = [("position", self.player.save_position), ("lecteur", self.player.stop), ("téléphone", self.lan.stop),
                 ("extension", self.ext.stop)]
        if self.party is not None:
            steps.append(("soirée", self.party.stop))
        if self.multi is not None:
            steps.append(("enceintes", self.multi.stop))
        if self.focus is not None:
            steps.append(("pause auto", self._stop_focus))
        if self.outputs is not None:
            steps.append(("sorties audio", self.outputs.stop))
        for name, step in steps:
            try:
                step()
            except Exception as e:
                log.warning("arrêt (%s) : %s", name, e)


    def release_system(self) -> None:
        """After shutdown() when this core is abandoned (QML failed to load): frees the D-Bus name and stops polling outputs."""
        steps = [("MPRIS", getattr(self.mpris, "stop_bridge", None))]
        if self.outputs is not None:
            steps.append(("sorties audio", getattr(self.outputs, "stop", None)))
        for name, step in steps:
            if step is None:
                continue
            try:
                step()
            except Exception as e:
                log.warning("libération (%s) : %s", name, e)

    def _stop_focus(self) -> None:
        subscriber = getattr(self.focus, "_sub", None)
        if subscriber is not None:
            try:
                subscriber.finished.disconnect()
            except TypeError:
                pass
        self.focus.stop()
        if subscriber is not None:
            subscriber.waitForFinished(1000)


def is_pasted_link(text: str) -> bool:
    parsed = urlsplit(text)
    return parsed.scheme in ("http", "https") and bool(parsed.netloc) and not any(ch.isspace() for ch in text)


class PulseContext(QObject):
    """The `pulse` object seen by QML: engine-free properties and slots over one AppCore."""
    toastRequested = pyqtSignal(str, int)
    favoritesChanged = pyqtSignal()
    playlistsChanged = pyqtSignal()
    dataChanged = pyqtSignal()
    downloadsChanged = pyqtSignal()
    raiseRequested = pyqtSignal()
    phoneChanged = pyqtSignal()

    def __init__(self, core: AppCore, parent=None):
        super().__init__(parent)
        self.core = core
        for name in ("toastRequested", "favoritesChanged", "playlistsChanged", "dataChanged", "downloadsChanged", "raiseRequested",
                     "phoneChanged"):
            getattr(core, name).connect(getattr(self, name).emit)

    player = pyqtProperty(QObject, fget=lambda self: self.core.player_bridge, constant=True)
    queue = pyqtProperty(QObject, fget=lambda self: self.core.queue_model, constant=True)
    flow = pyqtProperty(QObject, fget=lambda self: self.core.flow, constant=True)
    playlists = pyqtProperty(QObject, fget=lambda self: self.core.playlists, constant=True)
    nav = pyqtProperty(QObject, fget=lambda self: self.core.nav, constant=True)
    actions = pyqtProperty(QObject, fget=lambda self: self.core.actions, constant=True)
    theme = pyqtProperty(QObject, fget=lambda self: self.core.theme, constant=True)
    home = pyqtProperty(QObject, fget=lambda self: self.core.bridges["home"], constant=True)
    search = pyqtProperty(QObject, fget=lambda self: self.core.bridges["search"], constant=True)
    library = pyqtProperty(QObject, fget=lambda self: self.core.bridges["library"], constant=True)
    settings = pyqtProperty(QObject, fget=lambda self: self.core.bridges["settings"], constant=True)
    soiree = pyqtProperty(QObject, fget=lambda self: self.core.bridges["soiree"], constant=True)
    pairing = pyqtProperty(QObject, fget=lambda self: self.core.bridges["pairing"], constant=True)
    recognition = pyqtProperty(QObject, fget=lambda self: self.core.bridges["recognition"], constant=True)
    share = pyqtProperty(QObject, fget=lambda self: self.core.bridges["share"], constant=True)
    onboarding = pyqtProperty(QObject, fget=lambda self: self.core.bridges["onboarding"], constant=True)
    updates = pyqtProperty(QObject, fget=lambda self: self.core.bridges["updates"], constant=True)
    isWindows = pyqtProperty(bool, fget=lambda self: IS_WINDOWS, constant=True)
    recognizeAvailable = pyqtProperty(bool, fget=lambda self: self.core.recognize_available, constant=True)
    speakersAvailable = pyqtProperty(bool, fget=lambda self: self.core.speakers_available, constant=True)
    phonePaired = pyqtProperty(bool, fget=lambda self: self.core.phone_paired, notify=phoneChanged)
    phoneTooltip = pyqtProperty(str, fget=lambda self: self.core.phone_tooltip, notify=phoneChanged)

    @pyqtSlot(result=bool)
    def pasteLink(self) -> bool:
        return self.core.paste_link()

    @pyqtSlot(str)
    def searchOnline(self, text: str) -> None:
        self.core.search_online(text)

    @pyqtSlot(str, result=int)
    def newPlaylist(self, name: str) -> int:
        pid = self.core.new_playlist(name)
        return -1 if pid is None else pid

    @pyqtSlot(int, str)
    def renamePlaylist(self, pid: int, name: str) -> None:
        self.core.rename_playlist(pid, name)

    @pyqtSlot(int, result=bool)
    def deletePlaylist(self, pid: int) -> bool:
        return self.core.delete_playlist(pid)

    @pyqtSlot(int, result=bool)
    def canDeletePlaylist(self, pid: int) -> bool:
        party = self.core.party
        if party is not None and party.running and party.playlist_id == pid:
            self.core.toast("Termine la soirée avant de supprimer sa playlist", 6000)
            return False
        return True

    @pyqtSlot(int)
    def downloadPlaylist(self, pid: int) -> None:
        self.core.download(self.core.db.playlist_tracks(pid))

    @pyqtSlot()
    def refreshDiscoveries(self) -> None:
        self.core.bridges["home"].refreshDiscoveries(True)

    @pyqtSlot()
    def refreshPhone(self) -> None:
        self.core.refresh_phone()
