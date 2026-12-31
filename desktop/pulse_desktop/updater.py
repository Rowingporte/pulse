"""Update checker for GitHub releases: version compare, throttle, safe download and in-place replacement of a release install."""
from __future__ import annotations

import json
import os
import posixpath
import re
import shutil
import subprocess
import sys
import tarfile
import threading
import urllib.error
import urllib.request
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urlsplit

from . import __version__

RELEASES_API = "https://api.github.com/repos/Rowingporte/pulse/releases/latest"
RELEASES_PAGE = "https://github.com/Rowingporte/pulse/releases/latest"
USER_AGENT = "Pulse-Desktop"
TIMEOUT_S = 10
CHECK_INTERVAL_S = 24 * 3600
MAX_JSON_BYTES = 2 * 1024 * 1024
MAX_DOWNLOAD_BYTES = 800 * 1024 * 1024
CHUNK = 64 * 1024

KEY_ENABLED = "update_check"
KEY_LAST_CHECK = "update_last_check"
KEY_DISMISSED = "update_dismissed"

LINUX_ASSET = "pulse-desktop.tar.gz"
WINDOWS_ASSET = "Pulse-Setup.exe"
ARCHIVE_TOP = "pulse-desktop"
PACKAGE = "pulse_desktop"
REPLACED_FILES = ("run.sh", "install.sh", "requirements.txt", "pulse-desktop.desktop")
BACKUP_SUFFIX = ".old"
STAGING_SUFFIX = ".new"
PIP_TIMEOUT_S = 600

_VERSION = re.compile(r"^[vV]?(\d+)(?:\.(\d+))?(?:\.(\d+))?$")


class UpdateError(Exception):
    pass


class Cancelled(UpdateError):
    pass


@dataclass(frozen=True)
class Release:
    version: str
    page_url: str
    asset_name: str
    asset_url: str
    asset_size: int

    @property
    def downloadable(self) -> bool:
        return bool(self.asset_url)


def parse_version(text: str) -> tuple[int, int, int] | None:
    match = _VERSION.match((text or "").strip())
    if not match:
        return None
    return tuple(int(part or 0) for part in match.groups())


def is_newer(remote: str, local: str = __version__) -> bool:
    theirs, ours = parse_version(remote), parse_version(local)
    return theirs is not None and ours is not None and theirs > ours


def asset_for(platform: str = sys.platform) -> str:
    return WINDOWS_ASSET if platform == "win32" else LINUX_ASSET


def allowed_url(url: str) -> bool:
    try:
        parts = urlsplit(url or "")
        host = (parts.hostname or "").lower()
        port = parts.port
    except ValueError:
        return False
    if parts.scheme != "https" or parts.username is not None or parts.password is not None or port not in (None, 443):
        return False
    return host == "github.com" or host.endswith(".githubusercontent.com")


def parse_release(data, platform: str = sys.platform) -> Release:
    if not isinstance(data, dict):
        raise UpdateError("réponse GitHub inattendue")
    tag = data.get("tag_name")
    if not isinstance(tag, str) or parse_version(tag) is None:
        raise UpdateError(f"numéro de version illisible : {tag!r}")
    version = ".".join(str(n) for n in parse_version(tag))
    page = data.get("html_url")
    page_url = page if isinstance(page, str) and allowed_url(page) else RELEASES_PAGE
    wanted = asset_for(platform)
    asset_url, asset_size = "", 0
    assets = data.get("assets")
    for asset in assets if isinstance(assets, list) else []:
        if not isinstance(asset, dict) or asset.get("name") != wanted:
            continue
        url = asset.get("browser_download_url")
        if isinstance(url, str) and allowed_url(url):
            asset_url = url
            size = asset.get("size")
            asset_size = size if isinstance(size, int) and size > 0 else 0
        break
    return Release(version, page_url, wanted, asset_url, asset_size)


class _CheckedRedirects(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if not allowed_url(newurl):
            raise UpdateError(f"redirection refusée vers {urlsplit(newurl).hostname or newurl}")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def _opener():
    return urllib.request.build_opener(_CheckedRedirects())


def _request(url: str, accept: str) -> urllib.request.Request:
    return urllib.request.Request(url, headers={"Accept": accept, "User-Agent": USER_AGENT})


def fetch_latest(url: str = RELEASES_API) -> dict:
    try:
        with _opener().open(_request(url, "application/vnd.github+json"), timeout=TIMEOUT_S) as response:
            body = response.read(MAX_JSON_BYTES + 1)
    except UpdateError:
        raise
    except urllib.error.HTTPError as e:
        raise UpdateError(f"GitHub a répondu {e.code}") from e
    except (urllib.error.URLError, OSError, ValueError) as e:
        raise UpdateError(f"GitHub injoignable : {getattr(e, 'reason', e)}") from e
    if len(body) > MAX_JSON_BYTES:
        raise UpdateError("réponse GitHub trop volumineuse")
    try:
        return json.loads(body.decode("utf-8"))
    except (UnicodeDecodeError, ValueError) as e:
        raise UpdateError("réponse GitHub illisible") from e


def check(current: str = __version__, platform: str = sys.platform, fetch=None) -> Release | None:
    release = parse_release((fetch or fetch_latest)(), platform)
    return release if is_newer(release.version, current) else None


def due(last_check: str, now: float, interval: float = CHECK_INTERVAL_S) -> bool:
    try:
        last = float(last_check)
    except (TypeError, ValueError):
        return True
    return now < last or now - last >= interval


def dismissal(version: str, day: str) -> str:
    return f"{version}|{day}"


def is_dismissed(stored: str, version: str, day: str) -> bool:
    return stored == dismissal(version, day)


def download(url: str, folder: Path, name: str, progress=None, cancel: threading.Event | None = None,
             expected_size: int = 0) -> Path:
    if not allowed_url(url):
        raise UpdateError(f"adresse de téléchargement refusée : {url}")
    folder.mkdir(parents=True, exist_ok=True)
    target = folder / name
    part = folder / (name + ".part")
    try:
        with _opener().open(_request(url, "application/octet-stream"), timeout=TIMEOUT_S) as response:
            if not allowed_url(response.geturl()):
                raise UpdateError("téléchargement redirigé hors de GitHub")
            total = int(response.headers.get("Content-Length") or expected_size or 0)
            if total > MAX_DOWNLOAD_BYTES:
                raise UpdateError("fichier de mise à jour trop gros")
            received = 0
            with part.open("wb") as out:
                while True:
                    if cancel is not None and cancel.is_set():
                        raise Cancelled("téléchargement annulé")
                    chunk = response.read(CHUNK)
                    if not chunk:
                        break
                    received += len(chunk)
                    if received > MAX_DOWNLOAD_BYTES:
                        raise UpdateError("fichier de mise à jour trop gros")
                    out.write(chunk)
                    if progress is not None:
                        progress(received, total)
    except UpdateError:
        part.unlink(missing_ok=True)
        raise
    except urllib.error.HTTPError as e:
        part.unlink(missing_ok=True)
        raise UpdateError(f"téléchargement refusé ({e.code})") from e
    except (urllib.error.URLError, OSError, ValueError) as e:
        part.unlink(missing_ok=True)
        raise UpdateError(f"téléchargement interrompu : {getattr(e, 'reason', e)}") from e
    if total and received != total:
        part.unlink(missing_ok=True)
        raise UpdateError(f"téléchargement incomplet ({received} / {total} octets)")
    os.replace(part, target)
    return target


def _inside(path: str, top: str) -> bool:
    return path == top or path.startswith(top + "/")


def _member_problem(member: tarfile.TarInfo, top: str) -> str | None:
    name = member.name
    if not name or name.startswith(("/", "\\")) or re.match(r"^[A-Za-z]:", name) or "\\" in name:
        return "chemin absolu"
    parts = [p for p in name.split("/") if p not in ("", ".")]
    if ".." in parts:
        return "chemin avec '..'"
    clean = "/".join(parts)
    if not _inside(clean, top):
        return f"hors du dossier {top}/"
    if member.issym():
        target = member.linkname
        if not target or target.startswith("/") or not _inside(posixpath.normpath(posixpath.join(posixpath.dirname(clean), target)), top):
            return "lien symbolique vers l'extérieur"
    elif member.islnk():
        target = posixpath.normpath(member.linkname or "")
        if member.linkname.startswith("/") or ".." in target.split("/") or not _inside(target, top):
            return "lien physique vers l'extérieur"
    elif not (member.isfile() or member.isdir()):
        return "type de fichier interdit"
    return None


def safe_members(tar: tarfile.TarFile, top: str = ARCHIVE_TOP) -> list[tarfile.TarInfo]:
    members = tar.getmembers()
    if not members:
        raise UpdateError("archive vide")
    for member in members:
        problem = _member_problem(member, top)
        if problem:
            raise UpdateError(f"archive refusée ({problem}) : {member.name}")
    return members


def extract_release(archive: Path, folder: Path, top: str = ARCHIVE_TOP) -> Path:
    try:
        with tarfile.open(archive, "r:gz") as tar:
            members = safe_members(tar, top)
            folder.mkdir(parents=True, exist_ok=True)
            tar.extractall(folder, members=members, filter="data")
    except tarfile.TarError as e:
        raise UpdateError(f"archive illisible : {e}") from e
    except OSError as e:
        raise UpdateError(f"extraction impossible : {e}") from e
    root = folder / top
    if not (root / PACKAGE / "__init__.py").is_file() or not (root / "run.sh").is_file():
        raise UpdateError("archive incomplète (pulse_desktop/ ou run.sh absent)")
    return root


def install_root() -> Path:
    return Path(__file__).resolve().parent.parent


def self_update_blocker(root: Path) -> str | None:
    if (root / ".git").exists():
        return "installation de développement (dépôt git)"
    if not (root / "run.sh").is_file() or not (root / PACKAGE).is_dir() or not (root / ".venv").is_dir():
        return "ce dossier n'est pas une installation de Pulse"
    if not os.access(root, os.W_OK) or not os.access(root / PACKAGE, os.W_OK):
        return "dossier d'installation non modifiable"
    return None


def _read(path: Path) -> bytes | None:
    try:
        return path.read_bytes()
    except FileNotFoundError:
        return None


def requirements_changed(root: Path, staged: Path) -> bool:
    return _read(staged / "requirements.txt") != _read(root / "requirements.txt")


def pip_install(root: Path, requirements: Path) -> None:
    pip = root / ".venv" / "bin" / "pip"
    if not pip.exists():
        raise UpdateError("pip introuvable dans .venv")
    try:
        done = subprocess.run([str(pip), "install", "-r", str(requirements)], cwd=str(root), capture_output=True, text=True,
                              timeout=PIP_TIMEOUT_S)
    except (OSError, subprocess.TimeoutExpired) as e:
        raise UpdateError(f"installation des dépendances impossible : {e}") from e
    if done.returncode != 0:
        tail = (done.stderr or done.stdout or "").strip().splitlines()[-1:] or [f"code {done.returncode}"]
        raise UpdateError(f"installation des dépendances échouée : {tail[0]}")


def _remove(path: Path) -> None:
    if path.is_dir() and not path.is_symlink():
        shutil.rmtree(path)
    elif path.exists() or path.is_symlink():
        path.unlink()


def _staged_names(staged: Path) -> list[str]:
    return [PACKAGE] + [name for name in REPLACED_FILES if (staged / name).is_file()]


def replace_install(root: Path, staged: Path, pip=None) -> bool:
    """Swaps the release files of `root` for the extracted ones; returns whether dependencies were reinstalled."""
    blocker = self_update_blocker(root)
    if blocker:
        raise UpdateError(blocker)
    if not (staged / PACKAGE / "__init__.py").is_file():
        raise UpdateError("nouvelle version incomplète")
    deps = requirements_changed(root, staged) and (staged / "requirements.txt").is_file()
    if deps:
        (pip or pip_install)(root, staged / "requirements.txt")
    names = _staged_names(staged)
    try:
        for name in names:
            fresh = root / (name + STAGING_SUFFIX)
            _remove(fresh)
            if name == PACKAGE:
                shutil.copytree(staged / name, fresh, ignore=shutil.ignore_patterns("__pycache__"))
            else:
                shutil.copy2(staged / name, fresh)
    except OSError as e:
        for name in names:
            _try_remove(root / (name + STAGING_SUFFIX))
        raise UpdateError(f"copie de la nouvelle version impossible : {e}") from e
    swapped: list[str] = []
    try:
        for name in names:
            current, backup, fresh = root / name, root / (name + BACKUP_SUFFIX), root / (name + STAGING_SUFFIX)
            _remove(backup)
            if current.exists():
                os.rename(current, backup)
            swapped.append(name)
            os.rename(fresh, current)
    except OSError as e:
        _roll_back(root, swapped, names)
        raise UpdateError(f"remplacement impossible, version actuelle conservée : {e}") from e
    return deps


def _try_remove(path: Path) -> None:
    try:
        _remove(path)
    except OSError:
        pass


def _roll_back(root: Path, swapped: list[str], names: list[str]) -> None:
    for name in reversed(swapped):
        current, backup = root / name, root / (name + BACKUP_SUFFIX)
        if backup.exists():
            _try_remove(current)
            try:
                os.rename(backup, current)
            except OSError:
                pass
    for name in names:
        _try_remove(root / (name + STAGING_SUFFIX))


def clean_backups(root: Path) -> list[str]:
    """After a successful start of the new version: drops the .old copies left by replace_install."""
    if self_update_blocker(root):
        return []
    removed = []
    for name in (PACKAGE, *REPLACED_FILES):
        backup = root / (name + BACKUP_SUFFIX)
        if backup.exists() or backup.is_symlink():
            _remove(backup)
            removed.append(backup.name)
    return removed


def restart_command(root: Path, argv: list[str]) -> list[str]:
    script = root / "run.sh"
    if script.is_file() and os.access(script, os.X_OK):
        return [str(script), *argv]
    return [sys.executable, "-m", PACKAGE, *argv]
