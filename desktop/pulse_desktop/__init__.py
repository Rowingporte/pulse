from pathlib import Path

APP_NAME = "Pulse"
ASSETS = Path(__file__).parent / "assets"


def app_icon():
    """The Pulse logo as a multi-size QIcon (window, taskbar, alt-tab). Needs a QGuiApplication."""
    from PyQt6.QtGui import QIcon
    icon = QIcon()
    for size in (16, 24, 32, 48, 64, 128, 256, 512):
        f = ASSETS / f"pulse-logo-{size}.png"
        if f.exists():
            icon.addFile(str(f))
    return icon
