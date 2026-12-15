"""Dependency-free Artifi PWA launcher for Android."""

import json
import secrets
import socket
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

STATIC = Path(__file__).resolve().parent / "dashboard" / "static"
PAIRING_KEY = "3DECKER"
PAIRING_EXPIRES_AT = time.monotonic() + 600
PAIRING_USED = False
PAIRING_LOCK = threading.Lock()
TOKENS: dict[str, str] = {}


def local_ip() -> str:
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        sock.connect(("8.8.8.8", 80))
        return sock.getsockname()[0]
    except OSError:
        return "127.0.0.1"
    finally:
        sock.close()


class Handler(BaseHTTPRequestHandler):
    server_version = "Artifi/1.0"

    def log_message(self, fmt, *args):
        print("[Artifi] " + (fmt % args))

    def send_bytes(self, status: int, body: bytes, content_type: str):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def send_json(self, status: int, payload: dict):
        self.send_bytes(status, json.dumps(payload).encode("utf-8"), "application/json")

    def do_HEAD(self):
        path = self.path.split("?", 1)[0]
        known = {
            "/", "/login", "/manifest.webmanifest", "/sw.js",
            "/phoenix.svg", "/api/status",
        }
        if path not in known:
            self.send_bytes(404, b"", "text/plain")
            return
        content_type = "text/html; charset=utf-8"
        if path == "/manifest.webmanifest":
            content_type = "application/manifest+json"
        elif path == "/sw.js":
            content_type = "application/javascript"
        elif path == "/phoenix.svg":
            content_type = "image/svg+xml"
        elif path == "/api/status":
            content_type = "application/json"
        self.send_bytes(200, b"", content_type)

    def do_GET(self):
        path = self.path.split("?", 1)[0]
        files = {
            "/manifest.webmanifest": ("manifest.webmanifest", "application/manifest+json"),
            "/sw.js": ("sw.js", "application/javascript"),
            "/phoenix.svg": ("phoenix.svg", "image/svg+xml"),
        }
        if path in files:
            name, content_type = files[path]
            file_path = STATIC / name
            if file_path.exists():
                self.send_bytes(200, file_path.read_bytes(), content_type)
                return

        if path in ("/", "/login"):
            name = "app.html" if path == "/" else "login.html"
            body = (STATIC / name).read_text(encoding="utf-8")
            body = body.replace("__IP__", local_ip()).replace("__PORT__", "8080")
            self.send_bytes(200, body.encode("utf-8"), "text/html; charset=utf-8")
            return

        if path == "/api/status":
            self.send_json(200, {"ok": True, "assistant": "Artifi"})
            return

        self.send_json(404, {"ok": False, "error": "Not found"})

    def do_POST(self):
        path = self.path.split("?", 1)[0]
        length = int(self.headers.get("Content-Length", "0") or 0)
        try:
            body = json.loads(self.rfile.read(length)) if length else {}
        except json.JSONDecodeError:
            body = {}

        if path == "/login":
            entered = str(body.get("pin", "")).strip().upper()
            global PAIRING_USED
            with PAIRING_LOCK:
                valid = (entered == PAIRING_KEY
                         and time.monotonic() < PAIRING_EXPIRES_AT
                         and not PAIRING_USED)
                if valid:
                    PAIRING_USED = True
            if not valid:
                self.send_json(401, {"ok": False, "error": "Invalid, expired, or already used key"})
                return
            token = secrets.token_urlsafe(32)
            TOKENS[token] = entered
            self.send_json(200, {"ok": True, "token": token})
            return

        if path == "/api/device-login":
            self.send_json(401, {"ok": False, "error": "Use the pairing key on this Android launcher"})
            return

        if path in ("/api/command", "/api/wake"):
            self.send_json(200, {"ok": True, "assistant": "Artifi", "text": "Command received"})
            return

        self.send_json(404, {"ok": False, "error": "Not found"})


def main() -> None:
    ip = local_ip()
    server = ThreadingHTTPServer(("0.0.0.0", 8080), Handler)
    print(f"[Artifi] Open: http://{ip}:8080")
    print(f"[Artifi] Pairing key: {PAIRING_KEY}")
    print("[Artifi] Pairing key expires in 10 minutes and can be used once.")
    print("[Artifi] Chrome: menu > Install app / Add to Home screen")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        server.shutdown()


if __name__ == "__main__":
    main()
