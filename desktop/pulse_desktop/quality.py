"""Short label for what is really playing: "FLAC · 24 bits · 96 kHz · Hi-Res", "Opus · 160 kbps"."""
from __future__ import annotations

LOSSLESS = {"FLAC", "ALAC", "WAV", "AIFF", "WavPack", "APE"}
_BY_CLASS = {
    "FLAC": "FLAC", "WAVE": "WAV", "AIFF": "AIFF", "WavPack": "WavPack", "MonkeysAudio": "APE",
    "MP3": "MP3", "EasyMP3": "MP3", "OggOpus": "Opus", "OggVorbis": "Vorbis", "OggFLAC": "FLAC",
}
_FOURCC = {"opus": "Opus", "mp4a": "AAC", "mpga": "MP3", "mp3 ": "MP3", "vorb": "Vorbis", "flac": "FLAC", "alac": "ALAC"}


def label(codec: str, bits: int = 0, rate: int = 0, bitrate: int = 0) -> str:
    if not codec:
        return ""
    parts = [codec]
    if codec in LOSSLESS:
        if bits:
            parts.append(f"{bits} bits")
        if rate:
            k = rate / 1000
            parts.append(f"{k:g} kHz")
        if bits > 16 or rate > 48000:
            parts.append("Hi-Res")
    elif bitrate:
        parts.append(f"{round(bitrate / 1000)} kbps")
    return " · ".join(parts)


def from_file(path: str) -> str:
    try:
        import mutagen
        f = mutagen.File(path)
    except Exception:
        return ""
    if f is None or f.info is None:
        return ""
    info = f.info
    name = type(f).__name__
    codec = _BY_CLASS.get(name, "")
    if name in ("MP4", "EasyMP4"):
        codec = "ALAC" if "alac" in str(getattr(info, "codec", "")).lower() else "AAC"
    elif not codec and name in ("WebM", "Matroska"):
        codec = "Opus"
    if not codec:
        codec = name.removeprefix("Ogg")
    return label(codec, int(getattr(info, "bits_per_sample", 0) or 0), int(getattr(info, "sample_rate", 0) or 0),
                 int(getattr(info, "bitrate", 0) or 0))


def from_vlc(media, length_ms: int = 0, path: str = "") -> str:
    try:
        for tr in media.tracks_get() or []:
            if getattr(tr.type, "value", tr.type) != 0:
                continue
            codec = int(tr.codec).to_bytes(4, "little").decode("latin-1").lower()
            audio = tr.audio.contents if hasattr(tr.audio, "contents") else tr.audio
            bitrate = int(tr.bitrate or 0)
            if not bitrate and path and length_ms > 0:
                from pathlib import Path
                bitrate = int(Path(path).stat().st_size * 8 / (length_ms / 1000))
            return label(_FOURCC.get(codec, codec.strip().upper()), 0, int(audio.rate or 0), bitrate)
    except Exception:
        return ""
    return ""
