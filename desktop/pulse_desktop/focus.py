"""Audio focus on the desktop: watches other apps' playback streams (PipeWire/PulseAudio) and
decides whether Pulse should pause (a video starts) or duck (someone is talking), then resumes."""
from __future__ import annotations

import json
import os
import time
from array import array
from dataclasses import dataclass

from PyQt6.QtCore import QObject, QProcess, QTimer, pyqtSignal

SPEECH_HINTS = ("zoom", "teams", "discord", "slack", "skype", "webex", "jitsi", "signal", "telegram", "element", "mumble", "teamspeak", "linphone")
NONE, DUCK, PAUSE = "none", "duck", "pause"


@dataclass(frozen=True)
class Stream:
    key: str       # stable id (sink-input index)
    app: str       # human name
    pid: int
    role: str      # media.role (music/video/phone/event…)
    active: bool   # not corked, not muted


def parse_streams(raw_json: str) -> list[Stream]:
    out = []
    for s in json.loads(raw_json):
        p = s.get("properties", {})
        if str(p.get("media.name", "")).startswith("pulse-multi"):
            continue
        try:
            pid = int(p.get("application.process.id", 0))
        except (TypeError, ValueError):
            pid = 0
        app = p.get("application.name") or p.get("application.process.binary") or p.get("media.name") or "?"
        out.append(Stream(str(s.get("index")), app, pid, p.get("media.role", ""), not s.get("corked") and not s.get("mute")))
    return out


def is_speech(s: Stream) -> bool:
    name = s.app.lower()
    return s.role in ("phone", "communication") or any(h in name for h in SPEECH_HINTS)


class FocusState:
    """Pure hysteresis state machine: a stream must be active for `engage` seconds to count
    (ignores notification pings), and silent for `release` seconds before we resume."""

    def __init__(self, own_pid: int, ignore: set[str] | None = None, engage: float = 0.4, engage_speech: float = 0.3,
                 release: float = 0.4, allow_pause: bool = True, allow_duck: bool = True):
        self.own_pid, self.ignore = own_pid, {i.lower() for i in (ignore or set())}
        self.engage, self.engage_speech, self.release_after = engage, engage_speech, release
        self.allow_pause, self.allow_duck = allow_pause, allow_duck
        self._since: dict[str, float] = {}
        self._quiet_since: float | None = None
        self.action = NONE
        self.reason = ""

    def update(self, now: float, streams: list[Stream]) -> str:
        others = [s for s in streams if s.active and s.pid != self.own_pid and s.app.lower() not in self.ignore]
        live = {s.key for s in others}
        self._since = {k: t for k, t in self._since.items() if k in live}
        wanted, why = NONE, ""
        for s in others:
            t0 = self._since.setdefault(s.key, now)
            speech = is_speech(s)
            if now - t0 >= (self.engage_speech if speech else self.engage):
                act = DUCK if (speech and self.allow_duck) else PAUSE if self.allow_pause or speech else NONE
                if act == PAUSE and not self.allow_pause:
                    continue
                if act == PAUSE or wanted == NONE:
                    wanted, why = act, s.app
                if act == PAUSE:
                    break
        if wanted != NONE:
            self._quiet_since = None
            if wanted != self.action:
                self.action, self.reason = wanted, why
        elif self.action != NONE:
            self._quiet_since = self._quiet_since if self._quiet_since is not None else now
            if now - self._quiet_since >= self.release_after:
                self.action, self.reason, self._quiet_since = NONE, "", None
        return self.action


SOUND_PEAK = 80          # 16-bit peak above which a stream "makes sound" (~ -52 dBFS)
ONSET_WINDOW = 0.3       # sound seen this recently = active (fast engage)
HOLD_WINDOW = 1.0        # while we are paused for it: tolerate this much silence (quiet passages) before resuming
SAFETY_UNSUBSCRIBED_MS = 1000
SAFETY_SUBSCRIBED_MS = 30000


class FocusMonitor(QObject):
    """Event-driven and level-aware. Browsers keep a *silent* stream open after a video is paused, so
    "uncorked" is not enough: each candidate stream is probed with `parec --monitor-stream` and counts as
    active only while it actually produces sound. Emits changed(action, app)."""
    changed = pyqtSignal(str, str)

    def __init__(self, get_settings, parent=None):
        super().__init__(parent)
        self._settings = get_settings  # () -> (allow_pause, allow_duck, ignore_set)
        self._state: FocusState | None = None
        self._raw: list[Stream] = []
        self._sink_names: dict[int, str] = {}
        self._stream_sink: dict[str, int] = {}
        self._last_sound: dict[str, float] = {}
        self._probes: dict[str, QProcess] = {}
        self._proc = QProcess(self)
        self._proc.finished.connect(self._listed)
        self._sinks_proc = QProcess(self)
        self._sinks_proc.finished.connect(self._sinks_listed)
        self._sub = QProcess(self)
        self._sub.readyReadStandardOutput.connect(self._on_event)
        self._sub.started.connect(lambda: self._safety.setInterval(SAFETY_SUBSCRIBED_MS))
        self._sub.finished.connect(self._sub_ended)
        self._sub.errorOccurred.connect(self._sub_error)
        self._coalesce = QTimer(self, singleShot=True, interval=25, timeout=self._poll)
        self._safety = QTimer(self, interval=SAFETY_UNSUBSCRIBED_MS, timeout=self._poll)
        self._eval = QTimer(self, interval=100, timeout=self._evaluate)
        self._last = NONE

    def start(self):
        self._safety.start()
        self._start_sub()
        self._poll()

    def stop(self):
        for t in (self._safety, self._eval):
            t.stop()
        self._sub.kill()
        for k in list(self._probes):
            self._drop_probe(k)

    def _start_sub(self):
        if self._sub.state() == QProcess.ProcessState.NotRunning:
            self._sub.start("pactl", ["subscribe"])

    def _sub_ended(self, *_):
        self._safety.setInterval(SAFETY_UNSUBSCRIBED_MS)
        QTimer.singleShot(2000, self._start_sub)

    def _sub_error(self, error):
        if error == QProcess.ProcessError.FailedToStart:
            self._safety.setInterval(SAFETY_UNSUBSCRIBED_MS)

    def _on_event(self):
        out = bytes(self._sub.readAllStandardOutput()).decode(errors="ignore")
        if "sink-input" in out:
            self._coalesce.start()
        if " sink " in out or "'new' on sink" in out:
            self._list_sinks()

    def _list_sinks(self):
        if self._sinks_proc.state() == QProcess.ProcessState.NotRunning:
            self._sinks_proc.start("pactl", ["-f", "json", "list", "sinks"])

    def _sinks_listed(self, *_):
        try:
            self._sink_names = {int(s["index"]): s["name"] for s in json.loads(bytes(self._sinks_proc.readAllStandardOutput()).decode() or "[]")}
        except (ValueError, KeyError, json.JSONDecodeError):
            pass

    def _poll(self):
        if not self._sink_names:
            self._list_sinks()
        if self._proc.state() == QProcess.ProcessState.NotRunning:
            self._proc.start("pactl", ["-f", "json", "list", "sink-inputs"])
        else:
            self._coalesce.start()

    def _listed(self, *_):
        try:
            data = bytes(self._proc.readAllStandardOutput()).decode() or "[]"
            self._raw = parse_streams(data)
            self._stream_sink = {str(s.get("index")): s.get("sink") for s in json.loads(data)}
        except (ValueError, json.JSONDecodeError):
            return
        self._sync_probes()
        self._evaluate()

    # -- level probes ------------------------------------------------------------------------
    def _candidate(self, s: Stream, ignore: set[str]) -> bool:
        return s.active and s.pid != os.getpid() and s.app.lower() not in ignore

    def _sync_probes(self):
        _p, _d, ignore = self._settings()
        norm = {i.lower() for i in ignore}
        want = {s.key for s in self._raw if self._candidate(s, norm)}
        for k in list(self._probes):
            if k not in want:
                self._drop_probe(k)
        for k in want - set(self._probes):
            self._start_probe(k)

    def _start_probe(self, key: str):
        sink = self._sink_names.get(self._stream_sink.get(key))
        if not sink:
            return
        proc = QProcess(self)
        self._last_sound[key] = time.monotonic()  # grace: a silent stream never reaches the engage delay
        proc.readyReadStandardOutput.connect(lambda k=key, p=proc: self._on_samples(k, p))
        proc.start("parec", ["--raw", "--format=s16le", "--rate=8000", "--channels=1", "--latency-msec=30",
                             f"--monitor-stream={key}", "-d", sink + ".monitor"])
        self._probes[key] = proc

    def _drop_probe(self, key: str):
        proc = self._probes.pop(key, None)
        self._last_sound.pop(key, None)
        if proc:
            proc.readyReadStandardOutput.disconnect()
            proc.kill()
            proc.deleteLater()

    def _on_samples(self, key: str, proc: QProcess):
        buf = array("h")
        try:
            data = bytes(proc.readAllStandardOutput())
        except RuntimeError:  # process object already deleted (shutdown)
            return
        buf.frombytes(data[: len(data) // 2 * 2])
        if buf and max(max(buf), -min(buf)) > SOUND_PEAK:
            self._last_sound[key] = time.monotonic()
            if not self._eval.isActive():
                self._eval.start()

    def _needs_eval(self) -> bool:
        if self._last != NONE:
            return True
        now = time.monotonic()
        return any(now - t <= HOLD_WINDOW for t in self._last_sound.values())

    def _evaluate(self):
        pause, duck, ignore = self._settings()
        norm = {i.lower() for i in ignore}
        if self._state is None or (self._state.allow_pause, self._state.allow_duck, self._state.ignore) != (pause, duck, norm):
            self._state = FocusState(os.getpid(), ignore, allow_pause=pause, allow_duck=duck, release=0.15)
        now = time.monotonic()
        window = HOLD_WINDOW if self._last == PAUSE else ONSET_WINDOW
        streams = [
            Stream(s.key, s.app, s.pid, s.role, s.active and (now - self._last_sound.get(s.key, -1e9)) <= window)
            for s in self._raw
        ]
        act = self._state.update(now, streams)
        if act != self._last:
            self._last = act
            self.changed.emit(act, self._state.reason)
        if self._needs_eval():
            if not self._eval.isActive():
                self._eval.start()
        else:
            self._eval.stop()
