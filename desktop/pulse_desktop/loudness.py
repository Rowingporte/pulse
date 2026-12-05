"""Loudness normalisation: gain (dB) so every track plays at about the same perceived level."""
from __future__ import annotations

import re
import shutil
import subprocess

TARGET_LUFS = -14.0  # same reference as YouTube / Spotify
MIN_GAIN, MAX_GAIN = -12.0, 6.0


def gain_for_lufs(lufs: float) -> float:
    return max(MIN_GAIN, min(MAX_GAIN, TARGET_LUFS - lufs))


def measure_lufs(path: str, timeout: int = 90) -> float | None:
    """Integrated loudness via ffmpeg's ebur128 filter. None if ffmpeg missing / unreadable file."""
    ff = shutil.which("ffmpeg")
    if not ff:
        return None
    try:
        r = subprocess.run([ff, "-hide_banner", "-nostats", "-i", path, "-vn", "-af", "ebur128=framelog=quiet", "-f", "null", "-"],
                           capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return None
    m = re.findall(r"\bI:\s*(-?\d+(?:\.\d+)?)\s*LUFS", r.stderr)
    return float(m[-1]) if m else None


def replaygain_tag(path: str) -> float | None:
    """track gain (dB) from a ReplayGain tag when the file already carries one."""
    try:
        import mutagen
        f = mutagen.File(path)
        if not f or not f.tags:
            return None
        for k in ("replaygain_track_gain", "REPLAYGAIN_TRACK_GAIN", "TXXX:REPLAYGAIN_TRACK_GAIN"):
            if k in f.tags:
                v = f.tags[k]
                v = v[0] if isinstance(v, list) else v
                v = str(getattr(v, "text", [v])[0] if hasattr(v, "text") else v)
                return max(MIN_GAIN, min(MAX_GAIN, float(v.lower().replace("db", "").strip())))
    except Exception:
        return None
    return None
