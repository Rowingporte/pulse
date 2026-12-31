import os
import sys
from pathlib import Path

__version__ = "2.0.0"
APP_NAME = "Pulse"
IS_WINDOWS = sys.platform == "win32"
FROZEN = bool(getattr(sys, "frozen", False))
ASSETS = Path(__file__).parent / "assets"


def _bundled_vlc() -> None:
    root = Path(getattr(sys, "_MEIPASS", Path(sys.executable).parent)) / "vlc"
    if not (root / "libvlc.dll").exists():
        return
    os.environ.setdefault("PYTHON_VLC_LIB_PATH", str(root / "libvlc.dll"))
    os.environ.setdefault("PYTHON_VLC_MODULE_PATH", str(root))
    os.environ.setdefault("VLC_PLUGIN_PATH", str(root / "plugins"))
    os.add_dll_directory(str(root))


if IS_WINDOWS and FROZEN:
    _bundled_vlc()


def app_icon():
    """The Pulse logo as a multi-size QIcon (window, taskbar, alt-tab). Needs a QGuiApplication."""
    from PyQt6.QtGui import QIcon
    icon = QIcon()
    for size in (16, 24, 32, 48, 64, 128, 256, 512):
        f = ASSETS / f"pulse-logo-{size}.png"
        if f.exists():
            icon.addFile(str(f))
    return icon
