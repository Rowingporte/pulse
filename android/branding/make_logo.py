"""Single source of truth for the Pulse logo. Generates:
  branding/pulse-logo.svg + PNGs (16..512)            (desktop launcher / window icon)
  Android adaptive icon (background, foreground, monochrome), in-app mark, splash
  ../pulse-desktop/pulse_desktop/assets/*              (window icon, sidebar mark)
Run with the desktop venv (needs PyQt6 QtSvg):  ../pulse-desktop/.venv/bin/python branding/make_logo.py
Change the colours / the path below to re-skin the product."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DESK = ROOT.parent / "pulse-desktop" / "pulse_desktop" / "assets"
RES = ROOT / "app/src/main/res"

VIOLET, CORAL = "#8B5CF6", "#FB7185"
BG_TOP, BG_BOTTOM = "#1D1A33", "#0B0B12"
# The pulse line on a 512 grid (x, y): flat, bump, deep trough, tall peak, flat — reads as heartbeat AND sound wave.
PTS = [(70, 268), (158, 268), (210, 170), (274, 376), (336, 116), (384, 268), (442, 268)]
STROKE = 36

SVG = f"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512" width="512" height="512">
  <defs>
    <linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{BG_TOP}"/><stop offset="1" stop-color="{BG_BOTTOM}"/></linearGradient>
    <linearGradient id="line" x1="70" y1="0" x2="442" y2="0" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="{VIOLET}"/><stop offset="1" stop-color="{CORAL}"/></linearGradient>
    <radialGradient id="glow" cx="50%" cy="50%" r="50%"><stop offset="0" stop-color="{VIOLET}" stop-opacity="0.35"/><stop offset="1" stop-color="{VIOLET}" stop-opacity="0"/></radialGradient>
  </defs>
  <rect width="512" height="512" rx="116" fill="url(#bg)"/>
  <circle cx="256" cy="256" r="230" fill="url(#glow)"/>
  <polyline points="{' '.join(f'{x},{y}' for x, y in PTS)}" fill="none" stroke="url(#line)" stroke-width="{STROKE}" stroke-linecap="round" stroke-linejoin="round"/>
</svg>
"""


def android_points(size_dp: float):
    """Map the 512 grid into the central `size_dp` of a 108 dp adaptive-icon canvas (safe zone is 66 dp)."""
    xs = [x for x, _ in PTS]; ys = [y for _, y in PTS]
    cx, cy = (min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2
    s = size_dp / (max(xs) - min(xs) + STROKE)
    return [(round(54 + (x - cx) * s, 2), round(54 + (y - cy) * s, 2)) for x, y in PTS], round(STROKE * s, 2), s


def path_data(pts) -> str:
    return "M" + " L".join(f"{x},{y}" for x, y in pts)


def vector(width, body, viewport=108) -> str:
    return (f'<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"\n'
            f'    android:width="{width}dp" android:height="{width}dp" android:viewportWidth="{viewport}" android:viewportHeight="{viewport}">\n{body}</vector>\n')


def stroke_path(pts, w, color_attr) -> str:
    return (f'    <path android:pathData="{path_data(pts)}" android:strokeWidth="{w}" android:strokeLineCap="round" android:strokeLineJoin="round"\n'
            f'        android:fillColor="#00000000" {color_attr}/>\n')


def gradient_stroke(pts, w, x0, x1) -> str:
    return (f'    <path android:pathData="{path_data(pts)}" android:strokeWidth="{w}" android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000">\n'
            f'        <aapt:attr name="android:strokeColor"><gradient android:type="linear" android:startX="{x0}" android:startY="54" android:endX="{x1}" android:endY="54" '
            f'android:startColor="{VIOLET}" android:endColor="{CORAL}"/></aapt:attr>\n    </path>\n')


def write(path: Path, text: str):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text)


def main():
    from PyQt6.QtCore import QByteArray, Qt
    from PyQt6.QtGui import QGuiApplication, QImage, QPainter
    from PyQt6.QtSvg import QSvgRenderer
    app = QGuiApplication.instance() or QGuiApplication([])

    (ROOT / "branding").mkdir(exist_ok=True)
    write(ROOT / "branding/pulse-logo.svg", SVG)
    DESK.mkdir(parents=True, exist_ok=True)
    write(DESK / "pulse-logo.svg", SVG)
    renderer = QSvgRenderer(QByteArray(SVG.encode()))
    for size in (16, 24, 32, 48, 64, 128, 256, 512):
        img = QImage(size, size, QImage.Format.Format_ARGB32)
        img.fill(Qt.GlobalColor.transparent)
        p = QPainter(img)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        renderer.render(p)
        p.end()
        img.save(str(ROOT / f"branding/pulse-logo-{size}.png"))
        img.save(str(DESK / f"pulse-logo-{size}.png"))

    # --- Android: adaptive icon (66 dp safe zone), monochrome (Android 13 themed icons), in-app mark, splash
    pts, w, s = android_points(54)
    x0, x1 = min(x for x, _ in pts), max(x for x, _ in pts)
    write(RES / "drawable/ic_launcher_fg.xml", vector(108, gradient_stroke(pts, w, x0, x1)))
    write(RES / "drawable/ic_launcher_mono.xml", vector(108, stroke_path(pts, w, 'android:strokeColor="#000000"')))
    write(RES / "drawable/ic_launcher_bg.xml", vector(108,
        f'    <path android:pathData="M0,0h108v108h-108z"><aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="54" android:startY="0" '
        f'android:endX="54" android:endY="108" android:startColor="{BG_TOP}" android:endColor="{BG_BOTTOM}"/></aapt:attr></path>\n'
        f'    <path android:pathData="M54,54m-40,0a40,40 0 1,1 80,0a40,40 0 1,1 -80,0"><aapt:attr name="android:fillColor"><gradient android:type="radial" android:centerX="54" '
        f'android:centerY="54" android:gradientRadius="40" android:startColor="#598B5CF6" android:endColor="#008B5CF6"/></aapt:attr></path>\n'))
    adaptive = ('<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
                '    <background android:drawable="@drawable/ic_launcher_bg"/>\n    <foreground android:drawable="@drawable/ic_launcher_fg"/>\n'
                '    <monochrome android:drawable="@drawable/ic_launcher_mono"/>\n</adaptive-icon>\n')
    write(RES / "mipmap-anydpi-v26/ic_launcher.xml", adaptive)
    write(RES / "mipmap-anydpi-v26/ic_launcher_round.xml", adaptive)
    # in-app / splash mark: rounded-square logo, full-bleed 108 viewport
    xs = [x for x, _ in PTS]
    full, wf, _ = android_points(66)
    fx0, fx1 = min(x for x, _ in full), max(x for x, _ in full)
    mark_bg = (f'    <path android:pathData="M24,0h60a24,24 0 0 1 24,24v60a24,24 0 0 1 -24,24h-60a24,24 0 0 1 -24,-24v-60a24,24 0 0 1 24,-24z">'
               f'<aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="54" android:startY="0" android:endX="54" android:endY="108" '
               f'android:startColor="{BG_TOP}" android:endColor="{BG_BOTTOM}"/></aapt:attr></path>\n')
    write(RES / "drawable/logo_mark.xml", vector(108, mark_bg + gradient_stroke(full, wf, fx0, fx1)))
    write(RES / "drawable/splash.xml",
          '<?xml version="1.0" encoding="utf-8"?>\n<layer-list xmlns:android="http://schemas.android.com/apk/res/android">\n'
          '    <item><color android:color="@color/pulse_bg"/></item>\n'
          '    <item android:gravity="center" android:width="120dp" android:height="120dp" android:drawable="@drawable/logo_mark"/>\n</layer-list>\n')
    spts, sw, _ = android_points(20)
    spts = [(round(x - 54 + 12, 2), round(y - 54 + 12, 2)) for x, y in spts]
    write(RES / "drawable/ic_stat_pulse.xml", vector(24, stroke_path(spts, round(sw * 0.9 + 0.6, 2), 'android:strokeColor="#FFFFFF"'), viewport=24))
    print("logo generated:", ROOT / "branding")


if __name__ == "__main__":
    main()
