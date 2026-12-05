#!/usr/bin/env bash
set -euo pipefail
usage() { echo "Usage: ./install.sh   (prérequis : sudo apt install vlc python3-venv python3-gi)"; }
[ "${1:-}" = "-h" ] && { usage; exit 0; }
here="$(cd "$(dirname "$0")" && pwd)"
data="${XDG_DATA_HOME:-$HOME/.local/share}"
python3 -m venv --system-site-packages "$here/.venv"
"$here/.venv/bin/pip" install -U -r "$here/requirements.txt"
for s in 16 24 32 48 64 128 256 512; do
  install -D -m 644 "$here/pulse_desktop/assets/pulse-logo-$s.png" "$data/icons/hicolor/${s}x${s}/apps/pulse-desktop.png"
done
mkdir -p "$data/applications"
sed "s#^Exec=.*#Exec=\"$here/run.sh\"#" "$here/pulse-desktop.desktop" > "$data/applications/pulse-desktop.desktop"
echo "Pulse installé. Lance-le depuis le menu ou avec $here/run.sh"
