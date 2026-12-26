"""Song recognition: listen to the computer's sound (or the microphone) for a few seconds and ask Shazam what it is.
Uses the unofficial Shazam client (shazamio): it can stop working without notice."""
from __future__ import annotations

import array
import asyncio
import logging
import math
import shutil
import subprocess
import tempfile
import threading
import time
import wave
from dataclasses import dataclass
from pathlib import Path

RATE = 44100
SOURCES = {"output": "@DEFAULT_MONITOR@", "mic": "@DEFAULT_SOURCE@"}


class RecognizeError(Exception):
    pass


@dataclass(frozen=True)
class Match:
    title: str
    artist: str
    album: str = ""
    year: str = ""
    art: str = ""


def available() -> bool:
    return shutil.which("parec") is not None


def capture(seconds: float, source: str = "output") -> Path:
    """Records `seconds` of the default output (what the computer plays) or input into a mono 16-bit wav."""
    if not available():
        raise RecognizeError("L'enregistrement du son demande PulseAudio ou PipeWire (parec)")
    wanted = int(RATE * 2 * seconds)
    proc = subprocess.Popen(["parec", "-d", SOURCES[source], "--format=s16le", f"--rate={RATE}", "--channels=1"],
                            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    data = bytearray()
    deadline = time.time() + seconds + 5
    try:
        while len(data) < wanted and time.time() < deadline:
            chunk = proc.stdout.read(min(65536, wanted - len(data)))
            if not chunk:
                break
            data += chunk
    finally:
        proc.kill()
        proc.wait()
    if len(data) < wanted // 2:
        raise RecognizeError("Aucun son enregistré")
    path = Path(tempfile.mkdtemp()) / "listen.wav"
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(bytes(data))
    return path


def parse(result: dict) -> Match | None:
    track = (result or {}).get("track")
    if not track or not track.get("title"):
        return None
    meta = {m.get("title"): m.get("text") for s in track.get("sections", []) if s.get("type") == "SONG" for m in s.get("metadata", [])}
    return Match(track["title"], track.get("subtitle") or "", meta.get("Album") or "", meta.get("Released") or "",
                 (track.get("images") or {}).get("coverart") or "")


def recognize(path: Path, timeout: float = 40) -> Match | None:
    try:
        from shazamio import Shazam
    except ImportError:
        raise RecognizeError("shazamio est introuvable (pip install shazamio)")
    logging.getLogger("asyncio").setLevel(logging.CRITICAL)

    async def run():
        return await asyncio.wait_for(Shazam().recognize(str(path)), timeout)

    try:
        return parse(asyncio.run(run()))
    except asyncio.TimeoutError:
        raise RecognizeError("Shazam n'a rien détecté")
    except Exception as e:
        raise RecognizeError(f"Reconnaissance impossible : {e}")
    finally:
        path.unlink(missing_ok=True)


def attempt_times(first: float = 4, step: float = 2, longest: float = 13) -> list[float]:
    times, t = [], first
    while t <= longest + 1e-6:
        times.append(t)
        t += step
    return times


def write_wav(data: bytes) -> Path:
    path = Path(tempfile.mkdtemp()) / "listen.wav"
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(data)
    return path


def is_silent(pcm: bytes, threshold: float = 40.0) -> bool:
    """Mono 16-bit little-endian samples whose loudness is too low to be music: asking Shazam would only waste time."""
    samples = array.array("h")
    samples.frombytes(pcm[:len(pcm) // 2 * 2])
    if not samples:
        return True
    return math.sqrt(sum(s * s for s in samples) / len(samples)) < threshold


def listen_and_recognize(source: str = "output", window: float = 6, longest: float = 13, cancel: threading.Event | None = None,
                         budget: float = 22) -> Match | None:
    """Listens and asks Shazam as soon as there is enough sound (4 s), again every 2 s with the latest `window` seconds,
    until it answers or `longest` seconds have passed."""
    if not available():
        raise RecognizeError("L'enregistrement du son demande PulseAudio ou PipeWire (parec)")
    proc = subprocess.Popen(["parec", "-d", SOURCES[source], "--format=s16le", f"--rate={RATE}", "--channels=1"],
                            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    data = bytearray()
    limit = int(RATE * 2 * longest)

    def read():
        while len(data) < limit:
            chunk = proc.stdout.read(8192)
            if not chunk:
                break
            data.extend(chunk)

    reader = threading.Thread(target=read, daemon=True)
    reader.start()
    started = time.time()
    try:
        for seconds in attempt_times(longest=longest):
            needed = int(RATE * 2 * seconds)
            deadline = time.time() + seconds + 6
            while len(data) < needed:
                if cancel is not None and cancel.is_set():
                    return None
                if not reader.is_alive() or time.time() > deadline:
                    raise RecognizeError("Aucun son enregistré")
                time.sleep(0.05)
            if time.time() - started > budget:
                break
            tail = bytes(data[max(0, len(data) - int(RATE * 2 * window)):len(data) // 2 * 2])
            if is_silent(tail):
                continue
            match = recognize(write_wav(tail), timeout=10)
            if match or (cancel is not None and cancel.is_set()):
                return match
        return None
    finally:
        proc.kill()
        proc.wait()
