"""Albums and favorites, the duplicate finder, photo details and previews, and sorting by date.

Each takes the drive folder it works in; who may ask is decided by the server.
"""

from __future__ import annotations

import hashlib
import io
import json
import os
import re
import threading
import time

DATA = ".DriveCloudData"  # kept on the drive, so it moves with it
_library_lock = threading.Lock()
EMPTY = {"favorites": [], "albums": {}, "picks": {}}
MEDIA = {".jpg", ".jpeg", ".png", ".gif", ".bmp", ".webp", ".tif", ".tiff", ".heic", ".heif", ".dng", ".arw",
         ".cr2", ".cr3", ".nef", ".orf", ".rw2", ".raf", ".mp4", ".mov", ".mkv", ".avi", ".m4v", ".webm", ".3gp"}


# ---------------------------------------------------------------- albums, favorites, client picks

def load_library(root: str) -> dict:
    try:
        with open(os.path.join(root, DATA, "library.json"), encoding="utf-8") as f:
            value = json.load(f)
        return {key: value.get(key) if isinstance(value.get(key), type(empty)) else type(empty)()
                for key, empty in EMPTY.items()}
    except (OSError, ValueError, AttributeError):
        return {key: type(empty)() for key, empty in EMPTY.items()}


def _save_library(root: str, library: dict) -> None:
    folder = os.path.join(root, DATA)
    os.makedirs(folder, exist_ok=True)
    tmp = os.path.join(folder, "library.json.tmp")
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(library, f)
    os.replace(tmp, os.path.join(folder, "library.json"))


def change_library(root: str, change: dict) -> dict:
    """One change at a time, so two phones never undo each other's."""
    with _library_lock:
        library = load_library(root)
        action = str(change.get("action", ""))
        paths = [str(p)[:1000] for p in change.get("paths", [])][:5000]
        name = str(change.get("name", "")).strip()[:80]
        if action == "favorite":
            library["favorites"] = [p for p in library["favorites"] if p not in paths]
            if change.get("on", True):
                library["favorites"] = paths + library["favorites"]
        elif action == "album_add" and name:
            album = library["albums"].setdefault(name, [])
            album.extend(p for p in paths if p not in album)
        elif action == "album_remove" and name in library["albums"]:
            library["albums"][name] = [p for p in library["albums"][name] if p not in paths]
        elif action == "album_delete":
            library["albums"].pop(name, None)  # the files themselves stay where they are
        else:
            raise ValueError("Unknown change")
        _save_library(root, library)
        return library


def toggle_pick(root: str, client: str, path: str) -> list[str]:
    """A client marking a favorite during a review."""
    with _library_lock:
        library = load_library(root)
        picks = library["picks"].setdefault(client[:80], [])
        if path in picks:
            picks.remove(path)
        elif len(picks) < 2000:
            picks.append(path)
        _save_library(root, library)
        return picks


# ---------------------------------------------------------------- duplicates

def _digest(path: str, limit: int = 0) -> str:
    sha = hashlib.sha256()
    with open(path, "rb") as f:
        if limit:
            sha.update(f.read(limit))
        else:
            for chunk in iter(lambda: f.read(1024 * 1024), b""):
                sha.update(chunk)
    return sha.hexdigest()


def duplicates(root: str, walk, seconds: float = 45) -> dict:
    """Files with exactly the same contents: same size, then same start, then same whole file."""
    deadline = time.time() + seconds
    sizes: dict[int, list[str]] = {}
    partial = False
    try:
        for rel, item in walk(root, time.time() + min(seconds, 25)):
            try:
                if not item.is_dir(follow_symlinks=False):
                    size = item.stat().st_size
                    if size >= 64 * 1024:  # tiny files are not worth anyone's time
                        sizes.setdefault(size, []).append(rel)
            except OSError:
                continue
    except TimeoutError:
        partial = True

    groups = []
    # biggest savings first, in case time runs out
    for size in sorted((s for s, v in sizes.items() if len(v) > 1), key=lambda s: -s * len(sizes[s])):
        if time.time() > deadline or len(groups) >= 200:
            partial = True
            break
        by_start: dict[str, list[str]] = {}
        for rel in sizes[size]:
            try:
                by_start.setdefault(_digest(os.path.join(root, rel), 256 * 1024), []).append(rel)
            except OSError:
                continue
        for same_start in by_start.values():
            if len(same_start) < 2:
                continue
            by_whole: dict[str, list[str]] = {}
            for rel in same_start:
                if time.time() > deadline:
                    partial = True
                    break
                try:
                    by_whole.setdefault(_digest(os.path.join(root, rel)), []).append(rel)
                except OSError:
                    continue
            for same in by_whole.values():
                if len(same) > 1:
                    # the oldest copy is offered as the one to keep
                    same.sort(key=lambda r: (os.path.getmtime(os.path.join(root, r)), len(r)))
                    groups.append({"size": size, "paths": same})
    groups.sort(key=lambda g: -g["size"] * (len(g["paths"]) - 1))
    return {"groups": groups, "partial": partial,
            "wasted": sum(g["size"] * (len(g["paths"]) - 1) for g in groups)}


# ---------------------------------------------------------------- details and previews

def _ratio(value) -> float:
    try:
        return float(value)
    except (TypeError, ValueError, ZeroDivisionError):
        return 0.0


def details(path: str) -> dict:
    """Size, dimensions and, for photos, what the camera recorded."""
    st = os.stat(path)
    info = {"size": st.st_size, "modified": st.st_mtime}
    try:
        from PIL import Image

        with Image.open(path) as image:
            info["width"], info["height"] = image.size
            exif = image.getexif()
            shot = exif.get_ifd(0x8769)  # the camera settings
            make, model = str(exif.get(271, "")).strip("\x00 "), str(exif.get(272, "")).strip("\x00 ")
            info["camera"] = model if model.startswith(make.split(" ")[0]) else f"{make} {model}".strip()
            info["lens"] = str(shot.get(42036, "")).strip("\x00 ")
            info["iso"] = int(_ratio(shot.get(34855)) or 0)
            aperture, exposure, focal = _ratio(shot.get(33437)), _ratio(shot.get(33434)), _ratio(shot.get(37386))
            info["aperture"] = f"f/{aperture:g}" if aperture else ""
            info["shutter"] = (f"1/{round(1 / exposure)} s" if 0 < exposure < 1 else f"{exposure:g} s") if exposure else ""
            info["focal"] = f"{focal:g} mm" if focal else ""
            info["taken"] = str(shot.get(36867) or exif.get(306, ""))
    except Exception:  # a RAW or video the library cannot open still has its size and date
        pass
    return info


def preview(path: str, shell, size: int = 2048) -> bytes | None:
    """A screen-sized JPEG of a picture the phone cannot open itself (RAW, HEIC, TIFF)."""
    try:
        from PIL import Image, ImageOps

        image = None
        try:
            with Image.open(path) as opened:
                opened.draft("RGB", (size, size))
                image = ImageOps.exif_transpose(opened).copy()
            if os.path.splitext(path)[1].lower() not in (".tif", ".tiff") and max(image.size) < 1000:
                image = None  # a RAW file whose small embedded picture was all that opened
        except Exception:
            image = None
        if image is None:
            image = shell(path, size)
        if image is None:
            return None
        image.thumbnail((size, size))
        out = io.BytesIO()
        image.convert("RGB").save(out, "JPEG", quality=88)
        return out.getvalue()
    except Exception:
        return None


# ---------------------------------------------------------------- import by date and project

def _taken(path: str) -> str:
    """The day a picture was taken, or else the day the file was last changed."""
    try:
        from PIL import Image

        with Image.open(path) as image:
            exif = image.getexif()
            found = re.match(r"(\d{4}):(\d\d):(\d\d)", str(exif.get_ifd(0x8769).get(36867) or exif.get(306, "")))
            if found and found.group(1) > "1990":
                return "-".join(found.groups())
    except Exception:
        pass
    return time.strftime("%Y-%m-%d", time.localtime(os.path.getmtime(path)))


def organize(folder: str, project: str = "") -> dict:
    """Moves the photos and videos lying directly in a folder into one subfolder per day.
    Nothing is overwritten, and everything stays inside the folder."""
    moved, days = 0, set()
    base = os.path.join(folder, project) if project else folder
    for name in os.listdir(folder):
        source = os.path.join(folder, name)
        if not os.path.isfile(source) or os.path.splitext(name)[1].lower() not in MEDIA or name.startswith("."):
            continue
        day = _taken(source)
        target_folder = os.path.join(base, day)
        os.makedirs(target_folder, exist_ok=True)
        target = os.path.join(target_folder, name)
        stem, ext = os.path.splitext(name)
        n = 1
        while os.path.exists(target):
            target = os.path.join(target_folder, f"{stem} ({n}){ext}")
            n += 1
        os.rename(source, target)
        moved += 1
        days.add(day)
    return {"moved": moved, "folders": len(days)}
