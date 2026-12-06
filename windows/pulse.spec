from pathlib import Path

from PyInstaller.utils.hooks import collect_data_files, collect_submodules

here = Path(SPECPATH)
root = here.parent
import os
vlc_dir = Path(os.environ["PULSE_VLC_DIR"]) if os.environ.get("PULSE_VLC_DIR") else None

datas = [(str(root / "desktop" / "pulse_desktop" / "assets"), "pulse_desktop/assets")]
datas += collect_data_files("ytmusicapi")
datas += collect_data_files("zeroconf")
binaries = []
if vlc_dir:
    binaries += [(str(vlc_dir / "libvlc.dll"), "vlc"), (str(vlc_dir / "libvlccore.dll"), "vlc")]
    unused = {"video_output", "video_filter", "video_chroma", "video_splitter", "visualization", "gui", "lua", "spu", "text_renderer", "stream_out", "mux", "services_discovery"}
    datas += [(str(d), f"vlc/plugins/{d.name}") for d in sorted((vlc_dir / "plugins").iterdir()) if d.is_dir() and d.name not in unused]

hidden = collect_submodules("yt_dlp") + collect_submodules("ytmusicapi") + ["segno", "ifaddr", "zeroconf._utils.ipaddress", "zeroconf._handlers.answers"]

a = Analysis(
    [str(here / "launcher.py")],
    pathex=[str(root / "desktop")],
    binaries=binaries,
    datas=datas,
    hiddenimports=hidden,
    excludes=["tkinter", "gi"],
)
pyz = PYZ(a.pure)
gui = EXE(pyz, a.scripts, [], exclude_binaries=True, name="Pulse", console=False, icon=str(here / "pulse.ico"))
tool = EXE(pyz, a.scripts, [], exclude_binaries=True, name="pulse-tool", console=True, icon=str(here / "pulse.ico"))
coll = COLLECT(gui, tool, a.binaries, a.datas, name="Pulse")
