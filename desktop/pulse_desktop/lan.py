"""LAN link for the phone: HTTPS server (self-signed cert, pinned by the phone at pairing), mDNS announcement,
remote control of the player, and two-way sync. Idle cost is ~zero: no polling, the phone connects on demand."""
from __future__ import annotations

import concurrent.futures
import datetime
import hashlib
import hmac
import json
import os
import secrets
import socket
import ssl
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

from PyQt6.QtCore import QObject, pyqtSignal

from . import sync as SY
from .db import Database, default_path
from .model import Track

DEFAULT_PORT = 38777
SERVICE = "_pulse._tcp.local."
PAIR_TTL = 300
MAX_PAIR_ATTEMPTS = 5


# -- certificate ----------------------------------------------------------------------------------------
def ensure_cert(directory: Path) -> tuple[Path, Path, str]:
    """Self-signed EC certificate created once. Returns (cert, key, sha256 fingerprint hex)."""
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    from cryptography.x509.oid import NameOID
    directory.mkdir(parents=True, exist_ok=True)
    cert_p, key_p = directory / "cert.pem", directory / "key.pem"
    if not (cert_p.exists() and key_p.exists()):
        key = ec.generate_private_key(ec.SECP256R1())
        name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "Pulse Desktop")])
        now = datetime.datetime.now(datetime.timezone.utc)
        cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
                .serial_number(x509.random_serial_number()).not_valid_before(now - datetime.timedelta(days=1))
                .not_valid_after(now + datetime.timedelta(days=3650)).sign(key, hashes.SHA256()))
        key_p.write_bytes(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
        os.chmod(key_p, 0o600)
        cert_p.write_bytes(cert.public_bytes(serialization.Encoding.PEM))
    from cryptography.hazmat.primitives.serialization import Encoding
    der = x509.load_pem_x509_certificate(cert_p.read_bytes()).public_bytes(Encoding.DER)
    return cert_p, key_p, hashlib.sha256(der).hexdigest()


def short_fp(fp: str) -> str:
    """Human-comparable form shown on both devices: AB12-CD34-EF56-7890."""
    return "-".join(fp[i:i + 4] for i in range(0, 16, 4)).upper()


def ip_priority(ip: str) -> int:
    """Lower = more likely reachable from a phone on the same Wi-Fi: private LAN ranges first, VPN/CGNAT (Tailscale,
    100.64.0.0/10) last. A PC can be on a hotspot, a USB tether and a VPN at the same time."""
    import ipaddress
    a = ipaddress.ip_address(ip)
    if a in ipaddress.ip_network("100.64.0.0/10"):
        return 3
    if a.is_private:
        return 0 if str(a).startswith(("192.168.", "10.")) else 1
    return 2


def local_ips() -> list[str]:
    ips: list[str] = []
    try:
        import ifaddr
        for ad in ifaddr.get_adapters():
            for ip in ad.ips:
                if ip.is_IPv4 and not str(ip.ip).startswith(("127.", "169.254.")):
                    ips.append(str(ip.ip))
    except Exception:
        try:
            ips.append(socket.gethostbyname(socket.gethostname()))
        except OSError:
            pass
    return sorted(dict.fromkeys(ips), key=ip_priority)


def track_json(t: Track | None) -> dict | None:
    if t is None:
        return None
    art = t.art
    if art and not art.startswith("http"):
        art = f"/art/{t.id}"  # local cover: served by this server (needs auth)
    return {"id": t.id, "source": t.source, "title": t.title, "artist": t.artist, "album": t.album,
            "durationMs": int(t.duration * 1000), "art": art, "uri": t.uri, "genre": t.genre}


def track_from_json(d: dict) -> Track:
    return Track(d["id"], d.get("source", "youtube"), d.get("title", ""), d.get("artist", ""), d.get("album", ""),
                 float(d.get("durationMs", 0)) / 1000.0, d.get("art") or "", d.get("uri", ""), d.get("genre", ""))


class LanServer(QObject):
    paired = pyqtSignal(str)        # device name
    synced = pyqtSignal(object)     # SyncSummary (data changed by a phone)
    remote_command = pyqtSignal(str)
    data_changed = pyqtSignal()     # PC-side change: connected phones are told to sync

    def __init__(self, db: Database, player, parent=None):
        super().__init__(parent)
        self.db, self.player = db, player
        self.dir = default_path().parent / "lan"
        self.port = int(os.environ.get("PULSE_LAN_PORT", DEFAULT_PORT))
        self.fingerprint = ""
        self.running = False
        self._httpd: ThreadingHTTPServer | None = None
        self._thread: threading.Thread | None = None
        self._zc = None
        self._lock = threading.Lock()
        self._state: dict = {}
        self._rev = 0
        self._cond = threading.Condition()
        self._pair_code: str | None = None
        self._pair_until = 0.0
        self._pair_attempts = 0
        self._peers: dict[str, dict] = {}
        self._data_rev = 0
        self.sse_clients = 0  # open /events streams (diagnostics: must be 0 when no remote screen is open)
        self._dev = ""
        self._call.connect(self._run_call)
        self._wire_player()

    # -- main-thread bridge: handlers (worker threads) must never touch the sqlite connection ----------
    _call = pyqtSignal(object)

    def _run_call(self, item):
        fn, fut = item
        try:
            fut.set_result(fn())
        except Exception as e:  # report to the HTTP thread
            fut.set_exception(e)

    def on_main(self, fn, timeout: float = 15.0):
        fut: concurrent.futures.Future = concurrent.futures.Future()
        self._call.emit((fn, fut))
        return fut.result(timeout=timeout)

    # -- lifecycle -------------------------------------------------------------------------------------
    def start(self) -> None:
        if self.running:
            return
        cert, key, self.fingerprint = ensure_cert(self.dir)
        self._dev = SY.device_id(self.db)
        self._reload_peers()
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.minimum_version = ssl.TLSVersion.TLSv1_2
        ctx.load_cert_chain(str(cert), str(key))
        server = self

        class Handler(_Handler):
            srv = server

        for port in (self.port, 0):
            try:
                self._httpd = ThreadingHTTPServer(("0.0.0.0", port), Handler)
                break
            except OSError:
                continue
        if self._httpd is None:
            return
        self._httpd.daemon_threads = True
        self._httpd.socket = ctx.wrap_socket(self._httpd.socket, server_side=True)
        self.port = self._httpd.server_address[1]
        self._thread = threading.Thread(target=self._httpd.serve_forever, daemon=True, name="pulse-lan")
        self._thread.start()
        self.running = True
        threading.Thread(target=self._announce, daemon=True, name="pulse-mdns").start()

    def stop(self) -> None:
        self.running = False
        if self._httpd:
            self._httpd.shutdown()
            self._httpd.server_close()
        self._httpd = None
        self._close_zc()
        with self._cond:
            self._cond.notify_all()

    def _announce(self) -> None:
        announced: list[str] = []
        while self.running:
            addrs = local_ips()
            if addrs != announced:
                self._close_zc()
                announced = addrs if self._register(addrs) else []
            deadline = time.time() + 60
            while self.running and time.time() < deadline:
                with self._cond:
                    self._cond.wait(max(0.1, deadline - time.time()))

    def _register(self, addrs: list[str]) -> bool:
        try:
            from zeroconf import ServiceInfo, Zeroconf
            ips = [socket.inet_aton(i) for i in addrs]
            if not ips:
                return False
            host = socket.gethostname()
            info = ServiceInfo(SERVICE, f"{host}.{SERVICE}", addresses=ips, port=self.port,
                               properties={"id": self._dev, "name": host, "fp": short_fp(self.fingerprint), "ips": ",".join(addrs)})  # the phone tries each: it may be on only one of our networks
            self._zc = Zeroconf()
            self._zc.register_service(info)
            return True
        except Exception:
            return False

    def _close_zc(self) -> None:
        try:
            if self._zc:
                self._zc.close()
        except Exception:
            pass
        self._zc = None

    @property
    def _device_id(self) -> str:
        return self._dev

    def notify_data_changed(self) -> None:
        """Likes/playlists changed on the PC: connected phones see `dataRev` move and sync right away."""
        self._data_rev += 1
        self._refresh_state()

    # -- pairing ---------------------------------------------------------------------------------------
    def start_pairing(self) -> tuple[str, str]:
        """Opens a 5-minute pairing window. Returns (code, short fingerprint to compare on the phone)."""
        self._pair_code = f"{secrets.randbelow(10**6):06d}"
        self._pair_until = time.time() + PAIR_TTL
        self._pair_attempts = 0
        return self._pair_code, short_fp(self.fingerprint)

    def stop_pairing(self) -> None:
        self._pair_code = None

    def _try_pair(self, body: dict) -> dict | None:
        if not self._pair_code or time.time() > self._pair_until or self._pair_attempts >= MAX_PAIR_ATTEMPTS:
            return None
        self._pair_attempts += 1
        if not hmac.compare_digest(str(body.get("code", "")), self._pair_code):
            return None
        did, name = str(body.get("deviceId", ""))[:64], str(body.get("name", "Téléphone"))[:60]
        if not did:
            return None
        token = secrets.token_urlsafe(32)
        self._pair_code = None  # single use
        self.on_main(lambda: self._save_peer(did, name, token))
        self.paired.emit(name)
        return {"token": token, "serverId": self._device_id, "serverName": socket.gethostname(), "fingerprint": self.fingerprint}

    def _save_peer(self, did: str, name: str, token: str) -> None:
        self.db.c.execute("INSERT INTO peers(device_id,name,secret,cursor,last_push,paired_at) VALUES(?,?,?,0,0,?) "
                          "ON CONFLICT(device_id) DO UPDATE SET name=excluded.name, secret=excluded.secret, cursor=0, paired_at=excluded.paired_at",
                          (did, name, hashlib.sha256(token.encode()).hexdigest(), time.time()))
        self.db.c.commit()
        self._reload_peers()

    def _reload_peers(self) -> None:
        self._peers = {r[0]: {"name": r[1], "hash": r[2]} for r in self.db.c.execute("SELECT device_id,name,secret FROM peers")}

    def peers(self) -> list[tuple[str, str]]:
        return [(d, p["name"]) for d, p in self._peers.items()]

    def remove_peer(self, device_id: str) -> None:
        self.db.c.execute("DELETE FROM peers WHERE device_id=?", (device_id,))
        self.db.c.commit()
        self._reload_peers()

    def authenticate(self, device_id: str, bearer: str) -> bool:
        peer = self._peers.get(device_id)
        return bool(peer and bearer and hmac.compare_digest(peer["hash"], hashlib.sha256(bearer.encode()).hexdigest()))

    # -- state for the remote screen --------------------------------------------------------------------
    def _wire_player(self) -> None:
        p = self.player
        p.track_changed.connect(lambda _t: self._refresh_state(full=True))
        p.state_changed.connect(lambda *_a: self._refresh_state())
        p.queue_changed.connect(lambda: self._refresh_state(full=True))
        p.modes_changed.connect(lambda *_a: self._refresh_state())

    def _refresh_state(self, full: bool = False) -> None:
        p = self.player
        q = p.queue
        st = {"track": track_json(q.current), "playing": bool(p._playing), "loading": bool(p._loading),
              "positionMs": int(max(0, p._mp.get_time())), "volume": p.volume, "shuffle": q.shuffle, "repeat": q.repeat,
              "queueIndex": q.index, "queueSize": len(q.tracks), "auto": sorted(i for i, t in enumerate(q.tracks) if t.id in p._auto_ids),
              "dataRev": self._data_rev, "serverTime": int(time.time() * 1000)}
        if q.current and not st["track"]["durationMs"]:
            st["track"]["durationMs"] = int(max(0, p._mp.get_length()))
        with self._lock:
            self._state = st
            self._rev += 1
        with self._cond:
            self._cond.notify_all()

    def state(self) -> tuple[dict, int]:
        if not self._state:
            self.on_main(self._refresh_state)
        with self._lock:
            st = dict(self._state)
            rev = self._rev
        # position is extrapolated cheaply instead of waking the main thread for every request
        if st.get("playing"):
            st["positionMs"] = int(st["positionMs"] + (time.time() * 1000 - st["serverTime"]))
        return st, rev

    def queue_json(self) -> dict:
        def build():
            q = self.player.queue
            return {"index": q.index, "tracks": [track_json(t) for t in q.tracks[:300]], "auto": sorted(i for i, t in enumerate(q.tracks) if t.id in self.player._auto_ids)}
        return self.on_main(build)

    def wait_change(self, rev: int, timeout: float) -> int:
        with self._cond:
            self._cond.wait_for(lambda: self._rev != rev or not self.running, timeout=timeout)
        return self._rev

    # -- commands ------------------------------------------------------------------------------------------
    def do_command(self, body: dict) -> dict:
        cmd = body.get("cmd")

        def run():
            p = self.player
            if cmd == "toggle":
                p.toggle()
            elif cmd == "play":
                p.play()
            elif cmd == "pause":
                p.pause()
            elif cmd == "next":
                p.next()
            elif cmd == "prev":
                p.prev()
            elif cmd == "stop":
                p.stop()
            elif cmd == "seek":
                p.seek_seconds(float(body.get("positionMs", 0)) / 1000.0)
            elif cmd == "volume":
                p.set_volume(int(body.get("value", 50)))
            elif cmd == "shuffle":
                p.set_shuffle(bool(body.get("value")))
            elif cmd == "repeat":
                p.queue.repeat = int(body.get("value", 0)) % 3
                p._save_modes()
            elif cmd == "jump":
                p.jump(int(body.get("index", 0)))
            elif cmd == "remove":
                p.remove(int(body.get("index", -1)))
            elif cmd == "like":
                t = p.queue.current
                if t:
                    self.db.toggle_favorite(t)
                    self.notify_data_changed()
            else:
                return {"ok": False, "error": "commande inconnue"}
            self._refresh_state(full=True)
            self.remote_command.emit(str(cmd))
            return {"ok": True}
        return self.on_main(run)

    def do_play(self, body: dict) -> dict:
        tracks = [track_from_json(t) for t in body.get("tracks", [])][:500]

        def run():
            if not tracks:
                return {"ok": False, "error": "aucun titre"}
            self.player.play_tracks(tracks, int(body.get("index", 0)), shuffle=body.get("shuffle"))
            self.remote_command.emit("play")
            return {"ok": True}
        return self.on_main(run)

    def do_enqueue(self, body: dict) -> dict:
        t = track_from_json(body["track"])
        return self.on_main(lambda: (self.player.add(t, bool(body.get("next"))), {"ok": True})[1])

    # -- sync ------------------------------------------------------------------------------------------------
    def do_sync(self, peer_id: str, body: dict) -> dict:
        def run():
            summary = SY.apply_changes(self.db, body["changes"])
            cursor = int(body.get("cursor", 0))
            out = SY.build_changes(self.db, cursor)
            SY.set_cursor(self.db, peer_id, out["now"])
            return summary, out
        summary, out = self.on_main(run)
        if summary.changed:
            self.synced.emit(summary)
        return {"ok": True, "changes": out, "now": out["now"], "applied": summary.text()}

    def art_path(self, track_id: str) -> Path | None:
        def find():
            t = self.db.c.execute("SELECT art FROM tracks WHERE id=?", (track_id,)).fetchone()
            return t[0] if t else ""
        art = self.on_main(find)
        if art and not art.startswith("http") and Path(art).is_file() and str(default_path().parent) in str(Path(art).resolve()):
            return Path(art)  # only covers extracted into our own data directory
        return None


class _Handler(BaseHTTPRequestHandler):
    srv: LanServer
    protocol_version = "HTTP/1.1"
    server_version = "Pulse"

    def log_message(self, *a):  # quiet
        pass

    # -- helpers ----------------------------------------------------------------------------------------
    def _json(self, obj, code=200):
        raw = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def _body(self) -> dict:
        n = int(self.headers.get("Content-Length") or 0)
        if n > 8_000_000:
            raise ValueError("corps trop gros")
        return json.loads(self.rfile.read(n) or b"{}")

    def _auth(self) -> str | None:
        did = self.headers.get("X-Pulse-Device", "")
        bearer = (self.headers.get("Authorization") or "").removeprefix("Bearer ").strip()
        if self.srv.authenticate(did, bearer):
            return did
        self._json({"ok": False, "error": "non autorisé"}, 401)
        return None

    # -- routes -----------------------------------------------------------------------------------------
    def do_GET(self):
        url = urlparse(self.path)
        try:
            if url.path == "/hello":
                return self._json({"app": "pulse-desktop", "name": socket.gethostname(), "fp": short_fp(self.srv.fingerprint), "v": 1})
            did = self._auth()
            if did is None:
                return
            if url.path == "/state":
                st, rev = self.srv.state()
                return self._json({**st, "rev": rev})
            if url.path == "/queue":
                return self._json(self.srv.queue_json())
            if url.path.startswith("/art/"):
                p = self.srv.art_path(url.path[5:])
                if not p:
                    return self._json({"ok": False}, 404)
                data = p.read_bytes()
                self.send_response(200)
                self.send_header("Content-Type", "image/jpeg")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                return self.wfile.write(data)
            if url.path == "/events":
                return self._events(parse_qs(url.query))
            self._json({"ok": False, "error": "inconnu"}, 404)
        except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
            pass
        except Exception as e:
            self._safe_error(e)

    def do_POST(self):
        url = urlparse(self.path)
        try:
            if url.path == "/pair":
                res = self.srv._try_pair(self._body())
                return self._json(res or {"ok": False, "error": "code invalide ou expiré"}, 200 if res else 403)
            did = self._auth()
            if did is None:
                return
            body = self._body()
            if url.path == "/cmd":
                return self._json(self.srv.do_command(body))
            if url.path == "/play":
                return self._json(self.srv.do_play(body))
            if url.path == "/enqueue":
                return self._json(self.srv.do_enqueue(body))
            if url.path == "/sync":
                return self._json(self.srv.do_sync(did, body))
            if url.path == "/unpair":
                self.srv.on_main(lambda: self.srv.remove_peer(did))
                return self._json({"ok": True})
            self._json({"ok": False, "error": "inconnu"}, 404)
        except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
            pass
        except SY.SyncError as e:
            self._json({"ok": False, "error": str(e)}, 400)
        except Exception as e:
            self._safe_error(e)

    def _safe_error(self, e):
        try:
            self._json({"ok": False, "error": f"{type(e).__name__}: {e}"}, 500)
        except Exception:
            pass

    def _events(self, qs):
        """Server-Sent Events: state pushes while the phone's remote screen is open (1 line per change, 1 s position tick)."""
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True
        rev = -1
        last_data = 0
        deadline = time.time() + 3600  # the phone reconnects; never hold a socket forever
        self.srv.sse_clients += 1
        try:
            self._stream(rev, last_data, deadline)
        finally:
            self.srv.sse_clients -= 1

    def _stream(self, rev, last_data, deadline):
        while self.srv.running and time.time() < deadline:
            st, cur = self.srv.state()
            if cur != rev or (st.get("playing") and time.time() - last_data >= 1.0):
                rev = cur
                last_data = time.time()
                self.wfile.write(b"data: " + json.dumps({**st, "rev": cur}, ensure_ascii=False).encode() + b"\n\n")
                self.wfile.flush()
            else:
                self.srv.wait_change(rev, 1.0)
                if time.time() - last_data > 15:  # keep-alive comment so dead peers are detected
                    self.wfile.write(b": ping\n\n")
                    self.wfile.flush()
                    last_data = time.time()
