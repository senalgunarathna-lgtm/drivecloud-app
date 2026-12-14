"""The parts of Drive Cloud that talk to the internet:

  * the public link for watch passes (a Cloudflare quick tunnel)
  * the live user count and short pass codes (a Firebase Realtime Database, over plain HTTPS)
  * new versions, from the project's GitHub releases

Where the database lives is read from config.json on the project website, so it can be
set up or moved without releasing the apps again.
"""

from __future__ import annotations

import hashlib
import io
import json
import locale
import os
import platform
import re
import secrets
import shutil
import ssl
import subprocess
import sys
import tarfile
import threading
import time
import urllib.error
import urllib.request

APP_VERSION = "3.4.1"
REPO = "senalgunarathna-lgtm/drivecloud-app"
CONFIG_URL = "https://senalgunarathna-lgtm.github.io/drivecloud-app/config.json"
RELEASES_PAGE = f"https://github.com/{REPO}/releases/latest"
TUNNEL_REPO = "cloudflare/cloudflared"
CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"  # nothing that looks like something else
CREATE_NO_WINDOW = 0x08000000 if os.name == "nt" else 0


def _ssl_context() -> ssl.SSLContext:
    """The certificates that check HTTPS addresses. The Mac build of Python often has none of its own
    (it fails with CERTIFICATE_VERIFY_FAILED), so the list that ships with certifi is used when present."""
    try:
        import certifi
        return ssl.create_default_context(cafile=certifi.where())
    except (ImportError, OSError):
        return ssl.create_default_context()


def _request(url: str, method: str = "GET", value=None, timeout: int = 15) -> bytes:
    data = None if value is None else json.dumps(value).encode("utf-8")
    request = urllib.request.Request(url, data=data, method=method,
                                     headers={"User-Agent": "DriveCloud", "Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=timeout, context=_ssl_context()) as reply:
        return reply.read()


def _json(url: str, **options):
    return json.loads(_request(url, **options) or b"null")


_config: tuple[float, dict] = (0.0, {})


def config() -> dict:
    """The website's settings file, looked at again every few minutes."""
    global _config
    if time.time() - _config[0] > 600:
        try:
            value = _json(CONFIG_URL)
            _config = (time.time(), value if isinstance(value, dict) else {})
        except (OSError, ValueError):
            _config = (time.time() - 540, _config[1])  # offline: try again in a minute
    return _config[1]


def database() -> str:
    url = str(config().get("database", "")).rstrip("/")
    return url if url.startswith("https://") else ""


# ---------------------------------------------------------------- live count

def country() -> str:
    """The two-letter region the computer is set to. No address is looked up."""
    try:
        if os.name == "nt":
            import ctypes

            buffer = ctypes.create_unicode_buffer(10)
            if ctypes.windll.kernel32.GetUserDefaultGeoName(buffer, 10) and len(buffer.value) == 2:
                return buffer.value.upper()
        name = locale.getlocale()[0] or os.environ.get("LANG", "")
        found = re.search(r"_([A-Z]{2})", name)
        return found.group(1) if found else "??"
    except (OSError, AttributeError, ValueError):
        return "??"


class Presence:
    """Says "a copy of Drive Cloud is running" once a minute, with a random number as its only name."""

    def __init__(self, data_dir: str, enabled):
        self.file = os.path.join(data_dir, "install.id")
        self.enabled = enabled  # () -> bool, the user's switch
        self.online: int | None = None
        self.counted = False
        self.stop_now = threading.Event()

    def install_id(self) -> str:
        try:
            with open(self.file, encoding="ascii") as f:
                value = f.read().strip()
            if re.fullmatch(r"[0-9a-f]{24}", value):
                return value
        except OSError:
            pass
        value = secrets.token_hex(12)
        try:
            os.makedirs(os.path.dirname(self.file), exist_ok=True)
            with open(self.file, "w", encoding="ascii") as f:
                f.write(value)
        except OSError:
            pass
        return value

    def beat(self) -> None:
        base = database()
        if not base or not self.enabled():
            self.online = None
            return
        me, system = self.install_id(), "mac" if sys.platform == "darwin" else "windows"
        stamp = {".sv": "timestamp"}
        now = _json(f"{base}/live/{me}.json", method="PUT", value={"t": stamp, "p": system, "c": country()})["t"]
        if not self.counted:
            try:
                _request(f"{base}/installs/{me}.json", method="PUT", value={"p": system, "c": country()})
            except urllib.error.HTTPError:
                pass  # already written: an install is only counted once
            self.counted = True
        everyone = _json(f"{base}/live.json") or {}
        self.online = sum(1 for v in everyone.values() if now - v.get("t", 0) < 150_000)

    def run(self) -> None:
        while not self.stop_now.is_set():
            try:
                self.beat()
            except (OSError, ValueError, KeyError, TypeError, AttributeError):
                self.online = None
            self.stop_now.wait(60)

    def start(self) -> None:
        threading.Thread(target=self.run, daemon=True).start()

    def leave(self) -> None:
        self.stop_now.set()
        base = database()
        if base and self.counted:
            try:
                _request(f"{base}/live/{self.install_id()}.json", method="DELETE", timeout=4)
            except OSError:
                pass


# ---------------------------------------------------------------- short pass codes

def publish_pass(url: str, pin: str, seconds: int) -> str:
    """Stores where a pass leads under a short code. Returns "" when there is no database."""
    base = database()
    if not base:
        return ""
    code = "".join(secrets.choice(CODE_LETTERS) for _ in range(8))
    try:
        _request(f"{base}/passes/{code}.json", method="PUT",
                 value={"url": url, "pin": pin, "until": int((time.time() + seconds) * 1000)})
    except OSError:
        return ""
    return code


def withdraw_pass(code: str) -> None:
    base = database()
    if base and code:
        try:
            _request(f"{base}/passes/{code}.json", method="DELETE", timeout=6)
        except OSError:
            pass


# ---------------------------------------------------------------- the public link

def _release_asset(repo: str, name: str) -> dict:
    release = _json(f"https://api.github.com/repos/{repo}/releases/latest")
    asset = next((a for a in release.get("assets", []) if a["name"] == name), None)
    if not asset:
        raise OSError(f"{name} is not in the latest release of {repo}")
    return asset


def _fetch_checked(asset: dict) -> bytes:
    """Downloads a release file and compares it with the checksum GitHub publishes for it."""
    data = _request(asset["browser_download_url"], timeout=300)
    digest = str(asset.get("digest") or "")
    if not digest.startswith("sha256:") or hashlib.sha256(data).hexdigest() != digest[7:]:
        raise OSError("The download does not match its checksum, so it was thrown away")
    return data


def tunnel_name() -> str:
    if os.name == "nt":
        return "cloudflared-windows-amd64.exe"
    chip = "arm64" if platform.machine() in ("arm64", "aarch64") else "amd64"
    return f"cloudflared-darwin-{chip}.tgz"


class Tunnel:
    def __init__(self, data_dir: str):
        self.dir = os.path.join(data_dir, "tunnel")
        self.process: subprocess.Popen | None = None
        self.url = ""

    def program(self) -> str:
        own = os.path.join(self.dir, "cloudflared.exe" if os.name == "nt" else "cloudflared")
        return own if os.path.isfile(own) else (shutil.which("cloudflared") or "")

    def size(self) -> int:
        try:
            return int(_release_asset(TUNNEL_REPO, tunnel_name())["size"])
        except (OSError, ValueError, KeyError):
            return 0

    def install(self) -> None:
        """Fetches Cloudflare's program from Cloudflare's own GitHub releases. Only on request."""
        data = _fetch_checked(_release_asset(TUNNEL_REPO, tunnel_name()))
        os.makedirs(self.dir, exist_ok=True)
        if tunnel_name().endswith(".tgz"):
            with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as archive:
                data = archive.extractfile("cloudflared").read()
        target = os.path.join(self.dir, "cloudflared.exe" if os.name == "nt" else "cloudflared")
        with open(target + ".part", "wb") as f:
            f.write(data)
        os.replace(target + ".part", target)
        os.chmod(target, 0o755)

    def running(self) -> bool:
        return self.process is not None and self.process.poll() is None

    def start(self, port: int, wait: float = 40) -> str:
        """Returns the public address leading to the given local port."""
        if self.running() and self.url:
            return self.url
        self.stop()
        program = self.program()
        if not program:
            raise OSError("cloudflared is not installed")
        self.process = subprocess.Popen(
            [program, "tunnel", "--no-autoupdate", "--url", f"http://127.0.0.1:{port}"],
            stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, creationflags=CREATE_NO_WINDOW)
        found = threading.Event()

        def read(process):
            for raw in iter(process.stderr.readline, b""):
                match = re.search(rb"https://[a-z0-9-]+\.trycloudflare\.com", raw)
                if match and b"api.trycloudflare.com" not in match.group(0):
                    self.url = match.group(0).decode()
                    found.set()
            found.set()

        threading.Thread(target=read, args=(self.process,), daemon=True).start()
        found.wait(wait)
        if not self.url:
            self.stop()
            raise OSError("Cloudflare did not give an address. Check the internet connection.")
        time.sleep(4)  # the address takes a moment to start answering
        return self.url

    def stop(self) -> None:
        process, self.process, self.url = self.process, None, ""
        if process and process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                process.kill()


# ---------------------------------------------------------------- updates

def _numbers(version: str) -> list[int]:
    return [int(n) for n in re.findall(r"\d+", version)][:3]


def newer_release() -> dict | None:
    """The latest release, if it is newer than this copy."""
    try:
        release = _json(f"https://api.github.com/repos/{REPO}/releases/latest")
        version = str(release.get("tag_name", "")).lstrip("vV")
        if _numbers(version) > _numbers(APP_VERSION):
            return {"version": version, "page": release.get("html_url") or RELEASES_PAGE}
    except (OSError, ValueError, AttributeError):
        pass
    return None


def install_windows_update() -> None:
    """Downloads the new exe, then lets a small script swap it in once this program has closed."""
    if os.name != "nt" or not getattr(sys, "frozen", False):
        raise OSError("Only the DriveCloud.exe program can update itself")
    data = _fetch_checked(_release_asset(REPO, "DriveCloud.exe"))
    target = sys.executable
    fresh = target + ".new"
    with open(fresh, "wb") as f:
        f.write(data)
    script = target + ".update.cmd"
    # Waits until the old file can be replaced, then starts the new one and removes itself
    with open(script, "w", encoding="mbcs") as f:
        f.write("@echo off\r\n"
                "for /l %%i in (1,1,60) do (\r\n"
                f'  move /y "{fresh}" "{target}" >nul 2>&1 && goto done\r\n'
                "  ping -n 2 127.0.0.1 >nul\r\n"
                ")\r\n"
                ":done\r\n"
                f'start "" "{target}"\r\n'
                'del "%~f0"\r\n')
    # The new program must unpack itself afresh, not look for the files of the one that is closing
    env = {k: v for k, v in os.environ.items() if not k.startswith(("_PYI_", "_MEI"))}
    env["PYINSTALLER_RESET_ENVIRONMENT"] = "1"
    subprocess.Popen(["cmd", "/c", script], creationflags=CREATE_NO_WINDOW, close_fds=True, env=env)
