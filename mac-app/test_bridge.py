"""Drives the Mac engine as the window would, with a pretend Mac drive. Runs on any computer.

    python test_bridge.py
"""

import json
import os
import queue
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
PORT = 8971
DRIVE = "/Volumes/My Disk"

# Starts the real bridge, with a temporary folder standing in for the drive and no phones alerted
LAUNCH = f"""
import sys
sys.path[:0] = [{HERE!r}, {os.path.join(HERE, "..", "windows-app")!r}]
folder = sys.argv[1]
import drivecloud_server as s
s.IS_WINDOWS = False
s.drive_present = lambda key: key == {DRIVE!r}
s.list_drives = lambda: [{DRIVE!r}]
s.tailscale_ip = lambda: "100.64.0.9"
import drivecloud_app as a
a.drive_present, a.tailscale_ip = s.drive_present, s.tailscale_ip
a.tell_phones = lambda *args: None
a.DriveServer = lambda store, log: s.DriveServer(store, log, port={PORT}, root_of=lambda key: folder)
import mac_bridge as b
a.list_drives, a.drive_label = s.list_drives, s.drive_label
b.Bridge().serve()
"""


class BridgeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="dc-mac-")
        drive = os.path.join(self.tmp, "drive")
        os.makedirs(os.path.join(drive, "Holiday"))
        with open(os.path.join(drive, "Holiday", "note.txt"), "w") as f:
            f.write("hi")
        env = dict(os.environ, DRIVECLOUD_DIR=os.path.join(self.tmp, "app"), PYTHONUTF8="1")
        self.bridge = subprocess.Popen([sys.executable, "-u", "-c", LAUNCH, drive], env=env,
                                       stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        self.messages = queue.Queue()
        threading.Thread(target=self.read, daemon=True).start()

    def tearDown(self):
        if self.bridge.poll() is None:
            self.bridge.kill()
            self.bridge.wait()
        self.bridge.stdout.close()
        shutil.rmtree(self.tmp, ignore_errors=True)

    def read(self):
        for line in self.bridge.stdout:
            self.messages.put(json.loads(line))  # anything that is not JSON fails the test by timeout

    def send(self, **message):
        self.bridge.stdin.write((json.dumps(message) + "\n").encode())
        self.bridge.stdin.flush()

    def wait(self, kind, when=lambda m: True):
        end = time.time() + 30
        while time.time() < end:
            try:
                message = self.messages.get(timeout=1)
            except queue.Empty:
                continue
            if message["type"] == kind and when(message):
                return message
        self.fail(f"no {kind} message")

    def call(self, route, token=None, body=None, **headers):
        request = urllib.request.Request(f"http://127.0.0.1:{PORT}{route}", data=body, headers=headers)
        if token:
            request.add_header("Authorization", "Bearer " + token)
        with urllib.request.urlopen(request, timeout=10) as reply:
            return reply.read()

    def test_whole_life_of_the_window(self):
        first = self.wait("state")
        self.assertEqual(first["drives"], [{"key": DRIVE, "label": "My Disk", "present": True, "ticked": False}])
        self.assertFalse(first["running"])

        self.send(cmd="set_drives", drives=[DRIVE])
        self.wait("state", lambda m: m["running"] and m["url"] == "http://100.64.0.9:8080")

        self.send(cmd="code", role="owner")
        code = self.wait("code")
        self.assertIn("drivecloud://pair?", code["link"])
        owner = json.loads(self.call("/api/pair", body=json.dumps({"code": code["code"], "name": "Test"}).encode()))
        info = json.loads(self.call("/api/info", owner["token"]))
        drive_id = info["drives"][0]["id"]
        self.assertRegex(drive_id, "^V[0-9A-F]{8}$")
        listed = json.loads(self.call("/api/list", owner["token"], **{"X-Drive": drive_id}))
        self.assertEqual([e["name"] for e in listed], ["Holiday"])
        with self.assertRaises(urllib.error.HTTPError) as other:
            self.call("/api/list", owner["token"], **{"X-Drive": "V00000000"})
        self.assertEqual(other.exception.code, 503)  # never silently a different drive
        other.exception.close()

        self.send(cmd="code", role="friend", drive=DRIVE, folder="Holiday")
        code = self.wait("code")
        friend = json.loads(self.call("/api/pair", body=json.dumps({"code": code["code"], "name": "Pal"}).encode()))
        listed = json.loads(self.call("/api/list", friend["token"]))
        self.assertEqual([e["name"] for e in listed], ["note.txt"])

        devices = self.wait("state", lambda m: len(m["devices"]) == 2)["devices"]
        self.send(cmd="remove", id=devices[1]["id"])
        self.wait("state", lambda m: len(m["devices"]) == 1)
        self.send(cmd="toggle")
        self.wait("state", lambda m: not m["running"])

        self.bridge.stdin.close()  # the window quits
        self.assertEqual(self.bridge.wait(timeout=15), 0)


if __name__ == "__main__":
    unittest.main()
