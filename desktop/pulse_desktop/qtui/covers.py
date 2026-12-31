"""Cover images for QML: one main-thread store (network, disk cache, LRU of scaled images) behind async image providers."""
from __future__ import annotations

import io
import itertools
import threading
import time
from collections import OrderedDict, deque
from functools import partial
from urllib.parse import quote, unquote

from PyQt6.QtCore import QObject, QRunnable, QSize, Qt, QThreadPool, QTimer, QUrl, pyqtSignal
from PyQt6.QtGui import QColor, QImage, QPainter, QPainterPath
from PyQt6.QtNetwork import QNetworkAccessManager, QNetworkDiskCache, QNetworkReply, QNetworkRequest
from PyQt6.QtQuick import QQuickAsyncImageProvider, QQuickImageResponse, QQuickTextureFactory

from .. import ASSETS
from ..db import default_path
from .tasks import emit_safely

MAX_IN_FLIGHT = 6
RETRY_AFTER = 15.0
ABORT_AFTER_MS = 10000
TRANSFER_TIMEOUT_MS = 15000
DISK_CACHE_BYTES = 200 * 1024 * 1024
MEMORY_BUDGET_BYTES = 60 * 1024 * 1024
MAX_SIZE = 2048
BLUR_SIZE = 48
SQUARE_SUFFIX = "sq"
HIGH_RES_MIN_SIZE = 256
HIGH_RES_MARK = "#hd"
YOUTUBE_HIGH_RES = ("maxresdefault", "sddefault", "hqdefault", "mqdefault")
YOUTUBE_LETTERBOXED = {"sddefault", "hqdefault"}


def _youtube_folder(src: str) -> str | None:
    parsed = QUrl(src)
    if parsed.host() == "i.ytimg.com" and parsed.path().startswith("/vi/"):
        return f"https://i.ytimg.com{parsed.path().rsplit('/', 1)[0]}"
    return None


def fetch_key(src: str, size: int) -> str:
    """Large YouTube covers get their own key so they are fetched at the best resolution available."""
    if size >= HIGH_RES_MIN_SIZE and not src.endswith(HIGH_RES_MARK) and _youtube_folder(src) is not None:
        return src + HIGH_RES_MARK
    return src


def youtube_variant(key: str, attempt: int = 0) -> str:
    if key.endswith(HIGH_RES_MARK):
        return YOUTUBE_HIGH_RES[min(attempt, len(YOUTUBE_HIGH_RES) - 1)]
    return "mqdefault"


def request_url(key: str, attempt: int = 0) -> str:
    src = key.removesuffix(HIGH_RES_MARK)
    folder = _youtube_folder(src)
    if folder is None:
        return src
    return f"{folder}/{youtube_variant(key, attempt)}.jpg"


def without_letterbox(img: QImage) -> QImage:
    content_height = round(img.width() * 9 / 16)
    if img.isNull() or content_height >= img.height():
        return img
    return img.copy(0, (img.height() - content_height) // 2, img.width(), content_height)


def cover_url(src: str, size: int, round_corners: bool = True) -> str:
    suffix = "" if round_corners else SQUARE_SUFFIX
    return f"image://cover/{int(size)}{suffix}/{quote(src, safe='')}" if src else ""


def square(img: QImage, side: int) -> QImage:
    if img.isNull():
        return img
    scaled = img.scaled(side, side, Qt.AspectRatioMode.KeepAspectRatioByExpanding, Qt.TransformationMode.SmoothTransformation)
    return scaled.copy((scaled.width() - side) // 2, (scaled.height() - side) // 2, side, side)


def corner_radius(side: int) -> int:
    return max(3, min(22, round(side * 0.06)))


def rounded(img: QImage, radius: int) -> QImage:
    if img.isNull() or radius <= 0:
        return img
    out = QImage(img.size(), QImage.Format.Format_ARGB32_Premultiplied)
    out.fill(Qt.GlobalColor.transparent)
    painter = QPainter(out)
    painter.setRenderHint(QPainter.RenderHint.Antialiasing)
    path = QPainterPath()
    path.addRoundedRect(0, 0, img.width(), img.height(), radius, radius)
    painter.setClipPath(path)
    painter.drawImage(0, 0, img)
    painter.end()
    return out


def blurred(img: QImage, side: int = BLUR_SIZE) -> QImage:
    if img.isNull():
        return img
    small = img.scaled(24, 24, Qt.AspectRatioMode.IgnoreAspectRatio, Qt.TransformationMode.SmoothTransformation)
    tiny = small.scaled(6, 6, Qt.AspectRatioMode.IgnoreAspectRatio, Qt.TransformationMode.SmoothTransformation)
    return tiny.scaled(side, side, Qt.AspectRatioMode.IgnoreAspectRatio, Qt.TransformationMode.SmoothTransformation)


class _Decode(QRunnable):
    class _Sig(QObject):
        done = pyqtSignal(str, object)

    def __init__(self, src: str, sizes: set[tuple[int, bool]], data: bytes | None, letterboxed: bool = False):
        super().__init__()
        self.src, self.sizes, self.data, self.sig = src, set(sizes), data, _Decode._Sig()
        self.letterboxed = letterboxed

    def run(self):
        img = QImage()
        if self.data is None:
            img.load(self.src)
        else:
            img.loadFromData(self.data)
        if self.letterboxed:
            img = without_letterbox(img)
        result = {}
        if not img.isNull():
            native = max(1, min(img.width(), img.height()))
            for size, round_corners in self.sizes:
                side = square(img, size if size < HIGH_RES_MIN_SIZE else min(size, native))
                result[(size, round_corners)] = rounded(side, corner_radius(size)) if round_corners else side
        emit_safely(self.sig, "done", self.src, result)


class CoverStore(QObject):
    ready = pyqtSignal(str)

    def __init__(self, parent=None, pool: QThreadPool | None = None):
        super().__init__(parent)
        self.net = QNetworkAccessManager(self)
        cache_dir = default_path().parent / "covers-cache"
        cache_dir.mkdir(parents=True, exist_ok=True)
        disk = QNetworkDiskCache(self)
        disk.setCacheDirectory(str(cache_dir))
        disk.setMaximumCacheSize(DISK_CACHE_BYTES)
        self.net.setCache(disk)
        self.pool = pool or QThreadPool.globalInstance()
        self.images: OrderedDict[tuple[str, int, bool], QImage] = OrderedDict()
        self.bytes = 0
        self.waiting: dict[str, dict[int, tuple[tuple[int, bool], object]]] = {}
        self.ticket_src: dict[int, str] = {}
        self.pending: deque[str] = deque()
        self.urgent: deque[str] = deque()
        self.loading: set[str] = set()
        self.decoding: set[str] = set()
        self.replies: dict[str, object] = {}
        self.failed: dict[str, float] = {}
        self.attempts: dict[str, int] = {}
        self.in_flight = 0
        self._tickets = itertools.count(1)
        self._jobs: set = set()
        self._pump_timer = QTimer(self, singleShot=True, interval=0, timeout=self._pump)

    def cached(self, src: str, size: int, round_corners: bool = True) -> QImage | None:
        key = (fetch_key(src, size), size, round_corners)
        img = self.images.get(key)
        if img is not None:
            self.images.move_to_end(key)
        return img

    def _remember(self, src: str, variant: tuple[int, bool], img: QImage) -> None:
        key = (src, *variant)
        if key in self.images:
            self.bytes -= self.images[key].sizeInBytes()
        self.images[key] = img
        self.bytes += img.sizeInBytes()
        while self.bytes > MEMORY_BUDGET_BYTES and len(self.images) > 1:
            _k, old = self.images.popitem(last=False)
            self.bytes -= old.sizeInBytes()

    def request(self, src: str, size: int, callback, urgent: bool = False, round_corners: bool = True) -> int:
        """Calls callback(QImage) once (a null image when there is none); returns a ticket for cancel()."""
        size = max(1, min(MAX_SIZE, int(size)))
        ticket = next(self._tickets)
        if not src:
            callback(QImage())
            return ticket
        src = fetch_key(src, size)
        hit = self.cached(src, size, round_corners)
        if hit is not None:
            callback(hit)
            return ticket
        remote = src.startswith(("http://", "https://"))
        if remote and time.time() - self.failed.get(src, 0.0) < RETRY_AFTER:
            callback(QImage())
            return ticket
        self.waiting.setdefault(src, {})[ticket] = ((size, round_corners), callback)
        self.ticket_src[ticket] = src
        if not remote:
            self._decode(src, None)
        elif src in self.loading or src in self.decoding:
            pass
        elif urgent:
            if src in self.pending:
                self.pending.remove(src)
            if src not in self.urgent:
                self.urgent.append(src)
            self._pump_timer.start()
        elif src not in self.pending and src not in self.urgent:
            self.pending.append(src)
            self._pump_timer.start()
        return ticket

    def cancel(self, ticket: int) -> None:
        src = self.ticket_src.pop(ticket, None)
        if src is None:
            return
        waiters = self.waiting.get(src, {})
        waiters.pop(ticket, None)
        if waiters:
            return
        self.waiting.pop(src, None)
        for queue in (self.pending, self.urgent):
            if src in queue:
                queue.remove(src)

    def queued(self) -> int:
        return len(self.pending) + len(self.urgent)

    def _pump(self) -> None:
        while self.in_flight < MAX_IN_FLIGHT and (self.urgent or self.pending):
            src = (self.urgent or self.pending).popleft()
            request = QNetworkRequest(QUrl(request_url(src, self.attempts.get(src, 0))))
            request.setAttribute(QNetworkRequest.Attribute.Http2AllowedAttribute, False)
            request.setAttribute(QNetworkRequest.Attribute.CacheLoadControlAttribute, QNetworkRequest.CacheLoadControl.PreferCache)
            request.setTransferTimeout(TRANSFER_TIMEOUT_MS)
            self.in_flight += 1
            self.loading.add(src)
            reply = self.net.get(request)
            self.replies[src] = reply
            reply.finished.connect(lambda r=reply, s=src: self._arrived(r, s))
            watchdog = QTimer(self, singleShot=True, interval=ABORT_AFTER_MS)
            watchdog.timeout.connect(lambda s=src: self._abort_if_stuck(s))
            watchdog.timeout.connect(watchdog.deleteLater)
            watchdog.start()

    def _abort_if_stuck(self, src: str) -> None:
        reply = self.replies.get(src)
        if src in self.loading and reply is not None:
            reply.abort()

    def _arrived(self, reply, src: str) -> None:
        self.in_flight -= 1
        self.loading.discard(src)
        self.replies.pop(src, None)
        ok = reply.error() == QNetworkReply.NetworkError.NoError
        data = bytes(reply.readAll().data()) if ok else b""
        reply.deleteLater()
        if data:
            self._decode(src, data)
        elif self._try_lower_resolution(src):
            pass
        else:
            self._failed(src)
        self._pump_timer.start()

    def _try_lower_resolution(self, key: str) -> bool:
        attempt = self.attempts.get(key, 0)
        if not key.endswith(HIGH_RES_MARK) or attempt + 1 >= len(YOUTUBE_HIGH_RES) or key not in self.waiting:
            return False
        self.attempts[key] = attempt + 1
        self.urgent.appendleft(key)
        return True

    def _decode(self, src: str, data: bytes | None) -> None:
        sizes = {variant for variant, _cb in self.waiting.get(src, {}).values()}
        if not sizes:
            return
        self.decoding.add(src)
        letterboxed = data is not None and youtube_variant(src, self.attempts.get(src, 0)) in YOUTUBE_LETTERBOXED
        job = _Decode(src, sizes, data, letterboxed)
        job.setAutoDelete(False)
        self._jobs.add(job)
        job.sig.done.connect(partial(self._decoded, job))
        self.pool.start(job)

    def _decoded(self, job, src: str, result: dict) -> None:
        self._jobs.discard(job)
        self.decoding.discard(src)
        if not result:
            self._failed(src)
            return
        for variant, img in result.items():
            self._remember(src, variant, img)
        waiters = self.waiting.pop(src, {})
        missing = {}
        for ticket, (variant, cb) in waiters.items():
            self.ticket_src.pop(ticket, None)
            img = result.get(variant)
            if img is None:
                missing[ticket] = (variant, cb)
            else:
                cb(img)
        self.ready.emit(src)
        if missing:
            for ticket, entry in missing.items():
                self.waiting.setdefault(src, {})[ticket] = entry
                self.ticket_src[ticket] = src
            if src.startswith(("http://", "https://")):
                self.pending.appendleft(src)
                self._pump_timer.start()
            else:
                self._decode(src, None)

    def _failed(self, src: str) -> None:
        if src.startswith(("http://", "https://")):
            self.failed[src] = time.time()
        for ticket, (_variant, cb) in self.waiting.pop(src, {}).items():
            self.ticket_src.pop(ticket, None)
            cb(QImage())


class ImageResponse(QQuickImageResponse):
    def __init__(self):
        super().__init__()
        self._image = QImage()
        self._lock = threading.Lock()
        self._done = False
        self.ticket = 0
        self.on_cancel = None

    def textureFactory(self):
        return QQuickTextureFactory.textureFactoryForImage(self._image)

    def errorString(self) -> str:
        return ""

    def finish(self, img: QImage) -> None:
        with self._lock:
            if self._done:
                return
            self._done = True
            self._image = img if img is not None else QImage()
        self.finished.emit()

    def cancel(self) -> None:
        with self._lock:
            if self._done:
                return
            self._done = True
        if self.on_cancel is not None:
            self.on_cancel(self)
        self.finished.emit()


class _Dispatch(QObject):
    incoming = pyqtSignal(object, str, int, bool, bool)
    cancelled = pyqtSignal(object)
    run = pyqtSignal(object)


class _Provider(QQuickAsyncImageProvider):
    def __init__(self, store: CoverStore):
        super().__init__()
        self.store = store
        self._live: set[ImageResponse] = set()
        self._live_lock = threading.Lock()
        self.dispatch = _Dispatch()
        self.dispatch.moveToThread(store.thread())
        self.dispatch.incoming.connect(self._start, Qt.ConnectionType.QueuedConnection)
        self.dispatch.cancelled.connect(self._cancel, Qt.ConnectionType.QueuedConnection)
        self.dispatch.run.connect(lambda fn: fn(), Qt.ConnectionType.QueuedConnection)

    def _new_response(self) -> ImageResponse:
        response = ImageResponse()
        response.on_cancel = self.dispatch.cancelled.emit
        with self._live_lock:
            self._live.add(response)
        response.finished.connect(lambda r=response: self._release(r), Qt.ConnectionType.DirectConnection)
        return response

    def _release(self, response: ImageResponse) -> None:
        with self._live_lock:
            self._live.discard(response)

    def live_count(self) -> int:
        with self._live_lock:
            return len(self._live)

    def _start(self, response: ImageResponse, src: str, size: int, urgent: bool, round_corners: bool) -> None:
        if response._done:
            return
        response.ticket = self.store.request(src, size, response.finish, urgent, round_corners)

    def _cancel(self, response: ImageResponse) -> None:
        if response.ticket:
            self.store.cancel(response.ticket)


class CoverProvider(_Provider):
    def requestImageResponse(self, image_id: str, requested: QSize):
        response = self._new_response()
        size_text, _sep, encoded = image_id.partition("/")
        round_corners = not size_text.endswith(SQUARE_SUFFIX)
        size_text = size_text.removesuffix(SQUARE_SUFFIX)
        try:
            size = int(size_text)
        except ValueError:
            size = max(requested.width(), requested.height(), 64)
        self.dispatch.incoming.emit(response, unquote(encoded), size, size >= 256, round_corners)
        return response


def qr_image(text: str) -> QImage:
    import segno
    buffer = io.BytesIO()
    segno.make(text, error="m").save(buffer, kind="png", scale=8, border=2, dark="#000000", light="#FFFFFF")
    img = QImage()
    img.loadFromData(buffer.getvalue())
    return img


class PulseProvider(_Provider):
    def requestImageResponse(self, image_id: str, requested: QSize):
        response = self._new_response()
        kind, _sep, rest = image_id.partition("/")
        if kind == "blur":
            self.dispatch.run.emit(lambda: self._blur(response, unquote(rest)))
        elif kind == "qr":
            text = unquote(rest)
            response.finish(qr_image(text) if text else QImage())
        elif kind == "logo":
            response.finish(QImage(str(ASSETS / "pulse-logo-128.png")))
        else:
            response.finish(QImage())
        return response

    def _blur(self, response: ImageResponse, src: str) -> None:
        if response._done:
            return
        response.ticket = self.store.request(src, 64, lambda img: response.finish(blurred(img) if not img.isNull() else img), True, False)


def placeholder(color: str = "#2A2A2E", side: int = 64) -> QImage:
    img = QImage(side, side, QImage.Format.Format_ARGB32_Premultiplied)
    img.fill(QColor(color))
    return img
