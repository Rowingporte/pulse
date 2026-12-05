import sys

from PyQt6.QtCore import QTimer
from PyQt6.QtWidgets import QApplication

from . import APP_NAME, app_icon
from . import crashlog
from .db import Database
from .onboarding import Onboarding, needs_onboarding
from .ui import MainWindow


def main() -> int:
    prior = crashlog.previous_crash()
    crashlog.install()
    app = QApplication(sys.argv)
    app.setApplicationName(APP_NAME)
    app.setWindowIcon(app_icon())
    app.setDesktopFileName("pulse-desktop")
    win = MainWindow(Database())
    win.show()
    if needs_onboarding(win.db):
        QTimer.singleShot(0, lambda: Onboarding(win).open())
    if prior:
        win.statusBar().showMessage(f"⚠ Un plantage précédent a été enregistré : {prior}", 15000)
    return app.exec()


if __name__ == "__main__":
    sys.exit(main())
