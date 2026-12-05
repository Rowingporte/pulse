from __future__ import annotations

import concurrent.futures
import html
import io
import ipaddress
import json
import secrets
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

from PyQt6.QtCore import QObject, Qt, QTimer, pyqtSignal
from PyQt6.QtGui import QPixmap
from PyQt6.QtWidgets import (QApplication, QDialog, QFileDialog, QHBoxLayout, QLabel, QListWidget, QListWidgetItem,
                             QPushButton, QVBoxLayout)

from .lan import local_ips
from .model import Track
from .sources import SourceError, youtube_radio, youtube_search

MAX_PENDING_PER_GUEST = 5
MAX_BODY = 4096
SEARCH_GAP_S = 1.5
LINK_SIZE = 50
FILL_AHEAD = 3


class Requests:
    def __init__(self):
        self.pending: list[tuple[str, str, Track]] = []
        self.served: dict[str, int] = {}

    def add(self, guest: str, name: str, track: Track) -> str:
        if any(t.id == track.id for _g, _n, t in self.pending):
            return "Déjà dans la file"
        if sum(1 for g, _n, _t in self.pending if g == guest) >= MAX_PENDING_PER_GUEST:
            return f"Tu as déjà {MAX_PENDING_PER_GUEST} titres en attente"
        self.pending.append((guest, name, track))
        return ""

    def ordered(self) -> list[tuple[str, str, Track]]:
        turns: dict[str, int] = {}
        ranked = []
        for position, item in enumerate(self.pending):
            guest = item[0]
            turn = turns.get(guest, 0)
            turns[guest] = turn + 1
            ranked.append((turn, self.served.get(guest, 0), position, item))
        return [r[3] for r in sorted(ranked, key=lambda r: r[:3])]

    def played(self, track_id: str) -> None:
        for item in list(self.pending):
            if item[2].id == track_id:
                self.pending.remove(item)
                self.served[item[0]] = self.served.get(item[0], 0) + 1

    def remove(self, track_id: str) -> None:
        self.pending = [p for p in self.pending if p[2].id != track_id]


def youtube_links(tracks: list[Track]) -> list[str]:
    ids = [t.video_id for t in tracks if t.source == "youtube"]
    return ["https://www.youtube.com/watch_videos?video_ids=" + ",".join(ids[i:i + LINK_SIZE]) for i in range(0, len(ids), LINK_SIZE)]


def share_text(title: str, tracks: list[Track]) -> str:
    lines = [title, ""]
    for number, t in enumerate(tracks, 1):
        link = f"  {t.uri}" if t.uri.startswith("http") else ""
        lines.append(f"{number}. {t.title} — {t.artist}{link}")
    links = youtube_links(tracks)
    if links:
        lines += ["", "Tout écouter sur YouTube :", *links]
    return "\n".join(lines)


def share_html(title: str, tracks: list[Track]) -> str:
    rows = []
    for t in tracks:
        label = html.escape(f"{t.title} — {t.artist}")
        rows.append(f'<li><a href="{html.escape(t.uri)}">{label}</a></li>' if t.uri.startswith("http") else f"<li>{label}</li>")
    links = "".join(f'<p><a class="all" href="{html.escape(u)}">▶ Tout écouter sur YouTube</a></p>' for u in youtube_links(tracks))
    return (f'<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">'
            f"<title>{html.escape(title)}</title><style>body{{font:16px system-ui;background:#0B0B12;color:#F4F4F8;margin:24px}}"
            f"a{{color:#B69CFF}}li{{margin:10px 0}}</style><h1>{html.escape(title)}</h1>{links}<ol>{''.join(rows)}</ol>")


PAGE = """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Pulse · Soirée</title>
<style>
body{font:16px system-ui;background:#0B0B12;color:#F4F4F8;margin:0;padding:16px}
input{width:100%;box-sizing:border-box;font:inherit;padding:12px;border-radius:12px;border:1px solid #333;background:#1E1E2D;color:inherit;margin:6px 0}
button{font:inherit;border:0;border-radius:12px;padding:10px 14px;background:#8B5CF6;color:#fff}
li{display:flex;gap:10px;align-items:center;justify-content:space-between;padding:8px 0;border-bottom:1px solid #222}
ul{list-style:none;padding:0}small{color:#A3A3B8;display:block}#msg{color:#B69CFF;min-height:1.4em}
</style>
<h2>🎉 Ajoute ta musique</h2>
<input id="name" placeholder="Ton prénom" maxlength="20">
<input id="q" placeholder="Titre ou artiste" enterkeyhint="search">
<button id="go">Chercher</button>
<p id="msg"></p><ul id="results"></ul><h3>En cours</h3><ul id="now"></ul><h3>À venir</h3><ul id="queue"></ul>
<script>
const $=id=>document.getElementById(id), base=location.pathname.replace(/\\/$/,'');
let me=''; try{me=localStorage.me||'';$('name').value=localStorage.name||''}catch(e){}
if(!me){me=Math.random().toString(36).slice(2,10);try{localStorage.me=me}catch(e){}}
function row(title,sub,button){const li=document.createElement('li'),d=document.createElement('div'),s=document.createElement('small');
d.textContent=title;s.textContent=sub;d.appendChild(s);li.appendChild(d);if(button)li.appendChild(button);return li}
async function search(){const q=$('q').value.trim();if(!q)return;$('msg').textContent='Recherche…';
const r=await (await fetch(base+'/api/search?q='+encodeURIComponent(q))).json();$('msg').textContent=r.error||'';
$('results').replaceChildren(...(r.tracks||[]).map(t=>{const b=document.createElement('button');b.textContent='Ajouter';
b.onclick=async()=>{const name=$('name').value.trim()||'Invité';try{localStorage.name=name}catch(e){}
const a=await (await fetch(base+'/api/add',{method:'POST',body:JSON.stringify({id:t.id,me:me,name:name})})).json();
$('msg').textContent=a.error||'Ajouté !';if(!a.error){$('results').replaceChildren();$('q').value=''}refresh()};
return row(t.title,t.artist,b)}))}
async function refresh(){try{const s=await (await fetch(base+'/api/state')).json();
$('now').replaceChildren(...(s.now?[row(s.now.title,s.now.artist)]:[]));
$('queue').replaceChildren(...s.queue.map(x=>row(x.title,x.artist+' · '+x.by)))}catch(e){$('msg').textContent='La soirée est terminée ou le Wi-Fi a changé.'}}
$('go').onclick=search;$('q').onkeydown=e=>{if(e.key==='Enter')search()};refresh();setInterval(refresh,5000);
</script>"""


class PartyServer(QObject):
    changed = pyqtSignal()
    _call = pyqtSignal(object)

    def __init__(self, db, player, parent=None, search=youtube_search, radio=None, mix=youtube_radio):
        super().__init__(parent)
        self.db, self.player, self.search = db, player, search
        self.radio, self.mix = radio, mix
        self._mixes: dict[str, list[Track]] = {}
        self._heard: set[str] = set()
        self._idle = False
        self.requests = Requests()
        self.playlist_id: int | None = None
        self.title = ""
        self.url = ""
        self.token = ""
        self._httpd: ThreadingHTTPServer | None = None
        self._found: dict[str, Track] = {}
        self._last_search: dict[str, float] = {}
        self._slots = threading.Semaphore(2)
        self._lock = threading.Lock()
        self._call.connect(lambda fn: fn())

    @property
    def running(self) -> bool:
        return self._httpd is not None

    def start(self, host: str | None = None) -> None:
        if self.running:
            return
        if host is None:
            private = [ip for ip in local_ips() if ipaddress.ip_address(ip).is_private]
            if not private:
                raise OSError("Aucun réseau Wi-Fi ou local détecté")
            host = private[0]
        self.token = secrets.token_urlsafe(6)
        self._httpd = ThreadingHTTPServer((host, 0), self._handler())
        self._httpd.daemon_threads = True
        threading.Thread(target=self._httpd.serve_forever, daemon=True).start()
        self.url = f"http://{host}:{self._httpd.server_address[1]}/{self.token}"
        self.requests = Requests()
        self.title = time.strftime("Soirée du %d/%m à %Hh%M")
        self.playlist_id = self.db.create_playlist(self.title)
        if self.player.queue.shuffle:
            self.player.set_shuffle(False)
        self.player.clear_upcoming()
        self._mixes, self._heard, self._idle = {}, set(), self.player.queue.current is None
        if self.radio:
            self.radio.party = self
        self.player.track_changed.connect(self._on_track)
        self.changed.emit()

    def stop(self) -> None:
        if not self.running:
            return
        httpd, self._httpd = self._httpd, None
        httpd.shutdown()
        httpd.server_close()
        self.player.track_changed.disconnect(self._on_track)
        if self.radio:
            self.radio.party = None
        self._found.clear()
        if not self.tracks():
            self.db.delete_playlist(self.playlist_id)
            self.playlist_id = None
        self.changed.emit()

    def tracks(self) -> list[Track]:
        return self.db.playlist_tracks(self.playlist_id) if self.playlist_id else []

    def veto(self, track_id: str) -> None:
        self.requests.remove(track_id)
        queue = self.player.queue
        for i in range(len(queue.tracks) - 1, -1, -1):
            if i != queue.index and queue.tracks[i].id == track_id:
                self.player.remove(i)
        self.changed.emit()

    def request(self, guest: str, name: str, track_id: str) -> str:
        track = self._found.get(track_id)
        if track is None:
            return "Refais la recherche"
        error = self.requests.add(guest, name, track)
        if not error:
            self.db.remember([track])
            self._place()
            self._load_mix(track)
            if self._idle:
                self._idle = False
                self.player.next()
            self.changed.emit()
        return error

    def _on_track(self, track) -> None:
        if track is None or self.playlist_id is None:
            return
        self.db.add_to_playlist(self.playlist_id, track)
        self._heard.add(track.id)
        self._idle = False
        self.requests.played(track.id)
        QTimer.singleShot(0, self._place)
        self.changed.emit()

    def fill(self, urgent: bool = False) -> None:
        if not self.running:
            return
        queue = self.player.queue
        missing = FILL_AHEAD - self.player.remaining()
        picks = self._related(missing) if missing > 0 else []
        if picks:
            self.player.extend(picks, auto=True)
        if urgent and self.player.remaining() == 0:
            self._idle = True

    def reshuffle(self) -> None:
        self._heard.update(t.id for t in self.player.clear_upcoming())
        self._place()
        self.fill()

    def _related(self, count: int) -> list[Track]:
        taken = self._heard | {t.id for t in self.player.queue.tracks} | set(self._mixes)
        mixes = [list(m) for m in reversed(self._mixes.values())]
        picks: list[Track] = []
        for rank in range(max((len(m) for m in mixes), default=0)):
            for mix in mixes:
                if len(picks) < count and rank < len(mix) and mix[rank].id not in taken:
                    picks.append(mix[rank])
                    taken.add(mix[rank].id)
        return picks

    def _load_mix(self, track: Track) -> None:
        if track.source != "youtube" or track.id in self._mixes:
            return
        token = self.token

        def load():
            try:
                found = self.mix(track.video_id)
            except SourceError:
                return
            self._call.emit(lambda: self._store_mix(token, track.id, found))
        threading.Thread(target=load, daemon=True).start()

    def _store_mix(self, token: str, track_id: str, found: list[Track]) -> None:
        if token != self.token or not self.running:
            return
        self._mixes[track_id] = found
        self.fill()

    def _place(self) -> None:
        if not self.running:
            return
        wanted = [t for _g, _n, t in self.requests.ordered()]
        if not wanted:
            return
        queue = self.player.queue
        if queue.current is None:
            self.player.play_tracks(wanted, 0, shuffle=False)
            return
        ids = {t.id for t in wanted}
        queue.remove_many({i for i, t in enumerate(queue.tracks) if t.id in ids and i != queue.index})
        for t in reversed([t for t in wanted if t.id != queue.current.id]):
            self.player.add(t, next_=True)

    def _on_main(self, fn):
        future: concurrent.futures.Future = concurrent.futures.Future()

        def run():
            try:
                future.set_result(fn())
            except Exception as e:
                future.set_exception(e)
        self._call.emit(run)
        return future.result(timeout=10)

    def _search(self, client: str, query: str) -> dict:
        with self._lock:
            if time.monotonic() - self._last_search.get(client, -SEARCH_GAP_S) < SEARCH_GAP_S:
                return {"error": "Doucement, réessaie dans une seconde"}
            self._last_search[client] = time.monotonic()
        if not self._slots.acquire(timeout=8):
            return {"error": "Trop de recherches en même temps"}
        try:
            found = self.search(query[:100])[:12]
        except SourceError as e:
            return {"error": str(e)}
        finally:
            self._slots.release()
        for t in found:
            self._found[t.id] = t
        return {"tracks": [{"id": t.id, "title": t.title, "artist": t.artist} for t in found]}

    def _state(self) -> dict:
        current = self.player.queue.current
        now = {"title": current.title, "artist": current.artist} if current else None
        return {"now": now, "queue": [{"title": t.title, "artist": t.artist, "by": n} for _g, n, t in self.requests.ordered()]}

    def _handler(self):
        server = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def _send(self, code: int, body: bytes, kind: str):
                self.send_response(code)
                self.send_header("Content-Type", kind)
                self.send_header("Content-Length", str(len(body)))
                self.send_header("Cache-Control", "no-store")
                self.end_headers()
                self.wfile.write(body)

            def _json(self, data: dict, code: int = 200):
                self._send(code, json.dumps(data).encode(), "application/json")

            def _route(self) -> str | None:
                path = urlsplit(self.path).path
                prefix = "/" + server.token
                if path == prefix or path.startswith(prefix + "/"):
                    return path[len(prefix):].strip("/")
                self._json({"error": "introuvable"}, 404)
                return None

            def do_GET(self):
                route = self._route()
                if route is None:
                    return
                if route == "":
                    self._send(200, PAGE.encode(), "text/html; charset=utf-8")
                elif route == "api/state":
                    self._json(server._on_main(server._state))
                elif route == "api/search":
                    query = parse_qs(urlsplit(self.path).query).get("q", [""])[0].strip()
                    self._json(server._search(self.client_address[0], query) if query else {"tracks": []})
                else:
                    self._json({"error": "introuvable"}, 404)

            def do_POST(self):
                route = self._route()
                if route is None:
                    return
                try:
                    size = int(self.headers.get("Content-Length", "0"))
                    if route != "api/add" or not 0 < size <= MAX_BODY:
                        raise ValueError
                    data = json.loads(self.rfile.read(size))
                    guest = f"{self.client_address[0]}"
                    name = str(data.get("name", "")).strip()[:20] or "Invité"
                    track_id = str(data["id"])
                except (ValueError, KeyError, TypeError, AttributeError):
                    self._json({"error": "demande invalide"}, 400)
                    return
                self._json({"error": server._on_main(lambda: server.request(guest, name, track_id))})

        return Handler


def share_dialog(parent, title: str, tracks: list[Track]) -> QDialog:
    dialog = QDialog(parent)
    dialog.setWindowTitle(f"Partager « {title} »")
    dialog.setMinimumSize(520, 420)
    layout = QVBoxLayout(dialog)
    layout.addWidget(QLabel(f"{len(tracks)} titres", objectName="muted"))
    listing = QListWidget()
    for t in tracks:
        listing.addItem(f"{t.title} — {t.artist}")
    layout.addWidget(listing, 1)
    done = QLabel("", objectName="muted")
    copy = QPushButton("📋 Copier la liste et les liens", objectName="primary")
    link = QPushButton("▶ Copier le lien YouTube")
    save = QPushButton("⤓ Enregistrer en page web…")

    def copied(text: str, message: str):
        QApplication.clipboard().setText(text)
        done.setText(message)

    def save_page():
        path, _ = QFileDialog.getSaveFileName(dialog, "Enregistrer", title.replace("/", "-") + ".html", "Page web (*.html)")
        if path:
            with open(path, "w", encoding="utf-8") as f:
                f.write(share_html(title, tracks))
            done.setText("Page enregistrée : envoie ce fichier à tes potes")

    copy.clicked.connect(lambda: copied(share_text(title, tracks), "Copié : colle-le dans ton message"))
    link.clicked.connect(lambda: copied("\n".join(youtube_links(tracks)), "Lien copié"))
    link.setEnabled(bool(youtube_links(tracks)))
    save.clicked.connect(save_page)
    row = QHBoxLayout()
    for b in (copy, link, save):
        row.addWidget(b)
    layout.addLayout(row)
    layout.addWidget(done)
    return dialog


class PartyDialog(QDialog):
    def __init__(self, server: PartyServer, parent=None):
        super().__init__(parent)
        self.server = server
        self.setWindowTitle(server.title)
        self.setMinimumSize(460, 620)
        import segno
        png = io.BytesIO()
        segno.make(server.url, error="m").save(png, kind="png", scale=7, border=3)
        code = QPixmap()
        code.loadFromData(png.getvalue())
        image = QLabel()
        image.setPixmap(code)
        image.setAlignment(Qt.AlignmentFlag.AlignCenter)
        layout = QVBoxLayout(self)
        layout.addWidget(QLabel("Scannez pour ajouter vos titres", objectName="h1"), alignment=Qt.AlignmentFlag.AlignCenter)
        layout.addWidget(image)
        address = QLabel(f"Même Wi-Fi que ce PC · {server.url}", objectName="muted")
        address.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
        address.setWordWrap(True)
        layout.addWidget(address)
        self.listing = QListWidget()
        layout.addWidget(self.listing, 1)
        veto = QPushButton("✕ Retirer le titre choisi")
        end = QPushButton("Terminer la soirée", objectName="primary")
        veto.clicked.connect(self._veto)
        end.clicked.connect(self._end)
        row = QHBoxLayout()
        row.addWidget(veto)
        row.addStretch(1)
        row.addWidget(end)
        layout.addLayout(row)
        server.changed.connect(self.refresh)
        self.refresh()

    def refresh(self):
        self.listing.clear()
        for _guest, name, t in self.server.requests.ordered():
            item = QListWidgetItem(f"{t.title} — {t.artist}   ({name})")
            item.setData(Qt.ItemDataRole.UserRole, t.id)
            self.listing.addItem(item)

    def _veto(self):
        item = self.listing.currentItem()
        if item:
            self.server.veto(item.data(Qt.ItemDataRole.UserRole))

    def _end(self):
        title, tracks = self.server.title, self.server.tracks()
        self.server.stop()
        self.accept()
        if tracks:
            share_dialog(self.parent(), title, tracks).open()
