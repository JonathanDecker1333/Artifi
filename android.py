"""Dependency-free Artifi PWA launcher for Android."""

import base64
import hashlib
import json
import secrets
import socket
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

STATIC = Path(__file__).resolve().parent / "dashboard" / "static"
PAIRING_KEY = "ARTIFI"
PAIRING_EXPIRES_AT = time.monotonic() + 24 * 60 * 60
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
    protocol_version = "HTTP/1.1"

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

    def _ws_frame(self, opcode: int, payload: bytes = b"") -> None:
        length = len(payload)
        frame = bytearray((0x80 | opcode,))
        if length < 126:
            frame.append(length)
        elif length < 65536:
            frame.append(126)
            frame.extend(length.to_bytes(2, "big"))
        else:
            frame.append(127)
            frame.extend(length.to_bytes(8, "big"))
        self.connection.sendall(frame + payload)

    def _serve_websocket(self) -> None:
        query = parse_qs(urlsplit(self.path).query)
        token = query.get("token", [""])[0]
        ws_key = self.headers.get("Sec-WebSocket-Key", "")
        if token not in TOKENS or not ws_key:
            self.send_error(401, "Unauthorized")
            return

        accept = base64.b64encode(hashlib.sha1(
            (ws_key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode("ascii")
        ).digest()).decode("ascii")
        self.send_response(101, "Switching Protocols")
        self.send_header("Upgrade", "websocket")
        self.send_header("Connection", "Upgrade")
        self.send_header("Sec-WebSocket-Accept", accept)
        self.end_headers()
        self.wfile.flush()

        def read_exact(size: int) -> bytes:
            chunks = bytearray()
            while len(chunks) < size:
                chunk = self.rfile.read(size - len(chunks))
                if not chunk:
                    raise EOFError
                chunks.extend(chunk)
            return bytes(chunks)

        try:
            while True:
                first, second = read_exact(2)
                opcode = first & 0x0F
                length = second & 0x7F
                if length == 126:
                    length = int.from_bytes(read_exact(2), "big")
                elif length == 127:
                    length = int.from_bytes(read_exact(8), "big")
                if length > 1_048_576:
                    self._ws_frame(8, b"message too large")
                    break
                mask = read_exact(4) if second & 0x80 else b""
                payload = read_exact(length)
                if mask:
                    payload = bytes(byte ^ mask[i % 4] for i, byte in enumerate(payload))
                if opcode == 8:
                    self._ws_frame(8, payload[:125])
                    break
                if opcode == 9:
                    self._ws_frame(10, payload)
        except (ConnectionError, EOFError, OSError):
            pass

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
        if path == "/ws":
            self._serve_websocket()
            return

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
            valid = (entered == PAIRING_KEY
                     and time.monotonic() < PAIRING_EXPIRES_AT)
            if not valid:
                self.send_json(401, {"ok": False, "error": "Invalid or expired key"})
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
    print("[Artifi] Pairing key is reusable and expires in 24 hours.")
    print("[Artifi] Chrome: menu > Install app / Add to Home screen")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        server.shutdown()


if __name__ == "__main__":
    main()
