"""Background jobs for the QML UI (ports of ui._Job / ui._ImportJob). Start them with pulse_desktop.jobs.start."""
from __future__ import annotations

import logging

from PyQt6 import sip
from PyQt6.QtCore import QObject, QRunnable, pyqtSignal

from .. import links
from .. import sources as S


log = logging.getLogger(__name__)


def emit_safely(signal_owner: QObject, signal_name: str, *args) -> bool:
    """Emits from a worker thread; after the app has shut down the receiver side is gone and the result is dropped."""
    if sip.isdeleted(signal_owner):
        log.debug("résultat de tâche ignoré après l'arrêt (%s)", signal_name)
        return False
    try:
        getattr(signal_owner, signal_name).emit(*args)
    except RuntimeError:
        if not sip.isdeleted(signal_owner):
            raise
        log.debug("résultat de tâche ignoré après l'arrêt (%s)", signal_name)
        return False
    return True


class Job(QRunnable):
    class _Sig(QObject):
        done = pyqtSignal(object, str)

    def __init__(self, fn):
        super().__init__()
        self.fn, self.sig = fn, Job._Sig()

    def run(self):
        try:
            result = self.fn()
        except S.SourceError as e:
            emit_safely(self.sig, "done", None, str(e))
        except Exception as e:
            emit_safely(self.sig, "done", None, f"Erreur : {e}")
        else:
            emit_safely(self.sig, "done", result, "")


class ImportJob(QRunnable):
    class _Sig(QObject):
        found = pyqtSignal(int, int, object)
        done = pyqtSignal(object, str)

    def __init__(self, wanted):
        super().__init__()
        self.wanted, self.sig = wanted, ImportJob._Sig()

    def run(self):
        for i, wanted in enumerate(self.wanted, 1):
            try:
                track = links.match(wanted, S.youtube_search)
            except Exception:
                track = None
            if not emit_safely(self.sig, "found", i, len(self.wanted), track):
                return
        emit_safely(self.sig, "done", None, "")


def start(fn, on_done) -> Job:
    from .. import jobs
    job = Job(fn)
    job.sig.done.connect(on_done)
    jobs.start(job)
    return job
