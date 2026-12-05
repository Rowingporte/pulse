"""D-Bus integration on a GLib thread (Gio): MPRIS2 (media keys, applets, playerctl) + screen-lock signals."""
from __future__ import annotations

import threading

import gi

gi.require_version("Gio", "2.0")
from gi.repository import Gio, GLib  # noqa: E402
from PyQt6.QtCore import QObject, pyqtSignal  # noqa: E402

import os

# PULSE_BUS_SUFFIX lets a second instance (tests) coexist with the real one.
BUS_NAME = "org.mpris.MediaPlayer2.pulse_desktop" + os.environ.get("PULSE_BUS_SUFFIX", "")
OBJ = "/org/mpris/MediaPlayer2"
XML = """
<node>
 <interface name="org.mpris.MediaPlayer2">
  <method name="Raise"/><method name="Quit"/>
  <property name="CanQuit" type="b" access="read"/><property name="CanRaise" type="b" access="read"/>
  <property name="HasTrackList" type="b" access="read"/><property name="Identity" type="s" access="read"/>
  <property name="DesktopEntry" type="s" access="read"/>
  <property name="SupportedUriSchemes" type="as" access="read"/><property name="SupportedMimeTypes" type="as" access="read"/>
 </interface>
 <interface name="org.mpris.MediaPlayer2.Player">
  <method name="Next"/><method name="Previous"/><method name="Pause"/><method name="PlayPause"/><method name="Stop"/><method name="Play"/>
  <method name="Seek"><arg direction="in" name="Offset" type="x"/></method>
  <method name="SetPosition"><arg direction="in" name="TrackId" type="o"/><arg direction="in" name="Position" type="x"/></method>
  <property name="PlaybackStatus" type="s" access="read"/><property name="Rate" type="d" access="read"/>
  <property name="Metadata" type="a{sv}" access="read"/><property name="Volume" type="d" access="readwrite"/>
  <property name="Position" type="x" access="read"/><property name="MinimumRate" type="d" access="read"/>
  <property name="MaximumRate" type="d" access="read"/>
  <property name="CanGoNext" type="b" access="read"/><property name="CanGoPrevious" type="b" access="read"/>
  <property name="CanPlay" type="b" access="read"/><property name="CanPause" type="b" access="read"/>
  <property name="CanSeek" type="b" access="read"/><property name="CanControl" type="b" access="read"/>
 </interface>
</node>"""
IFACE_PLAYER = "org.mpris.MediaPlayer2.Player"


class Bridge(QObject):
    play = pyqtSignal(); pause = pyqtSignal(); play_pause = pyqtSignal(); stop = pyqtSignal()
    next = pyqtSignal(); previous = pyqtSignal()
    seek = pyqtSignal(int)            # relative µs
    set_position = pyqtSignal(int)    # absolute µs
    set_volume = pyqtSignal(float)    # 0..1
    raise_window = pyqtSignal()
    locked = pyqtSignal(bool)         # screen lock / unlock

    def __init__(self, parent=None):
        super().__init__(parent)
        self._state = {"status": "Stopped", "meta": {}, "pos": 0, "volume": 0.8, "can_next": False, "can_prev": False, "has_track": False}
        self._lock = threading.Lock()
        self._conn = None
        self._loop = None
        self._thread = None
        self.available = False

    def start(self):
        if os.environ.get("PULSE_NO_DBUS"):  # tests that only need the window must not grab the bus name
            return
        self._thread = threading.Thread(target=self._run, daemon=True, name="dbus-bridge")
        self._thread.start()

    def stop_bridge(self):
        if self._loop:
            self._loop.quit()

    # -- main-thread API ----------------------------------------------------------------
    def update(self, status: str, meta: dict, pos_us: int, volume: float, can_next: bool, can_prev: bool):
        with self._lock:
            self._state.update(status=status, meta=meta, pos=pos_us, volume=volume, can_next=can_next, can_prev=can_prev, has_track=bool(meta))
        if self._conn:
            GLib.idle_add(self._emit_changed)

    # -- GLib thread ----------------------------------------------------------------------
    def _run(self):
        ctx = GLib.MainContext.new()
        ctx.push_thread_default()
        self._loop = GLib.MainLoop(ctx)
        self._node = Gio.DBusNodeInfo.new_for_xml(XML)
        Gio.bus_own_name(Gio.BusType.SESSION, BUS_NAME, Gio.BusNameOwnerFlags.NONE, self._on_bus, None, None)
        self._watch_lock()
        self._loop.run()

    def _on_bus(self, conn, _name):
        self._conn = conn
        for iface in self._node.interfaces:
            conn.register_object(OBJ, iface, self._on_call, self._on_get, self._on_set)
        self.available = True

    def _on_call(self, conn, sender, path, iface, method, params, inv):
        if iface == IFACE_PLAYER:
            sig = {"Play": self.play, "Pause": self.pause, "PlayPause": self.play_pause, "Stop": self.stop,
                   "Next": self.next, "Previous": self.previous}.get(method)
            if sig:
                sig.emit()
            elif method == "Seek":
                self.seek.emit(int(params.unpack()[0]))
            elif method == "SetPosition":
                self.set_position.emit(int(params.unpack()[1]))
        elif method == "Raise":
            self.raise_window.emit()
        inv.return_value(None)

    def _meta_variant(self):
        m = self._state["meta"]
        d = {}
        if m:
            d["mpris:trackid"] = GLib.Variant("o", "/org/pulse_desktop/track/" + str(abs(hash(m.get("id", ""))) % 10**9))
            d["xesam:title"] = GLib.Variant("s", m.get("title", ""))
            d["xesam:artist"] = GLib.Variant("as", [m.get("artist", "")])
            d["xesam:album"] = GLib.Variant("s", m.get("album", ""))
            d["mpris:length"] = GLib.Variant("x", int(m.get("length_us", 0)))
            if m.get("art"):
                d["mpris:artUrl"] = GLib.Variant("s", m["art"])
        return GLib.Variant("a{sv}", d)

    def _prop(self, iface, name):
        s = self._state
        if iface == "org.mpris.MediaPlayer2":
            return {"CanQuit": GLib.Variant("b", False), "CanRaise": GLib.Variant("b", True), "HasTrackList": GLib.Variant("b", False),
                    "Identity": GLib.Variant("s", "Pulse"), "DesktopEntry": GLib.Variant("s", "pulse-desktop"),
                    "SupportedUriSchemes": GLib.Variant("as", ["file"]), "SupportedMimeTypes": GLib.Variant("as", [])}.get(name)
        with self._lock:
            return {
                "PlaybackStatus": GLib.Variant("s", s["status"]), "Rate": GLib.Variant("d", 1.0),
                "Metadata": self._meta_variant(), "Volume": GLib.Variant("d", s["volume"]),
                "Position": GLib.Variant("x", int(s["pos"])), "MinimumRate": GLib.Variant("d", 1.0), "MaximumRate": GLib.Variant("d", 1.0),
                "CanGoNext": GLib.Variant("b", s["can_next"]), "CanGoPrevious": GLib.Variant("b", s["can_prev"]),
                "CanPlay": GLib.Variant("b", s["has_track"]), "CanPause": GLib.Variant("b", s["has_track"]),
                "CanSeek": GLib.Variant("b", s["has_track"]), "CanControl": GLib.Variant("b", True),
            }.get(name)

    def _on_get(self, conn, sender, path, iface, name):
        return self._prop(iface, name)

    def _on_set(self, conn, sender, path, iface, name, value):
        if iface == IFACE_PLAYER and name == "Volume":
            self.set_volume.emit(float(value.unpack()))
            return True
        return False

    def _emit_changed(self):
        changed = {k: self._prop(IFACE_PLAYER, k) for k in ("PlaybackStatus", "Metadata", "CanGoNext", "CanGoPrevious", "CanPlay", "CanPause", "CanSeek", "Volume")}
        self._conn.emit_signal(None, OBJ, "org.freedesktop.DBus.Properties", "PropertiesChanged",
                               GLib.Variant("(sa{sv}as)", (IFACE_PLAYER, changed, [])))
        return False

    # -- screen lock: logind + desktop screensavers ----------------------------------------
    def _watch_lock(self):
        try:
            sysbus = Gio.bus_get_sync(Gio.BusType.SYSTEM, None)
            for member, val in (("Lock", True), ("Unlock", False)):
                sysbus.signal_subscribe("org.freedesktop.login1", "org.freedesktop.login1.Session", member, None, None,
                                        Gio.DBusSignalFlags.NONE, lambda *a, v=val: self.locked.emit(v))
        except Exception:
            pass
        try:
            sess = Gio.bus_get_sync(Gio.BusType.SESSION, None)
            for iface in ("org.cinnamon.ScreenSaver", "org.gnome.ScreenSaver", "org.freedesktop.ScreenSaver", "org.mate.ScreenSaver"):
                sess.signal_subscribe(None, iface, "ActiveChanged", None, None, Gio.DBusSignalFlags.NONE,
                                      lambda conn, sender, path, i, sig, params: self.locked.emit(bool(params.unpack()[0])))
        except Exception:
            pass

    def set_pos(self, pos_us: int):
        """Cheap position refresh (no signal; clients read Position on demand)."""
        with self._lock:
            self._state["pos"] = pos_us
