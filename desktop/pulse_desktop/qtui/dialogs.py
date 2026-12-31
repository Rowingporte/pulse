"""Native file pickers and clipboard access, kept in one place so tests can patch them."""
from __future__ import annotations

from pathlib import Path

from PyQt6.QtGui import QGuiApplication
from PyQt6.QtWidgets import QFileDialog

AUDIO_FILTER = "Audio (*.mp3 *.flac *.ogg *.oga *.opus *.m4a *.aac *.wav *.wma)"
BACKUP_FILTER = "Sauvegarde Pulse (*.json)"


def pick_folder(title: str = "Choisir un dossier de musique", start: str | None = None) -> str:
    return QFileDialog.getExistingDirectory(None, title, start or str(Path.home() / "Music"))


def pick_files(title: str = "Choisir des fichiers audio", start: str | None = None, filter_: str = AUDIO_FILTER) -> list[str]:
    files, _ = QFileDialog.getOpenFileNames(None, title, start or str(Path.home() / "Music"), filter_)
    return files


def save_file(title: str, suggested: str, filter_: str) -> str:
    path, _ = QFileDialog.getSaveFileName(None, title, suggested, filter_)
    return path


def open_file(title: str, start: str, filter_: str) -> str:
    path, _ = QFileDialog.getOpenFileName(None, title, start, filter_)
    return path


def clipboard_text() -> str:
    return QGuiApplication.clipboard().text()


def set_clipboard_text(text: str) -> None:
    QGuiApplication.clipboard().setText(text)
