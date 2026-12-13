"""The engine behind the Mac window: the same server and rules as the Windows app, without a window.

The Swift app starts this and talks to it over pipes, one JSON object per line:
  in : {"cmd": "toggle"}, {"cmd": "set_drives", "drives": [...]}, ...
  out: {"type": "state", ...}, {"type": "log", "line": "..."}, {"type": "code", ...}
"""

from __future__ import annotations

import json
import os
import sys
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
# Inside the .app the server sits beside this file; in the source tree it is in windows-app
if not os.path.exists(os.path.join(HERE, "drivecloud_server.py")):
    sys.path.insert(0, os.path.join(HERE, "..", "windows-app"))

from drivecloud_app import App  # noqa: E402  (tkinter is only loaded if a window is built)
from drivecloud_server import Store  # noqa: E402

# Only this module may write to the real output; a stray print would break the conversation
OUT = sys.stdout
sys.stdout = sys.stderr
OUT_LOCK = threading.Lock()


def emit(message: dict) -> None:
    with OUT_LOCK:
        try:
            OUT.write(json.dumps(message) + "\n")
            OUT.flush()
        except (OSError, ValueError):
            pass  # the window has gone


class Bridge(App):
    def __init__(self):
        super().__init__()
        folder = os.environ.get("DRIVECLOUD_DIR")  # used when testing
        if folder:
            self.store = Store(folder)
        self.sent = ""
        self.changed = threading.Event()

    def log(self, msg: str) -> None:
        line = f"{time.strftime('%H:%M:%S')}  {msg}"
        emit({"type": "log", "line": line})
        try:
            os.makedirs(self.store.dir, exist_ok=True)
            with open(os.path.join(self.store.dir, "drivecloud.log"), "a", encoding="utf-8") as f:
                f.write(line + "\n")
        except OSError:
            pass
        self.changed.set()

    def publish(self) -> None:
        """Sends the state whenever it differs from what the window has."""
        while not self.quitting:
            try:
                state = self.state()
                text = json.dumps(state, sort_keys=True)
                if text != self.sent:
                    self.sent = text
                    emit(state)
            except OSError as e:
                emit({"type": "log", "line": f"Could not read the state: {e}"})
            self.changed.wait(1.5)
            self.changed.clear()

    def handle(self, message: dict) -> None:
        reply = super().handle(message)
        if reply:
            emit(reply)
        self.changed.set()

    def watch_addresses(self) -> None:
        # Tailscale may connect after the app has started
        while not self.quitting:
            self.load_addresses()
            self.changed.set()
            time.sleep(20)

    def serve(self) -> None:
        if not os.environ.get("DRIVECLOUD_DIR"):  # tests stay off the internet
            self.start_online()
        for job in (self.publish, self.monitor, self.watch_addresses):
            threading.Thread(target=job, daemon=True).start()
        self.log("Drive Cloud started")
        # Ends when the window closes the pipe
        for raw in iter(sys.stdin.buffer.readline, b""):
            try:
                self.handle(json.loads(raw.decode("utf-8")))
            except (ValueError, KeyError, TypeError, OSError) as e:
                self.log(f"Could not do that: {e}")
        self.quitting = True
        self.stop_server("app closed")
        self.close_online()


if __name__ == "__main__":
    Bridge().serve()
