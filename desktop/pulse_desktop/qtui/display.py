"""Display-only text cleanup (stored data and engine behaviour are unchanged)."""
from __future__ import annotations

import re

_CHANNEL_SUFFIXES = (
    re.compile(r"\s*[-–—]\s*topic\s*$", re.IGNORECASE),
    re.compile(r"\s*vevo\s*$", re.IGNORECASE),
    re.compile(r"\s*[\(\[]?\s*official(\s+(channel|artist|music))?\s*[\)\]]?\s*$", re.IGNORECASE),
)


def display_artist(name: str) -> str:
    """« Daft Punk - Topic », « DaftPunkVEVO », « Daft Punk Official » → the artist name; never returns an empty string for a non-empty name."""
    if not name:
        return name
    cleaned = name.strip()
    changed = True
    while changed:
        changed = False
        for pattern in _CHANNEL_SUFFIXES:
            shorter = pattern.sub("", cleaned).strip()
            if shorter and shorter != cleaned:
                cleaned, changed = shorter, True
    return cleaned
