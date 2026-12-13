"""Drive Cloud for Windows: the window and tray icon.

Shares the drives you tick with the Drive Cloud Android app. The server runs
while at least one of them is connected. Phones are paired with a QR code, and
friends can be invited with read-only access to one drive or folder.

The server itself is in drivecloud_server.py.
"""

from __future__ import annotations

import errno
import os
import queue
import sys
import threading
import time
from urllib.parse import urlencode

import drivecloud_online as online
from drivecloud_server import (PORT, DriveServer, Store, drive_label, drive_present, lan_ip,
                               list_drives, tailscale_ip, tell_phones)

BG = "#0E1B1F"
PANEL = "#16282E"
TEXT = "#E8F1F3"
MUTED = "#8FA6AC"
GOOD = "#5FD3A4"
BAD = "#E57373"
ACCENT = "#7FD3E0"
BUTTON = "#24404A"


def asset_path(name: str) -> str:
    """Finds a bundled file both when run as a script and inside the built .exe."""
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, name)


def ago(seconds: float) -> str:
    gap = max(0, time.time() - seconds)
    if gap < 90:
        return "just now"
    if gap < 3600:
        return f"{int(gap // 60)} min ago"
    if gap < 86400:
        return f"{int(gap // 3600)} h ago"
    return time.strftime("%d %b", time.localtime(seconds))


class App:
    # Set by start_online(); a copy without them (the tests, the plain window) simply does without
    presence = None
    tunnel = None
    update = None
    making_pass = False  # a link being set up has no guest yet and must not be tidied away

    def __init__(self):
        self.store = Store()
        self.server: DriveServer | None = None
        self.lock = threading.Lock()
        self.manual_stop = False
        self.quitting = False
        self.ui_q: queue.Queue = queue.Queue()
        self.ts_ip: str | None = None
        self.lan = ""
        self.root = None
        self.icon = None
        self.shown_devices = None
        self.shown_drives = None
        self.activity_stamp = None

    # -- the parts that use the internet
    def start_online(self) -> None:
        self.presence = online.Presence(self.store.dir, lambda: bool(self.store.cfg.get("share_usage", True)))
        self.presence.start()
        self.tunnel = online.Tunnel(self.store.dir)
        self.short_codes: list[str] = []

        def look_for_updates():
            while not self.quitting:
                self.update = online.newer_release()
                time.sleep(6 * 3600)

        threading.Thread(target=look_for_updates, daemon=True).start()

    def close_online(self) -> None:
        if self.tunnel:
            self.tunnel.stop()
        if self.presence:
            self.presence.leave()

    def end_link(self) -> None:
        """Takes the public link down."""
        if self.server:
            self.server.close_guest_door()
        if self.tunnel:
            self.tunnel.stop()
            for code in self.short_codes:
                online.withdraw_pass(code)
            self.short_codes.clear()

    def tend_passes(self) -> None:
        for guest in self.store.end_passes():
            self.log(f"Watch time is over for {guest['name']}")
        if (self.tunnel and not self.making_pass and self.server and self.server.guest_httpd
                and not self.store.guest_waiting()):
            self.end_link()
            self.log("Public link closed")

    def nothing_to_share(self) -> str:
        """Why the server cannot start, in words that say what to do."""
        ticked = self.store.cfg["drives"]
        plugged = [drive_label(d) for d in list_drives() if drive_present(d)]
        if not plugged:
            return "No external drive is plugged in. Plug one in, then tick it on the Share tab."
        if not any(d in ticked for d in list_drives()):
            return f"No drive is ticked. Tick one on the Share tab: {', '.join(plugged)}."
        return "The ticked drive is not plugged in. Plug it in, or tick another on the Share tab."

    def make_pass(self, drive: str, folder: str, minutes: int) -> dict:
        self.making_pass = True
        try:
            return self._make_pass(drive, folder, minutes)
        finally:
            self.making_pass = False

    def _make_pass(self, drive: str, folder: str, minutes: int) -> dict:
        if not self.tunnel:
            return {"type": "problem", "text": "Watch passes are not available in this window."}
        if not self.server:
            self.start_server(manual=True)
        if not self.server:
            return {"type": "problem", "text": self.nothing_to_share()}
        if drive not in self.connected_drives():
            return {"type": "problem", "text": "That drive is not connected."}
        if not self.tunnel.program():
            return {"type": "need_tunnel", "size": self.tunnel.size()}
        try:
            url = self.tunnel.start(self.server.open_guest_door())
        except OSError as e:
            self.end_link()
            return {"type": "problem", "text": str(e)}
        pin = self.store.new_code("guest", drive, folder, minutes)
        short = online.publish_pass(url, pin, 600)
        if short:
            self.short_codes.append(short)
        self.log(f"Watch pass created for {minutes} minutes; public link open")
        return {"type": "pass", "code": pin, "short": short, "url": url, "minutes": minutes,
                "link": "drivecloud://pair?" + urlencode({"url": url, "code": pin}),
                "expires": time.time() + 600}

    def watching(self) -> list[dict]:
        now = time.time()
        return [{"id": d["id"], "name": d["name"], "drive": d["drive"], "folder": d["folder"],
                 "secondsLeft": int(d["expires"] - now)}
                for d in self.store.devices() if d.get("expires", 0) > now]

    # -- what the Mac window and the glass window both use
    def state(self) -> dict:
        ticked = list(self.store.cfg["drives"])
        keys = list_drives()
        keys += [k for k in ticked if k not in keys]  # a ticked drive stays listed while unplugged
        drives = []
        for key in sorted(keys):
            present = drive_present(key)
            drives.append({"key": key, "label": drive_label(key) if present else key,
                           "present": present, "ticked": key in ticked})
        return {
            "type": "state",
            "running": self.server is not None,
            "url": self.url(),
            "tailscale": bool(self.ts_ip),
            "autoStart": bool(self.store.cfg.get("auto_start", True)),
            "requirePairing": bool(self.store.cfg["require_pairing"]),
            "drives": drives,
            "devices": [{"id": d["id"], "name": d["name"], "role": d["role"], "drive": d["drive"],
                         "folder": d["folder"], "seen": d.get("seen", 0)}
                        for d in self.store.devices() if not d.get("expires")],
            "passes": self.watching(),
            "version": online.APP_VERSION,
            "online": self.presence.online if self.presence else None,
            "shareUsage": bool(self.store.cfg.get("share_usage", True)),
            "update": self.update,
            "activity": [{"time": a["time"], "device": a["device"], "action": a["action"], "path": a["path"]}
                         for a in self.store.activity(200)],
        }

    def drives_changed(self) -> None:
        if not self.connected_drives():
            self.stop_server("no drive ticked")
        elif not self.manual_stop:
            self.start_server()

    def handle(self, message: dict) -> dict | None:
        """Does what a window asks for. Returns something to show, when there is something."""
        cmd = message.get("cmd")
        if cmd == "toggle":
            self.toggle_server()
        elif cmd == "set_drives":
            with self.store.lock:
                self.store.cfg["drives"] = [str(d) for d in message["drives"]]
                self.store.save()
            self.drives_changed()
        elif cmd in ("set_auto", "set_require", "set_usage"):
            key = {"set_auto": "auto_start", "set_require": "require_pairing", "set_usage": "share_usage"}[cmd]
            with self.store.lock:
                self.store.cfg[key] = bool(message["value"])
                self.store.save()
        elif cmd == "code":
            return self.make_code(message.get("role", "owner"), message.get("drive", ""), message.get("folder", ""))
        elif cmd == "pass":
            return self.make_pass(str(message.get("drive", "")), str(message.get("folder", "")),
                                  int(message.get("minutes", 60)))
        elif cmd == "get_tunnel" and self.tunnel:
            try:
                self.log("Downloading Cloudflare's tunnel program...")
                self.tunnel.install()
                self.log("Downloaded and checked")
            except (OSError, ValueError, KeyError) as e:
                return {"type": "problem", "text": f"Could not download it: {e}"}
            return {"type": "tunnel_ready"}
        elif cmd == "end_passes":
            with self.store.lock:
                self.store.pending = {c: p for c, p in self.store.pending.items() if p["role"] != "guest"}
                for guest in self.watching():
                    self.store.remove_device(guest["id"])
            self.end_link()
            self.log("All watch passes ended")
        elif cmd == "remove":
            name = next((d["name"] for d in self.store.devices() if d["id"] == message["id"]), "a phone")
            self.store.remove_device(message["id"])
            self.log(f"Removed {name}")
        elif cmd == "set_role":
            self.store.set_role(message["id"], "owner" if message["role"] == "owner" else "friend")
        return None

    def make_code(self, role: str, drive: str, folder: str) -> dict:
        if not self.url():
            self.load_addresses()
        if not self.url():
            return {"type": "problem", "text": "Still finding this computer's address. Try again in a moment."}
        if not self.server:
            self.start_server(manual=True)
        if not self.server:
            return {"type": "problem", "text": self.nothing_to_share()}
        role = "friend" if role == "friend" else "owner"
        code = self.store.new_code(role, drive if role == "friend" else "", folder if role == "friend" else "")
        link = "drivecloud://pair?" + urlencode({"url": self.url(), "code": code})
        return {"type": "code", "role": role, "code": code, "link": link, "url": self.url(),
                "expires": time.time() + 300}

    # -- logging
    def log(self, msg: str) -> None:
        line = f"{time.strftime('%H:%M:%S')}  {msg}"
        print(line, flush=True)
        self.ui_q.put(lambda: self._append_log(line))
        try:
            os.makedirs(self.store.dir, exist_ok=True)
            with open(os.path.join(self.store.dir, "drivecloud.log"), "a", encoding="utf-8") as f:
                f.write(line + "\n")
        except OSError:
            pass

    # -- server control (safe to call from any thread)
    def connected_drives(self) -> list[str]:
        return [d for d in self.store.cfg["drives"] if drive_present(d)]

    def start_server(self, manual: bool = False) -> None:
        with self.lock:
            if self.server:
                return
            if not self.connected_drives():
                self.log("Can't start: none of the ticked drives is connected")
                return
            server = DriveServer(self.store, self.log)
            try:
                server.start()
            except OSError as e:
                if e.errno in (errno.EADDRINUSE, 10048):
                    self.log(f"Can't start: port {PORT} is in use. Is another copy of Drive Cloud running?")
                else:
                    self.log(f"Can't start server on port {PORT}: {e}")
                return
            self.server = server
            if manual:
                self.manual_stop = False
        self.log(f"Server started on port {PORT}. Sharing {', '.join(self.connected_drives())}")
        tell_phones(self.store, self.log)

    def stop_server(self, reason: str = "") -> None:
        with self.lock:
            server, self.server = self.server, None
        if server:
            if self.tunnel:
                self.tunnel.stop()
            server.stop()
            self.log("Server stopped" + (f" ({reason})" if reason else ""))

    def toggle_server(self) -> None:
        if self.server:
            self.manual_stop = True
            self.stop_server("stopped by you")
        else:
            self.start_server(manual=True)

    # -- background monitor: start/stop with the drives
    def monitor(self) -> None:
        before: set[str] = set()
        while not self.quitting:
            now = set(self.connected_drives())
            for letter in sorted(now - before):
                self.log(f"Drive {letter} connected")
            for letter in sorted(before - now):
                self.log(f"Drive {letter} disconnected")
            if now - before:
                if self.store.cfg.get("auto_start", True) and not self.manual_stop:
                    self.start_server()
            if before and not now:
                self.manual_stop = False
                self.stop_server("no shared drive connected")
            before = now
            try:
                self.tend_passes()
            except OSError as e:
                self.log(f"Could not tidy up watch passes: {e}")
            time.sleep(2)

    def load_addresses(self) -> None:
        self.ts_ip = tailscale_ip()
        self.lan = lan_ip()

    def url(self) -> str:
        host = self.ts_ip or self.lan
        return f"http://{host}:{PORT}" if host else ""

    # -- window
    def build_window(self, hidden: bool) -> None:
        import tkinter as tk
        from tkinter import ttk

        self.tk = tk
        root = tk.Tk()
        self.root = root
        try:
            root.iconbitmap(default=asset_path("drivecloud_icon.ico"))
        except tk.TclError:
            pass
        root.title("Drive Cloud")
        root.geometry("520x680")
        root.minsize(480, 600)
        root.configure(bg=BG)
        root.protocol("WM_DELETE_WINDOW", root.withdraw)

        style = ttk.Style(root)
        style.theme_use("clam")
        style.configure("TNotebook", background=BG, borderwidth=0)
        style.configure("TNotebook.Tab", background=PANEL, foreground=MUTED, padding=(18, 8), borderwidth=0)
        style.map("TNotebook.Tab", background=[("selected", BUTTON)], foreground=[("selected", TEXT)])
        style.configure("TCombobox", fieldbackground="white")

        self.label(root, "Drive Cloud", 20, TEXT, "bold").pack(fill="x", padx=20, pady=(16, 0))
        self.status = self.label(root, "", 10, MUTED)
        self.status.pack(fill="x", padx=20, pady=(0, 8))

        tabs = ttk.Notebook(root)
        tabs.pack(fill="both", expand=True, padx=12, pady=(0, 12))
        self._share_tab(tabs)
        self._phones_tab(tabs)
        self._activity_tab(tabs)
        if hidden:
            root.withdraw()

    def label(self, parent, text, size=10, color=TEXT, weight="normal", bg=BG):
        return self.tk.Label(parent, text=text, bg=bg, fg=color, font=("Segoe UI", size, weight),
                             anchor="w", justify="left")

    def button(self, parent, text, command, primary=False):
        return self.tk.Button(parent, text=text, command=command, relief="flat", cursor="hand2",
                              bg=ACCENT if primary else BUTTON, fg=BG if primary else TEXT,
                              activebackground=TEXT if primary else PANEL,
                              activeforeground=BG if primary else TEXT,
                              font=("Segoe UI", 10, "bold" if primary else "normal"), padx=12, pady=5)

    def check(self, parent, text, variable, command, bg=PANEL):
        return self.tk.Checkbutton(parent, text=text, variable=variable, command=command, bg=bg, fg=TEXT,
                                   selectcolor=BG, activebackground=bg, activeforeground=TEXT,
                                   font=("Segoe UI", 10), anchor="w")

    def _share_tab(self, tabs) -> None:
        tk = self.tk
        page = tk.Frame(tabs, bg=BG)
        tabs.add(page, text="Share")

        card = tk.Frame(page, bg=PANEL)
        card.pack(fill="x", pady=(12, 8), padx=4)
        head = tk.Frame(card, bg=PANEL)
        head.pack(fill="x", padx=14, pady=(10, 2))
        self.label(head, "Drives to share", 10, MUTED, bg=PANEL).pack(side="left")
        self.button(head, "Refresh", lambda: self.show_drives(force=True)).pack(side="right")
        self.drive_box = tk.Frame(card, bg=PANEL)
        self.drive_box.pack(fill="x", padx=14, pady=(0, 10))

        card = tk.Frame(page, bg=PANEL)
        card.pack(fill="x", pady=8, padx=4)
        self.server_status = self.label(card, "", 11, MUTED, "bold", bg=PANEL)
        self.server_status.pack(fill="x", padx=14, pady=(12, 2))
        self.label(card, "PC address", 9, MUTED, bg=PANEL).pack(fill="x", padx=14, pady=(8, 2))
        row = tk.Frame(card, bg=PANEL)
        row.pack(fill="x", padx=14)
        self.address_var = tk.StringVar(value="Finding address...")
        tk.Entry(row, textvariable=self.address_var, state="readonly", bg=BG, fg=ACCENT, relief="flat",
                 font=("Consolas", 10), readonlybackground=BG).pack(side="left", fill="x", expand=True, ipady=5)
        self.button(row, "Copy", self.copy_address).pack(side="left", padx=(8, 0))
        self.auto_var = tk.BooleanVar(value=bool(self.store.cfg.get("auto_start", True)))
        self.check(card, "Start automatically when a shared drive is connected", self.auto_var,
                   self.on_auto_changed).pack(fill="x", padx=10, pady=(10, 0))
        self.toggle_btn = self.button(card, "Start server", self.toggle_server, primary=True)
        self.toggle_btn.pack(fill="x", padx=14, pady=12)

        self.label(page, "Server log", 9, MUTED).pack(fill="x", padx=8)
        box = tk.Frame(page, bg=PANEL)
        box.pack(fill="both", expand=True, padx=4, pady=(2, 4))
        self.log_text = tk.Text(box, bg=PANEL, fg=TEXT, relief="flat", font=("Consolas", 9), height=6,
                                wrap="word", state="disabled", borderwidth=0)
        self.log_text.pack(fill="both", expand=True, padx=8, pady=8)
        self.show_drives(force=True)

    def _phones_tab(self, tabs) -> None:
        tk = self.tk
        page = tk.Frame(tabs, bg=BG)
        tabs.add(page, text="Phones")
        row = tk.Frame(page, bg=BG)
        row.pack(fill="x", padx=4, pady=12)
        self.button(row, "Pair my phone", self.pair_own, primary=True).pack(side="left")
        self.button(row, "Invite a friend", self.invite_friend).pack(side="left", padx=8)

        self.require_var = tk.BooleanVar(value=bool(self.store.cfg["require_pairing"]))
        self.check(page, "Only paired phones can connect (recommended)", self.require_var,
                   self.on_require_changed, bg=BG).pack(fill="x", padx=4)

        self.label(page, "Phones with access", 9, MUTED).pack(fill="x", padx=8, pady=(12, 4))
        self.device_box = tk.Frame(page, bg=BG)
        self.device_box.pack(fill="both", expand=True, padx=4)

    def _activity_tab(self, tabs) -> None:
        tk = self.tk
        page = tk.Frame(tabs, bg=BG)
        tabs.add(page, text="Activity")
        box = tk.Frame(page, bg=PANEL)
        box.pack(fill="both", expand=True, padx=4, pady=12)
        self.activity_text = tk.Text(box, bg=PANEL, fg=TEXT, relief="flat", font=("Segoe UI", 9),
                                     wrap="word", state="disabled", borderwidth=0)
        bar = tk.Scrollbar(box, command=self.activity_text.yview)
        self.activity_text.config(yscrollcommand=bar.set)
        bar.pack(side="right", fill="y")
        self.activity_text.pack(side="left", fill="both", expand=True, padx=10, pady=10)

    # -- share tab
    def show_drives(self, force: bool = False) -> None:
        drives = list_drives()
        for letter in self.store.cfg["drives"]:
            if letter not in drives:
                drives.append(letter)  # a ticked drive stays listed while unplugged
        state = tuple((d, drive_present(d)) for d in sorted(drives))
        if not force and state == self.shown_drives:
            return
        self.shown_drives = state
        for child in self.drive_box.winfo_children():
            child.destroy()
        self.drive_vars = {}
        for letter, present in state:
            var = self.tk.BooleanVar(value=letter in self.store.cfg["drives"])
            self.drive_vars[letter] = var
            text = drive_label(letter) if present else f"{letter} (not connected)"
            self.check(self.drive_box, text, var, self.on_drives_changed).pack(fill="x")
        if not state:
            self.label(self.drive_box, "No external drives found", bg=PANEL, color=MUTED).pack(fill="x")

    def on_drives_changed(self) -> None:
        with self.store.lock:
            self.store.cfg["drives"] = [d for d, v in self.drive_vars.items() if v.get()]
            self.store.save()
        if not self.connected_drives():
            self.stop_server("no drive ticked")
        elif not self.manual_stop:
            self.start_server()

    def on_auto_changed(self) -> None:
        self.store.cfg["auto_start"] = bool(self.auto_var.get())
        self.store.save()

    def copy_address(self) -> None:
        self.root.clipboard_clear()
        self.root.clipboard_append(self.url())
        self.log("Address copied to clipboard")

    # -- phones tab
    def on_require_changed(self) -> None:
        from tkinter import messagebox

        if not self.require_var.get() and not messagebox.askyesno(
                "Drive Cloud", "Any device on your Tailscale network will be able to read, change and delete "
                               "files on the shared drives without pairing.\n\nTurn pairing off?"):
            self.require_var.set(True)
        self.store.cfg["require_pairing"] = bool(self.require_var.get())
        self.store.save()

    def pair_own(self) -> None:
        self.show_code("owner", "Pair my phone",
                       "In the phone app, tap “Scan QR code”. This phone gets full access.")

    def invite_friend(self) -> None:
        from tkinter import filedialog, messagebox, ttk

        tk = self.tk
        drives = self.connected_drives()
        if not drives:
            messagebox.showinfo("Drive Cloud", "Tick and connect a drive first.")
            return
        win = self.popup("Invite a friend")
        self.label(win, "Your friend can look and download, nothing else.", 10, MUTED).pack(
            fill="x", padx=18, pady=(14, 8))
        self.label(win, "Drive", 9, MUTED).pack(fill="x", padx=18)
        drive = ttk.Combobox(win, state="readonly", values=drives)
        drive.current(0)
        drive.pack(fill="x", padx=18)
        folder = tk.StringVar(value="")
        self.label(win, "Folder (leave empty to share the whole drive)", 9, MUTED).pack(
            fill="x", padx=18, pady=(10, 0))
        row = tk.Frame(win, bg=BG)
        row.pack(fill="x", padx=18)
        tk.Entry(row, textvariable=folder, state="readonly", readonlybackground=PANEL, fg=TEXT,
                 relief="flat").pack(side="left", fill="x", expand=True, ipady=5)

        def browse():
            base = os.path.normpath(drive.get() + "\\")
            chosen = filedialog.askdirectory(parent=win, initialdir=base)
            if not chosen:
                return
            chosen = os.path.normpath(chosen)
            if not chosen.upper().startswith(drive.get().upper()):
                messagebox.showinfo("Drive Cloud", f"Choose a folder on {drive.get()}", parent=win)
                return
            rel = os.path.relpath(chosen, base).replace("\\", "/")
            folder.set("" if rel == "." else rel)

        self.button(row, "Choose", browse).pack(side="left", padx=(8, 0))

        def create():
            letter, sub = drive.get(), folder.get()
            win.destroy()
            self.show_code("friend", "Invite a friend",
                           "Your friend installs Drive Cloud and Tailscale, and you share this PC with them "
                           "in Tailscale. Then they scan this code.", letter, sub)

        self.button(win, "Create invite code", create, primary=True).pack(fill="x", padx=18, pady=16)

    def popup(self, title: str):
        win = self.tk.Toplevel(self.root)
        win.title(title)
        win.configure(bg=BG)
        win.resizable(False, False)
        win.transient(self.root)
        win.geometry(f"+{self.root.winfo_x() + 60}+{self.root.winfo_y() + 60}")
        return win

    def show_code(self, role: str, title: str, hint: str, drive: str = "", folder: str = "") -> None:
        from tkinter import messagebox

        if not self.url():
            messagebox.showinfo("Drive Cloud", "Still finding this PC's address. Try again in a moment.")
            return
        if not self.server:
            self.start_server(manual=True)
        code = self.store.new_code(role, drive, folder)
        link = "drivecloud://pair?" + urlencode({"url": self.url(), "code": code})
        count = len(self.store.devices())

        win = self.popup(title)
        self.label(win, hint, 10, MUTED).pack(padx=18, pady=(14, 10))
        win.winfo_children()[-1].config(wraplength=320)
        self.draw_qr(win, link)
        self.label(win, "Or type these into the app", 9, MUTED).pack(pady=(10, 0))
        self.label(win, self.url(), 11, ACCENT).pack()
        self.label(win, f"{code[:3]} {code[3:]}", 26, TEXT, "bold").pack()
        left = self.label(win, "", 9, MUTED)
        left.pack(pady=(2, 14))
        ends = time.time() + 300

        def tick():
            if not win.winfo_exists():
                return
            if len(self.store.devices()) > count:
                left.config(text="Paired ✓", fg=GOOD)
                win.after(1500, win.destroy)
                return
            seconds = int(ends - time.time())
            if seconds <= 0 or code not in self.store.pending:
                left.config(text="This code has expired", fg=BAD)
                return
            left.config(text=f"Works once, for {seconds // 60}:{seconds % 60:02d}")
            win.after(500, tick)

        tick()

    def draw_qr(self, parent, text: str) -> None:
        try:
            import qrcode
        except ImportError:
            self.label(parent, "Install the 'qrcode' package to show a QR code", 9, BAD).pack()
            return
        code = qrcode.QRCode(border=3, error_correction=qrcode.constants.ERROR_CORRECT_M)
        code.add_data(text)
        code.make(fit=True)
        matrix = code.get_matrix()
        cell = max(3, 260 // len(matrix))
        size = cell * len(matrix)
        canvas = self.tk.Canvas(parent, width=size, height=size, bg="white", highlightthickness=0)
        for y, row in enumerate(matrix):
            for x, dark in enumerate(row):
                if dark:
                    canvas.create_rectangle(x * cell, y * cell, (x + 1) * cell, (y + 1) * cell,
                                            fill="black", width=0)
        canvas.pack()

    def show_devices(self) -> None:
        devices = self.store.devices()
        state = [(d["id"], d["name"], d["role"], ago(d.get("seen", 0))) for d in devices]
        if state == self.shown_devices:
            return
        self.shown_devices = state
        for child in self.device_box.winfo_children():
            child.destroy()
        if not devices:
            self.label(self.device_box, "No phones yet. Press “Pair my phone”.", 10, MUTED).pack(
                fill="x", padx=4)
        for d in devices:
            card = self.tk.Frame(self.device_box, bg=PANEL)
            card.pack(fill="x", pady=3)
            text = self.tk.Frame(card, bg=PANEL)
            text.pack(side="left", fill="x", expand=True, padx=12, pady=8)
            self.label(text, d["name"], 10, TEXT, "bold", bg=PANEL).pack(fill="x")
            access = "Full access" if d["role"] == "owner" else (
                f"Read-only: {d['drive']}\\{d['folder']}".replace("/", "\\"))
            self.label(text, f"{access} · seen {ago(d.get('seen', 0))}", 9, MUTED, bg=PANEL).pack(fill="x")
            self.button(card, "Remove", lambda d=d: self.remove(d)).pack(side="right", padx=8)
            if d["drive"]:
                label = "Allow changes" if d["role"] == "friend" else "Make read-only"
                self.button(card, label, lambda d=d: self.change_role(d)).pack(side="right")

    def remove(self, device: dict) -> None:
        from tkinter import messagebox

        if messagebox.askyesno("Drive Cloud", f"Remove {device['name']}? It will no longer be able to connect."):
            self.store.remove_device(device["id"])
            self.log(f"Removed {device['name']}")

    def change_role(self, device: dict) -> None:
        from tkinter import messagebox

        if device["role"] == "friend" and not messagebox.askyesno(
                "Drive Cloud", f"Let {device['name']} upload, rename and delete on every shared drive?"):
            return
        self.store.set_role(device["id"], "owner" if device["role"] == "friend" else "friend")

    # -- activity tab
    def show_activity(self) -> None:
        log = os.path.join(self.store.dir, "activity.jsonl")
        stamp = os.path.getmtime(log) if os.path.exists(log) else 0
        if stamp == self.activity_stamp:
            return
        self.activity_stamp = stamp
        lines = [f"{time.strftime('%d %b %H:%M', time.localtime(a['time']))}   "
                 f"{a['device']} {a['action']} {a['path']}".rstrip() for a in self.store.activity(200)]
        self.activity_text.config(state="normal")
        self.activity_text.delete("1.0", "end")
        self.activity_text.insert("end", "\n".join(lines) or "Nothing yet.")
        self.activity_text.config(state="disabled")

    def _append_log(self, line: str) -> None:
        self.log_text.config(state="normal")
        self.log_text.insert("end", line + "\n")
        self.log_text.see("end")
        self.log_text.config(state="disabled")

    def refresh(self) -> None:
        running = self.server is not None
        connected = self.connected_drives()
        self.status.config(
            text=("Sharing " + ", ".join(connected)) if running else "Not sharing",
            fg=GOOD if running else MUTED)
        self.server_status.config(text="Server running" if running else "Server stopped",
                                  fg=GOOD if running else MUTED)
        self.toggle_btn.config(text="Stop server" if running else "Start server")
        address = self.url() or "Finding address..."
        if self.lan and not self.ts_ip:
            address += "  (Tailscale not found)"
        if self.address_var.get() != address:
            self.address_var.set(address)
        self.show_drives()
        self.show_devices()
        self.show_activity()
        self.root.after(1500, self.refresh)

    def show_window(self) -> None:
        self.root.deiconify()
        self.root.lift()
        self.root.focus_force()

    def start_tray(self) -> None:
        try:
            import pystray
            from PIL import Image
        except ImportError as e:
            self.log(f"Tray icon unavailable ({e}). Use the window instead.")
            return
        img = Image.open(asset_path("drivecloud_icon.png")).convert("RGBA").resize((64, 64))
        menu = pystray.Menu(
            pystray.MenuItem("Show window", lambda icon, item: self.ui_q.put(self.show_window), default=True),
            pystray.MenuItem(lambda item: "Stop server" if self.server else "Start server",
                             lambda icon, item: self.toggle_server()),
            pystray.MenuItem("Quit", lambda icon, item: self.quit_app()),
        )
        self.icon = pystray.Icon("DriveCloud", img, "Drive Cloud", menu)
        threading.Thread(target=self.icon.run, daemon=True).start()

    def pump(self) -> None:
        try:
            while True:
                self.ui_q.get_nowait()()
        except queue.Empty:
            pass
        if not self.quitting:
            self.root.after(150, self.pump)

    def quit_app(self) -> None:
        if self.quitting:
            return
        self.quitting = True
        self.stop_server("app closed")
        if self.icon:
            self.icon.stop()
        self.ui_q.put(self.root.destroy)

    def run(self, hidden: bool) -> None:
        self.build_window(hidden)
        self.start_tray()
        threading.Thread(target=self.monitor, daemon=True).start()
        threading.Thread(target=self.load_addresses, daemon=True).start()
        self.root.after(150, self.pump)
        self.root.after(300, self.refresh)
        self.log("Drive Cloud started")
        self.root.mainloop()


def main() -> None:
    hidden = "--tray" in sys.argv
    try:
        import webview  # noqa: F401  (the glass window needs it)
        from drivecloud_glass import GlassApp
    except ImportError:
        App().run(hidden)  # the plain window still works without it
    else:
        GlassApp().run(hidden)


if __name__ == "__main__":
    main()
