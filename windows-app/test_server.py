"""Tests the server against a temporary folder that stands in for a drive.

Run:  python test_server.py
"""

import json
import os
import shutil
import socket
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.parse
import urllib.request

import drivecloud_server as s

PORT = 8765


class ServerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.mkdtemp(prefix="dc-test-")
        cls.drive = os.path.join(cls.tmp, "drive")
        os.makedirs(os.path.join(cls.drive, "Photos"))
        os.makedirs(os.path.join(cls.drive, "Private"))
        with open(os.path.join(cls.drive, "hello.txt"), "wb") as f:
            f.write(b"hello from the drive")
        with open(os.path.join(cls.drive, "Private", "secret.txt"), "wb") as f:
            f.write(b"secret")
        from PIL import Image
        Image.new("RGB", (900, 600), (200, 80, 40)).save(os.path.join(cls.drive, "Photos", "big.png"))

        cls.store = s.Store(os.path.join(cls.tmp, "app"))
        cls.store.cfg["drives"] = ["T:"]
        # The temporary folder stands in for drive T:
        cls.real_present = s.drive_present
        s.drive_present = lambda letter: letter == "T:"
        cls.server = s.DriveServer(cls.store, lambda m: None, port=PORT, root_of=lambda letter: cls.drive)
        cls.server.start()

        cls.owner = cls.pair("owner", "My phone")
        cls.friend = cls.pair("friend", "Friend phone", folder="Photos")

    @classmethod
    def tearDownClass(cls):
        cls.server.stop()
        s.drive_present = cls.real_present
        shutil.rmtree(cls.tmp, ignore_errors=True)

    @classmethod
    def pair(cls, role, name, folder=""):
        code = cls.store.new_code(role, "T:" if role == "friend" else "", folder)
        status, body = cls.call("/api/pair", method="POST", body=json.dumps({"code": code, "name": name}).encode())
        assert status == 200, body
        return json.loads(body)["token"]

    @classmethod
    def call(cls, route, token=None, method="GET", body=None, headers=None, **params):
        url = f"http://127.0.0.1:{PORT}{route}"
        if params:
            url += "?" + urllib.parse.urlencode(params)
        headers = dict(headers or {})
        if token:
            headers["Authorization"] = "Bearer " + token
        if method == "POST" and body is None:
            body = b""
        request = urllib.request.Request(url, data=body, headers=headers, method=method)
        try:
            with urllib.request.urlopen(request, timeout=20) as response:
                return response.status, response.read()
        except urllib.error.HTTPError as e:
            return e.code, e.read()

    def names(self, token, path=""):
        status, body = self.call("/api/list", token, path=path)
        self.assertEqual(status, 200, body)
        return [e["name"] for e in json.loads(body)]

    def test_01_pairing_is_required(self):
        self.assertEqual(self.call("/api/ping")[0], 200)
        self.assertEqual(self.call("/api/list")[0], 401)
        self.assertEqual(self.call("/api/list", "wrong-token")[0], 401)
        info = json.loads(self.call("/api/info")[1])
        self.assertFalse(info["paired"])
        self.assertNotIn("drives", info)

    def test_02_codes_work_once(self):
        code = self.store.new_code("owner")
        body = json.dumps({"code": code, "name": "x"}).encode()
        self.assertEqual(self.call("/api/pair", method="POST", body=body)[0], 200)
        self.assertEqual(self.call("/api/pair", method="POST", body=body)[0], 403)
        self.store.remove_device(self.store.devices()[-1]["id"])

    def test_03_access_rules(self):
        self.assertTrue(s.client_allowed("100.90.1.5", []))
        self.assertFalse(s.client_allowed("192.168.1.7", []))
        for bad in ("..", "Photos/../../x", "a:stream", s.TRASH, "Photos/" + s.TRASH):
            self.assertRaises(s.PathError, s.safe_path, self.drive, bad)
        self.assertEqual(self.call("/api/download", self.owner, path="../app/config.json")[0], 400)

    def test_04_list_search_thumb_download(self):
        self.assertEqual(self.names(self.owner), ["Photos", "Private", "hello.txt"])
        found = json.loads(self.call("/api/search", self.owner, q="secret")[1])["results"]
        self.assertEqual([e["path"] for e in found], ["Private/secret.txt"])
        status, thumb = self.call("/api/thumb", self.owner, path="Photos/big.png")
        self.assertEqual((status, thumb[:2]), (200, b"\xff\xd8"))
        status, body = self.call("/api/download", self.owner, path="hello.txt", headers={"Range": "bytes=6-9"})
        self.assertEqual((status, body), (206, b"from"))

    def test_04b_keyword_search(self):
        def names(q, kind=""):
            body = json.loads(self.call("/api/search", self.owner, q=q, kind=kind)[1])
            return [e["path"] for e in body["results"]]

        self.assertEqual(names("secret private"), ["Private/secret.txt"])
        self.assertEqual(names("private txt"), ["Private/secret.txt"])
        self.assertEqual(names("big photo"), ["Photos/big.png"])
        self.assertEqual(names("big video"), [])
        self.assertEqual(names("photos", "folders"), ["Photos"])
        year = str(__import__("time").localtime().tm_year)
        self.assertIn("hello.txt", names("hello " + year))
        self.assertEqual(names("hello 1999"), [])
        self.assertEqual(names("", "photos"), ["Photos/big.png"])
        self.assertEqual(names("secret nothing"), [])

    def test_04c_search_by_what_is_in_the_picture(self):
        asked = []

        class Pictures:  # stands in for the photo model
            def search(self, drive, words, prefix=""):
                asked.append((words, prefix))
                return [("Photos/big.png", 0.3)]

        def run(q, kind="", root=self.drive):
            found = s.search(root, q, kind)
            return s.add_picture_matches(found, Pictures(), self.drive, root, q, kind)

        reply = run("dog")
        self.assertEqual([(r["path"], r["picture"]) for r in reply["results"]], [("Photos/big.png", True)])
        self.assertEqual(reply["total"], 1)
        self.assertEqual(run("dog 1999")["results"], [])
        for q, kind in (("dog video", ""), ("dog", "videos"), ("pdf", ""), ("IMG_2041", "")):
            self.assertEqual(run(q, kind)["total"], 0, q)
        self.assertEqual(asked, [("dog", ""), ("dog", "")])

    def test_04d_tailscale_error_text_is_not_an_address(self):
        import subprocess

        class NoNetwork:  # the network check finds nothing, so the command line is asked
            def __init__(self, *a, **k):
                pass

            def connect(self, *a):
                raise OSError("no route")

            def close(self):
                pass

        def says(text):
            return lambda *a, **k: subprocess.CompletedProcess(a, 1, stdout=text, stderr="")

        real_run, real_socket = s.subprocess.run, s.socket.socket
        try:
            s.socket.socket = NoNetwork
            s.subprocess.run = says("The Tailscale GUI failed to start: Another instance is already running\n")
            self.assertIsNone(s.tailscale_ip())
            s.subprocess.run = says("100.101.102.103\n")
            self.assertEqual(s.tailscale_ip(), "100.101.102.103")
        finally:
            s.subprocess.run, s.socket.socket = real_run, real_socket

    def test_04e_watch_pass_is_locked_to_watching(self):
        self.server.guest_port = PORT + 7
        door = self.server.open_guest_door()

        def guest(route, token=None, method="GET", body=None, **params):
            url = f"http://127.0.0.1:{door}{route}"
            if params:
                url += "?" + urllib.parse.urlencode(params)
            headers = {"Authorization": "Bearer " + token} if token else {}
            if method == "POST" and body is None:
                body = b""
            try:
                with urllib.request.urlopen(urllib.request.Request(url, data=body, headers=headers,
                                                                    method=method), timeout=20) as r:
                    return r.status, r.read()
            except urllib.error.HTTPError as e:
                return e.code, e.read()

        try:
            # A household code does not work on the public door, and neither does a household token
            own = self.store.new_code("owner")
            self.assertEqual(guest("/api/pair", method="POST",
                                   body=json.dumps({"code": own, "name": "x"}).encode())[0], 403)
            self.assertEqual(guest("/api/list", self.owner)[0], 401)
            self.assertEqual(guest("/api/list", self.friend)[0], 401)

            pin = self.store.new_code("guest", "T:", "Photos", minutes=5)
            status, body = guest("/api/pair", method="POST", body=json.dumps({"code": pin, "name": "Guest"}).encode())
            self.assertEqual(status, 200, body)
            reply = json.loads(body)
            self.assertEqual(reply["role"], "guest")
            self.assertTrue(0 < reply["secondsLeft"] <= 300)
            token = reply["token"]
            self.assertEqual([e["name"] for e in json.loads(guest("/api/list", token)[1])], ["big.png"])
            self.assertEqual(guest("/api/download", token, path="big.png", purpose="view")[0], 200)
            self.assertEqual(guest("/api/download", token, path="big.png")[0], 403)
            self.assertEqual(guest("/api/download", token, path="../hello.txt", purpose="view")[0], 400)
            for route in ("/api/search", "/api/smart", "/api/media", "/api/stats", "/api/activity", "/api/trash"):
                self.assertEqual(guest(route, token)[0], 404, route)
            for route in ("/api/upload", "/api/delete", "/api/rename", "/api/folder", "/api/move"):
                self.assertEqual(guest(route, token, method="POST", path="big.png")[0], 404, route)

            # Time up: the same token is worth nothing, on either door
            for d in self.store.cfg["devices"]:
                if d["role"] == "guest":
                    d["expires"] = 1
            self.assertEqual(guest("/api/list", token)[0], 401)
            self.assertEqual(self.call("/api/list", token)[0], 401)
            self.assertFalse(self.store.guest_waiting())
        finally:
            self.server.close_guest_door()

    def test_04f_copy_and_the_safe(self):
        post = lambda route, token=None, **p: self.call(route, token or self.owner, method="POST", **p)[0]
        self.assertEqual(post("/api/folder", path="", name="Copies"), 200)
        self.assertEqual(post("/api/copy", path="hello.txt", to="Copies"), 200)
        self.assertEqual(post("/api/copy", path="hello.txt", to="Copies"), 200)
        self.assertEqual(sorted(self.names(self.owner, "Copies")), ["hello (1).txt", "hello.txt"])
        self.assertIn("hello.txt", self.names(self.owner))
        self.assertEqual(post("/api/copy", path="Copies", to="Copies"), 400)
        self.assertEqual(post("/api/copy", self.friend, path="big.png", to=""), 403)

        # The Safe: the owner can use it, it shows in no listing or search, and a friend cannot reach it
        self.assertEqual(post("/api/folder", path="", name=s.SAFE), 200)
        self.assertEqual(post("/api/move", path="Copies/hello.txt", to=s.SAFE), 200)
        self.assertNotIn(s.SAFE, self.names(self.owner))
        self.assertEqual(self.names(self.owner, s.SAFE), ["hello.txt"])
        found = json.loads(self.call("/api/search", self.owner, q="hello")[1])["results"]
        self.assertFalse([e for e in found if e["path"].startswith(s.SAFE)])
        self.assertEqual(self.call("/api/list", self.friend, path=s.SAFE)[0], 403)
        for name in ("Copies", s.SAFE):
            shutil.rmtree(os.path.join(self.drive, name))

    def test_04f2_what_the_encrypted_safe_does(self):
        def post(route, body=b"", **p):
            status, reply = self.call(route, self.owner, method="POST", body=body, **p)
            self.assertEqual(status, 200, reply)
            return json.loads(reply)

        os.makedirs(os.path.join(self.drive, s.SAFE))
        with open(os.path.join(self.drive, "plain.jpg"), "wb") as f:
            f.write(b"original" * 1000)
        sealed = b"DCS1" + os.urandom(5000)
        saved = post("/api/upload", body=sealed, path=f"{s.SAFE}/plain.jpg.a1.dcs", id="abc", offset="0",
                     total=str(len(sealed)), modified="1700000000")
        self.assertEqual((saved["complete"], saved["path"]), (True, f"{s.SAFE}/plain.jpg.a1.dcs"))
        self.assertEqual(self.call("/api/download", self.owner, path=saved["path"])[1], sealed)
        gone = post("/api/delete", path="plain.jpg")
        post("/api/trash/erase", id=gone["id"])
        self.assertFalse(os.path.exists(os.path.join(self.drive, "plain.jpg")))
        self.assertNotIn(b"plain.jpg", self.call("/api/trash", self.owner)[1])
        shutil.rmtree(os.path.join(self.drive, s.SAFE))

    def test_04g_a_pass_survives_being_set_up(self):
        import drivecloud_app as a

        app = a.App.__new__(a.App)
        app.store, app.server, app.short_codes = self.store, self.server, []
        app.lock, app.log, app.url = threading.Lock(), lambda m: None, lambda: "x"
        app.connected_drives = lambda: ["T:"]

        class SlowTunnel:  # takes as long as the real one, while the tidying keeps running
            stopped = 0

            def program(self):
                return "here"

            def start(self, port):
                for _ in range(5):
                    app.tend_passes()
                    time.sleep(0.05)
                return "https://example.trycloudflare.com"

            def stop(self):
                SlowTunnel.stopped += 1

        app.tunnel = SlowTunnel()
        self.server.guest_port = PORT + 9
        real = a.online.publish_pass
        a.online.publish_pass = lambda *args: ""
        try:
            reply = app.make_pass("T:", "", 30)
            app.tend_passes()
            self.assertEqual(reply["type"], "pass", reply)
            self.assertEqual(SlowTunnel.stopped, 0, "the link was closed while it was being made")
            self.assertIsNotNone(self.server.guest_httpd)
        finally:
            a.online.publish_pass = real
            self.store.pending.clear()
            self.server.close_guest_door()

    def test_04h_albums_cleaner_previews_and_sorting(self):
        def post(route, token=None, body=b"", **p):
            status, reply = self.call(route, token or self.owner, method="POST", body=body, **p)
            return status, reply

        change = lambda **c: post("/api/library", body=json.dumps(c).encode())
        self.assertEqual(change(action="favorite", paths=["hello.txt"])[0], 200)
        self.assertEqual(change(action="album_add", name="Trip", paths=["Photos/big.png"])[0], 200)
        library = json.loads(self.call("/api/library", self.owner)[1])
        self.assertEqual((library["favorites"], library["albums"]), (["hello.txt"], {"Trip": ["Photos/big.png"]}))
        self.assertNotIn(".DriveCloudData", self.names(self.owner))
        self.assertEqual(self.call("/api/library", self.friend)[0], 403)

        work = os.path.join(self.drive, "Work")
        os.makedirs(os.path.join(work, "copy"))
        data = os.urandom(200_000)
        for name in ("a.bin", "copy/b.bin"):
            with open(os.path.join(work, name), "wb") as f:
                f.write(data)
        found = json.loads(self.call("/api/duplicates", self.owner)[1])
        self.assertIn({"Work/a.bin", "Work/copy/b.bin"}, [set(g["paths"]) for g in found["groups"]])

        self.assertEqual(json.loads(self.call("/api/details", self.owner, path="Photos/big.png")[1])["width"], 900)
        status, picture = self.call("/api/preview", self.owner, path="Photos/big.png")
        self.assertEqual((status, picture[:2]), (200, b"\xff\xd8"))

        from PIL import Image
        Image.new("RGB", (32, 32)).save(os.path.join(work, "shot.jpg"))
        os.utime(os.path.join(work, "shot.jpg"), (1_700_000_000, 1_700_000_000))
        status, reply = post("/api/organize", path="Work", name="Wedding")
        self.assertEqual((status, json.loads(reply)["moved"]), (200, 1))
        day = time.strftime("%Y-%m-%d", time.localtime(1_700_000_000))
        self.assertTrue(os.path.isfile(os.path.join(work, "Wedding", day, "shot.jpg")))
        self.assertEqual(post("/api/organize", self.friend, path="")[0], 403)

        # A client may mark favorites during a review, and nothing else in the library
        picks = json.loads(post("/api/picks", self.friend, path="big.png")[1])
        self.assertEqual(picks, ["big.png"])
        self.assertEqual(json.loads(self.call("/api/library", self.owner)[1])["picks"]["Friend phone"],
                         ["Photos/big.png"])
        shutil.rmtree(work)
        shutil.rmtree(os.path.join(self.drive, ".DriveCloudData"))

    def test_05_friend_is_read_only_and_boxed_in(self):
        self.assertEqual(self.names(self.friend), ["big.png"])
        self.assertEqual(self.call("/api/search", self.friend, q="secret")[1].count(b"secret.txt"), 0)
        self.assertEqual(self.call("/api/download", self.friend, path="../Private/secret.txt")[0], 400)
        self.assertEqual(self.call("/api/delete", self.friend, method="POST", path="big.png")[0], 403)
        self.assertEqual(self.call("/api/upload", self.friend, method="POST", body=b"x", path="a.txt")[0], 403)
        self.assertEqual(self.call("/api/activity", self.friend)[0], 403)
        self.assertEqual(self.call("/api/trash", self.friend)[0], 403)
        info = json.loads(self.call("/api/info", self.friend)[1])
        self.assertEqual((info["role"], info["drives"][0]["label"]), ("friend", "Photos"))

    def test_05c_have_reports_files_already_on_the_drive(self):
        # A phone that lost its memory (reinstall) asks which files the drive already has
        folder = os.path.join(self.drive, "Phone Uploads", "Trip")
        os.makedirs(folder, exist_ok=True)
        with open(os.path.join(folder, "a.jpg"), "wb") as f:
            f.write(b"x" * 500)
        os.utime(os.path.join(folder, "a.jpg"), (1_700_000_000, 1_700_000_000))
        items = [
            {"path": "Phone Uploads/Trip/a.jpg", "size": 500, "modified": 1_700_000_000},  # same: have
            {"path": "Phone Uploads/Trip/a.jpg", "size": 999, "modified": 1_700_000_000},  # other size
            {"path": "Phone Uploads/Trip/b.jpg", "size": 500, "modified": 1_700_000_000},  # not there
            {"path": "../escape.jpg", "size": 1, "modified": 1},                           # refused
        ]
        status, reply = self.call("/api/have", self.owner, method="POST",
                                  body=json.dumps({"items": items}).encode())
        self.assertEqual(status, 200, reply)
        self.assertEqual(json.loads(reply)["have"], [0])
        self.assertEqual(self.call("/api/have", self.friend, method="POST", body=b"{}")[0], 403)
        self.assertEqual(self.call("/api/have", self.owner, method="POST", body=b"nope")[0], 400)
        shutil.rmtree(os.path.join(self.drive, "Phone Uploads"))  # leave the drive as the other tests expect

    def test_06_resumable_upload(self):
        data = os.urandom(3_000_000)
        args = {"path": "Phone Uploads/clip.bin", "id": "abc", "modified": 1700000000}
        first, rest = data[:1_000_000], data[1_000_000:]
        status, body = self.call("/api/upload", self.owner, "POST", first, offset=0, total=len(data), **args)
        self.assertEqual(json.loads(body), {"complete": False, "offset": len(first)})
        status, body = self.call("/api/upload/status", self.owner, size=len(data), **args)
        self.assertEqual(json.loads(body), {"complete": False, "offset": len(first)})
        self.assertNotIn("clip.bin.abc.dcpart", self.names(self.owner, "Phone Uploads"))
        self.assertEqual(self.call("/api/upload", self.owner, "POST", rest, offset=5, total=len(data), **args)[0], 409)
        status, body = self.call("/api/upload", self.owner, "POST", rest, offset=len(first), total=len(data), **args)
        self.assertEqual(json.loads(body)["complete"], True, body)
        target = os.path.join(self.drive, "Phone Uploads", "clip.bin")
        with open(target, "rb") as f:
            self.assertEqual(f.read(), data)
        self.assertAlmostEqual(os.path.getmtime(target), 1700000000, delta=2)
        status, body = self.call("/api/upload/status", self.owner, size=len(data), **args)
        self.assertTrue(json.loads(body)["complete"])

    def test_07_upload_never_overwrites(self):
        status, body = self.call("/api/upload", self.owner, "POST", b"new content", path="hello.txt")
        self.assertEqual(json.loads(body)["path"], "hello (1).txt")
        with open(os.path.join(self.drive, "hello.txt"), "rb") as f:
            self.assertEqual(f.read(), b"hello from the drive")

    def test_08_manage_and_trash(self):
        post = lambda route, **p: self.call(route, self.owner, "POST", **p)
        self.assertEqual(post("/api/folder", path="", name="Work")[0], 200)
        self.assertEqual(post("/api/folder", path="", name="bad|name")[0], 400)
        with open(os.path.join(self.drive, "Work", "a.txt"), "w") as f:
            f.write("a")
        self.assertEqual(post("/api/rename", path="Work/a.txt", to="b.txt")[0], 200)
        self.assertEqual(post("/api/rename", path="Work/b.txt", to="..")[0], 400)
        self.assertEqual(post("/api/folder", path="Work", name="Sub")[0], 200)
        self.assertEqual(post("/api/move", path="Work", to="Work/Sub")[0], 400)
        self.assertEqual(post("/api/move", path="Work/b.txt", to="Work/Sub")[0], 200)
        self.assertEqual(self.names(self.owner, "Work/Sub"), ["b.txt"])
        self.assertEqual(post("/api/delete", path="")[0], 400)

        status, body = post("/api/delete", path="Work")
        self.assertEqual(status, 200, body)
        item = json.loads(body)["id"]
        self.assertNotIn("Work", self.names(self.owner))
        self.assertNotIn(s.TRASH, self.names(self.owner))
        trash = json.loads(self.call("/api/trash", self.owner)[1])
        self.assertEqual([(t["name"], t["original"]) for t in trash], [("Work", "Work")])
        self.assertEqual(post("/api/trash/restore", id=item)[0], 200)
        self.assertEqual(self.names(self.owner, "Work/Sub"), ["b.txt"])

        item = json.loads(post("/api/delete", path="Work")[1])["id"]
        self.assertEqual(post("/api/trash/erase", id="../../x")[0], 400)
        self.assertEqual(post("/api/trash/erase", id=item)[0], 200)
        self.assertEqual(json.loads(self.call("/api/trash", self.owner)[1]), [])

    def test_09_stats_and_activity(self):
        stats = json.loads(self.call("/api/stats", self.owner, fresh=1)[1])
        self.assertGreater(stats["total"], stats["free"])
        self.assertGreater(stats["categories"]["photos"], 0)
        self.assertTrue(any(f["path"] == "Phone Uploads/clip.bin" for f in stats["largest"]))
        actions = {a["action"] for a in json.loads(self.call("/api/activity", self.owner)[1])}
        self.assertTrue({"paired", "uploaded", "renamed", "moved", "moved to trash", "restored",
                         "deleted forever"} <= actions, actions)

    def test_09b_media_list(self):
        found = json.loads(self.call("/api/media", self.owner)[1])
        self.assertEqual([e["path"] for e in found["images"]], ["Photos/big.png"])
        self.assertEqual((found["videos"], found["pdfs"], found["partial"]), ([], [], False))
        os.makedirs(os.path.join(self.drive, "SteamLibrary", "game"))
        with open(os.path.join(self.drive, "SteamLibrary", "game", "texture.png"), "wb") as f:
            f.write(b"x")
        again = json.loads(self.call("/api/media", self.owner)[1])
        self.assertEqual([e["path"] for e in again["images"]], ["Photos/big.png"])
        shutil.rmtree(os.path.join(self.drive, "SteamLibrary"))
        boxed = json.loads(self.call("/api/media", self.friend)[1])
        self.assertEqual([e["path"] for e in boxed["images"]], ["big.png"])

    def test_09c_folder_stats_count_everything_inside(self):
        whole = json.loads(self.call("/api/stats", self.owner, fresh=1)[1])
        part = json.loads(self.call("/api/stats", self.owner, path="Photos", fresh=1)[1])
        self.assertEqual(part["files"], 1)
        self.assertEqual(part["categories"]["photos"], os.path.getsize(os.path.join(self.drive, "Photos", "big.png")))
        self.assertGreater(whole["files"], part["files"])
        self.assertEqual(self.call("/api/stats", self.owner, path="../app")[0], 400)

    def test_09d_phone_is_told_when_the_server_starts(self):
        listener = socket.create_server(("127.0.0.1", 0))
        heard = []

        def accept():
            link, _ = listener.accept()
            heard.append(link.recv(100))
            link.sendall(b"HTTP/1.1 200 OK\r\n\r\n")
            link.close()

        thread = threading.Thread(target=accept, daemon=True)
        thread.start()
        store = s.Store(os.path.join(self.tmp, "tell"))
        store.cfg["devices"] = [{"id": "a", "name": "p", "role": "owner", "address": "127.0.0.1", "token": "x"}]
        s.tell_phones(store, lambda m: None, port=listener.getsockname()[1])
        thread.join(10)
        listener.close()
        self.assertTrue(heard and heard[0].startswith(b"POST /online"))

    def test_10_drive_switch_header_and_removal(self):
        self.assertEqual(self.call("/api/list", self.owner, headers={"X-Drive": "T"})[0], 200)
        self.assertEqual(self.call("/api/list", self.owner, headers={"X-Drive": "Z"})[0], 503)
        self.store.remove_device(next(d["id"] for d in self.store.devices() if d["name"] == "Friend phone"))
        self.assertEqual(self.call("/api/list", self.friend)[0], 401)

    def test_11_guessing_codes_cancels_them(self):
        code = self.store.new_code("owner")
        for _ in range(8):
            self.assertIsNone(self.store.pair("not-a-code", "x"))
        self.assertIsNone(self.store.pair(code, "x"))


if __name__ == "__main__":
    unittest.main(verbosity=1)
