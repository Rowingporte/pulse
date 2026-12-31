"""First-run onboarding (package C): Bienvenue, Ta musique, PC et téléphone (no theme page)."""
from __future__ import annotations

from PyQt6.QtCore import QObject, pyqtSignal, pyqtSlot

from .props import prop


def needs_onboarding(db) -> bool:
    if db.get("onboarded", "0") == "1":
        return False
    if db.history() or db.favorites():
        db.set("onboarded", "1")
        return False
    return True


class OnboardingBridge(QObject):
    changed = pyqtSignal()

    def __init__(self, core, parent=None):
        super().__init__(parent)
        self.core = core
        self._needed = needs_onboarding(core.db)

    needed = prop(bool, "_needed", changed)

    @pyqtSlot()
    def finish(self) -> None:
        self.core.db.set("onboarded", "1")
        if self._needed:
            self._needed = False
            self.changed.emit()

    @pyqtSlot()
    def addFolder(self) -> None:
        self.core.bridges["library"].importFolder()
