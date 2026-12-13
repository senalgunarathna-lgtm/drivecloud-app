"""The glass window for Windows: ui.html shown in the WebView2 that comes with Windows.

The window only ever loads the page shipped with the program, and everything it can
ask for is in the Api class below.
"""

from __future__ import annotations

import ctypes
import os
import subprocess
import threading
import time
from collections import deque
from ctypes import wintypes

import drivecloud_online as online
from drivecloud_app import App, asset_path
from drivecloud_server import CREATE_NO_WINDOW

SHOW_EVENT = "DriveCloudShowWindow"
SHORTCUT = os.path.join(os.environ.get("APPDATA", ""), r"Microsoft\Windows\Start Menu\Programs\Startup",
                        "Drive Cloud.lnk")


def claim_single_instance():
    """Returns an event to wait on, or None after asking the copy already running to show itself."""
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    kernel32.CreateEventW.restype = wintypes.HANDLE
    kernel32.CreateEventW.argtypes = [ctypes.c_void_p, wintypes.BOOL, wintypes.BOOL, wintypes.LPCWSTR]
    kernel32.SetEvent.argtypes = [wintypes.HANDLE]
    kernel32.WaitForSingleObject.argtypes = [wintypes.HANDLE, wintypes.DWORD]
    event = kernel32.CreateEventW(None, False, False, SHOW_EVENT)
    if ctypes.get_last_error() == 183:  # already exists
        kernel32.SetEvent(event)
        return None
    return lambda: kernel32.WaitForSingleObject(event, 500) == 0


def dark_title_bar() -> None:
    try:
        user32 = ctypes.WinDLL("user32")
        user32.FindWindowW.restype = wintypes.HWND
        window = user32.FindWindowW(None, "Drive Cloud")
        if window:
            on = ctypes.c_int(1)
            dwm = ctypes.WinDLL("dwmapi")
            dwm.DwmSetWindowAttribute.argtypes = [wintypes.HWND, wintypes.DWORD, ctypes.c_void_p, wintypes.DWORD]
            dwm.DwmSetWindowAttribute(window, 20, ctypes.byref(on), ctypes.sizeof(on))  # dark caption
    except OSError:
        pass


def qr_rows(text: str) -> list[str] | None:
    try:
        import qrcode
    except ImportError:
        return None
    code = qrcode.QRCode(border=2, error_correction=qrcode.constants.ERROR_CORRECT_M)
    code.add_data(text)
    code.make(fit=True)
    return ["".join("1" if dark else "0" for dark in row) for row in code.get_matrix()]


def set_open_at_login(on: bool, target: str) -> None:
    """The same shortcut install_autostart.ps1 makes."""
    if not on:
        if os.path.exists(SHORTCUT):
            os.remove(SHORTCUT)
        return
    quote = lambda s: "'" + s.replace("'", "''") + "'"
    script = (f"$s = (New-Object -ComObject WScript.Shell).CreateShortcut({quote(SHORTCUT)}); "
              f"$s.TargetPath = {quote(target)}; $s.Arguments = '--tray'; "
              f"$s.WorkingDirectory = {quote(os.path.dirname(target))}; $s.Save()")
    subprocess.run(["powershell", "-NoProfile", "-NonInteractive", "-Command", script],
                   capture_output=True, timeout=30, creationflags=CREATE_NO_WINDOW)


def tailnets() -> dict:
    """The Tailscale accounts this PC knows, and which one it is using now."""
    try:
        r = subprocess.run(["tailscale", "switch", "--list"], capture_output=True, text=True, timeout=10,
                           creationflags=CREATE_NO_WINDOW)
    except (OSError, subprocess.SubprocessError):
        return {"accounts": [], "error": "Tailscale is not installed"}
    accounts = []
    for line in r.stdout.splitlines()[1:]:  # the first line is the heading
        parts = line.split()
        if len(parts) >= 3 and parts[0].isdigit():
            accounts.append({"id": parts[0], "tailnet": parts[1], "account": parts[2].rstrip("*"),
                             "current": parts[2].endswith("*")})
    return {"accounts": accounts, "error": "" if accounts else (r.stderr.strip() or "No Tailscale account found")}


class Api:
    """What the page may ask for. (Leading underscores keep a member out of the page's reach.)"""

    def __init__(self, app: "GlassApp"):
        self._app = app

    def state(self, after=0):
        app = self._app
        reply = app.state()
        reply["openAtLogin"] = os.path.exists(SHORTCUT)
        accounts = tailnets()
        reply["accounts"] = accounts["accounts"]
        reply["accountError"] = accounts["error"]
        with app.lines_lock:
            reply["log"] = [line for number, line in app.lines if number > int(after)]
            reply["seq"] = app.line_count
        return reply

    def install_update(self):
        try:
            online.install_windows_update()
        except (OSError, ValueError, KeyError) as e:
            return {"error": str(e)}
        threading.Thread(target=lambda: (time.sleep(1), self._app.quit_app()), daemon=True).start()
        return {}

    def send(self, message):
        reply = self._app.handle(dict(message))
        if reply and reply["type"] in ("code", "pass"):
            reply["qr"] = qr_rows(reply["link"])
        return reply

    def copy(self):
        url = self._app.url()
        if url:
            subprocess.run("clip", input=url.encode("ascii"), creationflags=CREATE_NO_WINDOW, timeout=10)
        return bool(url)

    def choose_folder(self, drive):
        import webview

        base = os.path.normpath(str(drive) + "\\")
        dialog = getattr(webview, "FileDialog", None)
        kind = dialog.FOLDER if dialog else webview.FOLDER_DIALOG
        chosen = self._app.window.create_file_dialog(kind, directory=base)
        if not chosen:
            return None
        chosen = os.path.normpath(chosen[0])
        if not chosen.upper().startswith(str(drive).upper()):
            return {"error": f"Choose a folder on {drive}"}
        rel = os.path.relpath(chosen, base).replace("\\", "/")
        return {"folder": "" if rel == "." else rel}

    def tailnets(self):
        return tailnets()

    def sign_in_account(self):
        """Opens Tailscale's sign-in page in the browser. The password is typed there, never here."""
        try:
            subprocess.Popen(["tailscale", "login"], creationflags=CREATE_NO_WINDOW)
        except OSError:
            return {"error": "Tailscale is not installed"}
        self._app.log("Sign in to the other account in the browser window that opened")
        return {}

    def switch_account(self, account_id):
        if not str(account_id).isdigit():
            return {"error": "Unknown account"}
        r = subprocess.run(["tailscale", "switch", str(account_id)], capture_output=True, text=True,
                           timeout=30, creationflags=CREATE_NO_WINDOW)
        if r.returncode != 0:
            return {"error": (r.stderr or r.stdout).strip() or "Could not switch"}
        self._app.log("Switched Tailscale account. Phones on the other account need the PC's network to match.")
        self._app.load_addresses()
        return {}

    def set_login(self, on):
        import sys

        if not getattr(sys, "frozen", False):
            self._app.log("Open at sign-in works with DriveCloud.exe, not the script")
            return
        set_open_at_login(bool(on), sys.executable)


class GlassApp(App):
    def __init__(self):
        super().__init__()
        self.lines: deque = deque(maxlen=200)
        self.lines_lock = threading.Lock()
        self.line_count = 0
        self.window = None

    def log(self, msg: str) -> None:
        line = f"{time.strftime('%H:%M:%S')}  {msg}"
        print(line, flush=True)
        with self.lines_lock:
            self.line_count += 1
            self.lines.append((self.line_count, line))
        try:
            os.makedirs(self.store.dir, exist_ok=True)
            with open(os.path.join(self.store.dir, "drivecloud.log"), "a", encoding="utf-8") as f:
                f.write(line + "\n")
        except OSError:
            pass

    def show_window(self) -> None:
        self.window.show()
        self.window.restore()
        dark_title_bar()

    def quit_app(self) -> None:
        if self.quitting:
            return
        self.quitting = True
        self.stop_server("app closed")
        if self.icon:
            self.icon.stop()
        self.window.destroy()

    def _closing(self):
        if self.quitting:
            return True
        # Closing only hides it; sharing goes on in the tray
        threading.Thread(target=self.window.hide, daemon=True).start()
        return False

    def start_tray(self) -> None:
        try:
            import pystray
            from PIL import Image
        except ImportError as e:
            self.log(f"Tray icon unavailable ({e})")
            return
        img = Image.open(asset_path("drivecloud_icon.png")).convert("RGBA").resize((64, 64))
        menu = pystray.Menu(
            pystray.MenuItem("Show window", lambda icon, item: self.show_window(), default=True),
            pystray.MenuItem(lambda item: "Stop server" if self.server else "Start server",
                             lambda icon, item: self.toggle_server()),
            pystray.MenuItem("Quit", lambda icon, item: self.quit_app()),
        )
        self.icon = pystray.Icon("DriveCloud", img, "Drive Cloud", menu)
        threading.Thread(target=self.icon.run, daemon=True).start()

    def watch_addresses(self) -> None:
        # Tailscale may connect after the program has started
        while not self.quitting:
            self.load_addresses()
            time.sleep(20)

    def wait_for_second_start(self, asked) -> None:
        while not self.quitting:
            if asked():
                self.show_window()

    def run(self, hidden: bool) -> None:
        import webview

        asked = claim_single_instance()
        if asked is None:
            return
        with open(asset_path("ui.html"), encoding="utf-8") as f:
            page = f.read()
        self.window = webview.create_window("Drive Cloud", html=page, js_api=Api(self), width=560, height=840,
                                            min_size=(500, 660), background_color="#0E1B1F", hidden=hidden)
        self.window.events.closing += self._closing
        self.window.events.shown += dark_title_bar
        self.window.events.loaded += dark_title_bar

        def started():
            self.start_tray()
            self.start_online()
            for job in (self.monitor, self.watch_addresses):
                threading.Thread(target=job, daemon=True).start()
            threading.Thread(target=self.wait_for_second_start, args=(asked,), daemon=True).start()
            self.log("Drive Cloud started")

        webview.start(started, gui="edgechromium")
        self.quitting = True
        self.stop_server("app closed")
        self.close_online()
