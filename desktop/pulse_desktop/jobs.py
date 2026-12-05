"""Run QRunnables whose result signal lives on the runnable itself.

QThreadPool auto-deletes a runnable right after run(), which can destroy its signal object before the
queued signal is delivered (the result is then silently lost). Keep it alive until the result arrived."""
from __future__ import annotations

from PyQt6.QtCore import QRunnable, QThreadPool, QTimer

_KEEP: set = set()


def start(job: QRunnable, pool: QThreadPool | None = None) -> None:
    job.setAutoDelete(False)
    _KEEP.add(job)
    job.sig.done.connect(lambda *_a, j=job: QTimer.singleShot(3000, lambda: _KEEP.discard(j)))
    (pool or QThreadPool.globalInstance()).start(job)
