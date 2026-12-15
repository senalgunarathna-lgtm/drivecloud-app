"""The Drive Cloud server: files, pairing, friends, search, storage, trash and activity.

Every request must come from localhost or a Tailscale address. Unless pairing is
switched off, it must also carry the token a phone received when it was paired:
  Authorization: Bearer <token>

Phones paired as "friend" can only look and download, and only inside the drive
(and optionally folder) they were invited to.
"""

from __future__ import annotations

import ctypes
import hashlib
import io
import ipaddress
import json
import mimetypes
import os
import re
import secrets
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
from ctypes import wintypes
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, quote, urlparse

import drivecloud_extras as extras
import drivecloud_smart as smart

PORT = 8080
# The port the phone app listens on for "the server has started"
PHONE_PORT = 8766
VERSION = 3
CHUNK = 1024 * 1024
THUMB_MAX = 360
TRASH = ".DriveCloudTrash"
# Private files the owner has put away: never listed, searched or shown to anyone else
SAFE = ".DriveCloudSafe"
PART_SUFFIX = ".dcpart"
RAW_EXT = {".dng", ".arw", ".cr2", ".cr3", ".nef", ".orf", ".rw2", ".raf"}
IMAGE_EXT = {".jpg", ".jpeg", ".png", ".gif", ".bmp", ".webp", ".tif", ".tiff", ".heic", ".heif"} | RAW_EXT
VIDEO_EXT = {".mp4", ".mov", ".mkv", ".avi", ".m4v", ".webm", ".3gp", ".ts", ".wmv"}
AUDIO_EXT = {".mp3", ".wav", ".flac", ".m4a", ".aac", ".ogg", ".opus"}
DOC_EXT = {".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx", ".txt", ".md", ".csv", ".zip", ".rar", ".7z"}
TAILSCALE_NETS = [
    ipaddress.ip_network("100.64.0.0/10"),
    ipaddress.ip_network("fd7a:115c:a1e0::/48"),
]
IS_WINDOWS = os.name == "nt"
IS_MAC = sys.platform == "darwin"
CREATE_NO_WINDOW = 0x08000000 if IS_WINDOWS else 0  # only Windows accepts the flag
PAIR_SECONDS = 300
# Watch passes are handed to people outside the household, so they join on a door of their own
GUEST_PORT = 8790
GUEST_PAIR_SECONDS = 600
MAX_PASS_MINUTES = 24 * 60

APP_DIR = (os.path.expanduser("~/Library/Application Support/DriveCloud") if IS_MAC
           else os.path.join(os.environ.get("APPDATA", os.path.expanduser("~")), "DriveCloud"))

DEFAULT_CONFIG = {
    "drives": [],
    "auto_start": True,
    "extra_networks": [],
    "require_pairing": True,
    "devices": [],
}


# ---------------------------------------------------------------- settings, devices, activity

class Store:
    """Everything that is saved on the PC. Shared by the window and the server."""

    def __init__(self, app_dir: str = APP_DIR):
        self.dir = app_dir
        self.lock = threading.RLock()
        self.pending: dict[str, dict] = {}
        self.wrong_guesses = 0
        self.wrong_guest_guesses = 0
        self.cfg = dict(DEFAULT_CONFIG)
        try:
            with open(self._file("config.json"), encoding="utf-8") as f:
                self.cfg.update(json.load(f))
        except (OSError, ValueError):
            pass
        # Settings saved by the first version had a single drive
        old = self.cfg.pop("drive", "")
        if old and not self.cfg["drives"]:
            self.cfg["drives"] = [old]

    def _file(self, name: str) -> str:
        return os.path.join(self.dir, name)

    def save(self) -> None:
        with self.lock:
            os.makedirs(self.dir, exist_ok=True)
            tmp = self._file("config.json.tmp")
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(self.cfg, f, indent=2)
            os.replace(tmp, self._file("config.json"))

    # -- pairing
    def new_code(self, role: str, drive: str = "", folder: str = "", minutes: int = 0) -> str:
        """A one-time, 6-digit code. A guest code also says how long the watching may last."""
        with self.lock:
            now = time.time()
            self.pending = {c: p for c, p in self.pending.items() if p["expires"] > now}
            code = f"{secrets.randbelow(1_000_000):06d}"
            life = GUEST_PAIR_SECONDS if role == "guest" else PAIR_SECONDS
            self.pending[code] = {"role": role, "drive": drive, "folder": folder, "expires": now + life,
                                  "minutes": max(1, min(int(minutes), MAX_PASS_MINUTES)) if role == "guest" else 0}
            self.wrong_guesses = 0
            return code

    def pair(self, code: str, name: str, guests_only: bool = False) -> tuple[str, dict] | None:
        with self.lock:
            offer = self.pending.get(code)
            if guests_only:
                # Strangers on the public link must not be able to spoil the household's own codes
                if not offer or offer["role"] != "guest" or offer["expires"] < time.time():
                    self.wrong_guest_guesses += 1
                    if self.wrong_guest_guesses >= 8:
                        self.pending = {c: p for c, p in self.pending.items() if p["role"] != "guest"}
                        self.wrong_guest_guesses = 0
                    return None
            if not offer or offer["expires"] < time.time():
                self.wrong_guesses += 1
                if self.wrong_guesses >= 8:  # someone is guessing; drop every open code
                    self.pending.clear()
                return None
            del self.pending[code]
            token = secrets.token_urlsafe(32)
            device = {
                "id": secrets.token_hex(6),
                "name": (name or "Phone")[:60],
                "token": hash_token(token),
                "role": offer["role"],
                "drive": offer["drive"],
                "folder": offer["folder"],
                "created": time.time(),
                "seen": time.time(),
            }
            if offer["role"] == "guest":  # the clock starts when the guest joins
                device["expires"] = time.time() + offer["minutes"] * 60
            self.cfg["devices"].append(device)
            self.save()
            return token, device

    def device_for(self, token: str, address: str = "") -> dict | None:
        if not token:
            return None
        digest = hash_token(token)
        with self.lock:
            self.end_passes()
            for d in self.cfg["devices"]:
                if secrets.compare_digest(d["token"], digest):
                    moved = address and not address.startswith("127.") and d.get("address") != address
                    if moved or time.time() - d.get("seen", 0) > 60:
                        d["seen"] = time.time()
                        if moved:
                            d["address"] = address
                        self.save()
                    return dict(d)
        return None

    def end_passes(self) -> list[dict]:
        """Removes guests whose time is up. Returns the ones removed."""
        with self.lock:
            now = time.time()
            over = [d for d in self.cfg["devices"] if d.get("expires") and d["expires"] <= now]
            if over:
                self.cfg["devices"] = [d for d in self.cfg["devices"] if d not in over]
                self.save()
            return over

    def guest_waiting(self) -> bool:
        """Is any guest code still open, or any guest still watching?"""
        with self.lock:
            now = time.time()
            return (any(p["role"] == "guest" and p["expires"] > now for p in self.pending.values())
                    or any(d.get("expires", 0) > now for d in self.cfg["devices"]))

    def devices(self) -> list[dict]:
        with self.lock:
            return [dict(d) for d in self.cfg["devices"]]

    def remove_device(self, device_id: str) -> None:
        with self.lock:
            self.cfg["devices"] = [d for d in self.cfg["devices"] if d["id"] != device_id]
            self.save()

    def set_role(self, device_id: str, role: str) -> None:
        with self.lock:
            for d in self.cfg["devices"]:
                if d["id"] == device_id:
                    d["role"] = role
            self.save()

    # -- activity history
    def record(self, device: str, action: str, path: str, size: int = 0) -> None:
        line = json.dumps({"time": time.time(), "device": device, "action": action, "path": path, "size": size})
        with self.lock:
            try:
                os.makedirs(self.dir, exist_ok=True)
                log = self._file("activity.jsonl")
                if os.path.exists(log) and os.path.getsize(log) > 2_000_000:
                    os.replace(log, log + ".old")
                with open(log, "a", encoding="utf-8") as f:
                    f.write(line + "\n")
            except OSError:
                pass

    def activity(self, limit: int = 100) -> list[dict]:
        with self.lock:
            try:
                with open(self._file("activity.jsonl"), encoding="utf-8") as f:
                    lines = f.readlines()[-limit:]
            except OSError:
                return []
        out = []
        for line in reversed(lines):
            try:
                out.append(json.loads(line))
            except ValueError:
                pass
        return out


def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


# ---------------------------------------------------------------- drives and network

# A drive is known by a key: "E:" on Windows, "/Volumes/Name" on a Mac.

def drive_present(key: str) -> bool:
    if not key:
        return False
    return os.path.exists(key + "\\") if IS_WINDOWS else os.path.ismount(key)


def drive_root(key: str) -> str:
    return key + "\\" if IS_WINDOWS else key


def drive_id(key: str) -> str:
    """What the phone sends back to say which drive it means. Plain letters and digits only."""
    if IS_WINDOWS:
        return key[0]
    return "V" + hashlib.sha1(key.encode("utf-8", "surrogatepass")).hexdigest()[:8].upper()


def drive_label(key: str) -> str:
    if not IS_WINDOWS:
        return os.path.basename(key.rstrip("/")) or key
    buf = ctypes.create_unicode_buffer(261)
    ok = ctypes.windll.kernel32.GetVolumeInformationW(key + "\\", buf, 261, None, None, None, None, 0)
    name = buf.value if ok else ""
    return f"{name} ({key})" if name else key


def list_drives() -> list[str]:
    """Drives that can be shared. The system drive is left out."""
    if not IS_WINDOWS:
        try:
            names = sorted(os.listdir("/Volumes"))
        except OSError:
            return []
        # The startup disk appears in /Volumes as a link, so links are skipped
        return [p for n in names if not n.startswith(".")
                for p in [os.path.join("/Volumes", n)] if not os.path.islink(p) and os.path.ismount(p)]
    mask = ctypes.windll.kernel32.GetLogicalDrives()
    system = os.environ.get("SystemDrive", "C:").upper()
    return [f"{chr(65 + i)}:" for i in range(26) if mask & (1 << i) and f"{chr(65 + i)}:" != system]


def lan_ip() -> str:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("10.255.255.255", 1))  # no packet is sent for UDP connect
        return s.getsockname()[0]
    except OSError:
        return "127.0.0.1"
    finally:
        s.close()


def _is_tailscale_v4(text: str) -> bool:
    try:
        ip = ipaddress.ip_address(text)
    except ValueError:
        return False
    return ip.version == 4 and ip in TAILSCALE_NETS[0]


def tailscale_ip() -> str | None:
    # First ask the network which address it would use to reach Tailscale's own DNS address.
    # No packet is sent, and this works on Windows and macOS without any Tailscale command.
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("100.100.100.100", 53))
        address = s.getsockname()[0]
        if _is_tailscale_v4(address):
            return address
    except OSError:
        pass
    finally:
        s.close()
    # Otherwise ask the Tailscale command line tool. Error text is never taken for an address.
    env = dict(os.environ, TAILSCALE_BE_CLI="1")
    for exe in ("tailscale", r"C:\Program Files\Tailscale\tailscale.exe",
                "/usr/local/bin/tailscale", "/opt/homebrew/bin/tailscale",
                "/Applications/Tailscale.app/Contents/MacOS/Tailscale"):
        try:
            r = subprocess.run([exe, "ip", "-4"], capture_output=True, text=True,
                               timeout=5, creationflags=CREATE_NO_WINDOW, env=env)
        except (OSError, subprocess.SubprocessError):
            continue
        for line in r.stdout.splitlines():
            if _is_tailscale_v4(line.strip()):
                return line.strip()
    return None


def parse_nets(items) -> list:
    nets = []
    for item in items or []:
        try:
            nets.append(ipaddress.ip_network(str(item), strict=False))
        except ValueError:
            pass
    return nets


def client_allowed(ip_text: str, extra_nets: list) -> bool:
    try:
        ip = ipaddress.ip_address(ip_text)
    except ValueError:
        return False
    if ip.version == 6 and ip.ipv4_mapped is not None:
        ip = ip.ipv4_mapped
    if ip.is_loopback:
        return True
    return any(ip in net for net in TAILSCALE_NETS + extra_nets)


# ---------------------------------------------------------------- paths

class PathError(ValueError):
    pass


def split_path(rel: str) -> list[str]:
    parts = [p for p in (rel or "").replace("\\", "/").split("/") if p not in ("", ".")]
    for p in parts:
        # ':' would reach hidden NTFS data streams
        if p == ".." or ":" in p or "\0" in p or p.rstrip(". ").casefold() == TRASH.casefold():
            raise PathError("path not allowed")
    return parts


def safe_path(root: str, rel: str) -> str:
    """Map a path from the phone to a real path inside root. Rejects anything else."""
    parts = split_path(rel)
    base = os.path.normcase(os.path.realpath(root)).rstrip("\\/") + os.sep
    real = os.path.realpath(os.path.join(root, *parts))
    norm = os.path.normcase(real)
    if norm.rstrip("\\/") + os.sep != base and not norm.startswith(base):
        raise PathError("path escapes the drive")
    return real


def check_name(name: str) -> str:
    name = (name or "").strip()
    if (not name or name in (".", "..") or name.rstrip(". ") != name
            or re.search(r'[<>:"/\\|?*\x00-\x1f]', name) or name.casefold() == TRASH.casefold()):
        raise PathError("That name is not allowed")
    return name


def unique_path(full: str) -> str:
    """'photo.jpg' -> 'photo (1).jpg' until nothing is in the way, so nothing is ever overwritten."""
    if not os.path.exists(full):
        return full
    stem, ext = os.path.splitext(full)
    n = 1
    while os.path.exists(f"{stem} ({n}){ext}"):
        n += 1
    return f"{stem} ({n}){ext}"


def hidden(name: str) -> bool:
    return (name.startswith("$") or name == "System Volume Information"
            or name == TRASH or name == SAFE or name == extras.DATA or name.endswith(PART_SUFFIX) or (IS_MAC and name.startswith(".")))


def entry_for(path: str, name: str) -> dict | None:
    try:
        st = os.stat(path)
    except OSError:
        return None
    is_dir = os.path.isdir(path)
    return {"name": name, "isDirectory": is_dir, "size": 0 if is_dir else st.st_size, "modified": st.st_mtime}


def walk(root: str, deadline: float):
    """Yields (relative path, DirEntry) for everything under root until the deadline passes."""
    stack = [("", root)]
    while stack:
        if time.time() > deadline:
            raise TimeoutError
        rel, folder = stack.pop()
        try:
            with os.scandir(folder) as items:
                for item in items:
                    if hidden(item.name) or item.is_symlink() or getattr(item, "is_junction", lambda: False)():
                        continue
                    child = f"{rel}/{item.name}" if rel else item.name
                    yield child, item
                    if item.is_dir(follow_symlinks=False):
                        stack.append((child, item.path))
        except OSError:
            continue


MONTHS = ["january", "february", "march", "april", "may", "june", "july", "august",
          "september", "october", "november", "december"]

# Words that mean a kind of file rather than part of its name
KIND_WORDS = {"photo": "photos", "photos": "photos", "picture": "photos", "pictures": "photos", "image": "photos",
              "images": "photos", "video": "videos", "videos": "videos", "movie": "videos", "movies": "videos",
              "music": "audio", "song": "audio", "songs": "audio", "audio": "audio", "document": "documents",
              "documents": "documents", "docs": "documents", "folder": "folders", "folders": "folders"}


def kind_of(name: str, is_dir: bool) -> str:
    if is_dir:
        return "folders"
    ext = os.path.splitext(name)[1].lower()
    return ("photos" if ext in IMAGE_EXT else "videos" if ext in VIDEO_EXT else
            "audio" if ext in AUDIO_EXT else "documents" if ext in DOC_EXT else "other")


_index_cache: dict[str, tuple[float, list, bool]] = {}
_index_lock = threading.Lock()


def file_index(root: str) -> tuple[list, bool]:
    """Every file and folder under root, remembered for a short while so typing stays quick."""
    with _index_lock:
        cached = _index_cache.get(root)
        if cached and time.time() - cached[0] < 45:
            return cached[1], cached[2]
        items, partial = [], False
        try:
            for rel, item in walk(root, time.time() + 30):
                try:
                    st = item.stat()
                    is_dir = item.is_dir(follow_symlinks=False)
                except OSError:
                    continue
                items.append((rel, item.name, is_dir, 0 if is_dir else st.st_size, st.st_mtime))
        except TimeoutError:
            partial = True
        _index_cache[root] = (time.time(), items, partial)
        return items, partial


def _date_words(modified: float) -> str:
    """The ways someone might type a date: 2025, 2025-12, december, dec."""
    t = time.localtime(modified)
    month = MONTHS[t.tm_mon - 1]
    return f"{t.tm_year} {t.tm_year}-{t.tm_mon:02d} {t.tm_year}-{t.tm_mon:02d}-{t.tm_mday:02d} {month} {month[:3]}"


def search(root: str, query: str, kind: str = "", limit: int = 500) -> dict:
    """Every word must be found in the name, a folder above it, the kind of file or its date."""
    words = query.casefold().split()
    if not words and not kind:
        return {"results": [], "partial": False, "total": 0}
    items, partial = file_index(root)
    found = []
    for rel, name, is_dir, size, modified in items:
        what = kind_of(name, is_dir)
        if kind and kind != what and not (kind == "pdfs" and name.casefold().endswith(".pdf")):
            continue
        low_name, low_path = name.casefold(), rel.casefold()
        dates = None
        score = 0
        for word in words:
            if word in low_name:
                stem = os.path.splitext(low_name)[0]
                score += 100 if word == stem else 60 if low_name.startswith(word) else 40
            elif word in low_path:
                score += 15  # the word is in a folder name
            elif KIND_WORDS.get(word) == what:
                score += 10
            else:
                dates = dates or _date_words(modified)
                if len(word) < 3 or word not in dates.split():
                    break
                score += 8
        else:
            found.append((score, modified, rel, name, is_dir, size))
    found.sort(key=lambda f: (f[0], f[1]), reverse=True)
    results = [{"path": rel, "name": name, "isDirectory": is_dir, "size": size, "modified": modified}
               for _, modified, rel, name, is_dir, size in found[:limit]]
    return {"results": results, "partial": partial, "total": len(found)}


def _is_date_word(word: str) -> bool:
    return bool(re.fullmatch(r"(19|20)\d\d(-\d\d){0,2}", word)) or word in MONTHS or word in [m[:3] for m in MONTHS]


# Words that name a type of file, never something to look for inside a photo
FILE_TYPE_WORDS = {"pdf", "pdfs", "jpg", "jpeg", "png", "gif", "heic", "mp", "mov", "mkv", "zip", "rar", "apk",
                   "exe", "iso", "txt", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "file", "files"}


def add_picture_matches(found: dict, index, drive: str, root: str, query: str, kind: str, limit: int = 500) -> dict:
    """Adds photos that SHOW what was typed ("dog"), even when their name says nothing about it."""
    if kind not in ("", "photos"):
        return found
    visual, dates = [], []
    for word in query.casefold().split():
        what = KIND_WORDS.get(word)
        if what == "photos":
            continue
        if what or word in FILE_TYPE_WORDS:
            return found  # asking for videos, folders or music
        if _is_date_word(word):
            dates.append(word)
        elif word.replace("-", "").isalpha():
            visual.append(word)
        else:
            return found  # something like IMG_2041 is a file name, not a thing to look for
    if not visual:
        return found

    prefix = os.path.relpath(root, drive).replace("\\", "/")
    pictures = []
    for path, _ in index.search(drive, " ".join(visual), "" if prefix == "." else prefix):
        try:
            st = os.stat(os.path.join(root, *path.split("/")))
        except OSError:
            continue
        if dates and not all(d in _date_words(st.st_mtime).split() for d in dates):
            continue
        pictures.append({"path": path, "name": path.rsplit("/", 1)[-1], "isDirectory": False,
                         "size": st.st_size, "modified": st.st_mtime, "picture": True})
    if not pictures:
        return found

    # Files really called that come first, then what the pictures show, then looser name matches
    named = [r for r in found["results"]
             if all(re.search(rf"(?<![a-z]){re.escape(w)}(?![a-z])", r["path"].casefold()) for w in visual)]
    merged, seen = [], set()
    for entry in named + pictures + found["results"]:
        if entry["path"] not in seen:
            seen.add(entry["path"])
            merged.append(entry)
    added = len({p["path"] for p in pictures} - {r["path"] for r in found["results"]})
    return {"results": merged[:limit], "partial": found["partial"], "total": found["total"] + added}


_stats_cache: dict[str, tuple[float, dict]] = {}
_stats_lock = threading.Lock()


def stats(root: str, fresh: bool = False) -> dict:
    """Space on the drive, what kinds of files use it and the biggest files. Cached for 5 minutes."""
    with _stats_lock:
        cached = _stats_cache.get(root)
        if cached and not fresh and time.time() - cached[0] < 60:
            return cached[1]
        usage = shutil.disk_usage(root)
        totals = {"photos": 0, "videos": 0, "audio": 0, "documents": 0, "other": 0}
        biggest: list[tuple[int, str]] = []
        files = folders = 0
        partial = False
        try:
            for rel, item in walk(root, time.time() + 25):
                if item.is_dir(follow_symlinks=False):
                    folders += 1
                    continue
                try:
                    size = item.stat().st_size
                except OSError:
                    continue
                files += 1
                ext = os.path.splitext(item.name)[1].lower()
                kind = ("photos" if ext in IMAGE_EXT else "videos" if ext in VIDEO_EXT else
                        "audio" if ext in AUDIO_EXT else "documents" if ext in DOC_EXT else "other")
                totals[kind] += size
                biggest.append((size, rel))
                if len(biggest) > 400:
                    biggest = sorted(biggest, reverse=True)[:30]
        except TimeoutError:
            partial = True
        result = {
            "total": usage.total, "free": usage.free, "categories": totals,
            "files": files, "folders": folders, "partial": partial, "computedAt": time.time(),
            "largest": [{"path": rel, "size": size} for size, rel in sorted(biggest, reverse=True)[:30]],
        }
        _stats_cache[root] = (time.time(), result)
        return result


# Installed programs and games are full of pictures that nobody took
APP_FOLDERS = {"program files", "program files (x86)", "windowsapps", "xboxgames", "steamlibrary",
               "steamapps", "epic games", "riot games", "config.msi", "recovery", "node_modules"}


def media(root: str, limit: int = 4000) -> dict:
    """Every photo, video and PDF on the drive, newest first. Used by the Smart tab."""
    found = {"images": [], "videos": [], "pdfs": []}
    partial = False
    try:
        for rel, item in walk(root, time.time() + 25):
            if item.is_dir(follow_symlinks=False):
                continue
            if any(part.casefold() in APP_FOLDERS for part in rel.split("/")[:-1]):
                continue
            ext = os.path.splitext(item.name)[1].lower()
            kind = "images" if ext in IMAGE_EXT else "videos" if ext in VIDEO_EXT else "pdfs" if ext == ".pdf" else None
            if kind:
                try:
                    st = item.stat()
                except OSError:
                    continue
                found[kind].append({"path": rel, "size": st.st_size, "modified": st.st_mtime})
    except TimeoutError:
        partial = True
    for kind, items in found.items():
        items.sort(key=lambda e: e["modified"], reverse=True)
        partial = partial or len(items) > limit
        del items[limit:]
    found["partial"] = partial
    return found


# ---------------------------------------------------------------- trash

def trash_dir(drive_root: str) -> str:
    return os.path.join(drive_root, TRASH)


def _folder_size(path: str) -> int:
    total = 0
    for folder, _, names in os.walk(path):
        for n in names:
            try:
                total += os.path.getsize(os.path.join(folder, n))
            except OSError:
                pass
    return total


def move_to_trash(drive_root: str, full: str, device: str) -> dict:
    """Moves a file or folder aside on the same drive. It can be put back."""
    drive_real = os.path.realpath(drive_root)
    if os.path.normcase(full).rstrip("\\/") == os.path.normcase(drive_real).rstrip("\\/"):
        raise PathError("The whole drive can't be deleted")
    bin_dir = trash_dir(drive_root)
    if not os.path.isdir(bin_dir):
        os.makedirs(bin_dir)
        if IS_WINDOWS:  # on a Mac the leading dot already hides it
            ctypes.windll.kernel32.SetFileAttributesW(bin_dir, 0x02)
    item_id = f"{time.time_ns():x}"
    name = os.path.basename(full)
    is_dir = os.path.isdir(full)
    size = _folder_size(full) if is_dir else os.path.getsize(full)
    meta = {"id": item_id, "name": name, "original": os.path.relpath(full, drive_real).replace("\\", "/"),
            "size": size, "isDirectory": is_dir, "deletedAt": time.time(), "device": device}
    os.makedirs(os.path.join(bin_dir, item_id))
    try:
        os.rename(full, os.path.join(bin_dir, item_id, name))
    except OSError:
        os.rmdir(os.path.join(bin_dir, item_id))
        raise
    with open(os.path.join(bin_dir, item_id + ".json"), "w", encoding="utf-8") as f:
        json.dump(meta, f)
    return meta


def trash_list(drive_root: str) -> list[dict]:
    out = []
    try:
        names = os.listdir(trash_dir(drive_root))
    except OSError:
        return out
    for n in names:
        if n.endswith(".json"):
            try:
                with open(os.path.join(trash_dir(drive_root), n), encoding="utf-8") as f:
                    out.append(json.load(f))
            except (OSError, ValueError):
                pass
    return sorted(out, key=lambda m: m.get("deletedAt", 0), reverse=True)


def _trash_meta(drive_root: str, item_id: str) -> dict:
    if not re.fullmatch(r"[0-9a-f]+", item_id or ""):
        raise PathError("Unknown item")
    try:
        with open(os.path.join(trash_dir(drive_root), item_id + ".json"), encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        raise PathError("Unknown item")


def trash_restore(drive_root: str, item_id: str) -> str:
    meta = _trash_meta(drive_root, item_id)
    source = os.path.join(trash_dir(drive_root), item_id, meta["name"])
    target = unique_path(safe_path(drive_root, meta["original"]))
    os.makedirs(os.path.dirname(target), exist_ok=True)
    os.rename(source, target)
    os.rmdir(os.path.join(trash_dir(drive_root), item_id))
    os.remove(os.path.join(trash_dir(drive_root), item_id + ".json"))
    return meta["original"]


def trash_erase(drive_root: str, item_id: str) -> dict:
    """Removes one trashed item for good."""
    meta = _trash_meta(drive_root, item_id)
    shutil.rmtree(os.path.join(trash_dir(drive_root), item_id), ignore_errors=True)
    os.remove(os.path.join(trash_dir(drive_root), item_id + ".json"))
    return meta


# ---------------------------------------------------------------- thumbnails

class _GUID(ctypes.Structure):
    _fields_ = [("d1", wintypes.DWORD), ("d2", wintypes.WORD), ("d3", wintypes.WORD), ("d4", ctypes.c_ubyte * 8)]


class _SIZE(ctypes.Structure):
    _fields_ = [("cx", ctypes.c_long), ("cy", ctypes.c_long)]


class _BITMAP(ctypes.Structure):
    _fields_ = [("type", ctypes.c_long), ("width", ctypes.c_long), ("height", ctypes.c_long),
                ("widthBytes", ctypes.c_long), ("planes", wintypes.WORD), ("bits", wintypes.WORD),
                ("data", ctypes.c_void_p)]


class _BITMAPINFOHEADER(ctypes.Structure):
    _fields_ = [("size", wintypes.DWORD), ("width", ctypes.c_long), ("height", ctypes.c_long),
                ("planes", wintypes.WORD), ("bits", wintypes.WORD), ("compression", wintypes.DWORD),
                ("imageSize", wintypes.DWORD), ("xppm", ctypes.c_long), ("yppm", ctypes.c_long),
                ("used", wintypes.DWORD), ("important", wintypes.DWORD), ("colors", wintypes.DWORD * 3)]


def shell_thumb(path: str, size: int = THUMB_MAX):
    """The picture Explorer would show for a file, using the video codecs built into Windows."""
    from PIL import Image

    path = os.path.normpath(path)  # the shell refuses doubled or forward slashes
    ole32, shell32 = ctypes.windll.ole32, ctypes.windll.shell32
    gdi32, user32 = ctypes.WinDLL("gdi32"), ctypes.WinDLL("user32")
    gdi32.GetObjectW.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_void_p]
    gdi32.DeleteObject.argtypes = [ctypes.c_void_p]
    gdi32.GetDIBits.argtypes = [ctypes.c_void_p, ctypes.c_void_p, wintypes.UINT, wintypes.UINT,
                                ctypes.c_void_p, ctypes.c_void_p, wintypes.UINT]
    user32.GetDC.restype = ctypes.c_void_p
    user32.GetDC.argtypes = [ctypes.c_void_p]
    user32.ReleaseDC.argtypes = [ctypes.c_void_p, ctypes.c_void_p]

    iid = _GUID(0xBCC18B79, 0xBA16, 0x442F, (ctypes.c_ubyte * 8)(0x80, 0xC4, 0x8A, 0x59, 0xC3, 0x0C, 0x46, 0x3B))
    ole32.CoInitializeEx(None, 0x2)
    factory = ctypes.c_void_p()
    bitmap = ctypes.c_void_p()
    try:
        shell32.SHCreateItemFromParsingName.restype = ctypes.HRESULT
        shell32.SHCreateItemFromParsingName(ctypes.c_wchar_p(path), None, ctypes.byref(iid), ctypes.byref(factory))
        vtable = ctypes.cast(factory, ctypes.POINTER(ctypes.POINTER(ctypes.c_void_p))).contents
        get_image = ctypes.WINFUNCTYPE(ctypes.HRESULT, ctypes.c_void_p, _SIZE, ctypes.c_int,
                                       ctypes.POINTER(ctypes.c_void_p))(vtable[3])
        # thumbnail only (no generic file icon), a bigger one is fine
        get_image(factory, _SIZE(size, size), 0x8 | 0x1, ctypes.byref(bitmap))

        info = _BITMAP()
        gdi32.GetObjectW(bitmap, ctypes.sizeof(info), ctypes.byref(info))
        w, h = info.width, abs(info.height)
        header = _BITMAPINFOHEADER(size=40, width=w, height=-h, planes=1, bits=32, compression=0)
        pixels = ctypes.create_string_buffer(w * h * 4)
        dc = user32.GetDC(None)
        try:
            if not gdi32.GetDIBits(dc, bitmap, 0, h, pixels, ctypes.byref(header), 0):
                return None
        finally:
            user32.ReleaseDC(None, dc)
        return Image.frombuffer("RGB", (w, h), pixels.raw, "raw", "BGRX", 0, 1)
    except OSError:
        return None
    finally:
        if bitmap:
            gdi32.DeleteObject(bitmap)
        if factory:
            vtable = ctypes.cast(factory, ctypes.POINTER(ctypes.POINTER(ctypes.c_void_p))).contents
            ctypes.WINFUNCTYPE(ctypes.c_ulong, ctypes.c_void_p)(vtable[2])(factory)
        ole32.CoUninitialize()


def quicklook_thumb(path: str, size: int = THUMB_MAX):
    """The picture Finder would show for a file (videos, HEIC, camera RAW)."""
    from PIL import Image

    with tempfile.TemporaryDirectory() as out:
        try:
            subprocess.run(["/usr/bin/qlmanage", "-t", "-s", str(size), "-o", out, path],
                           capture_output=True, timeout=30)
        except (OSError, subprocess.SubprocessError):
            return None
        made = os.listdir(out)
        if not made:
            return None
        with Image.open(os.path.join(out, made[0])) as picture:
            return picture.copy()


def make_thumb(path: str) -> bytes | None:
    ext = os.path.splitext(path)[1].lower()
    try:
        from PIL import Image, ImageOps

        image = None
        if ext in IMAGE_EXT and ext not in RAW_EXT | {".heic", ".heif"}:
            with Image.open(path) as im:
                image = (ImageOps.exif_transpose(im) or im).copy()
        elif ext in VIDEO_EXT and shutil.which("ffmpeg"):
            r = subprocess.run(
                [shutil.which("ffmpeg"), "-v", "error", "-ss", "1", "-i", path, "-frames:v", "1",
                 "-f", "image2pipe", "-vcodec", "mjpeg", "-"],
                capture_output=True, timeout=30, creationflags=CREATE_NO_WINDOW)
            if r.stdout:
                image = Image.open(io.BytesIO(r.stdout))
        if image is None and (ext in VIDEO_EXT or ext in RAW_EXT | {".heic", ".heif"}):
            image = shell_thumb(path) if IS_WINDOWS else quicklook_thumb(path) if IS_MAC else None
        if image is None:
            return None
        image.thumbnail((THUMB_MAX, THUMB_MAX))
        if image.mode != "RGB":
            image = image.convert("RGB")
        buf = io.BytesIO()
        image.save(buf, "JPEG", quality=80)
        return buf.getvalue()
    except Exception:
        return None


def cached_thumb(store: Store, path: str) -> bytes | None:
    st = os.stat(path)
    key = hashlib.sha1(f"{path}|{st.st_mtime_ns}|{st.st_size}".encode("utf-8", "surrogatepass")).hexdigest()
    cache = os.path.join(store.dir, "thumbs", key + ".jpg")
    try:
        with open(cache, "rb") as f:
            return f.read() or None
    except OSError:
        pass
    data = make_thumb(path)
    try:
        os.makedirs(os.path.dirname(cache), exist_ok=True)
        with open(cache, "wb") as f:
            f.write(data or b"")  # an empty file remembers that there is no picture
    except OSError:
        pass
    return data


# ---------------------------------------------------------------- HTTP

class Denied(Exception):
    def __init__(self, code: int, text: str):
        super().__init__(text)
        self.code, self.text = code, text


OPEN_ROUTES = {"/api/ping", "/api/info", "/api/pair"}
# Everything the public link offers: nothing that changes, lists people or searches the whole drive
GUEST_ROUTES = OPEN_ROUTES | {"/api/list", "/api/thumb", "/api/download", "/api/preview", "/api/picks"}
LIMITED = ("friend", "guest")  # may only look, and only inside what they were given
OWNER_ROUTES = {"/api/upload", "/api/upload/status", "/api/upload/cancel", "/api/folder", "/api/rename",
                "/api/move", "/api/copy", "/api/delete", "/api/library", "/api/have", "/api/duplicates", "/api/organize", "/api/trash", "/api/trash/restore", "/api/trash/erase", "/api/activity"}


class Handler(BaseHTTPRequestHandler):
    server_version = "DriveCloud/3.0"
    timeout = 120

    def log_message(self, fmt, *args):  # keep the console quiet, and tokens out of logs
        return

    # -- replies
    def _send(self, code: int, ctype: str, data: bytes) -> None:
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def _json(self, value, code: int = 200) -> None:
        self._send(code, "application/json; charset=utf-8", json.dumps(value).encode("utf-8"))

    # -- request details
    def _arg(self, name: str, default: str = "") -> str:
        return parse_qs(urlparse(self.path).query, keep_blank_values=True).get(name, [default])[0]

    def _paths(self) -> str:
        return " ".join(self._arg(name) for name in ("path", "to", "name"))

    def _number(self, name: str, default: int) -> int:
        try:
            return int(self._arg(name, str(default)))
        except ValueError:
            return default

    def _body_length(self) -> int:
        try:
            return int(self.headers.get("Content-Length", "-1"))
        except ValueError:
            return -1

    # -- who is asking, and which folder they may see
    def _who(self) -> dict | None:
        header = self.headers.get("Authorization", "")
        token = header[7:].strip() if header.startswith("Bearer ") else ""
        if self.server.guest:
            # The public door knows guests and nobody else, whatever token is shown to it
            device = self.server.store.device_for(token)
            return device if device and device["role"] == "guest" else None
        device = self.server.store.device_for(token, self.client_address[0])
        if device is None and not self.server.store.cfg["require_pairing"]:
            device = {"id": "", "name": self.client_address[0], "role": "owner", "drive": "", "folder": ""}
        return device

    def _shared(self) -> list[str]:
        return [d for d in self.server.store.cfg["drives"] if drive_present(d)]

    def _roots(self, device: dict) -> tuple[str, str]:
        """(drive root, the folder this device sees as its root)"""
        shared = self._shared()
        if device["role"] in LIMITED:
            letter = device["drive"]
        else:
            wanted = self.headers.get("X-Drive", "").strip().upper()
            # A named drive that is unplugged must not quietly become a different one
            letter = next((d for d in shared
                           if not wanted or wanted.startswith(drive_id(d).upper())), "")
        if letter not in shared:
            raise Denied(503, "Drive not connected")
        drive = self.server.root_of(letter)
        return drive, safe_path(drive, device["folder"]) if device["role"] in LIMITED else drive

    # -- dispatch
    def do_HEAD(self):
        self._handle("GET")

    def do_GET(self):
        self._handle("GET")

    def do_POST(self):
        self._handle("POST")

    def _handle(self, method: str) -> None:
        route = urlparse(self.path).path
        try:
            ip = self.client_address[0]
            if not client_allowed(ip, parse_nets(self.server.store.cfg["extra_networks"])):
                self.server.log(f"Blocked connection from {ip}")
                raise Denied(403, "Only Tailscale connections are allowed")
            handler = ROUTES.get((method, route))
            if handler is None or (self.server.guest and route not in GUEST_ROUTES):
                raise Denied(404, "Not found")
            device = self._who()
            if device and device["role"] in LIMITED and SAFE.casefold() in self._paths().casefold():
                raise Denied(403, "That is private")
            if route not in OPEN_ROUTES:
                if device is None:
                    raise Denied(401, "This phone is not paired with the PC")
                if route in OWNER_ROUTES and device["role"] != "owner":
                    raise Denied(403, "You have read-only access to this drive")
            handler(self, device)
        except Denied as e:
            self._try_send(e.code, e.text)
        except PathError as e:
            self._try_send(400, str(e))
        except ConnectionError:
            pass
        except OSError as e:
            self._try_send(500, e.strerror or str(e))

    def _try_send(self, code: int, text: str) -> None:
        try:
            self._send(code, "text/plain; charset=utf-8", text.encode("utf-8"))
        except OSError:
            pass

    # -- open routes
    def ping(self, device):
        if not self._shared():
            raise Denied(503, "Drive not connected")
        self._send(200, "text/plain", b"ok")

    def info(self, device):
        reply = {"app": "drivecloud", "version": VERSION, "name": socket.gethostname(),
                 "pairingRequired": bool(self.server.store.cfg["require_pairing"]), "paired": device is not None}
        if device:
            reply["role"] = device["role"]
            if device.get("expires"):
                reply["secondsLeft"] = max(0, int(device["expires"] - time.time()))
            drives = self._shared()
            if device["role"] in LIMITED:
                drives = [d for d in drives if d == device["drive"]]
            reply["drives"] = []
            for letter in drives:
                label = drive_label(letter)
                if device["role"] in LIMITED and device["folder"]:
                    label = device["folder"].rsplit("/", 1)[-1]
                reply["drives"].append({"id": drive_id(letter), "label": label})
        self._json(reply)

    def pair(self, device):
        length = self._body_length()
        if not 0 < length <= 4096:
            raise Denied(400, "Bad request")
        try:
            body = json.loads(self.rfile.read(length))
            code, name = str(body["code"]), str(body.get("name", "Phone"))
        except (ValueError, KeyError, TypeError):
            raise Denied(400, "Bad request")
        result = self.server.store.pair(code, name, guests_only=self.server.guest)
        if result is None:
            time.sleep(1)  # slows down guessing
            raise Denied(403, "That code is wrong or has expired")
        token, new = result
        self.server.store.record(new["name"], "paired", "", 0)
        access = {"friend": "read-only friend", "guest": "watch pass"}.get(new["role"], "full access")
        self.server.log(f"Paired {new['name']} ({access})")
        reply = {"token": token, "role": new["role"], "name": socket.gethostname()}
        if new.get("expires"):
            reply["secondsLeft"] = max(0, int(new["expires"] - time.time()))
        self._json(reply)

    # -- reading
    def list_folder(self, device):
        _, root = self._roots(device)
        full = safe_path(root, self._arg("path"))
        if not os.path.isdir(full):
            raise Denied(404, "Folder not found")
        entries = [e for n in os.listdir(full) if not hidden(n) if (e := entry_for(os.path.join(full, n), n))]
        entries.sort(key=lambda e: (not e["isDirectory"], e["name"].casefold()))
        self._json(entries)

    def find(self, device):
        drive, root = self._roots(device)
        query, kind = self._arg("q").strip(), self._arg("kind")
        index = self.server.smart
        index.refresh(drive)
        self._json(add_picture_matches(search(root, query, kind), index, drive, root, query, kind))

    def smart_photos(self, device):
        """Which category each photo belongs in, and how far the sorting has got."""
        drive, root = self._roots(device)
        index = self.server.smart
        index.refresh(drive)
        prefix = os.path.relpath(root, drive).replace("\\", "/")
        self._json(index.status(drive, "" if prefix == "." else prefix))

    def storage(self, device):
        _, root = self._roots(device)
        folder = safe_path(root, self._arg("path"))
        if not os.path.isdir(folder):
            raise Denied(404, "Folder not found")
        self._json(stats(folder, fresh=self._arg("fresh") == "1"))

    def media_list(self, device):
        _, root = self._roots(device)
        self._json(media(root))

    def thumb(self, device):
        _, root = self._roots(device)
        full = safe_path(root, self._arg("path"))
        if not os.path.isfile(full):
            raise Denied(404, "File not found")
        data = cached_thumb(self.server.store, full)
        if data is None:
            raise Denied(404, "No thumbnail for this file")
        self._send(200, "image/jpeg", data)

    def download(self, device):
        _, root = self._roots(device)
        rel = self._arg("path")
        full = safe_path(root, rel)
        if not os.path.isfile(full):
            raise Denied(404, "File not found")
        if device.get("role") == "guest" and self._arg("purpose") != "view":
            raise Denied(403, "A watch pass is for watching, not downloading")

        st = os.stat(full)
        size = st.st_size
        start, end, status = 0, size - 1, 200
        rng = self.headers.get("Range")
        if rng and size > 0:
            m = re.match(r"bytes=(\d*)-(\d*)$", rng.strip())
            if m and (m.group(1) or m.group(2)):
                if m.group(1):
                    start = int(m.group(1))
                    end = int(m.group(2)) if m.group(2) else size - 1
                else:
                    start = max(size - int(m.group(2)), 0)
                end = min(end, size - 1)
                if start > end or start >= size:
                    self.send_response(416)
                    self.send_header("Content-Range", f"bytes */{size}")
                    self.send_header("Content-Length", "0")
                    self.end_headers()
                    return
                status = 206

        length = max(end - start + 1, 0)
        self.send_response(status)
        self.send_header("Content-Type", mimetypes.guess_type(full)[0] or "application/octet-stream")
        self.send_header("Content-Length", str(length))
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("X-Modified", str(st.st_mtime))
        if status == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.send_header("Content-Disposition", "attachment; filename*=UTF-8''" + quote(os.path.basename(full)))
        self.end_headers()
        if self.command == "HEAD":
            return
        # "purpose=view" is a photo or video being looked at, which is not worth listing as a download
        if start == 0 and self._arg("purpose") != "view":
            self.server.store.record(device["name"], "downloaded", rel, size)

        with open(full, "rb") as f:
            f.seek(start)
            left = length
            while left > 0:
                chunk = f.read(min(CHUNK, left))
                if not chunk:
                    break
                self.wfile.write(chunk)
                left -= len(chunk)

    # -- uploading
    def _upload_target(self, root: str) -> tuple[str, str]:
        parts = split_path(self._arg("path"))
        if not parts:
            raise PathError("Missing file name")
        # Names from a phone may hold characters Windows can't store
        parts = [re.sub(r'[<>"|?*\x00-\x1f]', "_", p).rstrip(". ") or "_" for p in parts]
        rel = "/".join(parts)
        return rel, safe_path(root, rel)

    def _already_there(self, full: str, size: int, modified: float) -> str | None:
        """The same file uploaded earlier (same size and time), possibly under a numbered name."""
        stem, ext = os.path.splitext(full)
        candidate, n = full, 0
        while os.path.isfile(candidate):
            st = os.stat(candidate)
            if st.st_size == size and modified > 0 and abs(st.st_mtime - modified) <= 2:
                return candidate
            n += 1
            candidate = f"{stem} ({n}){ext}"
        return None

    def _part(self, full: str) -> str:
        upload_id = re.sub(r"[^A-Za-z0-9]", "", self._arg("id"))[:40] or "upload"
        return f"{full}.{upload_id}{PART_SUFFIX}"

    def upload_status(self, device):
        _, root = self._roots(device)
        rel, full = self._upload_target(root)
        size = self._number("size", -1)
        try:
            modified = float(self._arg("modified", "0"))
        except ValueError:
            modified = 0
        if self._already_there(full, size, modified):
            return self._json({"complete": True, "offset": size})
        part = self._part(full)
        offset = os.path.getsize(part) if os.path.isfile(part) else 0
        if offset > size:
            os.remove(part)
            offset = 0
        self._json({"complete": False, "offset": offset})

    def upload_cancel(self, device):
        _, root = self._roots(device)
        _, full = self._upload_target(root)
        part = self._part(full)
        if os.path.isfile(part):
            os.remove(part)
        self._json({"ok": True})

    def upload(self, device):
        drive, root = self._roots(device)
        rel, full = self._upload_target(root)
        if os.path.isdir(full):
            raise Denied(400, "Path is a folder")
        length = self._body_length()
        if length < 0:
            raise Denied(411, "Content-Length required")
        resumable = self._arg("offset") != ""
        offset = self._number("offset", 0)
        total = self._number("total", length)
        try:
            modified = float(self._arg("modified", "0"))
        except ValueError:
            modified = 0
        if length > shutil.disk_usage(drive).free:
            raise Denied(507, "Not enough space on the drive")

        part = self._part(full)
        with self.server.busy_lock:
            if part in self.server.busy:
                raise Denied(409, "This file is already uploading")
            self.server.busy.add(part)
        try:
            os.makedirs(os.path.dirname(full), exist_ok=True)
            have = os.path.getsize(part) if os.path.isfile(part) else 0
            if resumable and offset != have:
                raise Denied(409, f"Resume from byte {have}")
            left = length
            with open(part, "ab" if offset > 0 else "wb") as f:
                while left > 0:
                    chunk = self.rfile.read(min(CHUNK, left))
                    if not chunk:
                        break
                    f.write(chunk)
                    left -= len(chunk)
            written = os.path.getsize(part)
            if left > 0 or written < total:
                # Kept for resuming, unless this is an old-style upload that can't resume
                if not resumable:
                    os.remove(part)
                return self._json({"complete": False, "offset": written})
            if written > total:
                os.remove(part)
                raise Denied(400, "File changed while uploading")
            target = unique_path(full)
            os.replace(part, target)
            if modified > 0:
                os.utime(target, (time.time(), modified))
        finally:
            with self.server.busy_lock:
                self.server.busy.discard(part)

        saved = os.path.relpath(target, os.path.realpath(root)).replace("\\", "/")
        self.server.store.record(device["name"], "uploaded", saved, total)
        self.server.log(f"Received {os.path.basename(target)} from {device['name']} ({total:,} bytes)")
        self._json({"complete": True, "offset": total, "path": saved})

    # -- managing files
    def _existing(self, root: str, rel: str) -> str:
        if not split_path(rel):
            raise PathError("The whole drive can't be changed")
        full = safe_path(root, rel)
        if not os.path.exists(full):
            raise Denied(404, "That file no longer exists")
        return full

    def forget_index(self):
        _index_cache.clear()

    def new_folder(self, device):
        self.forget_index()
        _, root = self._roots(device)
        parent = safe_path(root, self._arg("path"))
        name = check_name(self._arg("name"))
        target = os.path.join(parent, name)
        if os.path.exists(target):
            raise Denied(409, "Something with that name already exists")
        os.mkdir(target)
        self.server.store.record(device["name"], "created folder", f"{self._arg('path')}/{name}".strip("/"))
        self._json({"ok": True})

    def rename(self, device):
        self.forget_index()
        _, root = self._roots(device)
        rel = self._arg("path")
        full = self._existing(root, rel)
        name = check_name(self._arg("to"))
        target = os.path.join(os.path.dirname(full), name)
        # Changing only the capital letters is allowed
        if os.path.exists(target) and os.path.normcase(target) != os.path.normcase(full):
            raise Denied(409, "Something with that name already exists")
        os.rename(full, target)
        self.server.store.record(device["name"], "renamed", f"{rel} \u2192 {name}")
        self._json({"ok": True})

    # -- albums and favorites
    def library(self, device):
        drive, _ = self._roots(device)
        self._json(extras.load_library(drive))

    def library_change(self, device):
        drive, _ = self._roots(device)
        length = self._body_length()
        if not 0 < length <= 1_000_000:
            raise Denied(400, "Bad request")
        try:
            self._json(extras.change_library(drive, json.loads(self.rfile.read(length))))
        except (ValueError, TypeError, AttributeError):
            raise Denied(400, "Bad request")

    def have(self, device):
        """Which of the phone's files are already on the drive, with the same name, size and date.
        The phone uses this so that a reinstall or a new phone doesn't queue everything again.
        Takes {"items": [{"path", "size", "modified"}]} and answers {"have": [index, ...]}."""
        _, root = self._roots(device)
        length = self._body_length()
        if not 0 < length <= 2_000_000:
            raise Denied(400, "Bad request")
        try:
            items = json.loads(self.rfile.read(length))["items"]
            present = []
            for index, item in enumerate(items[:1000]):
                try:
                    parts = split_path(str(item["path"]))
                    if not parts:
                        continue
                    parts = [re.sub(r'[<>"|?*\x00-\x1f]', "_", p).rstrip(". ") or "_" for p in parts]
                    full = safe_path(root, "/".join(parts))
                    if self._already_there(full, int(item["size"]), float(item["modified"])):
                        present.append(index)
                except PathError:
                    continue  # a name the drive refuses is never on it
        except (ValueError, KeyError, TypeError, AttributeError):
            raise Denied(400, "Bad request")
        self._json({"have": present})

    def picks(self, device):
        """A client's favorites during a review, kept under the name their phone joined with."""
        drive, root = self._roots(device)
        rel = self._arg("path")
        full = safe_path(root, rel)
        if rel and not os.path.isfile(full):
            raise Denied(404, "File not found")
        client = device["name"]
        inside = os.path.relpath(full, drive).replace("\\", "/")
        picks = (extras.toggle_pick(drive, client, inside) if rel and self.command == "POST"
                 else extras.load_library(drive)["picks"].get(client, []))
        prefix = os.path.relpath(root, drive).replace("\\", "/")
        prefix = "" if prefix == "." else prefix + "/"
        self._json([p[len(prefix):] for p in picks if p.startswith(prefix)])

    def find_duplicates(self, device):
        _, root = self._roots(device)
        self._json(extras.duplicates(root, walk))

    # -- creator tools
    def _file_here(self, device) -> str:
        _, root = self._roots(device)
        full = safe_path(root, self._arg("path"))
        if not os.path.isfile(full):
            raise Denied(404, "File not found")
        return full

    def details(self, device):
        self._json(extras.details(self._file_here(device)))

    def preview(self, device):
        shell = shell_thumb if IS_WINDOWS else quicklook_thumb
        data = extras.preview(self._file_here(device), shell)
        if data is None:
            raise Denied(404, "No preview for this file")
        self._send(200, "image/jpeg", data)

    def organize(self, device):
        self.forget_index()
        _, root = self._roots(device)
        folder = safe_path(root, self._arg("path"))
        if not os.path.isdir(folder):
            raise Denied(404, "Folder not found")
        project = check_name(self._arg("name")) if self._arg("name").strip() else ""
        result = extras.organize(folder, project)
        self.server.store.record(device["name"], "sorted by date", self._arg("path") or "Drive")
        self._json(result)

    def copy(self, device):
        """Copies a file or folder into another folder. Nothing already there is overwritten."""
        self.forget_index()
        _, root = self._roots(device)
        rel = self._arg("path")
        full = self._existing(root, rel)
        folder = safe_path(root, self._arg("to"))
        if not os.path.isdir(folder):
            raise Denied(404, "Folder not found")
        if (os.path.normcase(folder) + os.sep).startswith(os.path.normcase(full) + os.sep):
            raise Denied(400, "A folder can't be copied into itself")
        size = _folder_size(full) if os.path.isdir(full) else os.path.getsize(full)
        if size > shutil.disk_usage(folder).free:
            raise Denied(507, "Not enough space on the drive")
        target = unique_path(os.path.join(folder, os.path.basename(full)))
        if os.path.isdir(full):
            shutil.copytree(full, target, ignore=lambda d, names: [n for n in names if hidden(n)])
        else:
            shutil.copy2(full, target)
        self.server.store.record(device["name"], "copied", f"{rel} \u2192 {self._arg('to') or 'Drive'}", size)
        self._json({"ok": True})

    def move(self, device):
        self.forget_index()
        _, root = self._roots(device)
        rel = self._arg("path")
        full = self._existing(root, rel)
        folder = safe_path(root, self._arg("to"))
        if not os.path.isdir(folder):
            raise Denied(404, "Folder not found")
        inside = os.path.normcase(folder) + os.sep
        if inside.startswith(os.path.normcase(full) + os.sep):
            raise Denied(400, "A folder can't be moved into itself")
        target = os.path.join(folder, os.path.basename(full))
        if os.path.exists(target):
            raise Denied(409, "Something with that name is already there")
        os.rename(full, target)
        self.server.store.record(device["name"], "moved", f"{rel} \u2192 {self._arg('to') or 'Drive'}")
        self._json({"ok": True})

    def delete(self, device):
        self.forget_index()
        drive, root = self._roots(device)
        rel = self._arg("path")
        meta = move_to_trash(drive, self._existing(root, rel), device["name"])
        self.server.store.record(device["name"], "moved to trash", rel, meta["size"])
        self._json({"ok": True, "id": meta["id"]})

    def trash(self, device):
        drive, _ = self._roots(device)
        self._json(trash_list(drive))

    def restore(self, device):
        self.forget_index()
        drive, _ = self._roots(device)
        original = trash_restore(drive, self._arg("id"))
        self.server.store.record(device["name"], "restored", original)
        self._json({"ok": True})

    def erase(self, device):
        """?id=... removes one trashed item for good; ?all=1 empties the trash."""
        drive, _ = self._roots(device)
        ids = [m["id"] for m in trash_list(drive)] if self._arg("all") == "1" else [self._arg("id")]
        for item_id in ids:
            meta = trash_erase(drive, item_id)
            self.server.store.record(device["name"], "deleted forever", meta["original"], meta["size"])
        self._json({"ok": True})

    def history(self, device):
        self._json(self.server.store.activity(min(self._number("limit", 100), 500)))


ROUTES = {
    ("GET", "/api/ping"): Handler.ping,
    ("GET", "/api/info"): Handler.info,
    ("POST", "/api/pair"): Handler.pair,
    ("GET", "/api/list"): Handler.list_folder,
    ("GET", "/api/search"): Handler.find,
    ("GET", "/api/stats"): Handler.storage,
    ("GET", "/api/media"): Handler.media_list,
    ("GET", "/api/smart"): Handler.smart_photos,
    ("GET", "/api/thumb"): Handler.thumb,
    ("GET", "/api/download"): Handler.download,
    ("GET", "/api/upload/status"): Handler.upload_status,
    ("POST", "/api/upload/cancel"): Handler.upload_cancel,
    ("POST", "/api/upload"): Handler.upload,
    ("POST", "/api/folder"): Handler.new_folder,
    ("POST", "/api/rename"): Handler.rename,
    ("POST", "/api/move"): Handler.move,
    ("POST", "/api/copy"): Handler.copy,
    ("GET", "/api/library"): Handler.library,
    ("POST", "/api/library"): Handler.library_change,
    ("POST", "/api/have"): Handler.have,
    ("GET", "/api/picks"): Handler.picks,
    ("POST", "/api/picks"): Handler.picks,
    ("GET", "/api/duplicates"): Handler.find_duplicates,
    ("GET", "/api/details"): Handler.details,
    ("GET", "/api/preview"): Handler.preview,
    ("POST", "/api/organize"): Handler.organize,
    ("POST", "/api/delete"): Handler.delete,
    ("GET", "/api/trash"): Handler.trash,
    ("POST", "/api/trash/restore"): Handler.restore,
    ("POST", "/api/trash/erase"): Handler.erase,
    ("GET", "/api/activity"): Handler.history,
}


def tell_phones(store: Store, log, port: int = PHONE_PORT, attempts: int = 3) -> None:
    """Lets paired phones know the server has started, so they can show it and back up at once.
    The message carries nothing secret: it only makes the phone go and look."""
    def tell(device: dict) -> None:
        for attempt in range(attempts):
            try:
                with socket.create_connection((device["address"], port), timeout=5) as link:
                    link.sendall(b"POST /online HTTP/1.1\r\nContent-Length: 0\r\n\r\n")
                    link.recv(64)
                log(f"Told {device['name']} the server is on")
                return
            except OSError:
                time.sleep(3 * (attempt + 1))  # the phone may still be waking its network

    for device in store.devices():
        if device["role"] == "owner" and device.get("address"):
            threading.Thread(target=tell, args=(device,), daemon=True).start()


class _Server(ThreadingHTTPServer):
    # On Windows "reuse" would let a second copy listen on the same port and take some of the requests
    allow_reuse_address = False


class DriveServer:
    """Runs the HTTP server in a background thread."""

    def __init__(self, store: Store, log, port: int = PORT, root_of=drive_root):
        self.store = store
        self.log = log
        self.port = port
        self.root_of = root_of
        self.httpd = None
        self.guest_httpd = None
        self.guest_port = GUEST_PORT
        self.smart = smart.SmartIndex(store.dir, lambda root: media(root, 100_000),
                                      lambda full: cached_thumb(store, full), log)

    def start(self) -> None:
        httpd = _Server(("0.0.0.0", self.port), Handler)
        httpd.daemon_threads = True
        httpd.store = self.store
        httpd.log = self.log
        httpd.root_of = self.root_of
        httpd.busy = set()
        httpd.busy_lock = threading.Lock()
        httpd.smart = self.smart
        httpd.guest = False
        self.httpd = httpd
        threading.Thread(target=httpd.serve_forever, daemon=True).start()
        # Photos added while the PC was off are looked at straight away
        for letter in self.store.cfg["drives"]:
            if drive_present(letter):
                self.smart.refresh(self.root_of(letter))

    def open_guest_door(self) -> int:
        """A second listener, reachable only from this computer, that the public link leads to."""
        if self.guest_httpd is None:
            httpd = _Server(("127.0.0.1", self.guest_port), Handler)
            httpd.daemon_threads = True
            for name in ("store", "log", "root_of", "smart", "busy", "busy_lock"):
                setattr(httpd, name, getattr(self.httpd, name))
            httpd.guest = True
            self.guest_httpd = httpd
            threading.Thread(target=httpd.serve_forever, daemon=True).start()
        return self.guest_port

    def close_guest_door(self) -> None:
        httpd, self.guest_httpd = self.guest_httpd, None
        if httpd:
            httpd.shutdown()
            httpd.server_close()

    def stop(self) -> None:
        self.close_guest_door()
        httpd, self.httpd = self.httpd, None
        if httpd:
            httpd.shutdown()
            httpd.server_close()
