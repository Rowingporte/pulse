"""Loopback-only HTTP endpoint for the Chrome extension ("add this YouTube video to Pulse favourites").

Safety: bound to 127.0.0.1, and only requests whose Origin is a browser-extension origin are accepted
(a web page cannot forge Origin, so no site can push favourites through the user's browser)."""
from __future__ import annotations

import json
import os
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from PyQt6.QtCore import QObject, pyqtSignal

from .model import Track

DEFAULT_PORT = 47831
MAX_BODY = 16 * 1024


def track_from_ext(d: dict) -> Track:
    vid = str(d.get("videoId", ""))
    if not (6 <= len(vid) <= 16 and vid.replace("-", "").replace("_", "").isalnum()):
        raise ValueError("bad videoId")
    artist = str(d.get("artist", ""))[:200].removesuffix(" - Topic")
    title = str(d.get("title", ""))[:300] or "?"
    art = f"https://i.ytimg.com/vi/{vid}/mqdefault.jpg"
    return Track(Track.youtube_id(vid), "youtube", title, artist, "", float(d.get("duration") or 0), art,
                 f"https://www.youtube.com/watch?v={vid}")


class ExtBridge(QObject):
    _call = pyqtSignal(object)
    added = pyqtSignal(object, bool)  # Track, now_favourite

    def __init__(self, db, parent=None):
        super().__init__(parent)
        self.db = db
        self.port = int(os.environ.get("PULSE_EXT_PORT", DEFAULT_PORT))
        self._httpd: ThreadingHTTPServer | None = None
        self._call.connect(lambda item: item())

    def start(self) -> bool:
        bridge = self

        class H(BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def _send(self, code, obj):
                b = json.dumps(obj).encode()
                self.send_response(code)
                origin = self.headers.get("Origin", "")
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(b)))
                self.send_header("Access-Control-Allow-Origin", origin)
                self.end_headers()
                self.wfile.write(b)

            def _ok_origin(self):
                o = self.headers.get("Origin", "")
                return o.startswith(("chrome-extension://", "moz-extension://"))

            def do_OPTIONS(self):
                if not self._ok_origin():
                    return self._send(403, {"error": "forbidden"})
                self.send_response(204)
                self.send_header("Access-Control-Allow-Origin", self.headers["Origin"])
                self.send_header("Access-Control-Allow-Methods", "GET, POST")
                self.send_header("Access-Control-Allow-Headers", "Content-Type")
                self.end_headers()

            def do_GET(self):
                if not self._ok_origin():
                    return self._send(403, {"error": "forbidden"})
                if self.path.startswith("/ping"):
                    return self._send(200, {"ok": True, "app": "pulse-desktop"})
                if self.path.startswith("/fav/"):
                    vid = self.path[5:].split("?")[0]
                    return self._send(200, {"favourite": bridge.is_fav(Track.youtube_id(vid))})
                self._send(404, {"error": "not found"})

            def do_POST(self):
                if not self._ok_origin():
                    return self._send(403, {"error": "forbidden"})
                try:
                    n = int(self.headers.get("Content-Length", 0))
                    if n > MAX_BODY:
                        return self._send(413, {"error": "too large"})
                    d = json.loads(self.rfile.read(n) or b"{}")
                    if self.path != "/fav":
                        return self._send(404, {"error": "not found"})
                    t = track_from_ext(d)
                    return self._send(200, {"favourite": bridge.set_fav(t, bool(d.get("favourite", True)))})
                except (ValueError, KeyError) as e:
                    return self._send(400, {"error": str(e)})
                except Exception:
                    return self._send(500, {"error": "internal"})

        try:
            self._httpd = ThreadingHTTPServer(("127.0.0.1", self.port), H)
        except OSError:
            return False  # port busy (second instance): extension just reports "Pulse not running"
        self.port = self._httpd.server_address[1]
        threading.Thread(target=self._httpd.serve_forever, daemon=True).start()
        return True

    def stop(self):
        if self._httpd:
            self._httpd.shutdown()
            self._httpd.server_close()
            self._httpd = None

    # sqlite connection belongs to the main thread: hop over
    def _on_main(self, fn):
        import concurrent.futures
        fut: concurrent.futures.Future = concurrent.futures.Future()

        def run():
            try:
                fut.set_result(fn())
            except Exception as e:
                fut.set_exception(e)
        self._call.emit(run)
        return fut.result(timeout=10)

    def is_fav(self, track_id: str) -> bool:
        return self._on_main(lambda: self.db.is_favorite(track_id))

    def set_fav(self, t: Track, want: bool) -> bool:
        def run():
            if self.db.is_favorite(t.id) != want:
                self.db.toggle_favorite(t)
                self.added.emit(t, want)
            return want
        return self._on_main(run)
