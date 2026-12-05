"""Crash capture: Python exceptions (main + threads) and native crashes (libvlc / Qt segfaults) go to files
in the data directory, so "the app crashed" always leaves a report to read or send."""
from __future__ import annotations

import faulthandler
import sys
import threading
import time
import traceback
from pathlib import Path

from .db import default_path

_native = None


def paths() -> tuple[Path, Path]:
    d = default_path().parent
    return d / "crash.log", d / "crash-native.log"


def install() -> None:
    global _native
    d = default_path().parent
    d.mkdir(parents=True, exist_ok=True)
    log, native = paths()
    _native = open(native, "a", buffering=1)
    _native.write(f"\n=== session {time.strftime('%Y-%m-%d %H:%M:%S')} ===\n")
    faulthandler.enable(_native, all_threads=True)  # SIGSEGV / SIGABRT / SIGBUS: dumps every thread's Python stack

    def write(kind: str, text: str) -> None:
        try:
            with open(log, "a") as f:
                f.write(f"=== {time.strftime('%Y-%m-%d %H:%M:%S')} · {kind}\n{text}\n")
        except OSError:
            pass

    prev = sys.excepthook

    def hook(t, v, tb):
        write("exception", "".join(traceback.format_exception(t, v, tb)))
        prev(t, v, tb)

    def thook(args):
        write(f"thread {args.thread.name if args.thread else '?'}", "".join(traceback.format_exception(args.exc_type, args.exc_value, args.exc_traceback)))

    sys.excepthook = hook
    threading.excepthook = thook


def previous_crash() -> str | None:
    """A non-empty native dump (beyond the session header) or an exception log from an earlier run."""
    log, native = paths()
    for p in (native, log):
        if p.exists():
            txt = p.read_text(errors="ignore")
            body = [ln for ln in txt.splitlines() if ln.strip() and not ln.startswith("=== session")]
            if body:
                return str(p)
    return None
