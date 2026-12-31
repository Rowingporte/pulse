"""Audio engine: python-vlc wrapper + play queue + persistence + history + the "smart" layer
(loudness normalisation, fades, audio-focus holds, ducking, prefer-local). Qt signals for the UI."""
from __future__ import annotations

import os
import time
from pathlib import Path

import vlc
from PyQt6.QtCore import QObject, QRunnable, QThreadPool, QTimer, pyqtSignal

from . import jobs, offline
from .db import Database
from .dedupe import LocalIndex
from .loudness import gain_for_lufs, measure_lufs, replaygain_tag
from .model import REPEAT_ALL, REPEAT_OFF, REPEAT_ONE, PlayQueue, Track, split_window
from .db import default_path
from .sources import WARMER, SourceError, forget_stream_url, resolve_stream, start_warmers, use_disk_cache

DUCK_LEVEL = 0.3
QUEUE_WINDOW = 30   # tracks queued ahead when a long list is played; the rest (backlog) is added as playback advances
TOPUP = 20
WAKE_GRACE = 3.0
IDLE_STATES = (vlc.State.NothingSpecial, vlc.State.Paused, vlc.State.Stopped, vlc.State.Ended)


class _Resolve(QRunnable):
    class _Sig(QObject):
        done = pyqtSignal(int, str, str)  # token, url, error

    def __init__(self, token: int, track: Track):
        super().__init__()
        self.token, self.track, self.sig = token, track, _Resolve._Sig()

    def run(self):
        try:
            self.sig.done.emit(self.token, resolve_stream(self.track.uri), "")
        except SourceError as e:
            self.sig.done.emit(self.token, "", str(e))
        except Exception as e:  # never let a worker die silently
            self.sig.done.emit(self.token, "", f"Erreur inattendue : {e}")


class _Measure(QRunnable):
    class _Sig(QObject):
        done = pyqtSignal(str, float)  # track id, gain dB

    def __init__(self, track: Track):
        super().__init__()
        self.track, self.sig = track, _Measure._Sig()

    def run(self):
        lufs = measure_lufs(self.track.uri)
        if lufs is not None and lufs > -70:
            self.sig.done.emit(self.track.id, gain_for_lufs(lufs))


class Player(QObject):
    track_changed = pyqtSignal(object)   # Track | None
    state_changed = pyqtSignal(bool, bool)  # playing, loading
    position = pyqtSignal(float, float)  # seconds, duration seconds
    queue_changed = pyqtSignal()
    modes_changed = pyqtSignal(bool, int)
    error = pyqtSignal(str)
    quality_changed = pyqtSignal(str)
    notice = pyqtSignal(str)             # informational (auto-pause, duplicates swapped…)
    need_more = pyqtSignal(bool)         # infinite radio: queue is low (False) / empty right now (True)
    skipped = pyqtSignal(object)         # a track was left early (implicit negative feedback)
    completed = pyqtSignal(object)       # a track was (nearly) fully heard

    def __init__(self, db: Database, parent=None):
        super().__init__(parent)
        self.db = db
        self.queue = PlayQueue()
        extra = [f"--aout={os.environ['PULSE_AOUT']}"] if os.environ.get("PULSE_AOUT") else []  # e.g. dummy in CI
        self._vlc = vlc.Instance("--no-video", "--quiet", *extra)
        self._mp = self._vlc.media_player_new()
        self._token = 0
        self._output = ""
        use_disk_cache(default_path().parent / "stream-cache.json")
        start_warmers()
        self._resolve_pool = QThreadPool()
        self._resolve_pool.setMaxThreadCount(2)
        self._loading = False
        self._playing = False
        self._started = False  # has the current item actually produced sound?
        self._retried_token = -1
        self._recorded: str | None = None
        self._backlog: list[Track] = []
        self._auto_ids: set[str] = set()  # tracks added by the infinite radio (replaceable)
        self._hist_id = 0
        self._hist_dur = 0.0
        self._max_pos = 0.0
        self._errors = 0
        self._pending_seek = 0.0
        self._pool = QThreadPool.globalInstance()
        # volume layers (multiplied): user * loudness gain * duck * fade
        self._user_vol = int(self.db.get("volume", "80"))
        self._gain = 1.0
        self._duck = 1.0
        self._fade_val = 1.0
        self._fade_goal = 1.0
        self._fade_step = 0.0
        self._fade_done = None
        self._fading_out = False
        self._fade_timer = QTimer(self, interval=40, timeout=self._fade_tick)
        # holds: reasons for which an external event paused us (audio / lock / device)
        self._holds: set[str] = set()
        self._held = False
        self._tick = QTimer(self, interval=300, timeout=self._on_tick)
        self._awake_until = 0.0
        self._wake()
        self._save_timer = QTimer(self, interval=5000, timeout=self.save_position)
        self._save_timer.start()
        self._apply_volume()

    # -- settings ----------------------------------------------------------------------------
    def _flag(self, key: str, default: str = "1") -> bool:
        return self.db.get(key, default) == "1"

    @property
    def fade_secs(self) -> float:
        try:
            return max(0.0, min(12.0, float(self.db.get("fade", "3"))))
        except ValueError:
            return 3.0

    # -- volume layers ------------------------------------------------------------------------
    def _apply_volume(self) -> None:
        v = self._user_vol * self._gain * self._duck * self._fade_val
        self._mp.audio_set_volume(int(max(0, min(200, v))))

    def set_volume(self, v: int) -> None:
        self._user_vol = max(0, min(100, v))
        self.db.set("volume", self._user_vol)
        self._apply_volume()

    @property
    def volume(self) -> int:
        return self._user_vol

    def _fade_to(self, goal: float, secs: float, done=None) -> None:
        if secs <= 0.02:
            self._fade_val, self._fade_goal, self._fade_done = goal, goal, None
            self._apply_volume()
            if done:
                done()
            return
        self._fade_goal = goal
        self._fade_step = abs(goal - self._fade_val) / (secs * 1000 / 40)
        self._fade_done = done
        self._fade_timer.start()

    def _fade_tick(self) -> None:
        if self._fade_val < self._fade_goal:
            self._fade_val = min(self._fade_goal, self._fade_val + self._fade_step)
        else:
            self._fade_val = max(self._fade_goal, self._fade_val - self._fade_step)
        self._apply_volume()
        if self._fade_val == self._fade_goal:
            self._fade_timer.stop()
            done, self._fade_done = self._fade_done, None
            if done:
                done()

    # -- commands -----------------------------------------------------------------------------
    def play_tracks(self, tracks: list[Track], start: int = 0, shuffle: bool | None = None) -> None:
        if not tracks:
            return
        if self._flag("prefer_local"):
            tracks, n = self._prefer_local(tracks)
            if n:
                self.notice.emit(f"{n} titre(s) YouTube remplacé(s) par votre version locale")
        self.db.remember(tracks)
        if shuffle is not None:
            self.queue.shuffle = shuffle
        win, idx, self._backlog = split_window(tracks, start, QUEUE_WINDOW, 5, bool(self.queue.shuffle), self.queue._rng)
        self.queue.set(win, idx)
        if self.queue.shuffle:   # the whole list was shuffled up front: the window is already in play order
            self.queue._order = list(range(len(win)))
        self._auto_ids.clear()
        self._persist_queue()
        self._clear_holds()
        self._start_current()
        self.modes_changed.emit(self.queue.shuffle, self.queue.repeat)

    def _prefer_local(self, tracks: list[Track]) -> tuple[list[Track], int]:
        if not any(t.source != "local" for t in tracks):
            return tracks, 0
        return LocalIndex(self.db.local_tracks()).substitute(tracks)

    def restore(self) -> None:
        """Reload the saved queue paused at the saved position (no network until Play)."""
        tracks = self.db.load_queue()
        if not tracks:
            return
        self._backlog = []
        self.queue.set(tracks, min(int(self.db.get("q_index", "0")), len(tracks) - 1))
        self.queue.set_shuffle(self.db.get("shuffle") == "1")
        self.queue.repeat = int(self.db.get("repeat", "0"))
        self._pending_seek = float(self.db.get("q_pos", "0"))
        self.track_changed.emit(self.queue.current)
        self.queue_changed.emit()
        self.modes_changed.emit(self.queue.shuffle, self.queue.repeat)
        self.position.emit(self._pending_seek, self.queue.current.duration if self.queue.current else 0)

    def _wake(self) -> None:
        self._awake_until = time.monotonic() + WAKE_GRACE
        if not self._tick.isActive():
            self._tick.start()

    def _can_sleep(self) -> bool:
        if self._playing or self._loading or self._fade_timer.isActive() or time.monotonic() < self._awake_until:
            return False
        return self._mp.get_state() in IDLE_STATES

    def toggle(self) -> None:
        self._wake()
        self._clear_holds()  # an explicit user action always wins over automatic holds
        if self._playing:
            self._mp.pause()
        elif self._mp.get_media() is not None and not self._loading and self._mp.get_state() == vlc.State.Paused:
            self._mp.play()
        elif self.queue.current:
            self._start_current()

    def play(self) -> None:
        if not self._playing:
            self.toggle()

    def pause(self) -> None:
        self._wake()
        self._clear_holds()
        if self._playing:
            self._mp.pause()

    def next(self) -> None:
        if self.queue.next():
            self._start_current()

    def prev(self) -> None:
        if self._mp.get_time() > 3000 or not self.queue.tracks:
            self.seek_seconds(0)
            return
        if self.queue.prev():
            self._start_current()

    def jump(self, index: int) -> None:
        if self.queue.jump(index):
            self._start_current()

    def seek_fraction(self, f: float) -> None:
        cur = self.queue.current
        dur = (self._mp.get_length() / 1000) or (cur.duration if cur else 0)
        self.seek_seconds(f * dur)

    def seek_seconds(self, s: float) -> None:
        if self._mp.get_media() is not None:
            self._mp.set_time(int(max(0, s) * 1000))
            self._wake()

    def set_shuffle(self, on: bool) -> None:
        self.queue.set_shuffle(on)
        self._save_modes()

    def cycle_repeat(self) -> None:
        self.queue.repeat = {REPEAT_OFF: REPEAT_ALL, REPEAT_ALL: REPEAT_ONE}.get(self.queue.repeat, REPEAT_OFF)
        self._save_modes()

    def add(self, track: Track, next_: bool = False) -> None:
        self.db.remember([track])
        was_empty = not self.queue.tracks
        self.queue.add(track, next_)
        self._wake()
        if was_empty:
            self.queue.index = 0
            self.track_changed.emit(self.queue.current)
        self._persist_queue()

    # -- infinite radio support ------------------------------------------------------------
    def remaining(self) -> int:
        """Tracks still to come after the current one (in play order)."""
        q = self.queue
        if not q._order or q.index < 0:
            return 0
        return max(0, len(q._order) - 1 - q._order.index(q.index)) if q.index in q._order else 0

    def extend(self, tracks: list[Track], auto: bool = False) -> None:
        if self._flag("prefer_local"):
            tracks, _n = self._prefer_local(tracks)
        self.db.remember(tracks)
        fresh = [t for t in tracks if t.id not in {x.id for x in self.queue.tracks}]
        if not fresh:
            return
        self.queue.extend(fresh)
        self._wake()
        if auto:
            self._auto_ids.update(t.id for t in fresh)
        self._persist_queue()

    def remove_upcoming_auto(self) -> int:
        """Drop radio-generated tracks that have not played yet (user-queued ones are kept)."""
        q = self.queue
        if q.index < 0 or q.index not in q._order:
            return 0
        after = q._order[q._order.index(q.index) + 1:]
        drop = {i for i in after if q.tracks[i].id in self._auto_ids}
        q.remove_many(drop)
        self._persist_queue()
        return len(drop)

    def clear_upcoming(self) -> list[Track]:
        """Drop everything not played yet (queued tail and backlog); returns the dropped queued tracks."""
        q = self.queue
        self._backlog = []
        if q.index < 0 or q.index not in q._order:
            return []
        after = q._order[q._order.index(q.index) + 1:]
        gone = [q.tracks[i] for i in after]
        q.remove_many(set(after))
        self._persist_queue()
        return gone

    def has_upcoming_auto(self) -> bool:
        q = self.queue
        if q.index < 0 or q.index not in q._order:
            return False
        return any(q.tracks[i].id in self._auto_ids for i in q._order[q._order.index(q.index) + 1:])

    def trim_auto(self, keep_behind: int = 5, cap_upcoming: int = 12, max_queue: int = 30) -> int:
        """Queue hygiene: played generated tracks go (the last few stay for "previous"), and once the queue is longer than
        `max_queue` your own played tracks go too (a 340-track favourites list must not stay stacked behind you); the generated
        tail is capped. Your own UPCOMING tracks are never touched. (Shuffle: order is not chronological, skip the behind part.)"""
        q = self.queue
        if q.index < 0 or not q.tracks:
            return 0
        drop: set[int] = set()
        if not q.shuffle:
            behind = list(range(q.index))
            for i in behind[:-keep_behind] if keep_behind else behind:
                if q.tracks[i].id in self._auto_ids or len(q.tracks) > max_queue:
                    drop.add(i)
        if q.index in q._order:
            tail = [i for i in q._order[q._order.index(q.index) + 1:] if q.tracks[i].id in self._auto_ids]
            drop |= set(tail[cap_upcoming:])
        if drop:
            q.remove_many(drop)
            self._persist_queue()
        return len(drop)

    def _topup_from_backlog(self) -> None:
        if self._backlog and self.remaining() <= 8:
            chunk, self._backlog = self._backlog[:TOPUP], self._backlog[TOPUP:]
            self.queue.extend(chunk)
            if self.queue.shuffle:
                pass
            self._persist_queue()

    def _check_low(self) -> None:
        self._topup_from_backlog()
        if self.queue.repeat == REPEAT_OFF and self.remaining() <= 3 and self.queue.tracks:
            self.need_more.emit(False)

    def remove(self, index: int) -> None:
        was_current = index == self.queue.index
        self.queue.remove(index)
        self._persist_queue()
        if was_current:
            if self.queue.current:
                self._start_current()
            else:
                self.stop()

    def stop(self) -> None:
        self._wake()
        self.finalize_listen()
        self._token += 1
        self._clear_holds()
        self._mp.stop()
        self._playing = self._loading = False
        self.state_changed.emit(False, False)
        self.track_changed.emit(self.queue.current)

    # -- external holds (audio focus, screen lock, headphones) & ducking ----------------------
    @property
    def held(self) -> bool:
        return self._held

    def hold(self, reason: str, note: str = "") -> None:
        """Pause because of an external event; `release(reason)` resumes only what we paused."""
        self._holds.add(reason)
        if self._playing and not self._held:
            self._held = True
            if note:
                self.notice.emit(note)
            self._fade_to(0.0, 0.12, done=self._pause_if_held)

    def _pause_if_held(self) -> None:
        if self._held:
            self._mp.pause()
            self._wake()

    def release(self, reason: str, note: str = "") -> None:
        self._holds.discard(reason)
        if self._held and not self._holds:
            self._held = False
            if note:
                self.notice.emit(note)
            self._mp.play()
            self._wake()
            self._fade_to(1.0, 0.35)

    def _clear_holds(self) -> None:
        self._holds.clear()
        if self._held:
            self._held = False
            self._fade_val = 1.0
            self._fade_goal = 1.0
            self._fade_timer.stop()
            self._apply_volume()

    def set_duck(self, on: bool) -> None:
        self._duck = DUCK_LEVEL if on else 1.0
        self._apply_volume()

    # -- internals ----------------------------------------------------------------------------
    def _save_modes(self) -> None:
        self.db.set("shuffle", int(self.queue.shuffle))
        self.db.set("repeat", self.queue.repeat)
        self.modes_changed.emit(self.queue.shuffle, self.queue.repeat)

    def _persist_queue(self) -> None:
        self.db.save_queue([t.id for t in self.queue.tracks])
        self.queue_changed.emit()

    def save_position(self) -> None:
        if self.queue.current:
            self.db.set("q_index", self.queue.index)
            self.db.set("q_pos", max(0, self._mp.get_time()) / 1000)

    def finalize_listen(self, natural_end: bool = False) -> None:
        """Store how much of the current play was heard: the recommender's implicit feedback."""
        if not self._hist_id:
            return
        dur = self._hist_dur
        done = natural_end or (dur > 0 and self._max_pos >= 0.85 * dur)
        self.db.finish_play(self._hist_id, self._max_pos, done)
        if done:
            self.completed.emit(self.queue.current)
        elif self._max_pos < 30 and self._hist_dur > 60:
            self.skipped.emit(self.queue.current)
        self._hist_id = 0
        self._max_pos = 0.0

    def _start_current(self, keep_retry: bool = False) -> None:
        t = self.queue.current
        if not t:
            return
        if not keep_retry:
            self.finalize_listen()  # leaving the previous track early = a skip
        self._token += 1
        if keep_retry:
            self._retried_token = self._token
        self._recorded = None
        self._started = False
        self._fading_out = False
        self._wake()
        self._mp.stop()
        self._setup_gain(t)
        # new track: start silent and fade in (the previous one faded out near its end)
        self._fade_timer.stop()
        self._fade_val = 0.0 if self.fade_secs > 0 else 1.0
        self._fade_goal = 1.0
        self._apply_volume()
        self.track_changed.emit(t)
        self.trim_auto()   # played tracks pile up otherwise (with or without the radio)
        self.queue_changed.emit()
        if t.source == "local":
            self._check_low()
            err = "" if Path(t.uri).is_file() else "fichier introuvable (déplacé ou supprimé ?)"
            self._load(self._token, t.uri, err)
        elif saved := offline.path_for(t.uri):
            self._load(self._token, str(saved), "")
        else:
            self._loading = True
            self.state_changed.emit(False, True)
            job = _Resolve(self._token, t)
            job.sig.done.connect(self._load)
            jobs.start(job, self._resolve_pool)
        self._prefetch_next()

    def _after_remote_start(self, token: int) -> None:
        if token == self._token:
            self._check_low()
            self._prefetch_next()

    def _prefetch_next(self, count: int = 3) -> None:
        q = self.queue
        if q.index < 0 or q.index not in q._order:
            return
        upcoming = [q.tracks[i] for i in q._order[q._order.index(q.index) + 1:][:count]]
        for rank, t in enumerate(upcoming):
            if t.source != "local" and not offline.path_for(t.uri):
                WARMER.want(t.uri, rank)

    def set_output(self, device: str) -> None:
        self._output = device
        self._apply_output(force=True)

    def _apply_output(self, force: bool = False) -> None:
        if self._output or force:
            self._mp.audio_output_device_set(None, self._output or None)

    def _setup_gain(self, t: Track) -> None:
        """Loudness normalisation for local files (tag → cache → background measurement)."""
        self._gain = 1.0
        if t.source != "local" or not self._flag("norm"):
            return
        g = self.db.gain(t.id)
        if g is None:
            g = replaygain_tag(t.uri)
            if g is not None:
                self.db.set_gain(t.id, g)
        if g is not None:
            self._gain = 10 ** (g / 20)
        else:
            job = _Measure(t)
            job.sig.done.connect(self._gain_measured)
            jobs.start(job)

    def _gain_measured(self, track_id: str, gain_db: float) -> None:
        self.db.set_gain(track_id, gain_db)
        cur = self.queue.current
        if cur and cur.id == track_id and self._flag("norm"):
            self._gain = 10 ** (gain_db / 20)
            self._apply_volume()

    def _load(self, token: int, url: str, err: str) -> None:
        if token != self._token:  # user moved on while resolving
            return
        if err:
            self._fail(err)
            return
        media = self._vlc.media_new_path(url) if "://" not in url else self._vlc.media_new(url)
        if "://" in url:
            media.add_option(":network-caching=300")
        self._mp.set_media(media)
        self._mp.play()
        self._wake()
        self.quality_changed.emit("")
        QTimer.singleShot(1500, lambda tk=token, u=url, m=media: self._probe_quality(tk, u, m))
        if self._output:
            QTimer.singleShot(150, self._apply_output)
        QTimer.singleShot(3000, lambda tk=token: self._after_remote_start(tk))
        self._loading = True
        self.state_changed.emit(False, True)
        if self._pending_seek:
            QTimer.singleShot(400, self._apply_pending_seek)

    def _probe_quality(self, token: int, url: str, media) -> None:
        if token != self._token:
            return
        from . import quality
        text = (quality.from_file(url) if "://" not in url else "") or quality.from_vlc(media, self._mp.get_length(), url if "://" not in url else "")
        self.quality_changed.emit(text)

    def _apply_pending_seek(self) -> None:
        if self._pending_seek:
            self._mp.set_time(int(self._pending_seek * 1000))
            self._pending_seek = 0.0
            self._wake()

    def _fail(self, msg: str) -> None:
        self._loading = self._playing = False
        self.state_changed.emit(False, False)
        self._errors += 1
        cur = self.queue.current
        self.error.emit(f"{cur.title} : {msg}" if cur else msg)
        # Skip the unplayable item, but stop after a full loop of failures.
        if self._errors < len(self.queue.tracks) and self.queue.next():
            self._start_current()

    def _has_next(self) -> bool:
        q = self.queue
        return q.repeat != REPEAT_OFF or q.index != q._order[-1] if q._order else False

    def _on_tick(self) -> None:
        self._update_from_vlc()
        if self._can_sleep():
            self._tick.stop()

    def _update_from_vlc(self) -> None:
        st = self._mp.get_state()
        playing = st == vlc.State.Playing
        loading = st in (vlc.State.Opening, vlc.State.Buffering) or (self._loading and st == vlc.State.NothingSpecial)
        if st == vlc.State.Error or (st == vlc.State.Ended and not self._started):
            self._mp.stop()
            cur = self.queue.current
            if cur and cur.source != "local" and self._retried_token != self._token:
                self._retried_token = self._token
                forget_stream_url(cur.uri)
                offline.remove(cur.uri)
                self._start_current(keep_retry=True)
                return
            self._fail("lecture impossible" if st == vlc.State.Error else "format non pris en charge ou flux invalide")
            return
        if st == vlc.State.Ended:
            self._playing = False
            self.finalize_listen(natural_end=True)
            nxt = self.queue.next(auto=True)
            if not nxt and self.queue.repeat == REPEAT_OFF:
                self.need_more.emit(True)   # infinite radio: refill synchronously so the music never stops
                nxt = self.queue.next(auto=True)
            if nxt:
                self._start_current()
            else:
                self.state_changed.emit(False, False)
            return
        if playing:
            if not self._started:
                self._started = True
                if self._fade_val < 1.0 and not self._held:
                    self._fade_to(1.0, self.fade_secs)  # fade-in of the new track
            self._loading = False
            self._errors = 0
            cur = self.queue.current
            if cur and self._recorded != cur.id:
                self._recorded = cur.id
                self._hist_id = self.db.record_play(cur.id)
                self._hist_dur = cur.duration or 0.0
        if (playing, loading) != (self._playing, self._loading) or (playing and not self._playing):
            self._playing, self._loading = playing, loading
            self.state_changed.emit(playing, loading)
        if playing or st == vlc.State.Paused:
            cur = self.queue.current
            dur = (self._mp.get_length() / 1000) or (cur.duration if cur else 0)
            pos = max(0, self._mp.get_time()) / 1000
            if playing:
                self._max_pos = max(self._max_pos, pos)
            self.position.emit(pos, dur)
            f = self.fade_secs
            # fade-out near the end of the track when something follows
            if playing and f > 0 and dur > f * 3 and not self._fading_out and not self._held and dur - pos <= f and self._has_next():
                self._fading_out = True
                self._fade_to(0.0, max(0.3, dur - pos - 0.2))
