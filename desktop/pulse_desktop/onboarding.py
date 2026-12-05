from __future__ import annotations

from PyQt6.QtCore import Qt
from PyQt6.QtWidgets import QDialog, QHBoxLayout, QLabel, QPushButton, QStackedWidget, QVBoxLayout, QWidget

from .style import DEFAULT_THEME, THEMES


def needs_onboarding(db) -> bool:
    if db.get("onboarded", "0") == "1":
        return False
    if db.history() or db.favorites():
        db.set("onboarded", "1")
        return False
    return True


class Onboarding(QDialog):
    def __init__(self, window):
        super().__init__(window)
        self.window_ = window
        self.setWindowTitle("Bienvenue dans Pulse")
        self.setMinimumSize(520, 360)
        self.pages = QStackedWidget()
        self.pages.addWidget(self._page("Bienvenue dans Pulse", "Ta musique et YouTube, sans publicité et sans compte.\n\n"
                                        "Quelques réglages rapides, tout reste modifiable ensuite dans ⚙ Réglages.", []))
        themes = []
        for key, theme in THEMES.items():
            b = QPushButton(theme.label.replace("&", "&&"), checkable=True, autoExclusive=True, objectName="choice")
            b.setChecked(key == window.db.get("theme", DEFAULT_THEME))
            b.clicked.connect(lambda _c=False, k=key: self._set_theme(k))
            themes.append(b)
        self.pages.addWidget(self._page("Choisis ton thème", "L'aperçu s'applique tout de suite.", themes))
        folder = QPushButton("📁 Ajouter un dossier de musique…")
        folder.clicked.connect(lambda: window._import_dir())
        self.pages.addWidget(self._page("Ta musique", "Si tu as des fichiers audio sur ce PC, ajoute leur dossier. "
                                        "Sinon, passe : la recherche YouTube marche sans rien importer.", [folder]))
        pair = QPushButton("📱 Lier un téléphone…")
        pair.clicked.connect(lambda: window._pair_dialog(self))
        self.pages.addWidget(self._page("PC et téléphone", "Installe Pulse sur ton téléphone, connecte-le au même Wi-Fi, puis lie-les pour "
                                        "télécommander ce PC et synchroniser favoris, playlists et historique.\n\n"
                                        "Cela active un serveur sur ton réseau local. Facultatif.", [pair]))
        self.back = QPushButton("Retour")
        self.skip = QPushButton("Passer")
        self.next = QPushButton("Suivant", objectName="primary")
        self.back.clicked.connect(lambda: self._go(-1))
        self.next.clicked.connect(lambda: self._go(1))
        self.skip.clicked.connect(self.accept)
        nav = QHBoxLayout()
        nav.addWidget(self.skip)
        nav.addStretch(1)
        nav.addWidget(self.back)
        nav.addWidget(self.next)
        layout = QVBoxLayout(self)
        layout.setContentsMargins(24, 24, 24, 16)
        layout.addWidget(self.pages, 1)
        layout.addLayout(nav)
        self.finished.connect(lambda _r: window.db.set("onboarded", "1"))
        self._go(0)

    def _page(self, title: str, text: str, buttons: list) -> QWidget:
        page = QWidget()
        layout = QVBoxLayout(page)
        head = QLabel(title, objectName="h1")
        body = QLabel(text, objectName="muted")
        body.setWordWrap(True)
        layout.addWidget(head)
        layout.addWidget(body)
        layout.addSpacing(16)
        for b in buttons:
            layout.addWidget(b, alignment=Qt.AlignmentFlag.AlignLeft)
        layout.addStretch(1)
        return page

    def _set_theme(self, key: str) -> None:
        self.window_.db.set("theme", key)
        self.window_.apply_theme(key)

    def _go(self, step: int) -> None:
        index = self.pages.currentIndex() + step
        if index >= self.pages.count():
            self.accept()
            return
        self.pages.setCurrentIndex(max(0, index))
        last = self.pages.currentIndex() == self.pages.count() - 1
        self.back.setVisible(self.pages.currentIndex() > 0)
        self.skip.setVisible(not last)
        self.next.setText("Terminer" if last else "Suivant")
