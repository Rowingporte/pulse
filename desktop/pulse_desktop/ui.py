"""Main window: sidebar + track list + player bar + queue dock."""
from __future__ import annotations

import datetime
import os
import time
from pathlib import Path

import vlc
from PyQt6.QtCore import QObject, QRunnable, QSize, Qt, QThreadPool, QTimer, QUrl, pyqtSignal
from PyQt6.QtGui import QAction, QColor, QImage, QKeySequence, QPainter, QPixmap, QShortcut
from PyQt6.QtNetwork import QNetworkAccessManager, QNetworkDiskCache, QNetworkRequest
from PyQt6.QtWidgets import (QAbstractItemView, QCheckBox, QComboBox, QDialog, QDialogButtonBox, QFormLayout, QDockWidget, QFileDialog, QHBoxLayout, QHeaderView,
                             QInputDialog, QLabel, QLineEdit, QListWidget, QListWidgetItem, QMainWindow, QMenu,
                             QMessageBox, QPushButton, QSlider, QTableWidget, QTableWidgetItem, QVBoxLayout, QWidget,
                             QFrame, QStackedWidget)

from . import ASSETS, APP_NAME, app_icon, offline
import threading
from . import IS_WINDOWS
from .recognize import RecognizeError, available as recognize_available, listen_and_recognize
if IS_WINDOWS:
    from .nobridge import Bridge
else:
    from .dbusbridge import Bridge
from .dedupe import LocalIndex
from . import backup as BK
from .autoplay import AutoRadio
from .devices import OutputWatcher
from .extbridge import ExtBridge
from .lan import LanServer, local_ips
from .focus import DUCK, NONE, PAUSE, FocusMonitor
from .db import Database, default_path
from dataclasses import replace
from .model import REPEAT_OFF, REPEAT_ONE, Track, fmt_time
from .player import Player
from .nowplaying import NowPlayingPage
from . import jobs
from . import reco as R
from . import links
from .sources import WARMER, SourceError, audius_search, find_album, soundcloud_search, is_web_url, scan_paths, web_import, youtube_find, youtube_radio, youtube_search
from . import style
from .style import MUTED, THEMES, qss


class _Job(QRunnable):
    class _Sig(QObject):
        done = pyqtSignal(object, str)  # result, error

    def __init__(self, fn):
        super().__init__()
        self.fn, self.sig = fn, _Job._Sig()

    def run(self):
        try:
            self.sig.done.emit(self.fn(), "")
        except SourceError as e:
            self.sig.done.emit(None, str(e))
        except Exception as e:
            self.sig.done.emit(None, f"Erreur : {e}")


class _ImportJob(QRunnable):
    """Finds the tracks of an imported playlist on YouTube one by one, reporting each as it goes."""
    class _Sig(QObject):
        found = pyqtSignal(int, int, object)
        done = pyqtSignal(object, str)

    def __init__(self, wanted):
        super().__init__()
        self.wanted, self.sig = wanted, _ImportJob._Sig()

    def run(self):
        for i, w in enumerate(self.wanted, 1):
            try:
                track = links.match(w, youtube_search)
            except Exception:
                track = None
            self.sig.found.emit(i, len(self.wanted), track)
        self.sig.done.emit(None, "")


class Covers(QObject):
    ready = pyqtSignal(str)
    MAX_IN_FLIGHT = 6
    RETRY_AFTER = 15.0

    def __init__(self):
        super().__init__()
        self.cache: dict[str, QPixmap] = {}
        self.failed: dict[str, float] = {}
        self.pending: list[str] = []
        self.urgent: list[str] = []
        self.loading: set[str] = set()
        self.replies: dict[str, object] = {}
        self.in_flight = 0
        self.net = QNetworkAccessManager(self)
        cache_dir = default_path().parent / "covers-cache"
        cache_dir.mkdir(parents=True, exist_ok=True)
        disk = QNetworkDiskCache(self)
        disk.setCacheDirectory(str(cache_dir))
        disk.setMaximumCacheSize(200 * 1024 * 1024)
        self.net.setCache(disk)

    def cached_thumb(self, src: str, size: int = 44) -> QPixmap | None:
        return self.cache.get(f"{src}@{size}") or None

    def thumb(self, src: str, size: int = 44) -> QPixmap | None:
        key = f"{src}@{size}"
        if key in self.cache:
            return self.cache[key] or None
        pm = self.get(src)
        if pm is None or pm.isNull():
            return None
        self.cache[key] = pm.scaled(size, size, Qt.AspectRatioMode.KeepAspectRatioByExpanding, Qt.TransformationMode.SmoothTransformation)
        return self.cache[key]

    def get(self, src: str, urgent: bool = False) -> QPixmap | None:
        if not src:
            return None
        if src in self.cache:
            return self.cache[src]
        if src.startswith("http"):
            if src not in self.pending and src not in self.urgent and src not in self.loading and time.time() - self.failed.get(src, 0.0) > self.RETRY_AFTER:
                (self.urgent if urgent else self.pending).append(src)
                QTimer.singleShot(300, self._pump)
            return None
        pm = QPixmap(src)
        self.cache[src] = pm
        return pm if not pm.isNull() else None

    @staticmethod
    def request_url(src: str) -> str:
        parsed = QUrl(src)
        if parsed.host() == "i.ytimg.com" and parsed.path().startswith("/vi/"):
            return f"https://i.ytimg.com{parsed.path().rsplit('/', 1)[0]}/mqdefault.jpg"
        return src

    def _pump(self):
        while self.in_flight < self.MAX_IN_FLIGHT and (self.urgent or self.pending):
            src = (self.urgent or self.pending).pop(0)
            request = QNetworkRequest(QUrl(self.request_url(src)))
            request.setAttribute(QNetworkRequest.Attribute.Http2AllowedAttribute, False)
            request.setAttribute(QNetworkRequest.Attribute.CacheLoadControlAttribute, QNetworkRequest.CacheLoadControl.PreferCache)
            request.setTransferTimeout(15000)
            self.in_flight += 1
            self.loading.add(src)
            reply = self.net.get(request)
            self.replies[src] = reply
            reply.finished.connect(lambda r=reply, s=src: self._done(r, s))
            QTimer.singleShot(10000, lambda s=src: self._abort_if_stuck(s))

    def _abort_if_stuck(self, src: str) -> None:
        reply = self.replies.get(src)
        if src in self.loading and reply is not None:
            reply.abort()

    def _done(self, reply, src):
        self.in_flight -= 1
        self.loading.discard(src)
        self.replies.pop(src, None)
        pm = QPixmap()
        if reply.error() == reply.NetworkError.NoError:
            pm.loadFromData(reply.readAll().data())
        reply.deleteLater()
        if pm.isNull():
            self.failed[src] = time.time()
        else:
            self.cache[src] = pm
            self.ready.emit(src)
        self._pump()


SOURCE_LABELS = {"youtube": "YouTube", "local": "Local", "bandcamp": "Bandcamp", "web": "Web", "audius": "Audius", "soundcloud": "SoundCloud"}
LIST_VIEWS = ("favorites", "library", "playlist", "history", "downloads", "fav_albums", "fav_album", "recognized")
COLS = ["", "Titre", "Artiste", "Album", "Source", "Durée", "Pourquoi", "", ""]   # last two: ♥ and ⏭ quick actions (search results)


class ClickLabel(QLabel):
    """Label that acts as a link (now-playing title / artist)."""
    clicked = pyqtSignal()
    shown_width = 280

    def set_elided(self, text: str):
        self.setFixedWidth(self.shown_width)
        self.setText(self.fontMetrics().elidedText(text, Qt.TextElideMode.ElideRight, self.shown_width))

    def mousePressEvent(self, e):
        if e.button() == Qt.MouseButton.LeftButton and self.text():
            self.clicked.emit()
        super().mousePressEvent(e)


class ElideLabel(QLabel):
    """A one-line label that never asks for more width than it gets: a long text ends with "…" instead of widening the window."""

    def minimumSizeHint(self):
        hint = super().minimumSizeHint()
        return QSize(0, hint.height())

    def sizeHint(self):
        hint = super().sizeHint()
        return QSize(min(hint.width(), 200), hint.height())

    def paintEvent(self, _event):
        painter = QPainter(self)
        rect = self.contentsRect()
        text = "\n".join(self.fontMetrics().elidedText(line, Qt.TextElideMode.ElideRight, rect.width()) for line in self.text().split("\n"))
        self.style().drawItemText(painter, rect, int(self.alignment()), self.palette(), self.isEnabled(), text, self.foregroundRole())


class TrackTable(QTableWidget):
    """Tracks of the current view. Double-click plays; context menu offers actions."""
    activated_row = pyqtSignal(int)
    reordered = pyqtSignal(int, int)
    quick_like = pyqtSignal(int)
    quick_next = pyqtSignal(int)
    menu_requested = pyqtSignal(int, object)
    EAGER_ROWS = 24
    artist_clicked = pyqtSignal(int)

    def __init__(self):
        super().__init__(0, len(COLS))
        self.setHorizontalHeaderLabels(COLS)
        self.verticalHeader().hide()
        self.setShowGrid(False)
        self.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        self.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        self.setEditTriggers(QAbstractItemView.EditTrigger.NoEditTriggers)
        self.setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu)
        h = self.horizontalHeader()
        h.setSectionResizeMode(0, QHeaderView.ResizeMode.Fixed)
        self.setColumnWidth(0, 52)
        for i in (1, 2, 3):
            h.setSectionResizeMode(i, QHeaderView.ResizeMode.Stretch)
        for i, width in ((4, 84), (5, 64)):   # fixed: ResizeToContents re-measured every row on every insert (slow on long lists)
            h.setSectionResizeMode(i, QHeaderView.ResizeMode.Fixed)
            self.setColumnWidth(i, width)
        h.setSectionResizeMode(6, QHeaderView.ResizeMode.Stretch)
        self.setColumnHidden(6, True)
        for c in (7, 8):
            h.setSectionResizeMode(c, QHeaderView.ResizeMode.Fixed)
            self.setColumnWidth(c, 40)
            self.setColumnHidden(c, True)
        self.verticalHeader().setDefaultSectionSize(52)
        self.cellDoubleClicked.connect(lambda r, c: self.activated_row.emit(r) if c < 7 else None)
        self.cellClicked.connect(lambda r, c: (self.quick_like.emit(r) if c == 7 else self.quick_next.emit(r) if c == 8
                                               else self.artist_clicked.emit(r) if c == 2 else None))
        self.customContextMenuRequested.connect(lambda pos: self.menu_requested.emit(self.rowAt(pos.y()), self.viewport().mapToGlobal(pos)))
        self._visible_timer = QTimer(self, singleShot=True, interval=80, timeout=self.load_visible_covers)
        self.verticalScrollBar().valueChanged.connect(lambda _v: self._visible_timer.start())

    def load_visible_covers(self) -> None:
        covers = getattr(self, "_covers", None)
        if covers is None or self.rowCount() == 0:
            return
        first = max(0, self.rowAt(0))
        last = self.rowAt(self.viewport().height() - 1)
        last = self.rowCount() - 1 if last < 0 else last
        covers.pending.clear()
        for r in range(max(0, first - 8), min(self.rowCount(), last + 16)):
            item = self.item(r, 0)
            if item is not None and item.data(Qt.ItemDataRole.DecorationRole) is None:
                pm = covers.thumb(self._row_art[r])
                if pm is not None:
                    item.setData(Qt.ItemDataRole.DecorationRole, pm)

    def apply_cover(self, srcs: set[str], covers: "Covers") -> None:
        """A cover finished loading: patch just the cells that show it (no full redraw)."""
        self.setUpdatesEnabled(False)
        try:
            for r, art in enumerate(self._row_art):
                if art in srcs:
                    pm = covers.thumb(art)
                    it = self.item(r, 0)
                    if pm is not None and it is not None:
                        it.setData(Qt.ItemDataRole.DecorationRole, pm)
        finally:
            self.setUpdatesEnabled(True)

    def set_reorderable(self, on: bool):
        self.setDragEnabled(on)
        self.setAcceptDrops(on)
        self.viewport().setAcceptDrops(on)
        self.setDropIndicatorShown(on)
        self.setDragDropMode(QAbstractItemView.DragDropMode.InternalMove if on else QAbstractItemView.DragDropMode.NoDragDrop)

    def dropEvent(self, e):
        # The DB is the source of truth: report the move, the view is refreshed from it.
        if e.source() is not self:
            return
        src = self.currentRow()
        dst = self.indexAt(e.position().toPoint()).row()
        if dst < 0:
            dst = self.rowCount() - 1
        e.setDropAction(Qt.DropAction.IgnoreAction)
        e.accept()
        if src >= 0 and src != dst:
            self.reordered.emit(src, dst)

    def fill(self, tracks: list[Track], favs: set[str], current_id: str | None, covers: Covers, reasons: dict[str, str] | None = None, quick: bool = False):
        self.setUpdatesEnabled(False)
        self.blockSignals(True)
        self._row_art = [t.art for t in tracks]
        self._covers = covers
        covers.pending.clear()
        self.setRowCount(len(tracks))
        self.setColumnHidden(6, not reasons)
        for c in (7, 8):
            self.setColumnHidden(c, not quick)
        for r, t in enumerate(tracks):
            cover = QTableWidgetItem()
            pm = covers.thumb(t.art) if r < self.EAGER_ROWS else covers.cached_thumb(t.art)
            if pm is not None:
                cover.setData(Qt.ItemDataRole.DecorationRole, pm)
            title = QTableWidgetItem(("♥ " if t.id in favs else "") + t.title)
            if t.id == current_id:
                title.setForeground(QColor(style.current().accent))
            artist = QTableWidgetItem(t.artist)
            if t.artist:  # clickable: filters this list (or searches the artist online from search/home views)
                f = artist.font(); f.setUnderline(True); artist.setFont(f)
                artist.setToolTip("Clic : tous les titres de cet artiste")
            vals = [title, artist, QTableWidgetItem(t.album),
                    QTableWidgetItem(SOURCE_LABELS.get(t.source, t.source)),
                    QTableWidgetItem(fmt_time(t.duration) if t.duration else ""),
                    QTableWidgetItem((reasons or {}).get(t.id, ""))]
            self.setItem(r, 0, cover)
            if quick:  # like without playing / play after the current track
                like = QTableWidgetItem("♥" if t.id in favs else "♡")
                like.setToolTip("Aimer sans lancer")
                like.setTextAlignment(Qt.AlignmentFlag.AlignCenter)
                nxt = QTableWidgetItem("⏭")
                nxt.setToolTip("Jouer après")
                nxt.setTextAlignment(Qt.AlignmentFlag.AlignCenter)
                self.setItem(r, 7, like)
                self.setItem(r, 8, nxt)
            for c, it in enumerate(vals, start=1):
                self.setItem(r, c, it)
        self.blockSignals(False)
        self.setUpdatesEnabled(True)
        self._visible_timer.start()


class MainWindow(QMainWindow):
    def __init__(self, db: Database):
        super().__init__()
        self.db = db
        self.player = Player(db, self)
        self.party = None
        self.multi = None
        self.covers = Covers()
        self.view = ("library", None)  # (kind, arg)
        self.tracks: list[Track] = []
        self._yt_error = ""
        self._search_gen = 0
        self.setWindowTitle(APP_NAME)
        self.setWindowIcon(app_icon())
        self.resize(1180, 740)
        style.set_current(db.get("theme", style.DEFAULT_THEME))
        self._build()
        self._wire()
        QTimer.singleShot(300, lambda: self._toggle_now_page(True))
        self.apply_theme(db.get("theme", style.DEFAULT_THEME))
        self.refresh_sidebar()
        self.show_view("library")
        self.player.restore()
        try:  # rolling safety copy (weekly, last 5 kept) next to the database
            from .db import default_path
            BK.auto_backup(self.db, default_path().parent / "backups")
        except Exception:
            pass

    # -- layout ---------------------------------------------------------------------------
    def _build(self):
        root = QWidget(objectName="root")
        self.setCentralWidget(root)
        outer = QVBoxLayout(root)
        outer.setContentsMargins(0, 0, 0, 0)
        outer.setSpacing(0)
        body = QHBoxLayout()
        body.setSpacing(0)
        outer.addLayout(body, 1)

        self.sidebar = QListWidget(objectName="sidebar")
        self.sidebar.setTextElideMode(Qt.TextElideMode.ElideRight)
        self.sidebar.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        side = QWidget(objectName="sidebarBox")
        side_l = QVBoxLayout(side)
        side_l.setContentsMargins(0, 0, 0, 0)
        side_l.setSpacing(0)
        self.brand = QLabel(objectName="brand")
        side_l.addWidget(self.brand)
        side_l.addWidget(self.sidebar, 1)
        body.addWidget(side)

        self.center_stack = QStackedWidget()
        center_page = QWidget()
        center = QVBoxLayout(center_page)
        center.setContentsMargins(20, 16, 20, 8)
        self.center_stack.addWidget(center_page)
        self.now_page = NowPlayingPage(lambda src: self.covers.thumb(src, 220) if src else None)
        self.center_stack.addWidget(self.now_page)
        body.addWidget(self.center_stack, 1)

        top = QHBoxLayout()
        self.search = QLineEdit(placeholderText="Rechercher titres, artistes, albums… (local + YouTube) — ou colle un lien Bandcamp")
        self.scope = QComboBox()
        self.scope.addItems(["Cette liste", "Tout", "Local", "YouTube", "Audius", "SoundCloud"])
        top.addWidget(self.search, 1)
        top.addWidget(self.scope)
        self.btn_recognize = QPushButton("♪ Reconnaître")
        self.btn_recognize.setToolTip("Écoute le son de l'ordinateur (ou le micro) et trouve le titre")
        self.btn_recognize.clicked.connect(self._recognize_menu)
        self.btn_recognize.setVisible(not IS_WINDOWS and recognize_available())
        top.addWidget(self.btn_recognize)
        center.addLayout(top)

        head = QHBoxLayout()
        self.title = ElideLabel(objectName="h1")
        self.subtitle = ElideLabel(objectName="muted")
        col = QVBoxLayout()
        col.addWidget(self.title)
        col.addWidget(self.subtitle)
        head.addLayout(col, 1)
        self.btn_play = QPushButton("▶ Lire", objectName="primary")
        self.btn_shuf = QPushButton("⤮ Aléatoire")
        self.btn_like_album = QPushButton("♡ Liker l'album")
        self.btn_like_album.hide()
        self.btn_like_album.clicked.connect(self._like_album)
        self.btn_import = QPushButton("＋ Importer")
        self.btn_refresh_disc = QPushButton("↻ Actualiser les découvertes")
        self.btn_refresh_disc.hide()
        self.btn_refresh_disc.clicked.connect(self._force_discovery)
        head.addWidget(self.btn_refresh_disc)
        head.addWidget(self.btn_import)
        head.addWidget(self.btn_like_album)
        head.addWidget(self.btn_shuf)
        head.addWidget(self.btn_play)
        center.addLayout(head)

        self.table = TrackTable()
        center.addWidget(self.table, 1)
        self.empty = QLabel(objectName="muted", alignment=Qt.AlignmentFlag.AlignCenter)
        self.empty.setWordWrap(True)
        center.addWidget(self.empty)

        # player bar
        bar = QFrame(objectName="bar")
        bar.setFixedHeight(84)
        bl = QHBoxLayout(bar)
        bl.setContentsMargins(16, 8, 16, 8)
        self.cover = QLabel()
        self.cover.setFixedSize(60, 60)
        self.cover.setObjectName("cover")
        self.now_title = ClickLabel("Rien en lecture")
        self.now_title.setStyleSheet("font-weight:700;font-size:14px;")
        self.now_artist = ClickLabel("", objectName="muted")
        self.now_quality = QLabel(objectName="muted")
        self.now_quality.setStyleSheet("font-size:11px;")
        self.now_quality.hide()
        self.cover.setCursor(Qt.CursorShape.PointingHandCursor)
        self.cover.setToolTip("En lecture (plein écran)")
        self.cover.mousePressEvent = lambda e: self._toggle_now_page()
        for lbl, tip in ((self.now_title, "Voir l'album"), (self.now_artist, "Chercher cet artiste")):
            lbl.setCursor(Qt.CursorShape.PointingHandCursor)
            lbl.setToolTip(tip)
        self.now_title.clicked.connect(self._open_playing_album)
        self.now_artist.clicked.connect(lambda: self._search_playing("artist"))
        self.now_title.setFixedWidth(ClickLabel.shown_width)
        self.now_artist.setFixedWidth(ClickLabel.shown_width)
        info = QVBoxLayout()
        info.addStretch(1)
        info.addWidget(self.now_title)
        info.addWidget(self.now_artist)
        info.addWidget(self.now_quality)
        info.addStretch(1)
        self.btn_fav = QPushButton("♡", objectName="icon")
        self.btn_dl = QPushButton("⤓", objectName="icon")
        self.btn_dislike = QPushButton("👎", objectName="icon")
        self.btn_dislike.setToolTip("Je n'aime pas : passe au suivant et évite ce genre de titres")
        bl.addWidget(self.cover)
        bl.addLayout(info)
        bl.addWidget(self.btn_dislike)
        bl.addWidget(self.btn_fav)
        bl.addWidget(self.btn_dl)

        mid = QVBoxLayout()
        ctl = QHBoxLayout()
        ctl.addStretch(1)
        self.b_shuffle = QPushButton("⤮", objectName="icon", checkable=True)
        self.b_prev = QPushButton("⏮", objectName="icon")
        self.b_toggle = QPushButton("▶", objectName="play")
        self.b_next = QPushButton("⏭", objectName="icon")
        self.b_repeat = QPushButton("⟲", objectName="icon", checkable=True)
        for b in (self.b_shuffle, self.b_prev, self.b_toggle, self.b_next, self.b_repeat):
            ctl.addWidget(b)
        ctl.addStretch(1)
        mid.addLayout(ctl)
        prog = QHBoxLayout()
        self.t_cur = QLabel("0:00", objectName="muted")
        self.t_tot = QLabel("0:00", objectName="muted")
        self.seek = QSlider(Qt.Orientation.Horizontal)
        self.seek.setRange(0, 1000)
        prog.addWidget(self.t_cur)
        prog.addWidget(self.seek, 1)
        prog.addWidget(self.t_tot)
        mid.addLayout(prog)
        bl.addLayout(mid, 4)

        self.b_auto = QPushButton("∞", objectName="icon", checkable=True)
        self.b_flush = QPushButton("⟳", objectName="icon")
        self.b_flush.setToolTip("Nouvelle suite : régénère les prochains titres (autres graines, rien de déjà proposé)")
        self.b_auto.setToolTip("Radio infinie : génère la suite d'après ton goût du moment")
        self.b_queue = QPushButton("☰", objectName="icon", checkable=True)
        self.vol = QSlider(Qt.Orientation.Horizontal)
        self.vol.setRange(0, 100)
        self.vol.setValue(self.player.volume)
        self.vol.setFixedWidth(100)
        bl.addWidget(self.b_auto)
        bl.addWidget(self.b_flush)
        bl.addWidget(self.b_queue)
        bl.addWidget(QLabel("🔊"))
        bl.addWidget(self.vol)
        outer.addWidget(bar)

        # queue dock
        self.queue_list = QListWidget(objectName="queue")
        self.btn_new_tail = QPushButton("⟳ Nouvelle suite")
        queue_box = QWidget()
        qbl = QVBoxLayout(queue_box)
        qbl.setContentsMargins(0, 0, 0, 0)
        qbl.addWidget(self.btn_new_tail)
        qbl.addWidget(self.queue_list, 1)
        self.dock = QDockWidget("File d'attente", self)
        self.dock.setWidget(queue_box)
        self.dock.setFeatures(QDockWidget.DockWidgetFeature.NoDockWidgetFeatures)
        self.addDockWidget(Qt.DockWidgetArea.RightDockWidgetArea, self.dock)
        self.dock.hide()
        self._dragging = False
        self._pending_covers: set[str] = set()
        self._cover_timer = QTimer(self, singleShot=True, interval=120, timeout=self._flush_covers)

    def _wire(self):
        p = self.player
        self.sidebar.currentItemChanged.connect(self._on_sidebar)
        self.sidebar.itemClicked.connect(lambda _i: self._toggle_now_page(False))
        self.sidebar.currentItemChanged.connect(lambda *_: self._toggle_now_page(False))
        self.sidebar.setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu)
        self.sidebar.customContextMenuRequested.connect(self._sidebar_menu)
        self.table.activated_row.connect(self._play_row)
        self.table.menu_requested.connect(self._row_menu)
        self.table.artist_clicked.connect(self._artist_clicked)
        self.table.itemSelectionChanged.connect(lambda: self._warm_rows([self.table.currentRow()], 1))
        self.table.setMouseTracking(True)
        self._hover_row = -1
        self._hover_timer = QTimer(self, singleShot=True, interval=250, timeout=lambda: self._warm_rows([self._hover_row], 2))
        self.table.cellEntered.connect(lambda r, _c: (setattr(self, "_hover_row", r), self._hover_timer.start()))
        self.table._visible_timer.timeout.connect(self._warm_visible)
        QTimer.singleShot(20000, self._warm_favourites)
        self.table.quick_like.connect(lambda r: self._toggle_fav(self.tracks[r]) if 0 <= r < len(self.tracks) else None)
        self.table.quick_next.connect(self._quick_next)
        self.table.reordered.connect(lambda a, b: self._move(self.view[1], a, b) if self.view[0] == "playlist" else None)
        self.btn_play.clicked.connect(lambda: self._play_view(False))
        self.btn_shuf.clicked.connect(lambda: self._play_view(True))
        self.btn_import.clicked.connect(self._import_menu)
        self.b_toggle.clicked.connect(p.toggle)
        self.b_next.clicked.connect(self._smart_next)
        self.b_prev.clicked.connect(p.prev)
        self.b_shuffle.clicked.connect(lambda on: p.set_shuffle(on))
        self.b_repeat.clicked.connect(p.cycle_repeat)
        self.btn_fav.clicked.connect(self._toggle_fav_current)
        self.btn_dl.clicked.connect(lambda: self._download([self.player.queue.current] if self.player.queue.current else []))
        self.btn_dislike.clicked.connect(self._dislike_current)
        self.b_queue.toggled.connect(self.dock.setVisible)
        self.vol.valueChanged.connect(p.set_volume)
        self.seek.sliderPressed.connect(lambda: setattr(self, "_dragging", True))
        self.seek.sliderReleased.connect(self._seek_release)
        self.queue_list.itemDoubleClicked.connect(lambda it: p.jump(it.data(Qt.ItemDataRole.UserRole)) if it.data(Qt.ItemDataRole.UserRole) is not None else None)
        p.track_changed.connect(self._on_track)
        p.state_changed.connect(self._on_state)
        p.position.connect(self._on_position)
        p.queue_changed.connect(self._refresh_queue)
        p.queue_changed.connect(self._sync_now_page_queue)
        p.quality_changed.connect(self._on_quality)
        self.now_page.closed.connect(lambda: self._toggle_now_page(False))
        self.now_page.open_album.connect(lambda: (self._toggle_now_page(False), self._open_playing_album()))
        self.now_page.open_artist.connect(lambda: (self._toggle_now_page(False), self._search_playing("artist")))
        self.now_page.play_index.connect(self.player.jump)
        p.modes_changed.connect(self._on_modes)
        p.error.connect(lambda m: self.statusBar().showMessage(m, 6000))
        p.notice.connect(lambda m: self.statusBar().showMessage(m, 8000))
        self.downloads = offline.Downloads(self)
        self.downloads.message.connect(lambda m: self.statusBar().showMessage(m, 8000))
        self._downloading = 0
        self.downloads.changed.connect(self._on_downloads)
        self._wire_system()
        self.radio = AutoRadio(self.db, self.player, parent=self)
        self.radio.changed.connect(lambda m: self.statusBar().showMessage(m, 6000))
        self.b_auto.setChecked(self.db.get("autoplay", "1") == "1")
        self.b_flush.clicked.connect(self.radio.reshuffle)
        self.btn_new_tail.clicked.connect(self.radio.reshuffle)
        self.b_auto.toggled.connect(self._toggle_auto)
        self.covers.ready.connect(self._cover_ready)
        self._debounce = QTimer(self, singleShot=True, interval=350, timeout=self._run_search)
        self.search.textChanged.connect(lambda _t: self._debounce.start())
        self.search.returnPressed.connect(lambda: self._run_search(force=True))
        self.scope.currentIndexChanged.connect(lambda _i: self._run_search(force=True))
        for keys, fn in (("Space", p.toggle), ("Ctrl+Right", p.next), ("Ctrl+Left", p.prev)):
            sc = QShortcut(QKeySequence(keys), self)
            sc.setContext(Qt.ShortcutContext.ApplicationShortcut)
            sc.activated.connect(lambda f=fn: f() if not self.search.hasFocus() else None)
        QShortcut(QKeySequence("Ctrl+F"), self, activated=self.search.setFocus)
        QShortcut(QKeySequence("F5"), self, activated=self._force_discovery)
        QShortcut(QKeySequence("Del"), self.queue_list, activated=self._remove_queue_item)

    # -- sidebar / views ------------------------------------------------------------------
    def refresh_sidebar(self):
        keep = self.view
        self.sidebar.blockSignals(True)
        self.sidebar.clear()
        for label, kind in (("🏠  Accueil", "home"), ("📚  Bibliothèque", "library"), ("♥  Favoris", "favorites"), ("◎  Albums favoris", "fav_albums"), ("⤓  Téléchargés", "downloads"), ("♪  Reconnus", "recognized"),
                            ("🕘  Historique", "history"),
                            ("✦  Découvertes", "discover"), ("♻  À redécouvrir", "rediscover")):
            it = QListWidgetItem(label)
            it.setData(Qt.ItemDataRole.UserRole, (kind, None))
            self.sidebar.addItem(it)
        hdr = QListWidgetItem("PLAYLISTS")
        hdr.setFlags(Qt.ItemFlag.NoItemFlags)
        self.sidebar.addItem(hdr)
        new = QListWidgetItem("＋  Nouvelle playlist")
        new.setData(Qt.ItemDataRole.UserRole, ("new_playlist", None))
        self.sidebar.addItem(new)
        for pid, name, n in self.db.playlists():
            it = QListWidgetItem(f"♫  {name}  ({n})")
            it.setData(Qt.ItemDataRole.UserRole, ("playlist", pid))
            self.sidebar.addItem(it)
        party = QListWidgetItem("★  Soirée")
        party.setData(Qt.ItemDataRole.UserRole, ("party", None))
        self.sidebar.addItem(party)
        if not IS_WINDOWS:
            speakers = QListWidgetItem("♫  Enceintes")
            speakers.setData(Qt.ItemDataRole.UserRole, ("speakers", None))
            self.sidebar.addItem(speakers)
        st = QListWidgetItem("⚙  Réglages")
        st.setData(Qt.ItemDataRole.UserRole, ("settings", None))
        self.sidebar.addItem(st)
        for i in range(self.sidebar.count()):
            if self.sidebar.item(i).data(Qt.ItemDataRole.UserRole) == keep:
                self.sidebar.setCurrentRow(i)
        self.sidebar.blockSignals(False)

    def _on_sidebar(self, cur, _prev):
        if not cur:
            return
        kind, arg = cur.data(Qt.ItemDataRole.UserRole) or (None, None)
        if kind == "new_playlist":
            self._new_playlist()
        elif kind == "party":
            self._party_dialog()
            self._select_sidebar(self.view[0])
        elif kind == "speakers":
            self._speakers_dialog()
            self._select_sidebar(self.view[0])
        elif kind == "settings":
            self._settings_dialog()
            self._select_sidebar(self.view[0])
        elif kind:
            self.show_view(kind, arg)

    def show_view(self, kind: str, arg=None):
        # a refresh of the same list (♥ toggled, phone sync…) keeps what the user typed in the filter
        keep = self.search.text() if (kind, arg) == self.view and kind in LIST_VIEWS and self.scope.currentText() == "Cette liste" else ""
        self.view = (kind, arg)
        self.reasons = None
        self.btn_import.setVisible(kind == "library")
        self.btn_refresh_disc.setVisible(kind in ("home", "discover"))
        if kind != "fav_album":
            self._album = None if kind != "album" else getattr(self, "_album", None)
        self.btn_like_album.setVisible(kind == "fav_album")
        self.table.set_reorderable(kind == "playlist")
        self.table.setSelectionMode(QAbstractItemView.SelectionMode.ExtendedSelection)
        self.search.blockSignals(True)
        self.search.clear()
        self.search.blockSignals(False)
        self._filter_base = None
        self._set_scope_for(kind)
        if kind in ("home", "discover", "rediscover"):
            self._show_reco(kind)
        elif kind == "library":
            self.title.setText("Bibliothèque")
            self.tracks = self.db.local_tracks(existing_only=True)
            self.subtitle.setText(f"{len(self.tracks)} titres locaux")
            self.empty_msg = "Aucun fichier local.\nCliquez sur « Importer » pour ajouter un dossier ou des fichiers audio."
        elif kind == "favorites":
            self.title.setText("Favoris")
            self.tracks = self.db.favorites()
            self.subtitle.setText(f"{len(self.tracks)} titres")
            self.empty_msg = "Pas encore de favoris.\nClic droit sur un titre → Ajouter aux favoris (ou ♡ dans le lecteur)."
        elif kind == "fav_albums":
            self._fav_albums = {(a["artist"], a["name"]): a for a in self.db.favorite_albums()}
            self.tracks = [Track(f"album:{k[0]}|{k[1]}", "album", a["name"], a["artist"], "", 0, a["art"], f"album:{k[1]}") for k, a in self._fav_albums.items()]
            self.title.setText("Albums favoris")
            self.subtitle.setText(f"{len(self.tracks)} albums — double-clic pour l'ouvrir")
            self.empty_msg = "Aucun album dans les favoris.\nOuvre l'album d'un titre (clic sur son titre dans la barre du bas) puis « Liker l'album »."
        elif kind == "fav_album":
            a = getattr(self, "_fav_albums", {}).get(arg) or next((x for x in self.db.favorite_albums() if (x["artist"], x["name"]) == arg), None)
            self._album = {"name": arg[1], "artist": arg[0], "tracks": a["tracks"] if a else []}
            self.tracks = list(self._album["tracks"])
            self.title.setText(arg[1])
            self.subtitle.setText(f"{arg[0]} · {len(self.tracks)} titres")
            self.empty_msg = "Plus aucun titre de cet album dans les favoris."
            self._sync_like_album_button()
        elif kind == "recognized":
            self.title.setText("Titres reconnus")
            self.tracks, self.reasons = [], {}
            for at, title, artist, album, found in self.db.recognized():
                t = found or Track(f"rec:{at}", "search", title, artist, album, 0, "", f"search:{artist} {title}")
                when = time.strftime("%d/%m à %H:%M", time.localtime(at))
                self.tracks.append(t)
                self.reasons[t.id] = f"Reconnu le {when}" + ("" if found else " · introuvable sur YouTube, double-clic pour chercher")
            self.subtitle.setText(f"{len(self.tracks)} titres reconnus avec ♪ Reconnaître")
            self.empty_msg = "Aucun titre reconnu pour l'instant.\nUtilise ♪ Reconnaître en haut à droite."
        elif kind == "downloads":
            self.title.setText("Téléchargés")
            self.tracks = [t for t in self.db.all_tracks() if t.source != "local" and offline.path_for(t.uri)]
            self.subtitle.setText(self._downloads_subtitle(len(self.tracks)))
            self.empty_msg = "Aucun titre téléchargé.\nClic droit sur un titre → Télécharger."
        elif kind == "history":
            self.title.setText("Historique")
            self.tracks = self.db.history()
            self.subtitle.setText("Vos dernières écoutes")
            self.empty_msg = "Historique vide."
        elif kind == "playlist":
            name = next((n for i, n, _c in self.db.playlists() if i == arg), "Playlist")
            self.title.setText(name)
            self.tracks = self.db.playlist_tracks(arg)
            self.subtitle.setText(f"Playlist · {len(self.tracks)} titres — clic droit : réordonner, renommer, supprimer")
            self.empty_msg = "Playlist vide.\nClic droit sur un titre → Ajouter à une playlist."
        elif kind == "search":
            self.title.setText("Recherche")
            self.empty_msg = "Aucun résultat."
        if kind in LIST_VIEWS:
            self._filter_base = list(self.tracks)
            if keep:
                self.search.blockSignals(True); self.search.setText(keep); self.search.blockSignals(False)
                self._filter_list(keep)
                return
        self._redraw()

    def _cover_ready(self, src: str):
        """Hundreds of covers arrive one by one: coalesce them and patch only the affected cells (was a full redraw each: 35 s freeze)."""
        self._pending_covers.add(src)
        self._cover_timer.start()

    def _flush_covers(self):
        srcs, self._pending_covers = self._pending_covers, set()
        self.table.apply_cover(srcs, self.covers)
        cur = self.player.queue.current
        if cur and cur.art in srcs:
            self._on_track(cur)
        if self.center_stack.currentWidget() is self.now_page:
            self.now_page.flow.update()

    def _redraw(self):
        cur = self.player.queue.current
        favs = self.db.favorite_ids()  # one query, not one per row
        self.table.fill(self.tracks, favs, cur.id if cur else None, self.covers, getattr(self, "reasons", None) if self.view[0] in ("home", "discover", "rediscover", "recognized") else None, quick=self.view[0] == "search")
        has = bool(self.tracks)
        self.table.setVisible(has)
        status = ""
        if self.view[0] == "search" and self._yt_error:
            status = f"YouTube : {self._yt_error}"
        self.empty.setVisible(not has or bool(status))
        self.empty.setText(status if has else (status + "\n" if status else "") + getattr(self, "empty_msg", ""))
        has = has and self.view[0] != "fav_albums"
        self.btn_play.setEnabled(has)
        self.btn_shuf.setEnabled(has)

    # -- search -----------------------------------------------------------------------------
    def _set_scope_for(self, kind: str):
        """Lists (favourites, library, playlist, history) are searched in place by default; everywhere else the search is online."""
        in_list = kind in LIST_VIEWS
        self.scope.blockSignals(True)
        self.scope.setCurrentText("Cette liste" if in_list else "Tout")
        self.scope.blockSignals(False)
        self.search.setPlaceholderText("Filtrer cette liste…" if in_list else "Rechercher titres, artistes, albums… (local + YouTube)")

    def _filter_list(self, q: str):
        base = self._filter_base or []
        words = q.casefold().split()
        self.tracks = [t for t in base if all(w in f"{t.title} {t.artist} {t.album}".casefold() for w in words)] if words else list(base)
        self.table.set_reorderable(self.view[0] == "playlist" and not words)   # row indices differ while filtered
        n, total = len(self.tracks), len(base)
        self.subtitle.setText(f"{n} sur {total} titres" if words else f"{total} titres")
        self.empty_msg = "Aucun titre ne correspond." if words else getattr(self, "empty_msg", "")
        self._redraw()

    def _run_search(self, force: bool = False):
        q = self.search.text().strip()
        if self.scope.currentText() == "Cette liste":
            if self.view[0] in LIST_VIEWS:
                self._filter_list(q)
                return
            self.scope.blockSignals(True); self.scope.setCurrentText("Tout"); self.scope.blockSignals(False)  # no list here: go online
        if not q:
            if self.view[0] == "search":
                self.show_view("library")
                self._select_sidebar("library")
            return
        self._search_gen += 1
        gen = self._search_gen
        self._link_results = False
        if is_web_url(q):
            self._link_results = True
            return self._import_link(q, gen)
        scope = self.scope.currentText()
        self.view = ("search", None)
        self._filter_base = None
        self.sidebar.blockSignals(True)
        self.sidebar.clearSelection()
        self.sidebar.setCurrentRow(-1)
        self.sidebar.blockSignals(False)
        self.btn_import.hide()
        self.title.setText(f"Résultats pour « {q} »")
        local = self.db.search_local(q) if scope in ("Tout", "Local") else []
        self.tracks = local
        self._yt_error = ""
        self.subtitle.setText(f"{len(local)} titre(s) local(aux)" + (" · recherche en ligne…" if scope != "Local" and len(q) >= 2 else ""))
        self.empty_msg = "Aucun résultat local."
        self._redraw()
        if scope == "Local" or len(q) < 2:
            return
        self._remote_parts = {}
        self._remote_errors = {}
        self._local_hits = local
        wanted = {"Tout": ("audius", "youtube", "soundcloud"), "YouTube": ("youtube",), "Audius": ("audius",), "SoundCloud": ("soundcloud",)}[scope]
        searches = {"audius": audius_search, "youtube": youtube_search, "soundcloud": soundcloud_search}
        for name in wanted:
            fn = searches[name]
            job = _Job(lambda fn=fn: fn(q))
            job.sig.done.connect(lambda res, err, g=gen, n=name, loc=local, w=wanted: self._on_remote(g, n, w, loc, res, err))
            jobs.start(job)

    def _import_link(self, url: str, gen: int):
        self.view = ("search", None)
        self._filter_base = None
        self.sidebar.blockSignals(True); self.sidebar.clearSelection(); self.sidebar.setCurrentRow(-1); self.sidebar.blockSignals(False)
        self.btn_import.hide()
        self.title.setText("Lien collé")
        self.subtitle.setText("Lecture du lien…")
        self.tracks = []
        self._yt_error = ""
        self.empty_msg = "Lecture du lien…"
        self._redraw()
        if links.kind(url):
            job = _Job(lambda: links.read(url))
            job.sig.done.connect(lambda res, err, g=gen: self._on_link_content(g, res, err))
        else:
            job = _Job(lambda: web_import(url))
            job.sig.done.connect(lambda res, err, g=gen: self._on_link(g, res, err))
        jobs.start(job)

    def _on_link_content(self, gen, content, err):
        if gen != self._search_gen or self.view[0] != "search":
            return
        if err or not content:
            return self._on_link(gen, [], err or "Lien illisible")
        if not content.playlist:
            self.subtitle.setText("Recherche du titre sur YouTube…")
            wanted = content.wanted[0]
            job = _Job(lambda: [t for t in [links.match(wanted, youtube_search)] if t])
            job.sig.done.connect(lambda res, e, g=gen: self._on_link(g, res, e or ("" if res else f"« {wanted.title} » introuvable sur YouTube")))
            jobs.start(job)
            return
        count = len(content.tracks or content.wanted)
        self.title.setText(content.name)
        self.tracks = list(content.tracks)
        self.subtitle.setText(f"Playlist · {count} titres")
        self.empty_msg = f"{count} titres à chercher sur YouTube"
        self._redraw()
        ask = QMessageBox.question(self, "Importer la playlist", f"Importer « {content.name} » ({count} titres) dans une nouvelle playlist Pulse ?"
                                   + ("" if content.tracks else f"\n\nPulse cherche chaque titre sur YouTube : compte environ {max(1, count // 40)} minute(s)."))
        if ask == QMessageBox.StandardButton.Yes:
            self._import_playlist(content)

    def _import_playlist(self, content):
        pid = self.db.create_playlist(content.name)
        self.refresh_sidebar()
        if content.tracks:
            for t in content.tracks:
                self.db.add_to_playlist(pid, t)
            self.refresh_sidebar()
            self.statusBar().showMessage(f"Playlist « {content.name} » importée : {len(content.tracks)} titres", 8000)
            self.show_view("playlist", pid)
            return
        job = _ImportJob(content.wanted)
        state = {"found": 0}

        def progress(i, total, track):
            if track is not None:
                state["found"] += 1
                self.db.add_to_playlist(pid, track)
            self.statusBar().showMessage(f"Import de « {content.name} » : {i}/{total} ({state['found']} trouvés)…", 5000)
            if i % 10 == 0 or i == total:
                self.refresh_sidebar()
                if self.view == ("playlist", pid):
                    self.show_view("playlist", pid)

        job.sig.found.connect(progress)
        job.sig.done.connect(lambda *_a: self.statusBar().showMessage(
            f"Playlist « {content.name} » importée : {state['found']}/{len(content.wanted)} titres trouvés sur YouTube", 10000))
        jobs.start(job)
        self.show_view("playlist", pid)

    def _on_link(self, gen, res, err):
        if gen != self._search_gen or self.view[0] != "search":
            return
        self.tracks = res or []
        self.subtitle.setText(f"{len(self.tracks)} titre(s) — double-clic pour lire, ♥ pour ajouter aux favoris" if not err else "Lien illisible")
        self.empty_msg = err or "Aucun titre trouvé à cette adresse."
        self._redraw()

    def _on_remote(self, gen, name, wanted, local, res, err):
        if gen != self._search_gen or self.view[0] != "search":
            return
        res = res or []
        if self.db.get("prefer_local", "1") == "1" and res:
            idx = LocalIndex(self.db.local_tracks())
            res = [t for t in res if idx.find(t) is None]
        self._remote_parts[name] = res
        for rank, t in enumerate(res[:6]):
            WARMER.want(t.uri, rank)
        if err:
            self._remote_errors[name] = err
        merged = [t for n in ("audius", "youtube", "soundcloud") for t in self._remote_parts.get(n, [])]
        self.tracks = local + merged
        labels = {"audius": "Audius", "youtube": "YouTube", "soundcloud": "SoundCloud"}
        done = " · ".join(f"{len(self._remote_parts[n])} {labels[n]}" if n not in self._remote_errors else f"{labels[n]} indisponible" for n in wanted if n in self._remote_parts)
        waiting = [labels[n] for n in wanted if n not in self._remote_parts]
        self.subtitle.setText(f"{len(local)} local(aux) · {done}" + (f" · recherche {', '.join(waiting)}…" if waiting else ""))
        self._yt_error = "" if merged or local else next(iter(self._remote_errors.values()), "")
        self.empty_msg = "Aucun résultat."
        self._redraw()

    def _select_sidebar(self, kind):
        for i in range(self.sidebar.count()):
            d = self.sidebar.item(i).data(Qt.ItemDataRole.UserRole)
            if d and d[0] == kind:
                self.sidebar.blockSignals(True)
                self.sidebar.setCurrentRow(i)
                self.sidebar.blockSignals(False)

    # -- actions --------------------------------------------------------------------------------
    def _play_row(self, row: int):
        if 0 <= row < len(self.tracks):
            if self.view[0] == "fav_albums":
                return self._open_fav_album(row)
            if self.tracks[row].source == "search":
                return self._search_online(self.tracks[row].uri.removeprefix("search:"))
            if self.view[0] == "search" and not getattr(self, "_link_results", False) and self.db.get("autoplay", "1") == "1":
                # A search result plays THAT track and the radio continues from it — not the 15 other uploads of the same title.
                self.player.play_tracks([self.tracks[row]], 0)
            else:
                self.player.play_tracks(self.tracks, row)
            self.refresh_history_hint()

    def _play_view(self, shuffle: bool):
        playable = [t for t in self.tracks if t.source not in ("album", "search")]
        if playable:
            self.player.play_tracks(playable, 0, shuffle=shuffle)
            self.b_shuffle.setChecked(shuffle)

    def refresh_history_hint(self):
        if self.view[0] in ("history", "home"):
            QTimer.singleShot(1500, lambda: self.show_view(*self.view))

    def _import_menu(self):
        m = QMenu(self)
        m.addAction("Ajouter un dossier…", self._import_dir)
        m.addAction("Ajouter des fichiers…", self._import_files)
        m.exec(self.btn_import.mapToGlobal(self.btn_import.rect().bottomLeft()))

    def _import_dir(self):
        d = QFileDialog.getExistingDirectory(self, "Choisir un dossier de musique", str(Path.home() / "Music"))
        if d:
            self._import([Path(d)])

    def _import_files(self):
        fs, _ = QFileDialog.getOpenFileNames(self, "Choisir des fichiers audio", str(Path.home() / "Music"),
                                             "Audio (*.mp3 *.flac *.ogg *.oga *.opus *.m4a *.aac *.wav *.wma)")
        if fs:
            self._import([Path(f) for f in fs])

    def _import(self, paths):
        from .db import default_path
        cover_dir = default_path().parent / "covers"
        self.statusBar().showMessage("Analyse des fichiers…")
        job = _Job(lambda: scan_paths(paths, cover_dir))
        job.sig.done.connect(self._import_done)
        jobs.start(job)

    def _import_done(self, res, err):
        if err or res is None:
            self.statusBar().showMessage(err or "Import impossible", 6000)
            return
        tracks, bad = res
        self.db.remember(tracks)
        linked = BK.relink_after_import(self.db, tracks)  # placeholders restored from a backup get their real file
        msg = f"{len(tracks)} titre(s) ajouté(s)" + (f", {bad} illisible(s)" if bad else "") + (f", {linked} relié(s) à ta sauvegarde" if linked else "") if (tracks or bad) else "Aucun fichier audio trouvé"
        self.statusBar().showMessage(msg, 6000)
        if self.view[0] == "library":
            self.show_view("library")

    def _new_playlist(self, then: Track | None = None) -> int | None:
        name, ok = QInputDialog.getText(self, "Nouvelle playlist", "Nom :")
        if not ok or not name.strip():
            self._select_sidebar(self.view[0])
            return None
        pid = self.db.create_playlist(name)
        if then:
            self.db.add_to_playlist(pid, then)
        self.refresh_sidebar()
        return pid

    def _open_playing_album(self):
        t = self.player.queue.current
        if not t:
            return
        self._album_gen = getattr(self, "_album_gen", 0) + 1
        gen = self._album_gen
        self.view = ("album", t.id)
        self._filter_base = None
        self.sidebar.blockSignals(True); self.sidebar.clearSelection(); self.sidebar.setCurrentRow(-1); self.sidebar.blockSignals(False)
        self.btn_import.hide()
        self.btn_like_album.hide()
        self._album = None
        self.search.blockSignals(True); self.search.clear(); self.search.blockSignals(False)
        self._set_scope_for("album")
        self.title.setText(f"Album de « {t.title} »")
        self.subtitle.setText("Recherche de l'album…")
        self.tracks = []
        self.empty_msg = "Recherche de l'album…"
        self._redraw()
        job = _Job(lambda: find_album(t.title, t.artist, t.album if t.source == "local" else ""))
        job.sig.done.connect(lambda res, err, g=gen: self._on_album(g, res, err))
        jobs.start(job)

    def _on_album(self, gen, res, err):
        if gen != self._album_gen or self.view[0] != "album":
            return
        if err or not res:
            self.subtitle.setText(err or "Album introuvable")
            self.empty_msg = err or "Album introuvable"
            self._redraw()
            return
        self.tracks = res["tracks"]
        self._album = res
        self.db.set_album_info(res["artist"], res["name"], len(res["tracks"]))
        self.btn_like_album.show()
        self._sync_like_album_button()
        self.title.setText(res["name"])
        self.subtitle.setText(" · ".join(x for x in (res["artist"], str(res["year"]), f"{len(self.tracks)} titres") if x))
        self._redraw()

    def _album_is_liked(self) -> bool:
        a = self._album
        if not a or not a["tracks"]:
            return False
        info = self.db.album_infos().get((a["artist"], a["name"]))
        favs = self.db.favorite_ids()
        return bool(info and info.liked) or all(t.id in favs for t in a["tracks"])

    def _sync_like_album_button(self):
        liked = self._album_is_liked()
        self.btn_like_album.setText("♥ Album liké" if liked else "♡ Liker l'album")
        self.btn_like_album.setStyleSheet(f"color:{style.current().heart};" if liked else "")

    def _like_album(self):
        a = self._album
        if not a or not a["tracks"]:
            return
        liked = self._album_is_liked()
        tracks = [replace(t, album=a["name"], artist=a["artist"] or t.artist) for t in a["tracks"]]
        self.db.set_favorites(tracks, not liked)
        self.db.set_album_info(a["artist"], a["name"], len(tracks), not liked)
        self.lan.notify_data_changed()
        self.statusBar().showMessage(f"Album retiré des favoris" if liked else f"♥ Album ajouté aux favoris ({len(tracks)} titres)", 5000)
        if self.view[0] == "fav_album":
            self.show_view("fav_albums")
        else:
            self._sync_like_album_button()
            self._redraw()

    def _open_fav_album(self, row: int):
        t = self.tracks[row]
        self.show_view("fav_album", (t.artist, t.title))

    def _album_menu(self, row: int, pos):
        t = self.tracks[row]
        m = QMenu(self)
        key = (t.artist, t.title)
        m.addAction("Ouvrir l'album", lambda: self.show_view("fav_album", key))
        a = getattr(self, "_fav_albums", {}).get(key)
        if a:
            m.addAction("▶ Lire l'album", lambda: self.player.play_tracks(a["tracks"], 0))
            m.addAction("⤓ Télécharger l'album", lambda: self._download(list(a["tracks"])))
            m.addAction("Retirer l'album des favoris", lambda: self._unlike_album(a))
        m.exec(pos)

    def _unlike_album(self, a: dict):
        self.db.set_favorites(a["tracks"], False)
        self.db.set_album_info(a["artist"], a["name"], len(a["tracks"]), False)
        self.lan.notify_data_changed()
        self.show_view("fav_albums")

    def _search_playing(self, what: str):
        t = self.player.queue.current
        if t and getattr(t, what):
            self._search_online(getattr(t, what))

    def _artist_clicked(self, row: int):
        if not (0 <= row < len(self.tracks)) or not self.tracks[row].artist:
            return
        artist = self.tracks[row].artist
        if self.view[0] in LIST_VIEWS:
            self._filter_here(artist)
        else:
            self._search_online(artist)

    def _filter_here(self, text: str):
        self.scope.blockSignals(True); self.scope.setCurrentText("Cette liste"); self.scope.blockSignals(False)
        self.search.setText(text)   # textChanged -> debounce -> _filter_list
        self._debounce.stop(); self._run_search(force=True)

    def _search_online(self, text: str):
        self.scope.blockSignals(True); self.scope.setCurrentText("Tout"); self.scope.blockSignals(False)
        self.search.setText(text)
        self._debounce.stop(); self._run_search(force=True)

    def _row_menu(self, row: int, pos):
        if not (0 <= row < len(self.tracks)):
            return
        t = self.tracks[row]
        if self.view[0] == "fav_albums":
            return self._album_menu(row, pos)
        if t.source == "search":
            m = QMenu(self)
            m.addAction(f"Chercher « {t.artist} — {t.title} »", lambda: self._search_online(t.uri.removeprefix("search:")))
            m.exec(pos)
            return
        m = QMenu(self)
        picked = sorted({i.row() for i in self.table.selectionModel().selectedRows()})
        if len(picked) > 1 and row in picked:
            many = [self.tracks[r] for r in picked if r < len(self.tracks) and self.tracks[r].source != "local"]
            saved = [x for x in many if offline.path_for(x.uri)]
            m.addAction(f"⤓ Télécharger ({len(many) - len(saved)})", lambda: self._download(many)).setEnabled(len(many) > len(saved))
            m.addAction(f"Supprimer les téléchargements ({len(saved)})", lambda: self._delete_downloads(saved)).setEnabled(bool(saved))
            kind, arg = self.view
            chosen = [self.tracks[r] for r in picked if r < len(self.tracks)]
            if kind == "favorites":
                m.addAction(f"Retirer des favoris ({len(chosen)})", lambda: [self._toggle_fav(x) for x in chosen if self.db.is_favorite(x.id)])
            if kind == "playlist":
                m.addAction(f"Retirer de la playlist ({len(chosen)})", lambda: ([self.db.remove_from_playlist(arg, x.id) for x in chosen], self.show_view(kind, arg), self.refresh_sidebar()))
            m.exec(pos)
            return
        m.addAction("▶ Lire", lambda: self._play_row(row))
        m.addAction("Lire ensuite", lambda: self.player.add(t, next_=True))
        m.addAction("Ajouter à la file d'attente", lambda: self.player.add(t))
        fav = self.db.is_favorite(t.id)
        m.addAction("Retirer des favoris" if fav else "Ajouter aux favoris", lambda: self._toggle_fav(t))
        fb = self.db.feedback().get(t.id, ("", 0))[1]
        m.addAction("👍 Plus comme ça" if fb <= 0 else "Retirer le 👍", lambda: self._feedback(t, 1 if fb <= 0 else 0))
        m.addAction("👎 Pas intéressé" if fb >= 0 else "Retirer le 👎", lambda: self._feedback(t, -1 if fb >= 0 else 0))
        if t.artist:
            m.addAction(f"Chercher « {t.artist} » (local + YouTube)", lambda: self._search_online(t.artist))
            if self.view[0] in LIST_VIEWS:
                m.addAction(f"Cet artiste dans cette liste", lambda: self._filter_here(t.artist))
        if t.source != "local":
            if offline.path_for(t.uri):
                m.addAction("Supprimer le téléchargement", lambda: self._delete_downloads([t]))
            else:
                m.addAction("⤓ Télécharger", lambda: self._download([t]))
        if self.view[0] in ("favorites", "playlist"):
            m.addAction("⤓ Télécharger toute la liste", lambda: self._download(list(self.tracks)))
        sub = m.addMenu("Ajouter à une playlist")
        for pid, name, _n in self.db.playlists():
            sub.addAction(name, lambda p=pid: self._add_to_playlist(p, t))
        sub.addSeparator()
        sub.addAction("＋ Nouvelle playlist…", lambda: self._new_playlist(t))
        kind, arg = self.view
        if kind == "playlist":
            m.addSeparator()
            unfiltered = not self.search.text().strip()   # moving by row index only makes sense on the full list
            m.addAction("Monter", lambda: self._move(arg, row, row - 1)).setEnabled(unfiltered and row > 0)
            m.addAction("Descendre", lambda: self._move(arg, row, row + 1)).setEnabled(unfiltered and row < len(self.tracks) - 1)
            m.addAction("Retirer de la playlist", lambda: (self.db.remove_from_playlist(arg, t.id), self.show_view(kind, arg), self.refresh_sidebar()))
            m.addSeparator()
            m.addAction("Partager la playlist…", lambda: self._share_playlist(arg))
            m.addAction("Renommer la playlist…", lambda: self._rename_playlist(arg))
            m.addAction("Supprimer la playlist…", lambda: self._delete_playlist(arg))
        if kind == "library":
            m.addSeparator()
            m.addAction("Retirer de la bibliothèque", lambda: (self.db.remove_local(t.id), self.show_view("library")))
        m.exec(pos)

    def _add_to_playlist(self, pid, t):
        self.db.add_to_playlist(pid, t)
        self.refresh_sidebar()
        self.statusBar().showMessage("Ajouté à la playlist", 3000)

    def _move(self, pid, src, dst):
        self.db.move_in_playlist(pid, src, dst)
        self.show_view("playlist", pid)
        self.table.selectRow(dst)

    def _rename_playlist(self, pid):
        name, ok = QInputDialog.getText(self, "Renommer", "Nouveau nom :")
        if ok:
            self.db.rename_playlist(pid, name)
            self.refresh_sidebar()
            self.show_view("playlist", pid)

    def _sidebar_menu(self, pos):
        item = self.sidebar.itemAt(pos)
        kind, pid = (item.data(Qt.ItemDataRole.UserRole) if item else None) or (None, None)
        if kind != "playlist":
            return
        menu = QMenu(self)
        menu.addAction("⤓ Télécharger la playlist", lambda: self._download(self.db.playlist_tracks(pid)))
        menu.addAction("Partager…", lambda: self._share_playlist(pid))
        menu.addAction("Renommer…", lambda: self._rename_playlist(pid))
        menu.addAction("Supprimer…", lambda: self._delete_playlist(pid))
        menu.exec(self.sidebar.viewport().mapToGlobal(pos))

    def _delete_playlist(self, pid):
        if self.party and self.party.running and self.party.playlist_id == pid:
            self.statusBar().showMessage("Termine la soirée avant de supprimer sa playlist", 6000)
            return
        if QMessageBox.question(self, "Supprimer", "Supprimer cette playlist ? (les titres restent dans la bibliothèque)") == QMessageBox.StandardButton.Yes:
            viewing = self.view == ("playlist", pid)
            self.db.delete_playlist(pid)
            if viewing:
                self.view = ("library", None)
            self.refresh_sidebar()
            if viewing:
                self.show_view("library")
                self._select_sidebar("library")

    def _toggle_auto(self, on: bool):
        self.db.set("autoplay", "1" if on else "0")
        self.statusBar().showMessage("∞ Radio infinie " + ("activée" if on else "désactivée"), 3000)
        if on:
            self.player._check_low()

    def _toggle_fav(self, t: Track):
        liked = self.db.toggle_favorite(t)
        self.lan.notify_data_changed()
        if liked:  # a like changes the mood *now*: re-plan everything not played yet
            self.radio.refresh_upcoming(t, "∞ Radio : j'ajuste la suite d'après ton like")
        self._on_track(self.player.queue.current)
        if self.view[0] == "favorites":
            self.show_view("favorites")
        else:
            if self.view[0] == "album":
                self._sync_like_album_button()
            self._redraw()

    def _on_ext_fav(self, t: Track, liked: bool):
        self.lan.notify_data_changed()
        self.statusBar().showMessage(("♥ Ajouté aux favoris : " if liked else "Retiré des favoris : ") + t.title, 5000)
        if liked:
            self.radio.refresh_upcoming(t, "∞ Radio : j'ajuste la suite d'après ton like")
        if self.view[0] == "favorites":
            self.show_view("favorites")

    def _dislike_current(self):
        t = self.player.queue.current
        if t:
            self._feedback(t, -1)

    def _toggle_fav_current(self):
        if self.player.queue.current:
            self._toggle_fav(self.player.queue.current)

    # -- player events --------------------------------------------------------------------------
    def _recognize_menu(self):
        if getattr(self, "_recognize_cancel", None) is not None:
            self._recognize_cancel.set()
            self.statusBar().showMessage("♪ Écoute arrêtée", 4000)
            return
        if self.db.get("recognize_ok", "0") != "1":
            ask = QMessageBox.question(
                self, "Reconnaître un titre",
                "Pulse enregistre quelques secondes de son et les envoie à Shazam pour trouver le titre.\n\n"
                "C'est la seule fonction qui envoie du son hors de ton ordinateur. Elle passe par un accès non officiel à Shazam et peut cesser de marcher.\n\nContinuer ?")
            if ask != QMessageBox.StandardButton.Yes:
                return
            self.db.set("recognize_ok", "1")
        m = QMenu(self)
        m.addAction("Son de l'ordinateur (vidéo, autre lecteur…)", lambda: self._recognize("output"))
        m.addAction("Micro (musique dans la pièce)", lambda: self._recognize("mic"))
        m.exec(self.btn_recognize.mapToGlobal(self.btn_recognize.rect().bottomLeft()))

    def _recognize(self, source: str):
        self._recognize_cancel = threading.Event()
        cancel = self._recognize_cancel
        self.btn_recognize.setText("✕ Arrêter")
        self.statusBar().showMessage("♪ J'écoute (je m'arrête dès que je trouve, 13 s maximum)…", 15000)
        job = _Job(lambda: listen_and_recognize(source, cancel=cancel))
        job.sig.done.connect(self._recognized)
        jobs.start(job)
        QTimer.singleShot(60000, lambda: self._recognize_reset(cancel))

    def _recognize_reset(self, cancel=None):
        if cancel is None or cancel is getattr(self, "_recognize_cancel", None):
            self._recognize_cancel = None
            self.btn_recognize.setText("♪ Reconnaître")
            self.btn_recognize.setEnabled(True)

    def _recognized(self, match, err: str):
        self._recognize_reset()
        if err or not match:
            self.statusBar().showMessage(err or "♪ Titre non reconnu", 8000)
            return
        self.statusBar().showMessage(f"♪ {match.artist} — {match.title}", 8000)
        job = _Job(lambda: next(iter(youtube_search(f"{match.artist} {match.title}", 5)), None))
        job.sig.done.connect(lambda found, e, m=match: self._recognized_dialog(m, found, e))
        jobs.start(job)

    def _recognized_dialog(self, match, found, err: str):
        track = replace(found, title=match.title, artist=match.artist, album=match.album or found.album, art=match.art or found.art) if found else None
        self.db.add_recognized(match.title, match.artist, match.album, track)
        if self.view[0] == "recognized":
            self.show_view("recognized")
        box = QMessageBox(self)
        box.setWindowTitle("Titre reconnu")
        box.setText(f"<b>{match.title}</b><br>{match.artist}" + (f"<br>{match.album}" + (f" · {match.year}" if match.year else "") if match.album else ""))
        play = box.addButton("▶ Lire", QMessageBox.ButtonRole.AcceptRole)
        like = box.addButton("♥ Ajouter aux favoris", QMessageBox.ButtonRole.ActionRole)
        box.addButton("Fermer", QMessageBox.ButtonRole.RejectRole)
        if not track:
            play.setEnabled(False)
            like.setEnabled(False)
            box.setInformativeText(err or "Introuvable sur YouTube")
        box.exec()
        clicked = box.clickedButton()
        if track and clicked is play:
            self.player.play_tracks([track], 0)
        elif track and clicked is like:
            self.db.set_favorites([track], True)
            self.lan.notify_data_changed()
            self.statusBar().showMessage(f"♥ Ajouté aux favoris : {match.title}", 5000)
            self._on_track(self.player.queue.current)

    def _download(self, tracks: list[Track]):
        remote = [t for t in tracks if t.source != "local"]
        if not remote:
            self.statusBar().showMessage("Ce titre est déjà sur l'ordinateur", 4000)
            return
        self.db.remember(remote)
        self.downloads.add(remote)

    def _downloads_subtitle(self, count: int) -> str:
        status = self.downloads.status()
        return f"{count} titres" + (f"\n{status}" if status else " — Ctrl ou Maj + clic pour en sélectionner plusieurs")

    def _delete_downloads(self, tracks: list[Track]):
        for t in tracks:
            offline.remove(t.uri)
        self.statusBar().showMessage(f"{len(tracks)} téléchargement(s) supprimé(s)", 4000)
        self._on_downloads(refresh=True)

    def _on_downloads(self, refresh: bool = False):
        remaining = len(self.downloads.pending)
        refresh = refresh or remaining != self._downloading
        self._downloading = remaining
        if self.view[0] == "downloads":
            if refresh:
                self.show_view("downloads")
            else:
                self.subtitle.setText(self._downloads_subtitle(len(self.tracks)))
        self._sync_download_button(self.player.queue.current)

    def _sync_download_button(self, t: Track | None):
        self.btn_dl.setVisible(bool(t) and t.source != "local")
        if not t or t.source == "local":
            return
        saved = bool(offline.path_for(t.uri))
        self.btn_dl.setText("✓" if saved else "…" if t.uri in self.downloads.pending else "⤓")
        self.btn_dl.setEnabled(not saved and t.uri not in self.downloads.pending)
        self.btn_dl.setToolTip("Téléchargé" if saved else "Télécharger")

    def _on_track(self, t: Track | None):
        self._sync_download_button(t)
        if not t:
            self.now_title.setText("Rien en lecture")
            self.now_artist.setText("")
            self.cover.clear()
            self.btn_fav.setText("♡")
            self.now_page.set_track(None, None)
            self._toggle_now_page(False)
            return
        self.now_title.set_elided(t.title)
        self.now_artist.set_elided(t.artist)
        self.btn_fav.setText("♥" if self.db.is_favorite(t.id) else "♡")
        self.btn_fav.setStyleSheet(f"color:{style.current().heart};" if self.db.is_favorite(t.id) else "")
        pm = self.covers.get(t.art, urgent=True)
        if pm is not None and not pm.isNull():
            self.cover.setPixmap(pm.scaled(60, 60, Qt.AspectRatioMode.KeepAspectRatioByExpanding, Qt.TransformationMode.SmoothTransformation))
        else:
            self.cover.clear()
        self.now_page.set_track(t, pm)
        self._sync_now_page_queue()
        self.setWindowTitle(f"{t.title} — {t.artist} · {APP_NAME}")
        self._redraw()

    def _toggle_now_page(self, show: bool | None = None):
        if show is None:
            show = self.center_stack.currentWidget() is not self.now_page
        if show and not self.player.queue.current:
            return
        self.center_stack.setCurrentWidget(self.now_page if show else self.center_stack.widget(0))
        if show:
            self.now_page.flow.setFocus()

    def _sync_now_page_queue(self):
        q = self.player.queue
        self.now_page.set_queue([(i, q.tracks[i]) for i in q._order if 0 <= i < len(q.tracks)], q.index)

    def _on_quality(self, text: str):
        self.now_quality.setText(text)
        self.now_quality.setVisible(bool(text))
        self.now_page.set_quality(text)

    def _on_state(self, playing: bool, loading: bool):
        self.b_toggle.setText("⏳" if loading else "⏸" if playing else "▶")

    def _on_position(self, pos: float, dur: float):
        self.bridge.set_pos(int(pos * 1e6))
        self.t_cur.setText(fmt_time(pos))
        self.t_tot.setText(fmt_time(dur))
        if not self._dragging and dur > 0:
            self.seek.blockSignals(True)
            self.seek.setValue(int(pos / dur * 1000))
            self.seek.blockSignals(False)

    def _seek_release(self):
        self._dragging = False
        self.player.seek_fraction(self.seek.value() / 1000)

    def _on_modes(self, shuffle: bool, repeat: int):
        self.b_shuffle.setChecked(shuffle)
        self.b_repeat.setChecked(repeat != REPEAT_OFF)
        self.b_repeat.setText("⟳¹" if repeat == REPEAT_ONE else "⟲")

    QUEUE_BEHIND, QUEUE_AHEAD = 5, 25

    def _refresh_queue(self):
        """The panel shows a window (a few played, the current track, the next 25) — a 340-track list or a long radio tail stays
        readable. Each row remembers its real queue position."""
        self.queue_list.clear()
        q = self.player.queue
        n, cur = len(q.tracks), q.index
        lo = max(0, cur - self.QUEUE_BEHIND) if cur >= 0 else 0
        hi = min(n, (cur if cur >= 0 else 0) + 1 + self.QUEUE_AHEAD)
        if lo > 0:
            hint = QListWidgetItem(f"… {lo} titre(s) déjà joué(s)")
            hint.setFlags(Qt.ItemFlag.NoItemFlags)
            self.queue_list.addItem(hint)
        for i in range(lo, hi):
            t = q.tracks[i]
            it = QListWidgetItem(f"{'▶ ' if i == cur else ''}{'∞ ' if t.id in self.player._auto_ids else ''}{t.title} — {t.artist}")
            it.setData(Qt.ItemDataRole.UserRole, i)
            if i == cur:
                it.setForeground(QColor(style.current().accent))
            self.queue_list.addItem(it)
        if hi < n or self.player._backlog:
            more = QListWidgetItem(f"… et {max(0, n - hi) + len(self.player._backlog)} autre(s) titre(s) à suivre")
            more.setFlags(Qt.ItemFlag.NoItemFlags)
            self.queue_list.addItem(more)

    def _remove_queue_item(self):
        it = self.queue_list.currentItem()
        if it is not None and it.data(Qt.ItemDataRole.UserRole) is not None:
            index = it.data(Qt.ItemDataRole.UserRole)
            if self.party and 0 <= index < len(self.player.queue.tracks):
                self.party.requests.remove(self.player.queue.tracks[index].id)
            self.player.remove(index)

    def closeEvent(self, e):
        self.player.save_position()
        self.player.stop()
        try:
            self.lan.stop()
            self.ext.stop()
            if self.party:
                self.party.stop()
            if self.multi:
                self.multi.stop()
        except Exception:
            pass
        super().closeEvent(e)

    # -- smart behaviours (focus, devices, lock, media keys) ---------------------------------------
    def _flag(self, key: str, default: str = "1") -> bool:
        return self.db.get(key, default) == "1"

    def _focus_settings(self):
        ignore = {x.strip() for x in self.db.get("ignore_apps", "").split(",") if x.strip()}
        return self._flag("focus_pause"), self._flag("focus_duck"), ignore

    def _wire_system(self):
        p = self.player
        if not IS_WINDOWS:
            self.focus = FocusMonitor(self._focus_settings, self)
            self.focus.changed.connect(self._on_focus)
            self.focus.start()
            self.outputs = OutputWatcher(self)
            self.outputs.lost.connect(lambda n: self._flag("device_pause") and p.hold("device", "🎧 Sortie casque/Bluetooth perdue : pause"))
            self.outputs.back.connect(lambda n: p.release("device", "🎧 Sortie retrouvée : reprise"))
            self.outputs.start()
        self.bridge = Bridge(self)
        b = self.bridge
        b.play.connect(p.play); b.pause.connect(p.pause); b.play_pause.connect(p.toggle); b.stop.connect(p.stop)
        b.next.connect(self._smart_next); b.previous.connect(p.prev)
        b.seek.connect(lambda us: p.seek_seconds(max(0, p._mp.get_time() / 1000 + us / 1e6)))
        b.set_position.connect(lambda us: p.seek_seconds(us / 1e6))
        b.set_volume.connect(lambda v: self.vol.setValue(int(v * 100)))
        b.raise_window.connect(lambda: (self.showNormal(), self.activateWindow()))
        b.locked.connect(self._on_lock)
        p.track_changed.connect(lambda _t: self._push_mpris())
        p.state_changed.connect(lambda *_a: self._push_mpris())
        b.start()
        self.lan = LanServer(self.db, self.player, self)
        self.lan.synced.connect(self._on_phone_sync)
        self.lan.paired.connect(lambda n: self.statusBar().showMessage(f"☎ {n} est maintenant lié à ce PC", 8000))
        if self._flag("lan_enabled", "0"):
            self.lan.start()
        self.ext = ExtBridge(self.db, self)  # Chrome extension: ♥ from youtube.com
        self.ext.added.connect(self._on_ext_fav)
        self.ext.start()

    def _warm_rows(self, rows: list[int], priority: int) -> None:
        for r in rows:
            if 0 <= r < len(self.tracks) and self.tracks[r].source not in ("local", "album", "search"):
                WARMER.want(self.tracks[r].uri, priority)

    def _warm_visible(self) -> None:
        first = max(0, self.table.rowAt(0))
        self._warm_rows(list(range(first, min(len(self.tracks), first + 12))), 3)

    def _warm_favourites(self) -> None:
        for t in self.db.favorites()[:60]:
            if t.source != "local":
                WARMER.want(t.uri, 6)

    def _speakers_dialog(self):
        from .speakers import SINK, MultiOutput, SpeakersDialog
        if self.multi is None:
            self.multi = MultiOutput(self)
            self.multi.changed.connect(lambda on: self.player.set_output(SINK if on else ""))
        SpeakersDialog(self.multi, self.db, self).show()

    def _party_dialog(self):
        from .party import PartyDialog, PartyServer
        if self.party is None:
            self.party = PartyServer(self.db, self.player, self, radio=self.radio)
            self.party.changed.connect(self.refresh_sidebar)
        try:
            self.party.start()
        except OSError as e:
            self.statusBar().showMessage(f"Soirée impossible : {e}", 8000)
            return
        PartyDialog(self.party, self).show()

    def _share_playlist(self, pid):
        from .party import share_dialog
        name = next((n for i, n, _c in self.db.playlists() if i == pid), "Playlist")
        share_dialog(self, name, self.db.playlist_tracks(pid)).open()

    def _show_welcome(self):
        from .onboarding import Onboarding
        QTimer.singleShot(0, lambda: Onboarding(self).open())

    def apply_theme(self, key: str):
        t = style.set_current(key)
        self.setStyleSheet(qss(t))
        if hasattr(self, "now_page"):
            self.now_page.restyle()
        logo = ASSETS / "pulse-logo-48.png"
        if t.grayscale_logo:
            cached = default_path().parent / "pulse-logo-gray.png"
            cached.parent.mkdir(parents=True, exist_ok=True)
            if not cached.exists():
                QPixmap.fromImage(QPixmap(str(logo)).toImage().convertToFormat(QImage.Format.Format_Grayscale8)).save(str(cached))
            logo = cached
        self.brand.setText(f'<table><tr><td><img src="{logo}" width="30" height="30"></td>'
                           f'<td style="padding-left:8px;font-size:20px;font-weight:800;letter-spacing:-0.5px">{APP_NAME}</td></tr></table>')
        self.btn_dislike.setText("⊘" if t.grayscale_logo else "👎")
        if hasattr(self, "tracks"):
            self._redraw()
        self._on_track(self.player.queue.current)

    def _on_focus(self, action: str, app: str):
        p = self.player
        if action == PAUSE:
            p.set_duck(False)
            p.hold("audio", f"⏸ Pause auto : {app} joue du son")
        elif action == DUCK:
            p.release("audio")
            p.set_duck(True)
            self.statusBar().showMessage(f"🔉 Volume réduit pendant « {app} »", 5000)
        else:
            p.set_duck(False)
            p.release("audio", "▶ Reprise : l'autre son s'est arrêté")

    def _on_lock(self, locked: bool):
        if not self._flag("lock_pause"):
            return
        if locked:
            self.player.hold("lock", "🔒 Session verrouillée : pause")
        else:
            self.player.release("lock", "🔓 Session déverrouillée : reprise")

    def _push_mpris(self):
        p, t = self.player, self.player.queue.current
        status = "Playing" if p._playing else ("Paused" if t and (p._mp.get_state() == vlc.State.Paused or p.held) else "Stopped")
        meta = {}
        if t:
            art = t.art if t.art.startswith("http") else (f"file://{t.art}" if t.art else "")
            meta = {"id": t.id, "title": t.title, "artist": t.artist, "album": t.album, "length_us": int(t.duration * 1e6), "art": art}
        q = p.queue
        self.bridge.update(status, meta, int(max(0, p._mp.get_time()) * 1000), p.volume / 100,
                           bool(q.tracks), bool(q.tracks))

    def _settings_dialog(self):
        d = QDialog(self)
        d.setWindowTitle("Réglages")
        form = QFormLayout(d)
        boxes = {}
        for key, label in (("focus_pause", "Pause auto quand une autre appli joue du son (vidéo YouTube, film…)"),
                           ("focus_duck", "Baisser le volume pendant les appels / messages vocaux (Discord, Zoom…)"),
                           ("norm", "Normaliser le volume entre les titres (-14 LUFS)"),
                           ("prefer_local", "Préférer ma version locale d'un titre YouTube"),
                           ("lock_pause", "Pause au verrouillage de la session, reprise au déverrouillage"),
                           ("device_pause", "Pause si le casque / Bluetooth se déconnecte, reprise au retour")):
            cb = QCheckBox(label)
            cb.setChecked(self._flag(key))
            boxes[key] = cb
            form.addRow(cb)
        novelty = QComboBox()
        for v, lab in (("0", "Surtout du connu"), ("1", "Équilibré"), ("2", "Beaucoup de nouveautés")):
            novelty.addItem(lab, v)
        novelty.setCurrentIndex(max(0, novelty.findData(self.db.get("novelty", "2"))))
        form.addRow("Radio ∞ : nouveautés", novelty)
        theme_box = QComboBox()
        for k, th in THEMES.items():
            theme_box.addItem(th.label, k)
        theme_box.setCurrentIndex(max(0, theme_box.findData(self.db.get("theme", style.DEFAULT_THEME))))
        form.addRow("Thème", theme_box)
        fade = QComboBox()
        for v, lab in (("0", "Aucun"), ("2", "2 s"), ("3", "3 s"), ("5", "5 s"), ("8", "8 s")):
            fade.addItem(lab, v)
        fade.setCurrentIndex(max(0, fade.findData(self.db.get("fade", "3"))))
        form.addRow("Fondu entre les titres", fade)
        ignore = QLineEdit(self.db.get("ignore_apps", ""))
        ignore.setPlaceholderText("ex. Spotify, mpv (séparés par des virgules)")
        form.addRow("Applis ignorées par la pause auto", ignore)
        lan_box = QCheckBox("Liaison avec le téléphone sur le réseau local (télécommande + synchro)")
        lan_box.setChecked(self._flag("lan_enabled", "0"))
        boxes["lan_enabled"] = lan_box
        form.addRow(lan_box)
        b_pair = QPushButton("☎ Lier un téléphone…")
        b_pair.clicked.connect(lambda: self._pair_dialog(d))
        form.addRow("Téléphone", b_pair)
        b_welcome = QPushButton("Revoir l'accueil")
        b_welcome.clicked.connect(lambda: (d.reject(), self._show_welcome()))
        form.addRow("Première configuration", b_welcome)
        row = QHBoxLayout()
        b_save = QPushButton("⤓ Sauvegarder…")
        b_restore = QPushButton("♻ Restaurer…")
        b_save.setToolTip("Exporte favoris, playlists, avis, historique et réglages dans un fichier JSON")
        b_restore.setToolTip("Réimporte une sauvegarde (fusion : rien n'est supprimé)")
        b_save.clicked.connect(lambda: self._backup_now(d))
        b_restore.clicked.connect(lambda: self._restore_backup(d))
        row.addWidget(b_save)
        row.addWidget(b_restore)
        form.addRow("Sauvegarde", row)
        bb = QDialogButtonBox(QDialogButtonBox.StandardButton.Save | QDialogButtonBox.StandardButton.Cancel)
        bb.accepted.connect(d.accept)
        bb.rejected.connect(d.reject)
        form.addRow(bb)
        if d.exec():
            for k, cb in boxes.items():
                self.db.set(k, "1" if cb.isChecked() else "0")
            self._apply_lan_setting()
            self.db.set("novelty", novelty.currentData())
            self.db.set("theme", theme_box.currentData())
            self.apply_theme(theme_box.currentData())
            self.db.set("fade", fade.currentData())
            self.db.set("ignore_apps", ignore.text())
            self.statusBar().showMessage("Réglages enregistrés", 3000)

    # -- recommendations ---------------------------------------------------------------------------
    def _reco_inputs(self):
        favs = self.db.favorite_ids()
        every = self.db.all_tracks()
        by_id = {t.id: t for t in every}
        lib = [t for t in every if (t.source == "local" and os.path.exists(t.uri)) or t.id in favs]
        prof = R.build_profile(self.db.history_rows(), favs, by_id, self.db.playlist_members(), self.db.feedback())
        return prof, lib, by_id

    def _discovery_recs(self) -> list[R.Rec]:
        items, _age = self.db.load_discoveries()
        fb = self.db.feedback()
        return [R.Rec(t, sc, why) for t, why, sc in items if t.id not in fb or fb[t.id][1] > 0]

    def _show_reco(self, kind: str):
        prof, lib, _by = self._reco_inputs()
        recs_lib = R.score_library(prof, lib)
        dis = self._discovery_recs()
        self.btn_import.hide()
        if kind == "home":
            hour = datetime.datetime.now().hour
            greet = "Bonjour" if 5 <= hour < 12 else "Bon après-midi" if hour < 18 else "Bonsoir" if hour < 23 else "Bonne nuit"
            self.title.setText(greet)
            if prof.total_plays < 8:
                recs = R.cold_start(lib)
                self.subtitle.setText(f"Mix du jour — écoute un peu de musique ({prof.total_plays}/8 écoutes) pour que les suggestions te ressemblent")
            else:
                recs = R.blend(recs_lib, dis)
                self.subtitle.setText(f"Mix du jour — d'après {prof.total_plays} écoutes (durée, skips, favoris, playlists, heure)")
            self.empty_msg = "Importe de la musique ou écoutes-en : les suggestions apparaîtront ici."
        elif kind == "discover":
            self.title.setText("✦ Découvertes")
            recs = R.diversify(dis, 40)
            self.subtitle.setText("Nouveautés pour toi : radios YouTube lancées depuis tes artistes préférés" if recs else "Recherche de découvertes…")
            self.empty_msg = ("Écoute quelques titres : les découvertes se basent sur tes artistes préférés." if prof.total_plays < 8
                              else "Recherche de découvertes en cours… (clic sur ↻ Actualiser si rien n'apparaît)")
        else:
            self.title.setText("♻ À redécouvrir")
            recs = [r for r in recs_lib if r.reason.startswith(("À redécouvrir", "Pas encore écouté"))][:40]
            self.subtitle.setText("Dans ta bibliothèque : ce que tu aimes mais n'as pas écouté depuis longtemps")
            self.empty_msg = "Rien à redécouvrir pour l'instant."
        self.tracks = [r.track for r in recs]
        self.reasons = {r.track.id: r.reason for r in recs}
        self._yt_error = ""
        self._maybe_refresh_discovery(prof, lib, force=False)

    def _maybe_refresh_discovery(self, prof, lib, force: bool):
        _items, fetched = self.db.load_discoveries()
        if prof.total_plays < 8 or getattr(self, "_disco_busy", False) or self.db.get("source_youtube", "1") != "1":
            if force:
                self.statusBar().showMessage("Découvertes : déjà en cours…" if getattr(self, "_disco_busy", False)
                                             else "Découvertes : active la source YouTube et écoute quelques titres d'abord", 5000)
            return
        if not force and time.time() - fetched < 3 * 3600:
            return
        self._disco_busy = True
        known = self.db.favorite_ids() | set(prof.plays)
        yt_map = {t.id: self.db.yt_id_for(t.id) for t in lib}
        new_map: dict[str, str] = {}

        def find_id(t):
            if t.source == "youtube":
                return t.video_id
            if yt_map.get(t.id):
                return yt_map[t.id]
            try:
                hit = youtube_find(t.artist, t.title)
            except SourceError:
                return None
            if hit:
                new_map[t.id] = hit.video_id
                return new_map[t.id]
            return None

        def radio(vid):
            try:
                return youtube_radio(vid, 25)
            except SourceError:
                return []

        job = _Job(lambda: (R.discover(prof, lib, {t.id: t for t in lib}, known, find_id, radio), new_map))
        job.sig.done.connect(self._on_discovery)
        self.btn_refresh_disc.setEnabled(False)
        self.btn_refresh_disc.setText("Recherche…")
        self.statusBar().showMessage("✦ Recherche de découvertes… (une à deux minutes)", 90000)
        jobs.start(job)

    def _on_discovery(self, res, err):
        self._disco_busy = False
        self.btn_refresh_disc.setEnabled(True)
        self.btn_refresh_disc.setText("↻ Actualiser les découvertes")
        if err or not res:
            self.statusBar().showMessage(f"Découvertes : {err or 'aucun résultat'}", 6000)
            return
        recs, new_map = res
        if not recs:
            self.statusBar().showMessage("Découvertes : rien de nouveau trouvé cette fois, réessaie dans un moment", 6000)
            return
        for tid, vid in new_map.items():
            self.db.set_yt_id(tid, vid)
        self.db.save_discoveries([(r.track, r.reason, r.score) for r in recs[:60]])
        self.statusBar().showMessage(f"✦ {len(recs)} découverte(s) prête(s)", 5000)
        if self.view[0] in ("home", "discover"):
            self.show_view(*self.view)

    def _feedback(self, t: Track, value: int):
        self.db.set_feedback(t, value)
        self.lan.notify_data_changed()
        if value > 0:
            self.radio.refresh_upcoming(t, "∞ Radio : j'ajuste la suite d'après ton 👍")
        elif value < 0:
            cur = self.player.queue.current
            self.radio.refresh_upcoming(None, "∞ Radio : noté, j'évite ce genre de titres")
            if cur and cur.id == t.id:
                self.player.next()
        self.statusBar().showMessage({1: "👍 Noté : plus de titres comme ça", -1: "👎 Noté : ce titre/artiste sera évité", 0: "Avis retiré"}[value], 4000)
        if self.view[0] in ("home", "discover", "rediscover"):
            self.show_view(*self.view)

    def _force_discovery(self):
        prof, lib, _ = self._reco_inputs()
        self._maybe_refresh_discovery(prof, lib, force=True)

    # -- backup / restore ----------------------------------------------------------------------------
    def _backup_now(self, parent):
        name = time.strftime("pulse-backup-%Y%m%d.json")
        path, _ = QFileDialog.getSaveFileName(parent, "Sauvegarder", str(Path.home() / name), "Sauvegarde Pulse (*.json)")
        if not path:
            return
        try:
            BK.write_backup(self.db, path)
        except OSError as e:
            QMessageBox.warning(parent, "Sauvegarde", f"Écriture impossible : {e}")
            return
        self.statusBar().showMessage(f"⤓ Sauvegarde enregistrée : {path}", 8000)

    def _restore_backup(self, parent):
        path, _ = QFileDialog.getOpenFileName(parent, "Restaurer une sauvegarde", str(Path.home()), "Sauvegarde Pulse (*.json)")
        if not path:
            return
        try:
            data = BK.read_backup(path)
        except BK.BackupError as e:
            QMessageBox.warning(parent, "Restauration", str(e))
            return
        when = datetime.datetime.fromtimestamp(data.get("exportedAt", 0) / 1000).strftime("%d/%m/%Y %H:%M")
        info = (f"Sauvegarde du {when} ({data.get('app', '?')}) : {len(data.get('favorites', []))} favoris, "
                f"{len(data.get('playlists', []))} playlists, {len(data.get('history', []))} écoutes.\n\n"
                "Elle sera FUSIONNÉE avec tes données actuelles (rien n'est supprimé). Continuer ?")
        if QMessageBox.question(parent, "Restaurer", info) != QMessageBox.StandardButton.Yes:
            return
        try:
            summary = BK.import_backup(self.db, data)
        except BK.BackupError as e:
            QMessageBox.warning(parent, "Restauration", str(e))
            return
        self.refresh_sidebar()
        self.show_view(*self.view) if self.view[0] != "search" else self.show_view("library")
        self.statusBar().showMessage("♻ " + summary.text(), 12000)
        QMessageBox.information(parent, "Restauration terminée", summary.text())

    # -- phone link ------------------------------------------------------------------------------------------
    def _quick_next(self, row: int):
        if 0 <= row < len(self.tracks):
            t = self.tracks[row]
            self.player.add(t, next_=True)
            self.statusBar().showMessage(f"⏭ « {t.title} » sera lu ensuite", 4000)

    def _smart_next(self):
        """Next with nothing queued asks the infinite radio for a track first: the button is never dead."""
        self.radio.ensure_next()
        self.player.next()

    def _apply_lan_setting(self):
        if self._flag("lan_enabled", "0") and not self.lan.running:
            self.lan.start()
        elif not self._flag("lan_enabled", "0") and self.lan.running:
            self.lan.stop()

    def _pair_dialog(self, parent):
        """Shows a one-time code + the certificate fingerprint to compare on the phone."""
        if not self.lan.running:
            self.db.set("lan_enabled", "1")
            self.lan.start()
        code, fp = self.lan.start_pairing()
        d = QDialog(parent)
        d.setWindowTitle("Lier un téléphone")
        lay = QVBoxLayout(d)
        addrs = ", ".join(f"{ip}:{self.lan.port}" for ip in local_ips()) or f"port {self.lan.port}"
        big = QLabel(f"<h1 style='letter-spacing:6px'>{code[:3]} {code[3:]}</h1>")
        big.setAlignment(Qt.AlignmentFlag.AlignCenter)
        lay.addWidget(QLabel("Sur le téléphone : Pulse → ⚙ Réglages → « Lier un PC », puis saisis ce code."))
        lay.addWidget(big)
        lay.addWidget(QLabel(f"Vérifie que l'empreinte affichée sur le téléphone est : <b>{fp}</b>"))
        lay.addWidget(QLabel(f"<span style='color:#A3A3B8'>Adresse (si la détection automatique échoue) : {addrs}<br>Le code expire dans 5 minutes et ne sert qu'une fois.</span>"))
        peers = QListWidget()
        for did, name in self.lan.peers():
            it = QListWidgetItem(f"☎ {name}")
            it.setData(Qt.ItemDataRole.UserRole, did)
            peers.addItem(it)
        lay.addWidget(QLabel("Appareils liés :"))
        lay.addWidget(peers)
        b_rm = QPushButton("Retirer l'appareil sélectionné")
        b_rm.clicked.connect(lambda: (self.lan.remove_peer(peers.currentItem().data(Qt.ItemDataRole.UserRole)), peers.takeItem(peers.currentRow())) if peers.currentItem() else None)
        lay.addWidget(b_rm)
        bb = QDialogButtonBox(QDialogButtonBox.StandardButton.Close)
        bb.rejected.connect(d.reject)
        bb.accepted.connect(d.accept)
        lay.addWidget(bb)
        self.lan.paired.connect(lambda n: (d.accept(), None))
        d.exec()
        self.lan.stop_pairing()

    def _on_phone_sync(self, summary):
        self.refresh_sidebar()
        if self.view[0] != "search":
            self.show_view(*self.view)
        self.statusBar().showMessage("☎ Synchronisé avec le téléphone : " + summary.text(), 6000)

