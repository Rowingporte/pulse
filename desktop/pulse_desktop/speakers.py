from __future__ import annotations

import json
import subprocess

from PyQt6.QtCore import QObject, Qt, QTimer, pyqtSignal
from PyQt6.QtWidgets import QCheckBox, QDialog, QGridLayout, QHBoxLayout, QLabel, QPushButton, QSlider, QSpinBox, QVBoxLayout

SINK = "pulse_multi"
STREAM_PREFIX = "pulse-multi"
BASE_LATENCY_MS = 250
MAX_DELAY_MS = 1500


def pactl(*args: str) -> str:
    result = subprocess.run(["pactl", *args], capture_output=True, text=True, timeout=10)
    if result.returncode != 0:
        raise OSError(result.stderr.strip() or "pactl a échoué")
    return result.stdout


def parse_outputs(raw_json: str) -> list[tuple[str, str]]:
    outputs = []
    for sink in json.loads(raw_json or "[]"):
        name = sink.get("name", "")
        ports = sink.get("ports") or []
        if name == SINK or (ports and all(p.get("availability") == "not available" for p in ports)):
            continue
        label = sink.get("description") or name
        if "headphone" in (sink.get("active_port") or "").lower() and not name.startswith("bluez"):
            label = "Casque filaire (jack)"
        outputs.append((name, label))
    return outputs


class MultiOutput(QObject):
    changed = pyqtSignal(bool)

    def __init__(self, parent=None, run=pactl):
        super().__init__(parent)
        self.run = run
        self.null_module: str | None = None
        self.loops: dict[str, str] = {}

    @property
    def active(self) -> bool:
        return self.null_module is not None

    def outputs(self) -> list[tuple[str, str]]:
        return parse_outputs(self.run("-f", "json", "list", "sinks"))

    def cleanup(self) -> None:
        for line in self.run("list", "short", "modules").splitlines():
            fields = line.split("\t")
            if len(fields) >= 3 and SINK in fields[2]:
                try:
                    self.run("unload-module", fields[0])
                except OSError:
                    pass

    def start(self, settings: dict[str, dict]) -> None:
        self.stop()
        self.cleanup()
        self.null_module = self.run("load-module", "module-null-sink", f"sink_name={SINK}",
                                    "sink_properties=device.description=Pulse-enceintes").strip()
        try:
            for name, options in settings.items():
                self.add(name, options.get("volume", 80), options.get("delay", 0))
        except OSError:
            self.stop()
            raise
        self.changed.emit(True)

    def add(self, name: str, volume: int, delay: int) -> None:
        self.remove(name)
        latency = BASE_LATENCY_MS + max(0, min(MAX_DELAY_MS, delay))
        self.loops[name] = self.run("load-module", "module-loopback", f"source={SINK}.monitor", f"sink={name}",
                                    f"latency_msec={latency}", "source_dont_move=true", "sink_dont_move=true",
                                    f"sink_input_properties=media.name={STREAM_PREFIX}").strip()
        self.set_volume(name, volume)

    def remove(self, name: str) -> None:
        module = self.loops.pop(name, None)
        if module:
            try:
                self.run("unload-module", module)
            except OSError:
                pass

    def set_volume(self, name: str, volume: int) -> None:
        module = self.loops.get(name)
        if not module:
            return
        for stream in json.loads(self.run("-f", "json", "list", "sink-inputs") or "[]"):
            if str(stream.get("owner_module")) == module:
                self.run("set-sink-input-volume", str(stream["index"]), f"{max(0, min(100, volume))}%")

    def stop(self) -> None:
        was_active = self.active
        for name in list(self.loops):
            self.remove(name)
        if self.null_module:
            try:
                self.run("unload-module", self.null_module)
            except OSError:
                pass
            self.null_module = None
        if was_active:
            self.changed.emit(False)


class SpeakersDialog(QDialog):
    def __init__(self, multi: MultiOutput, db, parent=None):
        super().__init__(parent)
        self.multi, self.db = multi, db
        self.setWindowTitle("Enceintes")
        self.setMinimumWidth(620)
        try:
            self.saved = json.loads(db.get("speakers", "{}"))
        except ValueError:
            self.saved = {}
        layout = QVBoxLayout(self)
        layout.addWidget(QLabel("Jouer sur plusieurs sorties à la fois", objectName="h1"))
        help_text = QLabel("Coche les sorties, règle chaque volume. Si l'une joue en avance sur les autres, augmente son retard.", objectName="muted")
        help_text.setWordWrap(True)
        layout.addWidget(help_text)
        self.grid = QGridLayout()
        for column, title in enumerate(("Sortie", "Volume", "Retard")):
            self.grid.addWidget(QLabel(title, objectName="muted"), 0, column)
        self.grid.setColumnStretch(1, 1)
        layout.addLayout(self.grid)
        self.rows: dict[str, tuple[QCheckBox, QSlider, QSpinBox]] = {}
        self.message = QLabel("", objectName="muted")
        self.toggle = QPushButton(objectName="primary")
        self.toggle.clicked.connect(self._toggle)
        refresh = QPushButton("⟳ Actualiser")
        refresh.clicked.connect(self.refresh)
        buttons = QHBoxLayout()
        buttons.addWidget(refresh)
        buttons.addStretch(1)
        buttons.addWidget(self.toggle)
        layout.addWidget(self.message)
        layout.addLayout(buttons)
        self.refresh()

    def refresh(self):
        for widgets in self.rows.values():
            for w in widgets:
                w.hide()
                w.deleteLater()
        self.rows = {}
        try:
            outputs = self.multi.outputs()
        except (OSError, ValueError) as e:
            self.message.setText(f"Sorties audio introuvables : {e}")
            outputs = []
        for number, (name, label) in enumerate(outputs, 1):
            options = self.saved.get(name, {})
            box = QCheckBox(label.replace("&", "&&"))
            box.setChecked(name in self.multi.loops if self.multi.active else options.get("on", False))
            volume = QSlider(Qt.Orientation.Horizontal)
            volume.setRange(0, 100)
            volume.setValue(options.get("volume", 80))
            delay = QSpinBox()
            delay.setRange(0, MAX_DELAY_MS)
            delay.setSingleStep(10)
            delay.setSuffix(" ms")
            delay.setValue(options.get("delay", 0))
            timer = QTimer(delay, singleShot=True, interval=500)
            timer.timeout.connect(lambda n=name: self._apply(n, reload=True))
            box.toggled.connect(lambda _on, n=name: self._apply(n, reload=True))
            volume.valueChanged.connect(lambda _v, n=name: self._apply(n, reload=False))
            delay.valueChanged.connect(lambda _v, t=timer: t.start())
            self.grid.addWidget(box, number, 0)
            self.grid.addWidget(volume, number, 1)
            self.grid.addWidget(delay, number, 2)
            self.rows[name] = (box, volume, delay)
        self._label()

    def _options(self, name: str) -> dict:
        box, volume, delay = self.rows[name]
        return {"on": box.isChecked(), "volume": volume.value(), "delay": delay.value()}

    def _apply(self, name: str, reload: bool):
        options = self._options(name)
        self.saved[name] = options
        self.db.set("speakers", json.dumps(self.saved))
        if not self.multi.active:
            return
        try:
            if not options["on"]:
                self.multi.remove(name)
            elif reload:
                self.multi.add(name, options["volume"], options["delay"])
            else:
                self.multi.set_volume(name, options["volume"])
            self.message.setText("")
        except (OSError, ValueError) as e:
            self.message.setText(str(e))

    def _toggle(self):
        try:
            if self.multi.active:
                self.multi.stop()
            else:
                chosen = {n: self._options(n) for n in self.rows if self.rows[n][0].isChecked()}
                if not chosen:
                    self.message.setText("Coche au moins une sortie")
                    return
                self.multi.start(chosen)
            self.message.setText("")
        except (OSError, ValueError) as e:
            self.message.setText(str(e))
        self._label()

    def _label(self):
        self.toggle.setText("Arrêter (sortie normale)" if self.multi.active else "Activer")
