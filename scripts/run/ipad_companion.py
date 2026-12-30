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
from urllib.parse import parse_qs, urlsplit

from _gw_pipe import gateway
from focus_phone_bridge import (
    analytics_today,
    bible_mark,
    bible_today,
    blocker_profiles_get,
    focus_now,
    goals_today,
    health_today,
    journal_save,
    journal_today,
    load_ipad_day,
    plan_calendar,
    save_ipad_day,
    spend_today,
)

ROOT = Path(__file__).resolve().parents[2]
STATIC = Path(__file__).with_name("static_ipad")
CONFIG = Path(os.environ.get("LOCALAPPDATA", Path.home())) / "CALT" / "ipad.json"
ASSETS = {
    "/": ("index.html", "text/html; charset=utf-8"),
    "/notes": ("index.html", "text/html; charset=utf-8"),
    "/pencil": ("index.html", "text/html; charset=utf-8"),
    "/sync": ("index.html", "text/html; charset=utf-8"),
    "/block": ("index.html", "text/html; charset=utf-8"),
    "/plan": ("index.html", "text/html; charset=utf-8"),
    "/more": ("index.html", "text/html; charset=utf-8"),
    "/analytics": ("index.html", "text/html; charset=utf-8"),
    "/bible": ("index.html", "text/html; charset=utf-8"),
    "/journal": ("index.html", "text/html; charset=utf-8"),
    "/health": ("index.html", "text/html; charset=utf-8"),
    "/spend": ("index.html", "text/html; charset=utf-8"),
    "/app.css": ("app.css", "text/css"),
    "/app.js": ("app.js", "text/javascript"),
    "/canvas.js": ("canvas.js", "text/javascript"),
    "/freehand.js": ("freehand.js", "text/javascript"),
    "/icon.png": ("icon.png", "image/png"),
    "/app.webmanifest": ("app.webmanifest", "application/manifest+json"),
}
PAGE = re.compile(r"[0-9]{8}-[0-9]{6}-[a-f0-9]{12}\.png")
SAVE_LOCK = threading.Lock()
NOTE_JSON_MAX = 16_000_000
TEXT_NOTE_EXTS = {"md", "markdown", "txt", "mmd", "mermaid"}


def notes_lib():
    import wearables_hub as hub
    return hub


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
                plan = plan_calendar(behavior, days=1)
                today_blocks = (plan.get("days") or [{}])[0].get("blocks") or []
                return self.send(
                    200,
                    dict(
                        now=now,
                        goals=goals,
                        reading=reading,
                        ipad=load_ipad_day(behavior),
                        plan=today_blocks,
                        bible=bible_today(behavior),
                        journal=journal_today(behavior),
                        timestamp=int(time.time()),
                    ),
                )
            if path == "/api/ipad/day":
                return self.send(200, {"ok": True, "ipad": load_ipad_day(self.server.behavior)})
            if path == "/api/focus":
                return self.send(200, focus_now(self.server.behavior))
            if path == "/api/plan":
                try:
                    days = int((parse_qs(urlsplit(self.path).query).get("days") or ["7"])[0])
                except ValueError:
                    days = 7
                return self.send(200, plan_calendar(self.server.behavior, days=days))
            if path == "/api/bible":
                return self.send(200, bible_today(self.server.behavior))
            if path == "/api/journal":
                return self.send(200, journal_today(self.server.behavior))
            if path == "/api/analytics":
                return self.send(200, analytics_today(self.server.behavior))
            if path == "/api/health":
                return self.send(200, health_today(self.server.behavior))
            if path == "/api/spend":
                return self.send(200, spend_today(self.server.behavior))
            if path == "/api/blocker":
                now = focus_now(self.server.behavior)
                profiles = blocker_profiles_get(self.server.behavior)
                profile = str(now.get("blocker_profile") or "focus")
                blocked = profile not in ("free",) and now.get("effective") not in ("free", "open")
                return self.send(
                    200,
                    {
                        "ok": True,
                        "blocked": blocked,
                        "profile": profile,
                        "effective": now.get("effective"),
                        "reason": now.get("reason"),
                        "packages": (profiles.get("profiles") or {}).get(profile) or [],
                        "enabled": bool(profiles.get("enabled", True)),
                    },
                )
            if path == "/api/pages":
                names = sorted((p.name for p in folder.glob("*.png") if PAGE.fullmatch(p.name)), reverse=True)
                return self.send(200, names[:50])
            if path.startswith("/api/pages/") and PAGE.fullmatch(path[11:]):
                return self.send(200, (folder / path[11:]).read_bytes(), "image/png")
            if path == "/api/notes/tree":
                hub = notes_lib()
                return self.send(200, {"ok": True, "files": hub.note_tree(), "dirs": hub.note_dirs()})
            if path == "/api/notes/file":
                rel = (parse_qs(urlsplit(self.path).query).get("path") or [""])[0]
                payload = notes_lib().note_file_payload(rel)
                if payload is None:
                    return self.send(404, {"ok": False, "detail": "note not found"})
                return self.send(200 if payload.get("ok", True) else 413, payload)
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
        path = urlsplit(self.path).path
        if path == "/api/ipad/day":
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if not 0 < length <= 200_000 or self.headers.get_content_type() != "application/json":
                    return self.send(400, {"ok": False, "detail": "invalid telemetry"})
                raw = self.rfile.read(length)
                body = json.loads(raw.decode("utf-8"))
                if not isinstance(body, dict):
                    return self.send(400, {"ok": False, "detail": "invalid telemetry"})
                return self.send(200, save_ipad_day(self.server.behavior, body))
            except (ValueError, OSError, json.JSONDecodeError, UnicodeDecodeError):
                return self.send(400, {"ok": False, "detail": "invalid telemetry"})
        if path == "/api/journal":
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if not 0 < length <= 20_000 or self.headers.get_content_type() != "application/json":
                    return self.send(400, {"ok": False, "detail": "invalid journal"})
                body = json.loads(self.rfile.read(length).decode("utf-8"))
                status, payload = journal_save(str(body.get("content") or body.get("journal") or ""))
                return self.send(status, payload)
            except (ValueError, OSError, json.JSONDecodeError, UnicodeDecodeError):
                return self.send(400, {"ok": False, "detail": "invalid journal"})
        if path == "/api/bible/done":
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if not 0 < length <= 4000 or self.headers.get_content_type() != "application/json":
                    return self.send(400, {"ok": False, "detail": "invalid bible request"})
                body = json.loads(self.rfile.read(length).decode("utf-8"))
                status, payload = bible_mark(str(body.get("slot") or ""), bool(body.get("done", True)))
                return self.send(status, payload)
            except (ValueError, OSError, json.JSONDecodeError, UnicodeDecodeError):
                return self.send(400, {"ok": False, "detail": "invalid bible request"})
        if path in ("/api/notes/file", "/api/notes/mkdir"):
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if not 0 < length <= NOTE_JSON_MAX or self.headers.get_content_type() != "application/json":
                    return self.send(400, {"ok": False, "detail": "invalid note request"})
                self.connection.settimeout(20)
                raw = self.rfile.read(length)
                if len(raw) != length:
                    return self.send(400, {"ok": False, "detail": "incomplete note request"})
                body = json.loads(raw.decode("utf-8"))
                if not isinstance(body, dict):
                    return self.send(400, {"ok": False, "detail": "invalid note request"})
                hub = notes_lib()
                if path == "/api/notes/mkdir":
                    payload = hub.note_mkdir(str(body.get("path") or "").strip())
                else:
                    rel = str(body.get("path") or "").strip()
                    ext = rel.rsplit(".", 1)[-1].lower() if "." in rel else ""
                    if ext not in TEXT_NOTE_EXTS:
                        return self.send(400, {"ok": False, "detail": "iPad can save markdown and text notes"})
                    text = body.get("text") if isinstance(body.get("text"), str) else None
                    payload = hub.note_write(rel, text=text)
                return self.send(200 if payload.get("ok") else 400, payload)
            except (ValueError, OSError, json.JSONDecodeError, UnicodeDecodeError):
                return self.send(400, {"ok": False, "detail": "invalid note request"})
        if path != "/api/pages":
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

    def do_DELETE(self):
        if (not self.authorized() or self.headers.get("Origin") != "https://" + self.server.host_name
                or self.headers.get("X-CALT") != "ipad"):
            return self.send(403, {})
        parsed = urlsplit(self.path)
        if parsed.path != "/api/notes/file":
            return self.send(404, {})
        rel = (parse_qs(parsed.query).get("path") or [""])[0]
        payload = notes_lib().note_delete(rel)
        self.send(200 if payload.get("ok") else 400, payload)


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
