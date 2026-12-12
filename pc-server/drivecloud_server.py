"""
DriveCloud PC server (Windows).

Implements the HTTP API the Android app expects:
  GET  /api/ping
  GET  /api/list?path=<folder>        -> JSON array of entries
  GET  /api/thumb?path=<file>         -> file bytes (images)
  GET  /api/download?path=<file>      -> file bytes (supports Range)
  POST /api/upload?path=<file>        -> raw request body is saved to the file

Standard library only. Usage:
  python drivecloud_server.py --root "C:\\Users\\you\\DriveCloud" --port 8080
"""

import argparse
import json
import mimetypes
import os
import re
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, quote, urlparse

ROOT = ""
_write_lock = threading.Lock()


def resolve(rel: str) -> str:
    """Map an app path (e.g. 'Phone Uploads/a.jpg') to a path inside ROOT.
    Raises ValueError if it would escape ROOT."""
    rel = (rel or "").replace("\\", "/").strip("/")
    full = os.path.abspath(os.path.join(ROOT, *[p for p in rel.split("/") if p]))
    root = os.path.abspath(ROOT)
    if full != root and not full.startswith(root + os.sep):
        raise ValueError("path escapes drive root")
    return full


class Handler(BaseHTTPRequestHandler):
    server_version = "DriveCloudPC/1.0"

    def log_message(self, fmt, *args):
        sys.stderr.write("%s - %s\n" % (self.address_string(), fmt % args))

    # ---- helpers -------------------------------------------------------
    def _send_error(self, code: int, msg: str):
        body = msg.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _query_path(self) -> str:
        qs = parse_qs(urlparse(self.path).query)
        return qs.get("path", [""])[0]

    def _safe(self):
        try:
            return resolve(self._query_path())
        except ValueError:
            self._send_error(400, "Invalid path")
            return None

    # ---- routes --------------------------------------------------------
    def do_GET(self):
        route = urlparse(self.path).path
        if route == "/api/ping":
            return self._ping()
        if route == "/api/list":
            return self._list()
        if route in ("/api/thumb", "/api/download"):
            return self._file(route == "/api/download")
        self._send_error(404, "Not found")

    def do_POST(self):
        if urlparse(self.path).path == "/api/upload":
            return self._upload()
        self._send_error(404, "Not found")

    def _ping(self):
        body = b"ok"
        self.send_response(200)
        self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _list(self):
        full = self._safe()
        if full is None:
            return
        if not os.path.isdir(full):
            return self._send_error(404, "Folder not found")
        entries = []
        for name in os.listdir(full):
            p = os.path.join(full, name)
            try:
                st = os.stat(p)
            except OSError:
                continue
            is_dir = os.path.isdir(p)
            entries.append({
                "name": name,
                "isDirectory": is_dir,
                "size": 0 if is_dir else st.st_size,
                "modified": st.st_mtime,
            })
        # Folders first, then files; the app does its own sorting.
        entries.sort(key=lambda e: (not e["isDirectory"], e["name"].lower()))
        body = json.dumps(entries).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _file(self, as_attachment: bool):
        full = self._safe()
        if full is None:
            return
        if not os.path.isfile(full):
            return self._send_error(404, "File not found")

        size = os.path.getsize(full)
        ctype = mimetypes.guess_type(full)[0] or "application/octet-stream"
        start, end = 0, size - 1
        status = 200

        range_hdr = self.headers.get("Range")
        if range_hdr:
            m = re.match(r"bytes=(\d*)-(\d*)", range_hdr)
            if m and (m.group(1) or m.group(2)):
                if m.group(1):
                    start = int(m.group(1))
                    if m.group(2):
                        end = min(int(m.group(2)), size - 1)
                else:  # suffix range: last N bytes
                    start = max(size - int(m.group(2)), 0)
                if start > end or start >= size:
                    self.send_response(416)
                    self.send_header("Content-Range", f"bytes */{size}")
                    self.end_headers()
                    return
                status = 206

        length = end - start + 1
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(length))
        self.send_header("Accept-Ranges", "bytes")
        if status == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        if as_attachment:
            name = os.path.basename(full)
            self.send_header(
                "Content-Disposition",
                f"attachment; filename*=UTF-8''{quote(name)}",
            )
        self.end_headers()

        with open(full, "rb") as f:
            f.seek(start)
            remaining = length
            while remaining > 0:
                chunk = f.read(min(256 * 1024, remaining))
                if not chunk:
                    break
                try:
                    self.wfile.write(chunk)
                except (ConnectionResetError, BrokenPipeError):
                    break
                remaining -= len(chunk)

    def _upload(self):
        full = self._safe()
        if full is None:
            return
        length = int(self.headers.get("Content-Length", "-1"))
        if length < 0:
            return self._send_error(411, "Content-Length required")
        if os.path.isdir(full):
            return self._send_error(400, "Path is a folder")

        os.makedirs(os.path.dirname(full), exist_ok=True)
        tmp = full + ".part"
        remaining = length
        try:
            with open(tmp, "wb") as f:
                while remaining > 0:
                    chunk = self.rfile.read(min(256 * 1024, remaining))
                    if not chunk:
                        raise IOError("connection closed early")
                    f.write(chunk)
                    remaining -= len(chunk)
            with _write_lock:
                os.replace(tmp, full)
        except Exception as e:  # noqa: BLE001 - report any failure to the phone
            try:
                os.remove(tmp)
            except OSError:
                pass
            return self._send_error(500, f"Upload failed: {e}")

        self.send_response(200)
        self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", "2")
        self.end_headers()
        self.wfile.write(b"ok")


def main():
    global ROOT
    parser = argparse.ArgumentParser(description="DriveCloud PC server")
    parser.add_argument("--root", default=os.path.join(os.path.expanduser("~"), "DriveCloud"),
                        help="Folder that the phone browses (created if missing)")
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--host", default="0.0.0.0")
    args = parser.parse_args()

    ROOT = os.path.abspath(args.root)
    os.makedirs(ROOT, exist_ok=True)
    print(f"DriveCloud PC server: serving {ROOT}")
    print(f"Listening on http://{args.host}:{args.port}  (phone uses http://<this PC's IP>:{args.port})")
    ThreadingHTTPServer((args.host, args.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
