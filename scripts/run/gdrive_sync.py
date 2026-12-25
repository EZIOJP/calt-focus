"""CALT Focus Google Drive encrypted backup & bidirectional Break/Gaming rules sync.

Uses the EXACT same encryption envelope (`CALT-BK-1`: PBKDF2-HMAC-SHA256 120k iters +
AES-256-GCM + gzip) and Google Drive `appDataFolder` scope as the Android app
(`DriveBackup.kt`), so Windows and Android share the same private cloud backup and
keep Break & Gaming rules updated on both apps with the same backup passphrase.

Files stored in Google Drive `appDataFolder`:
  - `calt-focus-rules.enc`    Bidirectional Break & Gaming rules + today's plan blocks
                              + Android blocker profiles (merged last-write-wins).
  - `calt-focus-desktop.enc`  Windows full encrypted backup (safe mirrors + db_snapshot).
  - `calt-focus-backup.enc`   Android encrypted backup (written by phone; readable here).

Usage:
    python scripts/run/gdrive_sync.py --auth
    python scripts/run/gdrive_sync.py --passphrase <PASS> --save-passphrase --backup
    python scripts/run/gdrive_sync.py --sync-rules
    python scripts/run/gdrive_sync.py --set-break --work-min 45 --break-min 8
    python scripts/run/gdrive_sync.py --set-gaming --cap-min 45 --plan-first true --allow-blocks true
    python scripts/run/gdrive_sync.py --restore-phone
    python scripts/run/gdrive_sync.py --status
    python scripts/run/gdrive_sync.py --daemon
"""
from __future__ import annotations

import argparse
import base64
import ctypes
import ctypes.wintypes
import getpass
import gzip
import hashlib
import http.server
import json
import os
import secrets
import subprocess
import sys
import threading
import time
import urllib.parse
import webbrowser
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import requests
from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(Path(__file__).resolve().parent))
import focus_sync  # reuse safe allowlisted collector + secret redaction

BEHAVIOR = Path(os.environ.get("CALT_SYNC_BEHAVIOR") or REPO / "data" / "productivity" / "behavior")
TOKEN_PATH = BEHAVIOR / "gdrive_oauth_token.json"
DPAPI_PASS_PATH = BEHAVIOR / "gdrive_pass.dpapi"
RULES_META_PATH = BEHAVIOR / "gdrive_rules_meta.json"
STATUS_PATH = BEHAVIOR / "gdrive_sync_status.json"
LOG_PATH = BEHAVIOR / "gdrive_sync.log"
REMOTE_DIR = BEHAVIOR / "remote"
BREAK_CONFIG_PATH = BEHAVIOR / "break_reward_config.json"
GAME_SESSION_PATH = BEHAVIOR / "game_session.json"
PLAN_BLOCKS_PATH = BEHAVIOR / "plan_blocks.json"

OAUTH_CLIENT_CANDIDATES = [
    BEHAVIOR / "google_oauth_client.json",
    REPO.parent / "Cognitive-Aware Learning Tutor" / "data" / "google_oauth_client.json",
]

DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
FILE_RULES = "calt-focus-rules.enc"
FILE_DESKTOP = "calt-focus-desktop.enc"
FILE_PHONE = "calt-focus-backup.enc"

MAGIC = "CALT-BK-1"
ITERATIONS = 120_000

# Drive files are fixed-window snapshots so their size plateaus instead of growing forever.
DRIVE_SESSION_DAYS = 7          # tracked_sessions window in calt-focus-desktop.enc
DRIVE_SESSION_ROW_CAP = 3000    # hard row cap on that window
MAX_DESKTOP_BUNDLE_BYTES = 2_000_000  # warn (not fail) if the plain bundle exceeds this

DEFAULT_BREAK_RULES = {
    "work_minutes": 45,
    "break_minutes": 8,
    "max_incubations_per_hour": 1,
    "allow_snooze": False,
    "earn": {"bible_done": 15, "plan_confirm": 10, "daily_goal": 30},
    "daily_earn_cap": 60,
}

DEFAULT_GAMING_RULES = {
    "plan_first_required": True,
    "pre_study_game_cap_min": 45,
    "allow_gaming_blocks": True,
}


def log(msg: str) -> None:
    line = f"{datetime.now().isoformat(timespec='seconds')} {msg}"
    print(line, flush=True)
    try:
        if LOG_PATH.is_file() and LOG_PATH.stat().st_size > 512 * 1024:
            LOG_PATH.replace(LOG_PATH.with_suffix(".log.1"))
        with LOG_PATH.open("a", encoding="utf-8") as f:
            f.write(line + "\n")
    except OSError:
        pass


def atomic_write(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(path.name + ".tmp")
    tmp.write_bytes(data)
    os.replace(tmp, path)


def read_json(path: Path, default: Any) -> Any:
    try:
        return json.loads(path.read_text(encoding="utf-8-sig"))
    except (OSError, ValueError):
        return default


def now_ms() -> int:
    return int(time.time() * 1000)


# ---------------------------------------------------------------- CALT-BK-1 crypto (matches DriveBackup.kt)


def derive_key(passphrase: str, salt: bytes) -> bytes:
    return hashlib.pbkdf2_hmac("sha256", passphrase.encode("utf-8"), salt, ITERATIONS, dklen=32)


def seal(passphrase: str, plain_json: str) -> bytes:
    salt = secrets.token_bytes(16)
    iv = secrets.token_bytes(12)
    key = derive_key(passphrase, salt)
    gz = gzip.compress(plain_json.encode("utf-8"))
    ct = AESGCM(key).encrypt(iv, gz, None)
    env = {
        "v": MAGIC,
        "s": base64.b64encode(salt).decode("ascii"),
        "i": base64.b64encode(iv).decode("ascii"),
        "c": base64.b64encode(ct).decode("ascii"),
    }
    return json.dumps(env, separators=(",", ":")).encode("utf-8")


def open_envelope(passphrase: str, envelope_bytes: bytes) -> str | None:
    try:
        obj = json.loads(envelope_bytes.decode("utf-8"))
        if obj.get("v") != MAGIC:
            return None
        salt = base64.b64decode(obj["s"])
        iv = base64.b64decode(obj["i"])
        ct = base64.b64decode(obj["c"])
        key = derive_key(passphrase, salt)
        gz = AESGCM(key).decrypt(iv, ct, None)
        return gzip.decompress(gz).decode("utf-8")
    except (ValueError, KeyError, InvalidTag, OSError):
        return None


# ---------------------------------------------------------------- Windows DPAPI passphrase cache


class _DataBlob(ctypes.Structure):
    _fields_ = [("cbData", ctypes.wintypes.DWORD), ("pbData", ctypes.POINTER(ctypes.c_char))]


def dpapi_protect(text: str) -> bytes:
    if sys.platform != "win32":
        raise RuntimeError("DPAPI only supported on Windows")
    raw = text.encode("utf-8")
    buf = ctypes.create_string_buffer(raw, len(raw))
    blob_in = _DataBlob(len(raw), buf)
    blob_out = _DataBlob()
    if not ctypes.windll.crypt32.CryptProtectData(
        ctypes.byref(blob_in), "CALTFocusDrive", None, None, None, 0, ctypes.byref(blob_out)
    ):
        raise OSError("CryptProtectData failed")
    try:
        return ctypes.string_at(blob_out.pbData, blob_out.cbData)
    finally:
        ctypes.windll.kernel32.LocalFree(blob_out.pbData)


def dpapi_unprotect(blob: bytes) -> str | None:
    if sys.platform != "win32":
        return None
    buf = ctypes.create_string_buffer(blob, len(blob))
    blob_in = _DataBlob(len(blob), buf)
    blob_out = _DataBlob()
    if not ctypes.windll.crypt32.CryptUnprotectData(
        ctypes.byref(blob_in), None, None, None, None, 0, ctypes.byref(blob_out)
    ):
        return None
    try:
        return ctypes.string_at(blob_out.pbData, blob_out.cbData).decode("utf-8")
    finally:
        ctypes.windll.kernel32.LocalFree(blob_out.pbData)


def save_passphrase(passphrase: str) -> None:
    atomic_write(DPAPI_PASS_PATH, dpapi_protect(passphrase))


def load_passphrase(cli_pass: str | None) -> str | None:
    if cli_pass:
        return cli_pass
    env_pass = os.environ.get("CALT_DRIVE_PASSPHRASE")
    if env_pass:
        return env_pass
    if DPAPI_PASS_PATH.is_file():
        return dpapi_unprotect(DPAPI_PASS_PATH.read_bytes())
    return None


# ---------------------------------------------------------------- Google OAuth2 (loopback)


def load_oauth_client() -> tuple[str, str]:
    for p in OAUTH_CLIENT_CANDIDATES:
        if p.is_file():
            d = read_json(p, {})
            sub = d.get("installed") or d.get("web") or d
            cid = str(sub.get("client_id") or "").strip()
            csec = str(sub.get("client_secret") or "").strip()
            if cid and csec:
                return cid, csec
    raise FileNotFoundError(
        "No google_oauth_client.json found in behavior/ or Study data/. "
        "Place your Desktop OAuth client JSON at data/productivity/behavior/google_oauth_client.json."
    )


def run_oauth_login() -> dict[str, Any]:
    client_id, client_secret = load_oauth_client()
    state = secrets.token_urlsafe(16)
    result: dict[str, Any] = {}
    done = threading.Event()

    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self) -> None:
            parsed = urllib.parse.urlparse(self.path)
            qs = urllib.parse.parse_qs(parsed.query)
            if parsed.path != "/callback":
                self.send_response(404)
                self.end_headers()
                return
            if qs.get("state", [""])[0] != state:
                result["error"] = "state_mismatch"
            elif "error" in qs:
                result["error"] = qs["error"][0]
            elif "code" in qs:
                result["code"] = qs["code"][0]
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.end_headers()
            body = (
                "<h2>CALT Focus Google Drive connected!</h2><p>You can close this tab.</p>"
                if "code" in result
                else f"<h2>Authorization failed: {result.get('error', 'unknown')}</h2>"
            )
            self.wfile.write(body.encode("utf-8"))
            done.set()

        def log_message(self, format: str, *args: Any) -> None:
            return

    server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
    port = server.server_address[1]
    redirect_uri = f"http://127.0.0.1:{port}/callback"
    t = threading.Thread(target=server.serve_forever, daemon=True)
    t.start()

    params = {
        "client_id": client_id,
        "redirect_uri": redirect_uri,
        "response_type": "code",
        "scope": DRIVE_SCOPE,
        "access_type": "offline",
        "prompt": "consent",
        "state": state,
    }
    auth_url = "https://accounts.google.com/o/oauth2/v2/auth?" + urllib.parse.urlencode(params)
    print(f"Opening browser for Google Drive authorization...\n{auth_url}", flush=True)
    webbrowser.open(auth_url)

    done.wait(timeout=180)
    server.shutdown()
    server.server_close()

    if "code" not in result:
        raise RuntimeError(f"OAuth failed or timed out: {result.get('error', 'timeout')}")

    resp = requests.post(
        "https://oauth2.googleapis.com/token",
        data={
            "code": result["code"],
            "client_id": client_id,
            "client_secret": client_secret,
            "redirect_uri": redirect_uri,
            "grant_type": "authorization_code",
        },
        timeout=20,
    )
    if resp.status_code != 200:
        raise RuntimeError(f"Token exchange failed ({resp.status_code}): {resp.text[:200]}")
    tok = resp.json()
    tok["expires_at"] = int(time.time()) + int(tok.get("expires_in", 3600)) - 60
    tok["updated_at"] = datetime.now(timezone.utc).isoformat(timespec="seconds")
    atomic_write(TOKEN_PATH, json.dumps(tok, indent=2).encode("utf-8"))
    return tok


def get_access_token() -> str:
    tok = read_json(TOKEN_PATH, None)
    if not isinstance(tok, dict) or not tok.get("refresh_token"):
        raise RuntimeError("Not authorized with Google Drive yet. Run: python scripts/run/gdrive_sync.py --auth")
    if tok.get("access_token") and int(tok.get("expires_at", 0)) > int(time.time()):
        return str(tok["access_token"])

    client_id, client_secret = load_oauth_client()
    resp = requests.post(
        "https://oauth2.googleapis.com/token",
        data={
            "client_id": client_id,
            "client_secret": client_secret,
            "refresh_token": tok["refresh_token"],
            "grant_type": "refresh_token",
        },
        timeout=20,
    )
    if resp.status_code != 200:
        raise RuntimeError(f"Token refresh failed ({resp.status_code}): {resp.text[:200]}")
    fresh = resp.json()
    tok["access_token"] = fresh["access_token"]
    tok["expires_at"] = int(time.time()) + int(fresh.get("expires_in", 3600)) - 60
    tok["updated_at"] = datetime.now(timezone.utc).isoformat(timespec="seconds")
    atomic_write(TOKEN_PATH, json.dumps(tok, indent=2).encode("utf-8"))
    return str(tok["access_token"])


# ---------------------------------------------------------------- Google Drive REST v3 (appDataFolder)


def drive_list_files(token: str) -> list[dict[str, Any]]:
    resp = requests.get(
        "https://www.googleapis.com/drive/v3/files",
        params={"spaces": "appDataFolder", "fields": "files(id,name,modifiedTime,size)", "pageSize": 50},
        headers={"Authorization": f"Bearer {token}"},
        timeout=20,
    )
    if resp.status_code not in (200, 201):
        raise RuntimeError(f"Drive list failed ({resp.status_code}): {resp.text[:200]}")
    return list(resp.json().get("files") or [])


def drive_find_file_id(token: str, filename: str) -> str | None:
    q = f"name='{filename}' and trashed=false"
    resp = requests.get(
        "https://www.googleapis.com/drive/v3/files",
        params={"spaces": "appDataFolder", "fields": "files(id,modifiedTime)", "q": q},
        headers={"Authorization": f"Bearer {token}"},
        timeout=20,
    )
    if resp.status_code != 200:
        return None
    files = resp.json().get("files") or []
    return str(files[0]["id"]) if files and files[0].get("id") else None


def drive_download(token: str, filename: str) -> bytes | None:
    fid = drive_find_file_id(token, filename)
    if not fid:
        return None
    resp = requests.get(
        f"https://www.googleapis.com/drive/v3/files/{fid}",
        params={"alt": "media"},
        headers={"Authorization": f"Bearer {token}"},
        timeout=30,
    )
    if resp.status_code != 200:
        raise RuntimeError(f"Drive download {filename} failed ({resp.status_code})")
    return resp.content


def drive_upload(token: str, filename: str, payload: bytes) -> str:
    existing_id = drive_find_file_id(token, filename)
    if existing_id:
        resp = requests.patch(
            f"https://www.googleapis.com/upload/drive/v3/files/{existing_id}",
            params={"uploadType": "media"},
            headers={"Authorization": f"Bearer {token}", "Content-Type": "application/json"},
            data=payload,
            timeout=30,
        )
    else:
        boundary = f"calt_bk_{now_ms()}"
        meta = json.dumps({"name": filename, "parents": ["appDataFolder"]})
        body = (
            f"--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{meta}\r\n"
            f"--{boundary}\r\nContent-Type: application/json\r\n\r\n"
        ).encode("utf-8") + payload + f"\r\n--{boundary}--\r\n".encode("utf-8")
        resp = requests.post(
            "https://www.googleapis.com/upload/drive/v3/files",
            params={"uploadType": "multipart"},
            headers={
                "Authorization": f"Bearer {token}",
                "Content-Type": f"multipart/related; boundary={boundary}",
            },
            data=body,
            timeout=30,
        )
    if resp.status_code not in (200, 201):
        raise RuntimeError(f"Drive upload {filename} failed ({resp.status_code}): {resp.text[:200]}")
    return str(resp.json().get("id") or existing_id or "")


# ---------------------------------------------------------------- Break & Gaming rules (local <-> Drive)


def send_enforcer_cmd(op: str, payload: dict[str, Any]) -> dict[str, Any]:
    ps = REPO / "scripts" / "run" / "gateway_cmd.ps1"
    if not ps.is_file():
        return {"ok": False, "error": "gateway_cmd.ps1 missing"}
    try:
        proc = subprocess.run(
            [
                "powershell",
                "-NoProfile",
                "-ExecutionPolicy",
                "Bypass",
                "-File",
                str(ps),
                "-Op",
                op,
                "-PayloadJson",
                json.dumps(payload),
            ],
            capture_output=True,
            text=True,
            timeout=10,
        )
        out = (proc.stdout or "").strip()
        return json.loads(out) if out.startswith("{") else {"ok": proc.returncode == 0, "raw": out}
    except Exception as exc:
        return {"ok": False, "error": str(exc)}


def load_local_rules() -> dict[str, Any]:
    meta = read_json(RULES_META_PATH, {})
    if not isinstance(meta, dict):
        meta = {}

    # 1. Break rules
    br = dict(DEFAULT_BREAK_RULES)
    raw_br = read_json(BREAK_CONFIG_PATH, {})
    if isinstance(raw_br, dict):
        br.update(raw_br)
    br_mtime = int(BREAK_CONFIG_PATH.stat().st_mtime * 1000) if BREAK_CONFIG_PATH.is_file() else 0
    br["updated_at_ms"] = max(int(meta.get("break_updated_at_ms") or 0), br_mtime)

    # 2. Gaming rules + today's live state
    today = datetime.now().strftime("%Y-%m-%d")
    gs = read_json(GAME_SESSION_PATH, {})
    if not isinstance(gs, dict):
        gs = {}
    gr = {
        "updated_at_ms": int(meta.get("gaming_updated_at_ms") or 0),
        "plan_first_required": bool(meta.get("plan_first_required", True)),
        "pre_study_game_cap_min": int(gs.get("pre_study_game_cap_min", meta.get("pre_study_game_cap_min", 45))),
        "allow_gaming_blocks": bool(meta.get("allow_gaming_blocks", True)),
        "date": today,
        "plan_confirmed_today": bool(gs.get("plan_confirmed_today", False)),
        "pre_study_game_used_min": int(gs.get("pre_study_game_used_min", 0)),
        "game_session_active": bool(gs.get("active", False)),
        "game_session_until": gs.get("until"),
    }

    # 3. Today's plan blocks (compact format matching AppBlocker.kt offline_blocks)
    pb_raw = read_json(PLAN_BLOCKS_PATH, {})
    blocks_out: list[dict[str, Any]] = []
    src_blocks = pb_raw.get("blocks") if isinstance(pb_raw, dict) else (pb_raw if isinstance(pb_raw, list) else [])
    for b in src_blocks or []:
        if not isinstance(b, dict):
            continue
        b_date = str(b.get("date") or b.get("day") or "")
        if b_date and b_date != today:
            continue
        title = str(b.get("title") or "")
        tag = str(b.get("tag") or b.get("category") or "")
        s_min = b.get("start_minutes")
        e_min = b.get("end_minutes")
        if s_min is None and isinstance(b.get("start"), str) and ":" in b["start"]:
            hh, mm = b["start"].split(":")[:2]
            s_min = int(hh) * 60 + int(mm)
        if e_min is None and isinstance(b.get("end"), str) and ":" in b["end"]:
            hh, mm = b["end"].split(":")[:2]
            e_min = int(hh) * 60 + int(mm)
        if isinstance(s_min, int) and isinstance(e_min, int):
            blocks_out.append({"title": title, "start": s_min, "end": e_min, "tag": tag})
    pb_mtime = int(PLAN_BLOCKS_PATH.stat().st_mtime * 1000) if PLAN_BLOCKS_PATH.is_file() else 0
    plan_sec = {
        "updated_at_ms": max(int(meta.get("plan_updated_at_ms") or 0), pb_mtime),
        "date": today,
        "blocks": blocks_out[:24],
    }

    return {
        "schema": 1,
        "updated_at_ms": now_ms(),
        "updated_by": "desktop",
        "break_rules": br,
        "gaming_rules": gr,
        "plan_blocks": plan_sec,
        "android_blocker": meta.get("android_blocker"),
    }


def merge_rules(local: dict[str, Any], remote: dict[str, Any] | None) -> tuple[dict[str, Any], dict[str, bool]]:
    if not isinstance(remote, dict):
        return local, {"break_from_remote": False, "gaming_from_remote": False}

    merged = dict(local)
    changed = {"break_from_remote": False, "gaming_from_remote": False}

    # 1. break_rules: newer updated_at_ms wins
    l_br = local.get("break_rules") or {}
    r_br = remote.get("break_rules") or {}
    if isinstance(r_br, dict) and int(r_br.get("updated_at_ms") or 0) > int(l_br.get("updated_at_ms") or 0):
        merged["break_rules"] = r_br
        changed["break_from_remote"] = True

    # 2. gaming_rules: newer policy wins; same-day usage takes max & plan_confirmed takes OR
    l_gr = dict(local.get("gaming_rules") or {})
    r_gr = remote.get("gaming_rules") or {}
    if isinstance(r_gr, dict):
        if int(r_gr.get("updated_at_ms") or 0) > int(l_gr.get("updated_at_ms") or 0):
            for k in ("plan_first_required", "pre_study_game_cap_min", "allow_gaming_blocks", "updated_at_ms"):
                if k in r_gr:
                    l_gr[k] = r_gr[k]
            changed["gaming_from_remote"] = True
        if r_gr.get("date") and r_gr.get("date") == l_gr.get("date"):
            if bool(r_gr.get("plan_confirmed_today")) and not bool(l_gr.get("plan_confirmed_today")):
                l_gr["plan_confirmed_today"] = True
            r_used = int(r_gr.get("pre_study_game_used_min") or 0)
            if r_used > int(l_gr.get("pre_study_game_used_min") or 0):
                l_gr["pre_study_game_used_min"] = r_used
                changed["gaming_from_remote"] = True
    merged["gaming_rules"] = l_gr

    # 3. plan_blocks: newer for today wins
    l_pb = local.get("plan_blocks") or {}
    r_pb = remote.get("plan_blocks") or {}
    if (
        isinstance(r_pb, dict)
        and r_pb.get("date") == l_pb.get("date")
        and int(r_pb.get("updated_at_ms") or 0) > int(l_pb.get("updated_at_ms") or 0)
        and r_pb.get("blocks")
    ):
        merged["plan_blocks"] = r_pb

    # 4. android_blocker: keep newer
    l_ab = local.get("android_blocker")
    r_ab = remote.get("android_blocker")
    if isinstance(r_ab, dict):
        if not isinstance(l_ab, dict) or int(r_ab.get("updated_at_ms") or 0) >= int(l_ab.get("updated_at_ms") or 0):
            merged["android_blocker"] = r_ab

    merged["updated_at_ms"] = now_ms()
    merged["updated_by"] = "desktop"
    return merged, changed


def apply_merged_rules_locally(merged: dict[str, Any], changed: dict[str, bool]) -> dict[str, Any]:
    enforcer_res: dict[str, Any] = {}
    br = merged.get("break_rules") or {}
    gr = merged.get("gaming_rules") or {}

    if changed.get("break_from_remote"):
        clean_br = {k: v for k, v in br.items() if k != "updated_at_ms"}
        atomic_write(BREAK_CONFIG_PATH, json.dumps(clean_br, indent=2).encode("utf-8"))
        log(f"applied remote break_rules: work={clean_br.get('work_minutes')}m break={clean_br.get('break_minutes')}m")

    if changed.get("gaming_from_remote"):
        enforcer_res = send_enforcer_cmd(
            "game.rules.sync",
            {
                "pre_study_game_cap_min": int(gr.get("pre_study_game_cap_min", 45)),
                "date": str(gr.get("date") or datetime.now().strftime("%Y-%m-%d")),
                "pre_study_game_used_min": int(gr.get("pre_study_game_used_min", 0)),
            },
        )
        log(f"applied remote gaming_rules via enforcer: {enforcer_res}")

    meta = {
        "break_updated_at_ms": int(br.get("updated_at_ms") or 0),
        "gaming_updated_at_ms": int(gr.get("updated_at_ms") or 0),
        "plan_updated_at_ms": int((merged.get("plan_blocks") or {}).get("updated_at_ms") or 0),
        "plan_first_required": bool(gr.get("plan_first_required", True)),
        "pre_study_game_cap_min": int(gr.get("pre_study_game_cap_min", 45)),
        "allow_gaming_blocks": bool(gr.get("allow_gaming_blocks", True)),
        "android_blocker": merged.get("android_blocker"),
    }
    atomic_write(RULES_META_PATH, json.dumps(meta, indent=2).encode("utf-8"))
    return enforcer_res


# ---------------------------------------------------------------- Operations


def sync_rules(token: str, passphrase: str) -> dict[str, Any]:
    remote_raw = drive_download(token, FILE_RULES)
    remote_obj = None
    if remote_raw is not None:
        plain = open_envelope(passphrase, remote_raw)
        if plain is None:
            raise ValueError("Wrong backup passphrase for calt-focus-rules.enc on Google Drive.")
        remote_obj = json.loads(plain)

    local_obj = load_local_rules()
    merged, changed = merge_rules(local_obj, remote_obj)
    enforcer_res = apply_merged_rules_locally(merged, changed)

    payload = seal(passphrase, json.dumps(merged, separators=(",", ":"), ensure_ascii=False))
    drive_upload(token, FILE_RULES, payload)
    return {
        "ok": True,
        "rules_bytes": len(payload),
        "break_from_remote": changed["break_from_remote"],
        "gaming_from_remote": changed["gaming_from_remote"],
        "break_rules": merged["break_rules"],
        "gaming_rules": merged["gaming_rules"],
        "enforcer": enforcer_res,
    }


# ---------------------------------------------------------------- Local store (PC hub, no cloud)
# The phone uploads its encrypted envelopes to the hub (POST/PUT /api/backup/file over Tailscale
# or Wi-Fi). They land here; the same CALT-BK-1 merge/apply code runs against these files.

LOCAL_BACKUP_DIR = BEHAVIOR / "backup"


def local_get(name: str) -> bytes | None:
    path = LOCAL_BACKUP_DIR / name
    return path.read_bytes() if path.is_file() else None


def local_put(name: str, payload: bytes) -> None:
    atomic_write(LOCAL_BACKUP_DIR / name, payload)


def sync_rules_local(passphrase: str) -> dict[str, Any]:
    """Same merge as sync_rules(), but the shared envelope is the local file the phone uploaded."""
    remote_raw = local_get(FILE_RULES)
    remote_obj = None
    if remote_raw is not None:
        plain = open_envelope(passphrase, remote_raw)
        if plain is None:
            raise ValueError("Wrong backup passphrase for the phone's rules file.")
        remote_obj = json.loads(plain)

    local_obj = load_local_rules()
    merged, changed = merge_rules(local_obj, remote_obj)
    enforcer_res = apply_merged_rules_locally(merged, changed)

    payload = seal(passphrase, json.dumps(merged, separators=(",", ":"), ensure_ascii=False))
    local_put(FILE_RULES, payload)
    log(f"local rules sync: break_from_remote={changed['break_from_remote']} "
        f"gaming_from_remote={changed['gaming_from_remote']} bytes={len(payload)}")
    return {
        "ok": True,
        "rules_bytes": len(payload),
        "break_from_remote": changed["break_from_remote"],
        "gaming_from_remote": changed["gaming_from_remote"],
        "enforcer": enforcer_res,
    }


def restore_phone_local(passphrase: str) -> dict[str, Any]:
    """Decrypt the phone's backup from the local store and refresh the PC Spend mirror."""
    raw = local_get(FILE_PHONE)
    if raw is None:
        return {"ok": False, "error": "no phone backup stored yet"}
    plain = open_envelope(passphrase, raw)
    if plain is None:
        return {"ok": False, "error": "wrong passphrase or corrupted phone backup"}
    obj = json.loads(plain)
    summary = write_phone_summary_mirror(obj)
    log(f"local phone backup: events={summary['total_events']} month_spend={summary['month_spend_inr']}")
    return {"ok": True, "events": summary["total_events"], "month_spend_inr": summary["month_spend_inr"]}


def write_phone_summary_mirror(obj: dict[str, Any]) -> dict[str, Any]:
    events = obj.get("events") if isinstance(obj.get("events"), list) else []
    budget = obj.get("budget") if isinstance(obj.get("budget"), dict) else {}
    now_dt = datetime.now()
    ym_prefix = now_dt.strftime("%Y-%m")
    month_total = 0.0
    by_cat: dict[str, float] = {}
    recent: list[dict[str, Any]] = []
    for e in sorted(events, key=lambda x: int(x.get("startTimeMillis") or 0), reverse=True):
        if not isinstance(e, dict):
            continue
        amt = e.get("amountInr")
        ts_ms = int(e.get("startTimeMillis") or 0)
        dt_str = (
            datetime.fromtimestamp(ts_ms / 1000.0).isoformat(timespec="seconds")
            if ts_ms > 0
            else ""
        )
        cat = str(e.get("category") or "OTHER")
        if isinstance(amt, (int, float)) and amt > 0 and dt_str.startswith(ym_prefix):
            month_total += float(amt)
            by_cat[cat] = round(by_cat.get(cat, 0.0) + float(amt), 2)
        if len(recent) < 150:
            recent.append(
                {
                    "id": e.get("id"),
                    "category": cat,
                    "title": e.get("title") or "Event",
                    "amount_inr": float(amt) if isinstance(amt, (int, float)) else None,
                    "time": dt_str,
                    "start_ms": ts_ms,
                    "source": e.get("source") or "MANUAL",
                }
            )
    todos_raw = obj.get("todos")
    todos_list = []
    if isinstance(todos_raw, str):
        try:
            parsed = json.loads(todos_raw)
            if isinstance(parsed, list):
                todos_list = parsed
        except ValueError:
            pass
    elif isinstance(todos_raw, list):
        todos_list = todos_raw

    summary = {
        "synced_at": datetime.now().isoformat(timespec="seconds"),
        "backup_created_at_ms": obj.get("created_at"),
        "month": ym_prefix,
        "month_spend_inr": round(month_total, 2),
        "budget": budget,
        "by_category_inr": by_cat,
        "total_events": len(events),
        "recent_events": recent,
        "journal": str(obj.get("journal") or ""),
        "todos": todos_list[:50],
        "bible": obj.get("bible") if isinstance(obj.get("bible"), dict) else {},
    }
    atomic_write(BEHAVIOR / "phone_drive_summary.json", json.dumps(summary, indent=2, ensure_ascii=False).encode("utf-8"))
    return summary


def restore_phone_backup(token: str, passphrase: str) -> dict[str, Any]:
    raw = drive_download(token, FILE_PHONE)
    if raw is None:
        return {"ok": False, "error": f"No {FILE_PHONE} found in Google Drive appDataFolder yet."}
    plain = open_envelope(passphrase, raw)
    if plain is None:
        return {"ok": False, "error": "Wrong passphrase or corrupted Android backup."}
    out_path = REMOTE_DIR / "android_drive_backup.json"
    atomic_write(out_path, plain.encode("utf-8"))
    obj = json.loads(plain)
    summary = write_phone_summary_mirror(obj)
    return {
        "ok": True,
        "saved_to": str(out_path),
        "events": summary["total_events"],
        "month_spend_inr": summary["month_spend_inr"],
        "created_at": obj.get("created_at"),
    }


def backup_desktop(token: str, passphrase: str) -> dict[str, Any]:
    # Bounded rolling window so calt-focus-desktop.enc stays a steady size (live data
    # is served by the PC/phone hub, not Drive). Matches the 7-day Drive design.
    focus_sync.SESSION_DAYS = DRIVE_SESSION_DAYS
    focus_sync.SESSION_ROW_CAP = DRIVE_SESSION_ROW_CAP
    files_map = focus_sync.collect()
    bundle = {
        "schema": 1,
        "source": "calt-focus-desktop",
        "created_at_ms": now_ms(),
        "files": {name: raw.decode("utf-8", errors="replace") for name, raw in files_map.items()},
    }
    plain_json = json.dumps(bundle, separators=(",", ":"), ensure_ascii=False)
    over_budget = len(plain_json) > MAX_DESKTOP_BUNDLE_BYTES
    if over_budget:
        log(f"desktop bundle {len(plain_json)}B exceeds budget {MAX_DESKTOP_BUNDLE_BYTES}B; "
            "trim DRIVE_SESSION_DAYS / DRIVE_SESSION_ROW_CAP")
    payload = seal(passphrase, plain_json)
    drive_upload(token, FILE_DESKTOP, payload)
    rules_res = sync_rules(token, passphrase)
    phone_res = restore_phone_backup(token, passphrase)
    status = {
        "ok": True,
        "updated_at": datetime.now().isoformat(timespec="seconds"),
        "desktop_backup_bytes": len(payload),
        "desktop_bundle_over_budget": over_budget,
        "desktop_files": len(files_map),
        "rules_bytes": rules_res["rules_bytes"],
        "break_from_remote": rules_res["break_from_remote"],
        "gaming_from_remote": rules_res["gaming_from_remote"],
        "phone_synced": bool(phone_res.get("ok")),
        "phone_events": int(phone_res.get("events") or 0),
        "phone_month_spend_inr": phone_res.get("month_spend_inr"),
    }
    atomic_write(STATUS_PATH, json.dumps(status, indent=2).encode("utf-8"))
    return status


def main() -> int:
    ap = argparse.ArgumentParser(description="CALT Focus Google Drive backup & Break/Gaming rules sync")
    ap.add_argument("--auth", action="store_true", help="Sign into Google Drive (appDataFolder)")
    ap.add_argument("--passphrase", help="Backup passphrase (same as Android DriveBackup)")
    ap.add_argument("--save-passphrase", action="store_true", help="Cache passphrase locally via Windows DPAPI")
    ap.add_argument("--backup", action="store_true", help="Upload desktop backup + sync Break/Gaming rules")
    ap.add_argument("--sync-rules", action="store_true", help="Bidirectionally sync Break/Gaming rules only")
    ap.add_argument("--restore-phone", action="store_true", help="Pull & decrypt Android calt-focus-backup.enc")
    ap.add_argument("--set-break", action="store_true", help="Update local break rules (and sync if authorized)")
    ap.add_argument("--work-min", type=int)
    ap.add_argument("--break-min", type=int)
    ap.add_argument("--daily-earn-cap", type=int)
    ap.add_argument("--allow-snooze", choices=["true", "false"])
    ap.add_argument("--set-gaming", action="store_true", help="Update local gaming rules (and sync if authorized)")
    ap.add_argument("--cap-min", type=int, help="Pre-study gaming cap in minutes (0..90)")
    ap.add_argument("--plan-first", choices=["true", "false"])
    ap.add_argument("--allow-blocks", choices=["true", "false"])
    ap.add_argument("--local-sync", action="store_true",
                    help="Merge rules + refresh Spend mirror from the phone's files on this PC (no Google)")
    ap.add_argument("--status", action="store_true")
    ap.add_argument("--daemon", action="store_true", help="Sync every 10 minutes")
    args = ap.parse_args()

    if args.save_passphrase:
        pw = args.passphrase or getpass.getpass("Backup passphrase (min 6 chars): ")
        if len(pw) < 6:
            print("Passphrase must be at least 6 characters.", file=sys.stderr)
            return 2
        save_passphrase(pw)
        print("Passphrase saved securely via Windows DPAPI.")
        if not (args.auth or args.backup or args.sync_rules or args.restore_phone or args.local_sync
                or args.daemon or args.status or args.set_break or args.set_gaming):
            return 0

    if args.auth:
        run_oauth_login()
        print("Google Drive authorized (drive.appdata).")
        if not (args.backup or args.sync_rules or args.restore_phone):
            return 0

    if args.set_break:
        br = dict(DEFAULT_BREAK_RULES)
        cur = read_json(BREAK_CONFIG_PATH, {})
        if isinstance(cur, dict):
            br.update(cur)
        if args.work_min is not None:
            br["work_minutes"] = max(10, min(120, args.work_min))
        if args.break_min is not None:
            br["break_minutes"] = max(2, min(45, args.break_min))
        if args.daily_earn_cap is not None:
            br["daily_earn_cap"] = max(0, min(240, args.daily_earn_cap))
        if args.allow_snooze is not None:
            br["allow_snooze"] = args.allow_snooze == "true"
        atomic_write(BREAK_CONFIG_PATH, json.dumps(br, indent=2).encode("utf-8"))
        meta = read_json(RULES_META_PATH, {})
        meta["break_updated_at_ms"] = now_ms()
        atomic_write(RULES_META_PATH, json.dumps(meta, indent=2).encode("utf-8"))
        print("Updated local break_reward_config.json:", json.dumps(br))

    if args.set_gaming:
        meta = read_json(RULES_META_PATH, {})
        if args.cap_min is not None:
            cap = max(0, min(90, args.cap_min))
            meta["pre_study_game_cap_min"] = cap
            res = send_enforcer_cmd("game.rules.sync", {"pre_study_game_cap_min": cap})
            print("Enforcer game.rules.sync:", json.dumps(res))
        if args.plan_first is not None:
            meta["plan_first_required"] = args.plan_first == "true"
        if args.allow_blocks is not None:
            meta["allow_gaming_blocks"] = args.allow_blocks == "true"
        meta["gaming_updated_at_ms"] = now_ms()
        atomic_write(RULES_META_PATH, json.dumps(meta, indent=2).encode("utf-8"))
        print("Updated local gaming rules.")

    if args.local_sync:
        pw = load_passphrase(args.passphrase)
        if not pw or len(pw) < 6:
            print("Passphrase required (min 6 chars). Use --save-passphrase first.", file=sys.stderr)
            return 2
        out = {"rules": None, "phone": None}
        if local_get(FILE_RULES) is not None:
            out["rules"] = sync_rules_local(pw)
        out["phone"] = restore_phone_local(pw)
        print(json.dumps(out, indent=2, default=str))
        return 0

    if args.status:
        authorized = TOKEN_PATH.is_file()
        files = []
        if authorized:
            try:
                files = drive_list_files(get_access_token())
            except Exception as exc:
                files = [{"error": str(exc)}]
        print(
            json.dumps(
                {
                    "authorized": authorized,
                    "passphrase_cached": DPAPI_PASS_PATH.is_file(),
                    "last_status": read_json(STATUS_PATH, {}),
                    "drive_files": files,
                    "local_rules": load_local_rules(),
                },
                indent=2,
            )
        )
        return 0

    if args.backup or args.sync_rules or args.restore_phone or args.daemon or args.set_break or args.set_gaming:
        if (args.set_break or args.set_gaming) and not (args.backup or args.sync_rules):
            if not TOKEN_PATH.is_file() or not load_passphrase(args.passphrase):
                return 0
            args.sync_rules = True

        pw = load_passphrase(args.passphrase)
        if not pw or len(pw) < 6:
            print("Passphrase required (min 6 chars). Pass --passphrase <PW> or --save-passphrase.", file=sys.stderr)
            return 2

        if args.daemon:
            if sys.platform == "win32":
                ctypes.windll.kernel32.CreateMutexW(None, False, "Local\\CALT_GDriveSync")
                if ctypes.windll.kernel32.GetLastError() == 183:
                    print("gdrive_sync daemon already running")
                    return 0
            log("gdrive_sync daemon started")
            while True:
                try:
                    tok = get_access_token()
                    st = backup_desktop(tok, pw)
                    log(f"gdrive backup ok: {st['desktop_backup_bytes']}B, rules={st['rules_bytes']}B")
                except Exception as exc:
                    log(f"gdrive daemon error: {exc}")
                time.sleep(600)

        tok = get_access_token()
        if args.backup:
            print(json.dumps(backup_desktop(tok, pw), indent=2))
        elif args.sync_rules:
            print(json.dumps(sync_rules(tok, pw), indent=2))
        if args.restore_phone:
            print(json.dumps(restore_phone_backup(tok, pw), indent=2))
        return 0

    ap.print_help()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
