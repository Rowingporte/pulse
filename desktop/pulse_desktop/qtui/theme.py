"""Cover-driven colours: a pure extraction function plus a bridge that follows the current track."""
from __future__ import annotations

from collections import OrderedDict
from functools import partial

from PyQt6.QtCore import QObject, QRunnable, Qt, QThreadPool, pyqtProperty, pyqtSignal
from PyQt6.QtGui import QColor, QImage

from .tasks import emit_safely

PULSE_VIOLET = "#8B5CF6"
SAMPLE = 32
HUE_BINS = 36
MIN_SAT, MIN_VAL, MAX_VAL = 0.15, 0.12, 0.95
CACHE_SIZE = 500
COVER_SIZE = 64
MIN_CONTRAST = 7.0


def luminance(c: QColor) -> float:
    def channel(v: float) -> float:
        return v / 12.92 if v <= 0.03928 else ((v + 0.055) / 1.055) ** 2.4
    return 0.2126 * channel(c.redF()) + 0.7152 * channel(c.greenF()) + 0.0722 * channel(c.blueF())


def contrast(a: QColor, b: QColor) -> float:
    hi, lo = sorted((luminance(a), luminance(b)), reverse=True)
    return (hi + 0.05) / (lo + 0.05)


def _hsv(h: float, s: float, v: float) -> QColor:
    return QColor.fromHsvF(max(0.0, h), max(0.0, min(1.0, s)), max(0.0, min(1.0, v)))


def dominant_colors(img: QImage | None) -> tuple[QColor, QColor]:
    """(base, accent) of a cover: mean colour of the heaviest saturated hue bin, else the average colour, else Pulse violet."""
    if img is None or img.isNull():
        base = QColor(PULSE_VIOLET)
        return base, accent_for(base)
    small = img.convertToFormat(QImage.Format.Format_RGB32).scaled(SAMPLE, SAMPLE, Qt.AspectRatioMode.IgnoreAspectRatio,
                                                                     Qt.TransformationMode.SmoothTransformation)
    weights = [0.0] * HUE_BINS
    sums = [[0.0, 0.0, 0.0] for _ in range(HUE_BINS)]
    total = [0.0, 0.0, 0.0]
    count = 0
    for y in range(small.height()):
        for x in range(small.width()):
            c = small.pixelColor(x, y)
            r, g, b = c.redF(), c.greenF(), c.blueF()
            total[0] += r
            total[1] += g
            total[2] += b
            count += 1
            h, s, v = c.hsvHueF(), c.hsvSaturationF(), c.valueF()
            if s < MIN_SAT or v < MIN_VAL or v > MAX_VAL or h < 0:
                continue
            w = s * v
            k = min(HUE_BINS - 1, int(h * HUE_BINS))
            weights[k] += w
            sums[k][0] += r * w
            sums[k][1] += g * w
            sums[k][2] += b * w
    best = max(range(HUE_BINS), key=lambda k: weights[k])
    if weights[best] > 0:
        w = weights[best]
        base = QColor.fromRgbF(sums[best][0] / w, sums[best][1] / w, sums[best][2] / w)
    elif count:
        base = QColor.fromRgbF(total[0] / count, total[1] / count, total[2] / count)
    else:
        base = QColor(PULSE_VIOLET)
    return base, accent_for(base)


def is_achromatic(c: QColor) -> bool:
    return c.hsvHueF() < 0 or c.hsvSaturationF() < MIN_SAT


def accent_for(base: QColor) -> QColor:
    if is_achromatic(base):
        return _hsv(0.0, 0.0, 0.9)
    return _hsv(base.hsvHueF(), max(0.45, base.hsvSaturationF()), max(0.88, min(0.95, base.valueF())))


def palette(base: QColor, accent: QColor | None = None) -> dict[str, QColor]:
    accent = accent or accent_for(base)
    hue = base.hsvHueF() if not is_achromatic(base) else 0.0
    sat = 0.0 if is_achromatic(base) else min(0.55, base.hsvSaturationF())
    value = 0.30
    white = QColor("#FFFFFF")
    top = _hsv(hue, sat, value)
    while contrast(white, top) < MIN_CONTRAST and value > 0.05:
        value -= 0.01
        top = _hsv(hue, sat, value)
    bottom = QColor.fromRgbF(top.redF() * 0.15, top.greenF() * 0.15, top.blueF() * 0.15)
    on_accent = QColor("#000000") if contrast(QColor("#000000"), accent) >= contrast(white, accent) else white
    return {"base": base, "accent": accent, "bgTop": top, "bgBottom": bottom, "onAccent": on_accent}



class _Compute(QRunnable):
    class _Sig(QObject):
        done = pyqtSignal(int, str, object)

    def __init__(self, gen: int, src: str, img: QImage):
        super().__init__()
        self.gen, self.src, self.img, self.sig = gen, src, img, _Compute._Sig()

    def run(self):
        try:
            result = palette(*dominant_colors(self.img))
        except Exception:
            result = palette(*dominant_colors(None))
        emit_safely(self.sig, "done", self.gen, self.src, result)


class ThemeBridge(QObject):
    colorsChanged = pyqtSignal()

    def __init__(self, core, parent=None, pool: QThreadPool | None = None):
        super().__init__(parent)
        self.core = core
        self.pool = pool or QThreadPool.globalInstance()
        self.cache: OrderedDict[str, dict] = OrderedDict()
        self._gen = 0
        self._ticket = 0
        self._jobs: set = set()
        self.computed = 0
        self._colors = palette(*dominant_colors(None))
        self._src = ""
        core.player.track_changed.connect(self._on_track)

    def _on_track(self, t) -> None:
        self.follow(t.art if t else "")

    def follow(self, src: str) -> None:
        if src == self._src and (src in self.cache or not src):
            return
        self._src = src
        self._gen += 1
        if self._ticket:
            self.core.covers.cancel(self._ticket)
            self._ticket = 0
        if not src:
            self._apply(palette(*dominant_colors(None)))
            return
        hit = self.cache.get(src)
        if hit is not None:
            self.cache.move_to_end(src)
            self._apply(hit)
            return
        gen = self._gen
        self._ticket = self.core.covers.request(src, COVER_SIZE, lambda img, g=gen, s=src: self._got_image(g, s, img), urgent=True,
                                           round_corners=False)

    def _got_image(self, gen: int, src: str, img: QImage) -> None:
        if gen != self._gen:
            return
        self._ticket = 0
        job = _Compute(gen, src, img)
        job.setAutoDelete(False)
        self._jobs.add(job)
        job.sig.done.connect(partial(self._computed, job))
        self.pool.start(job)

    def _computed(self, job, gen: int, src: str, result: dict) -> None:
        self._jobs.discard(job)
        self.computed += 1
        self.cache[src] = result
        while len(self.cache) > CACHE_SIZE:
            self.cache.popitem(last=False)
        if gen == self._gen:
            self._apply(result)

    def _apply(self, colors: dict) -> None:
        if all(colors[k] == self._colors.get(k) for k in colors):
            return
        self._colors = colors
        self.colorsChanged.emit()

    @pyqtProperty(QColor, notify=colorsChanged)
    def base(self) -> QColor:
        return self._colors["base"]

    @pyqtProperty(QColor, notify=colorsChanged)
    def accent(self) -> QColor:
        return self._colors["accent"]

    @pyqtProperty(QColor, notify=colorsChanged)
    def bgTop(self) -> QColor:
        return self._colors["bgTop"]

    @pyqtProperty(QColor, notify=colorsChanged)
    def bgBottom(self) -> QColor:
        return self._colors["bgBottom"]

    @pyqtProperty(QColor, notify=colorsChanged)
    def onAccent(self) -> QColor:
        return self._colors["onAccent"]
