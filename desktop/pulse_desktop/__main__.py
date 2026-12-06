import sys


def _run_tool() -> int | None:
    if len(sys.argv) > 1 and sys.argv[1] == "--yt-dlp":
        import yt_dlp
        try:
            yt_dlp.main(sys.argv[2:])
        except SystemExit as e:
            return e.code if isinstance(e.code, int) else 0
        return 0
    if len(sys.argv) > 1 and sys.argv[1] == "--selftest":
        return _selftest()
    return None


def _selftest() -> int:
    import os
    os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
    import tempfile
    import vlc
    from PyQt6.QtWidgets import QApplication
    from .db import Database
    from .ui import MainWindow
    app = QApplication(sys.argv)
    instance = vlc.Instance("--no-video", "--quiet")
    if instance is None:
        print("libvlc introuvable")
        return 2
    win = MainWindow(Database(os.path.join(tempfile.mkdtemp(), "t.db")))
    win.show()
    import yt_dlp
    print("selftest ok", vlc.libvlc_get_version().decode(), yt_dlp.version.__version__, win.windowTitle())
    return 0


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
    code = _run_tool()
    sys.exit(main() if code is None else code)
