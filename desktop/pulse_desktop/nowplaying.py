"""Full-page "En lecture": big cover, blurred cover background, title and what comes next."""
from __future__ import annotations

from PyQt6.QtCore import QRectF, Qt, pyqtSignal
from PyQt6.QtGui import QColor, QImage, QLinearGradient, QPainter, QPainterPath, QPixmap
from PyQt6.QtWidgets import QHBoxLayout, QLabel, QPushButton, QSizePolicy, QVBoxLayout, QWidget

from . import style


def blurred(pm: QPixmap, size) -> QPixmap:
    small = pm.toImage().scaled(24, 24, Qt.AspectRatioMode.IgnoreAspectRatio, Qt.TransformationMode.SmoothTransformation)
    tiny = small.scaled(6, 6, Qt.AspectRatioMode.IgnoreAspectRatio, Qt.TransformationMode.SmoothTransformation)
    big = tiny.scaled(size, Qt.AspectRatioMode.IgnoreAspectRatio, Qt.TransformationMode.SmoothTransformation)
    return QPixmap.fromImage(big.convertToFormat(QImage.Format.Format_RGB32))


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
            src = self._pm.scaled(int(side), int(side), Qt.AspectRatioMode.KeepAspectRatioByExpanding,
                                  Qt.TransformationMode.SmoothTransformation)
            p.drawPixmap(r.toRect(), src)
        else:
            p.fillRect(r, QColor(style.current().high))
            p.setPen(QColor(style.current().muted))
            f = p.font()
            f.setPointSize(int(side / 6))
            p.setFont(f)
            p.drawText(r, Qt.AlignmentFlag.AlignCenter, "♪")


class NowPlayingPage(QWidget):
    closed = pyqtSignal()
    open_album = pyqtSignal()
    open_artist = pyqtSignal()
    play_index = pyqtSignal(int)

    def __init__(self):
        super().__init__()
        self._art: QPixmap | None = None
        self._bg: QPixmap | None = None
        outer = QVBoxLayout(self)
        outer.setContentsMargins(40, 20, 40, 30)
        top = QHBoxLayout()
        top.addStretch(1)
        self.btn_close = QPushButton("✕  Fermer", objectName="icon")
        self.btn_close.setToolTip("Revenir à la liste (Échap)")
        self.btn_close.setCursor(Qt.CursorShape.PointingHandCursor)
        self.btn_close.clicked.connect(self.closed)
        top.addWidget(self.btn_close)
        outer.addLayout(top)

        body = QHBoxLayout()
        body.setSpacing(48)
        outer.addLayout(body, 1)
        self.cover = _Cover()
        body.addWidget(self.cover, 5)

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
        info.addSpacing(28)
        self.next_head = QLabel("À suivre")
        info.addWidget(self.next_head)
        self.next_rows: list[QLabel] = []
        for _ in range(4):
            lbl = QLabel()
            lbl.setCursor(Qt.CursorShape.PointingHandCursor)
            self.next_rows.append(lbl)
            info.addWidget(lbl)
        info.addStretch(3)
        holder = QWidget()
        holder.setLayout(info)
        holder.setMaximumWidth(620)
        body.addWidget(holder, 4)
        self._next_idx: list[int] = []
        self.restyle()

    def restyle(self):
        t = style.current()
        self.artist.setStyleSheet(f"font-size:18px;color:{t.text};background:transparent;")
        self.album.setStyleSheet(f"font-size:14px;color:{t.muted};background:transparent;")
        self.next_head.setStyleSheet(f"font-size:12px;font-weight:700;letter-spacing:1px;color:{t.muted};background:transparent;")
        for lbl in self.next_rows:
            lbl.setStyleSheet(f"font-size:14px;color:{t.text};background:transparent;padding:3px 0;")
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

    def set_upcoming(self, items: list[tuple[int, object]]):
        self._next_idx = [i for i, _ in items[:4]]
        self.next_head.setVisible(bool(items))
        for n, lbl in enumerate(self.next_rows):
            if n < len(items):
                i, tr = items[n]
                lbl.setText(f"{tr.title}  ·  <span style='color:{style.current().muted}'>{tr.artist}</span>")
                lbl.mousePressEvent = lambda e, i=i: self.play_index.emit(i)
                lbl.show()
            else:
                lbl.hide()

    def keyPressEvent(self, e):
        if e.key() == Qt.Key.Key_Escape:
            self.closed.emit()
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
