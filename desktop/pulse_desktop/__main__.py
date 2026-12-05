import sys

from PyQt6.QtWidgets import QApplication

from . import APP_NAME, app_icon
from . import crashlog
from .db import Database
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
    if prior:
        win.statusBar().showMessage(f"⚠ Un plantage précédent a été enregistré : {prior}", 15000)
    return app.exec()


if __name__ == "__main__":
    sys.exit(main())
