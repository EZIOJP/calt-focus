"""Loopback backend exclusively for the owner's private Tailscale Serve listener."""
import io
import json
import os
import re
import threading
import time
import uuid
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

from _gw_pipe import gateway
from focus_phone_bridge import focus_now, goals_today

ROOT = Path(__file__).resolve().parents[2]
STATIC = Path(__file__).with_name("static_ipad")
CONFIG = Path(os.environ.get("LOCALAPPDATA", Path.home())) / "CALT" / "ipad.json"
ASSETS = {
    "/": ("index.html", "text/html; charset=utf-8"),
    "/pencil": ("index.html", "text/html; charset=utf-8"),
    "/app.css": ("app.css", "text/css"),
    "/app.js": ("app.js", "text/javascript"),
    "/canvas.js": ("canvas.js", "text/javascript"),
    "/freehand.js": ("freehand.js", "text/javascript"),
    "/icon.png": ("icon.png", "image/png"),
    "/app.webmanifest": ("app.webmanifest", "application/manifest+json"),
}
PAGE = re.compile(r"[0-9]{8}-[0-9]{6}-[a-f0-9]{12}\.png")
SAVE_LOCK = threading.Lock()


def save_page(folder, data):
    from PIL import Image
    with Image.open(io.BytesIO(data), formats=["PNG"]) as image:
        if image.width * image.height > 16_777_216:
            raise ValueError("Page too large")
        image.load()
        folder.mkdir(exist_ok=True, parents=True)
        name = datetime.now().strftime("%Y%m%d-%H%M%S-") + uuid.uuid4().hex[:12] + ".png"
        dest = folder / name
        temp = dest.with_suffix(".tmp")
        try:
            image.convert("RGBA").save(temp, "PNG")
            temp.replace(dest)
        finally:
            temp.unlink(missing_ok=True)
        return name


class Companion(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def send(self, status, body, mime="application/json"):
        if not isinstance(body, bytes):
            body = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'; object-src 'none'; base-uri 'none'")
        self.end_headers()
        self.wfile.write(body)

    def authorized(self):
        return (self.headers.get("Host") == self.server.host_name and
                self.headers.get_all("Tailscale-User-Login") == [self.server.login])

    def do_GET(self):
        if not self.authorized():
            return self.send(403, {})
        path = urlsplit(self.path).path
        folder = self.server.pages
        try:
            if path in ASSETS:
                file, mime = ASSETS[path]
                return self.send(200, (STATIC / file).read_bytes(), mime)
            if path == "/api/today":
                behavior = self.server.behavior
                now = focus_now(behavior)
                goals = goals_today(behavior)
                try:
                    reading = gateway("reading_goal.status").get("reading_goal")
                except Exception:
                    reading = None
                return self.send(200, dict(now=now, goals=goals, reading=reading, timestamp=int(time.time())))
            if path == "/api/pages":
                names = sorted((p.name for p in folder.glob("*.png") if PAGE.fullmatch(p.name)), reverse=True)
                return self.send(200, names[:50])
            if path.startswith("/api/pages/") and PAGE.fullmatch(path[11:]):
                return self.send(200, (folder / path[11:]).read_bytes(), "image/png")
        except FileNotFoundError:
            return self.send(404, {})
        except Exception:
            return self.send(503, {})
        self.send(404, {})

    def do_POST(self):
        if (not self.authorized() or self.headers.get("Origin") != "https://" + self.server.host_name
                or self.headers.get("X-CALT") != "ipad"):
            return self.send(403, {})
        if self.path in ("/api/start", "/api/stop"):
            try:
                result = gateway("reading_goal." + self.path[5:])
            except Exception:
                return self.send(503, {})
            return self.send(200 if result.get("ok") else 409, {"ok": bool(result.get("ok"))})
        if self.path != "/api/pages":
            return self.send(404, {})
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if not 0 < length <= 8_388_608 or self.headers.get_content_type() != "image/png":
                return self.send(400, {})
            self.connection.settimeout(20)
            data = self.rfile.read(length)
            if len(data) != length:
                return self.send(400, {})
            with SAVE_LOCK:
                name = save_page(self.server.pages, data)
            return self.send(201, {"name": name})
        except (ValueError, OSError):
            self.send(400, {})


def start_ipad(behavior):
    if not CONFIG.exists():
        return
    config = json.loads(CONFIG.read_text(encoding="utf-8-sig"))
    if not config.get("login") or not config.get("host"):
        raise ValueError("Missing Tailscale owner")
    server = ThreadingHTTPServer(("127.0.0.1", 18769), Companion)
    server.login = config["login"]
    server.host_name = config["host"]
    server.behavior = behavior
    server.pages = behavior.parent / "pencil"
    threading.Thread(target=server.serve_forever, daemon=True, name="ipad").start()
    return server


if __name__ == "__main__":
    if start_ipad(ROOT / "data/productivity/behavior"):
        threading.Event().wait()
