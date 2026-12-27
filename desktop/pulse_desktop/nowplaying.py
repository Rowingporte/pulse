"""Full-page "En lecture": big cover, blurred cover background, title and what comes next."""
from __future__ import annotations

from PyQt6.QtCore import QPointF, QRectF, Qt, QTimer, pyqtSignal
from PyQt6.QtGui import QColor, QFont, QImage, QLinearGradient, QPainter, QPainterPath, QPixmap, QTransform
from PyQt6.QtWidgets import QHBoxLayout, QLabel, QPushButton, QSizePolicy, QVBoxLayout, QWidget

from . import style


def blurred(pm: QPixmap, size) -> QPixmap:
    small = pm.toImage().scaled(24, 24, Qt.AspectRatioMode.IgnoreAspectRatio, Qt.TransformationMode.SmoothTransformation)
    tiny = small.scaled(6, 6, Qt.AspectRatioMode.IgnoreAspectRatio, Qt.TransformationMode.SmoothTransformation)
    big = tiny.scaled(size, Qt.AspectRatioMode.IgnoreAspectRatio, Qt.TransformationMode.SmoothTransformation)
    return QPixmap.fromImage(big.convertToFormat(QImage.Format.Format_RGB32))


def square(pm: QPixmap, side: int) -> QPixmap:
    scaled = pm.scaled(side, side, Qt.AspectRatioMode.KeepAspectRatioByExpanding, Qt.TransformationMode.SmoothTransformation)
    return scaled.copy((scaled.width() - side) // 2, (scaled.height() - side) // 2, side, side)


class _Cover(QWidget):
    def __init__(self):
        super().__init__()
        self._pm: QPixmap | None = None
        self.setSizePolicy(QSizePolicy.Policy.Expanding, QSizePolicy.Policy.Expanding)
        self.setMinimumSize(200, 200)

    def set_pixmap(self, pm: QPixmap | None):
        self._pm = pm if pm is not None and not pm.isNull() else None
        self.update()

    def paintEvent(self, _e):
        side = min(self.width(), self.height(), 560)
        r = QRectF((self.width() - side) / 2, (self.height() - side) / 2, side, side)
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform)
        path = QPainterPath()
        path.addRoundedRect(r, 14, 14)
        p.setClipPath(path)
        if self._pm:
            src = square(self._pm, int(side))
            p.drawPixmap(r.toRect(), src)
        else:
            p.fillRect(r, QColor(style.current().high))
            p.setPen(QColor(style.current().muted))
            f = p.font()
            f.setPointSize(int(side / 6))
            p.setFont(f)
            p.drawText(r, Qt.AlignmentFlag.AlignCenter, "♪")


class CoverFlow(QWidget):
    activated = pyqtSignal(int)
    VISIBLE = 7

    def __init__(self, get_pixmap):
        super().__init__()
        self._get = get_pixmap
        self._squares: dict = {}
        self._items: list[tuple[int, object]] = []
        self._pos = 0.0
        self._target = 0.0
        self._current = -1
        self._timer = QTimer(self, interval=16)
        self._timer.timeout.connect(self._step)
        self.setFocusPolicy(Qt.FocusPolicy.WheelFocus)
        self.setMinimumHeight(190)
        self.setCursor(Qt.CursorShape.PointingHandCursor)

    def set_items(self, items: list[tuple[int, object]], current: int):
        same = [i for i, _ in items] == [i for i, _ in self._items]
        self._items = items
        at = next((n for n, (i, _) in enumerate(items) if i == current), 0)
        if current != self._current or not same:
            self._current = current
            self._target = float(at)
            if not same:
                self._pos = self._target
            self._timer.start()
        self.update()

    def _size(self) -> float:
        return max(80.0, min(self.height() - 50.0, 220.0))

    def _step(self):
        d = self._target - self._pos
        if abs(d) < 0.01:
            self._pos = self._target
            self._timer.stop()
        else:
            self._pos += d * 0.2
        self.update()

    def _move(self, delta: int):
        if self._items:
            self._target = max(0.0, min(float(len(self._items) - 1), round(self._target) + delta))
            self._timer.start()

    def wheelEvent(self, e):
        d = e.angleDelta().y() or e.angleDelta().x()
        if d:
            self._move(-1 if d > 0 else 1)

    def keyPressEvent(self, e):
        if e.key() == Qt.Key.Key_Left:
            self._move(-1)
        elif e.key() == Qt.Key.Key_Right:
            self._move(1)
        elif e.key() in (Qt.Key.Key_Return, Qt.Key.Key_Enter) and self._items:
            self.activated.emit(self._items[int(round(self._target))][0])
        else:
            super().keyPressEvent(e)

    def _x(self, d: float) -> float:
        size = self._size()
        side = max(-1.0, min(1.0, d))
        return self.width() / 2 + side * size * 0.55 + (d - side) * size * 0.38

    def mousePressEvent(self, e):
        if not self._items or e.button() != Qt.MouseButton.LeftButton:
            return
        n = min(range(len(self._items)), key=lambda k: abs(self._x(k - self._pos) - e.position().x()))
        if n == int(round(self._pos)):
            self.activated.emit(self._items[n][0])
        else:
            self._target = float(n)
            self._timer.start()

    def paintEvent(self, _e):
        if not self._items:
            return
        t = style.current()
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform)
        size = self._size()
        cy = (self.height() - 36) / 2 + 4
        centre = int(round(self._pos))
        lo, hi = max(0, centre - self.VISIBLE), min(len(self._items), centre + self.VISIBLE + 1)
        order = sorted(range(lo, hi), key=lambda k: -abs(k - self._pos))
        for k in order:
            d = k - self._pos
            side = max(-1.0, min(1.0, d))
            tr = QTransform()
            tr.translate(self._x(d), cy)
            tr.rotate(-side * 55, Qt.Axis.YAxis)
            scale = 1.0 - min(abs(d), 1.0) * 0.18
            tr.scale(scale, scale)
            p.setTransform(tr)
            r = QRectF(-size / 2, -size / 2, size, size)
            idx, track = self._items[k]
            pm = self._get(getattr(track, "art", ""))
            p.setOpacity(max(0.0, 1.0 - max(0.0, abs(d) - 1) * 0.16))
            if pm is not None and not pm.isNull():
                path = QPainterPath()
                path.addRoundedRect(r, 8, 8)
                p.setClipPath(path)
                key = (pm.cacheKey(), int(size))
                sq = self._squares.get(key)
                if sq is None:
                    if len(self._squares) > 200:
                        self._squares.clear()
                    sq = self._squares[key] = square(pm, int(size))
                p.drawPixmap(r.toRect(), sq)
                p.setClipping(False)
            else:
                p.setBrush(QColor(t.high))
                p.setPen(Qt.PenStyle.NoPen)
                p.drawRoundedRect(r, 8, 8)
                p.setPen(QColor(t.muted))
                p.drawText(r, Qt.AlignmentFlag.AlignCenter, "♪")
            if idx == self._current:
                p.setPen(QColor(t.accent))
                p.setBrush(Qt.BrushStyle.NoBrush)
                p.drawRoundedRect(r.adjusted(-2, -2, 2, 2), 9, 9)
        p.resetTransform()
        p.setOpacity(1.0)
        _, track = self._items[max(0, min(len(self._items) - 1, centre))]
        p.setPen(QColor(t.text))
        f = QFont(self.font())
        f.setPointSizeF(10.5)
        p.setFont(f)
        text = f"{track.title}  ·  {track.artist}"
        text = p.fontMetrics().elidedText(text, Qt.TextElideMode.ElideRight, self.width() - 40)
        p.drawText(QRectF(0, self.height() - 30, self.width(), 26), Qt.AlignmentFlag.AlignCenter, text)


class NowPlayingPage(QWidget):
    closed = pyqtSignal()
    open_album = pyqtSignal()
    open_artist = pyqtSignal()
    play_index = pyqtSignal(int)

    def __init__(self, get_pixmap=lambda src: None):
        super().__init__()
        self._art: QPixmap | None = None
        self._bg: QPixmap | None = None
        self.setFocusPolicy(Qt.FocusPolicy.StrongFocus)
        outer = QVBoxLayout(self)
        outer.setContentsMargins(40, 16, 40, 12)
        top = QHBoxLayout()
        top.addStretch(1)
        self.btn_close = QPushButton("✕  Fermer", objectName="icon")
        self.btn_close.setToolTip("Revenir à la liste (Échap)")
        self.btn_close.setCursor(Qt.CursorShape.PointingHandCursor)
        self.btn_close.clicked.connect(self.closed)
        top.addWidget(self.btn_close)
        outer.addLayout(top)

        body = QHBoxLayout()
        body.setSpacing(40)
        outer.addLayout(body, 1)
        self.cover = _Cover()
        body.addWidget(self.cover, 6)

        info = QVBoxLayout()
        info.setSpacing(6)
        info.addStretch(2)
        self.title = QLabel(wordWrap=True)
        self.title.setStyleSheet("font-size:40px;font-weight:800;background:transparent;")
        self.artist = QLabel(wordWrap=True)
        self.artist.setCursor(Qt.CursorShape.PointingHandCursor)
        self.artist.setToolTip("Chercher cet artiste")
        self.album = QLabel(wordWrap=True)
        self.album.setCursor(Qt.CursorShape.PointingHandCursor)
        self.album.setToolTip("Voir l'album")
        self.quality = QLabel()
        for w in (self.title, self.artist, self.album, self.quality):
            info.addWidget(w)
        self.artist.mousePressEvent = lambda e: self.open_artist.emit()
        self.album.mousePressEvent = lambda e: self.open_album.emit()
        info.addStretch(3)
        holder = QWidget()
        holder.setLayout(info)
        holder.setMaximumWidth(620)
        body.addWidget(holder, 4)
        self.flow = CoverFlow(get_pixmap)
        self.flow.setFixedHeight(230)
        self.flow.activated.connect(self.play_index)
        outer.addWidget(self.flow)
        self.restyle()

    def restyle(self):
        t = style.current()
        self.artist.setStyleSheet(f"font-size:18px;color:{t.text};background:transparent;")
        self.album.setStyleSheet(f"font-size:14px;color:{t.muted};background:transparent;")
        self.set_quality(self.quality.text())

    def set_track(self, t, art: QPixmap | None):
        self.title.setText(t.title if t else "Rien en lecture")
        self.artist.setText(t.artist if t else "")
        self.album.setText(t.album if t and t.album else "")
        self.album.setVisible(bool(t and t.album))
        self.set_art(art)

    def set_art(self, art: QPixmap | None):
        self._art = art if art is not None and not art.isNull() else None
        self.cover.set_pixmap(self._art)
        self._bg = None
        self.update()

    def set_quality(self, text: str):
        t = style.current()
        hi = "Hi-Res" in text
        self.quality.setText(text)
        self.quality.setVisible(bool(text))
        border = t.accent if hi else t.line
        color = t.accent if hi else t.muted
        self.quality.setStyleSheet(f"font-size:12px;color:{color};border:1px solid {border};border-radius:4px;"
                                   f"padding:2px 8px;background:transparent;")
        self.quality.setSizePolicy(QSizePolicy.Policy.Maximum, QSizePolicy.Policy.Fixed)

    def set_queue(self, items: list[tuple[int, object]], current: int):
        self.flow.set_items(items, current)

    def keyPressEvent(self, e):
        if e.key() == Qt.Key.Key_Escape:
            self.closed.emit()
        elif e.key() in (Qt.Key.Key_Left, Qt.Key.Key_Right, Qt.Key.Key_Return, Qt.Key.Key_Enter):
            self.flow.keyPressEvent(e)
        else:
            super().keyPressEvent(e)

    def resizeEvent(self, e):
        self._bg = None
        super().resizeEvent(e)

    def paintEvent(self, _e):
        p = QPainter(self)
        t = style.current()
        p.fillRect(self.rect(), QColor(t.bg))
        if self._art is not None:
            if self._bg is None or self._bg.size() != self.size():
                self._bg = blurred(self._art, self.size())
            p.setOpacity(0.55)
            p.drawPixmap(0, 0, self._bg)
            p.setOpacity(1.0)
        g = QLinearGradient(0, 0, 0, self.height())
        base = QColor(t.bg)
        g.setColorAt(0.0, QColor(base.red(), base.green(), base.blue(), 150))
        g.setColorAt(1.0, QColor(base.red(), base.green(), base.blue(), 235))
        p.fillRect(self.rect(), g)
