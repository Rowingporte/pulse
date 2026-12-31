"""Shorthand for read-only Qt properties backed by a private attribute."""
from __future__ import annotations

from PyQt6.QtCore import pyqtProperty


def prop(type_, attr: str, notify=None, constant: bool = False):
    if constant:
        return pyqtProperty(type_, fget=lambda self: getattr(self, attr), constant=True)
    return pyqtProperty(type_, fget=lambda self: getattr(self, attr), notify=notify)
