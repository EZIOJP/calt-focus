"""CALT Focus cross-device sync (encrypted, folder-transport).

Goal: your Focus data is readable on every device you own, through any folder that a
cloud client already syncs (Google Drive for Desktop, OneDrive, Syncthing, Dropbox, a NAS).
No OAuth app, no server, no tokens held by the enforcer. Every file is AES-256-GCM
encrypted with a key that never leaves your devices.

Layout inside the sync root:

    <root>/CALTFocus/<device_id>/manifest.json   plain: device name, time, {file: hmac, size}
    <root>/CALTFocus/<device_id>/<name>.enc      nonce(12) + AES-GCM ciphertext of the file

Each device only ever WRITES its own <device_id> folder (no write conflicts, safe for any
file-sync client) and READS every other device's folder into
data/productivity/behavior/remote/<device_id>/ (decrypted, ready for UI / mobile).

What is synced: read mirrors (plan, journal, Bible, goals, rollups, health, body care,
timetable, site rules, classify rules, ...) plus `db_snapshot.json`, a read-only logical
dump of the SoT tables (planner, tasks, journal, Bible, roadmap, recent sessions).
Never synced: unlock passwords, API keys, tokens, TLS keys, Arm/SoftLand enforcement state.
Remote data is never written back into the local SoT; the enforcer stays the only writer.

Usage:
    python scripts/run/focus_sync.py --init --root "C:\\Users\\you\\OneDrive"
    python scripts/run/focus_sync.py --pairing-code        # show key to enter on device #2
    python scripts/run/focus_sync.py --pair <CODE>          # run on the other device
    python scripts/run/focus_sync.py --once | --daemon | --status | --disable
"""
from __future__ import annotations

import argparse
import base64
import hashlib
import hmac
import json
import os
import re
import secrets
import socket
import sqlite3
import sys
import time
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

REPO = Path(__file__).resolve().parents[2]
# CALT_SYNC_BEHAVIOR / CALT_SYNC_DB let a second "device" run on this PC (testing, VMs).
BEHAVIOR = Path(os.environ.get("CALT_SYNC_BEHAVIOR") or REPO / "data" / "productivity" / "behavior")
DB_PATH = Path(os.environ.get("CALT_SYNC_DB") or REPO / "data" / "productivity" / "productivity.db")
CONFIG_PATH = BEHAVIOR / "sync_config.json"
KEY_PATH = BEHAVIOR / "sync_key.txt"
STATUS_PATH = BEHAVIOR / "sync_status.json"
LOG_PATH = BEHAVIOR / "focus_sync.log"
REMOTE_DIR = BEHAVIOR / "remote"
APP_DIR_NAME = "CALTFocus"

# Mirrors that are safe + useful on other devices. Allowlist only.
SYNC_FILES = [
    "plan_blocks.json",
    "planner_apply_snapshot.json",
    "bible_devotion.json",
    "journal_log.json",
    "productivity_goals.json",
    "softland_site_rules.json",
    "classify_rules.json",
    "gate_schedules.json",
    "sleep_windows.json",
    "assistant_todos.json",
    "jp_roadmap.json",
    "day_rollup.json",
    "day_loop.json",
    "day_status.json",
    "day_activities.json",
    "life_today.json",
    "life_history_14.json",
    "wearable_day.json",
    "nutrition_today.json",
    "body_care.json",
    "smart_timetable.json",
    "break_reward_config.json",
    "away_log.json",
]
SYNC_DIRS = ["body_care_days", "phone_days"]  # *.json inside, last 30 files each

DB_TABLES = [
    "planner_blocks",
    "planner_routines",
    "productivity_planner_meta",
    "productivity_day_tasks",
    "productivity_journal",
    "productivity_bible_day",
    "productivity_bible_reader",
    "productivity_roadmap_state",
    "productivity_roadmap_attempts",
]
SESSION_DAYS = 30
SESSION_ROW_CAP = 30000

_SECRET_KEY_RE = re.compile(
    r"(password|passwd|passphrase|unlock_phrase|secret|token|api[_-]?key|private[_-]?key|bearer)", re.I
)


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


# ---------------------------------------------------------------- config / key


def load_config() -> dict[str, Any]:
    cfg = read_json(CONFIG_PATH, {})
    if not isinstance(cfg, dict):
        cfg = {}
    if not cfg.get("device_id"):
        cfg["device_id"] = uuid.uuid4().hex[:10]
    cfg.setdefault("device_name", socket.gethostname())
    cfg.setdefault("enabled", False)
    cfg.setdefault("sync_root", "")
    cfg.setdefault("interval_sec", 300)
    return cfg


def save_config(cfg: dict[str, Any]) -> None:
    atomic_write(CONFIG_PATH, json.dumps(cfg, indent=2).encode("utf-8"))


def load_key() -> bytes | None:
    try:
        raw = KEY_PATH.read_text(encoding="utf-8").strip()
        key = base64.urlsafe_b64decode(raw + "=" * (-len(raw) % 4))
        return key if len(key) == 32 else None
    except (OSError, ValueError):
        return None


def ensure_key() -> bytes:
    key = load_key()
    if key:
        return key
    key = secrets.token_bytes(32)
    atomic_write(KEY_PATH, base64.urlsafe_b64encode(key).rstrip(b"="))
    return key


def pairing_code(key: bytes) -> str:
    b32 = base64.b32encode(key).decode().rstrip("=")
    return "-".join(b32[i : i + 4] for i in range(0, len(b32), 4))


def parse_pairing_code(code: str) -> bytes:
    b32 = re.sub(r"[^A-Za-z2-7]", "", code).upper()
    b32 += "=" * (-len(b32) % 8)
    key = base64.b32decode(b32)
    if len(key) != 32:
        raise ValueError("pairing code must decode to 32 bytes")
    return key


def detect_roots() -> list[tuple[str, Path]]:
    home = Path.home()
    cands = [
        ("Google Drive", Path("G:/My Drive")),
        ("Google Drive", home / "Google Drive"),
        ("Google Drive", home / "My Drive"),
        ("OneDrive", home / "OneDrive"),
        ("Dropbox", home / "Dropbox"),
    ]
    return [(n, p) for n, p in cands if p.is_dir()]


# ---------------------------------------------------------------- crypto


def encrypt(key: bytes, plain: bytes, aad: bytes) -> bytes:
    nonce = secrets.token_bytes(12)
    return nonce + AESGCM(key).encrypt(nonce, plain, aad)


def decrypt(key: bytes, blob: bytes, aad: bytes) -> bytes:
    return AESGCM(key).decrypt(blob[:12], blob[12:], aad)


def fingerprint(key: bytes, plain: bytes) -> str:
    return hmac.new(key, plain, hashlib.sha256).hexdigest()


# ---------------------------------------------------------------- collect


def redact(obj: Any) -> Any:
    if isinstance(obj, dict):
        return {k: ("<redacted>" if _SECRET_KEY_RE.search(str(k)) and isinstance(v, str) and v else redact(v))
                for k, v in obj.items()}
    if isinstance(obj, list):
        return [redact(v) for v in obj]
    return obj


def read_redacted(path: Path) -> bytes | None:
    try:
        raw = path.read_bytes()
    except OSError:
        return None
    if path.suffix.lower() != ".json":
        return raw
    try:  # utf-8-sig: PowerShell-written files carry a BOM
        return json.dumps(redact(json.loads(raw.decode("utf-8-sig"))), separators=(",", ":"),
                          ensure_ascii=False).encode("utf-8")
    except (ValueError, UnicodeDecodeError):
        log(f"skip {path.name}: not valid JSON, refusing to upload unredacted")
        return None  # fail closed — never ship a file we could not scrub


def db_snapshot() -> bytes | None:
    if not DB_PATH.is_file():
        return None
    try:
        con = sqlite3.connect(f"file:{DB_PATH.as_posix()}?mode=ro", uri=True, timeout=5)
    except sqlite3.Error as exc:
        log(f"db open failed: {exc}")
        return None
    con.row_factory = sqlite3.Row
    out: dict[str, Any] = {"schema": 1, "tables": {}}
    try:
        names = {r[0] for r in con.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        for t in DB_TABLES:
            if t in names:
                out["tables"][t] = [redact(dict(r)) for r in con.execute(f'SELECT * FROM "{t}"')]
        if "tracked_sessions" in names:
            cutoff = (datetime.now(timezone.utc) - timedelta(days=SESSION_DAYS)).strftime("%Y-%m-%dT%H:%M:%S")
            rows = con.execute(
                'SELECT session_id, start_time, end_time, source, category, app_name, window_title, '
                'override_productive FROM tracked_sessions WHERE start_time >= ? '
                'ORDER BY start_time DESC LIMIT ?',
                (cutoff, SESSION_ROW_CAP),
            )
            out["tables"]["tracked_sessions"] = [dict(r) for r in rows]
    except sqlite3.Error as exc:
        log(f"db snapshot partial: {exc}")
    finally:
        con.close()
    return json.dumps(out, separators=(",", ":"), ensure_ascii=False, default=str).encode("utf-8")


def collect() -> dict[str, bytes]:
    files: dict[str, bytes] = {}
    for name in SYNC_FILES:
        data = read_redacted(BEHAVIOR / name)
        if data is not None:
            files[name] = data
    for d in SYNC_DIRS:
        folder = BEHAVIOR / d
        if folder.is_dir():
            for p in sorted(folder.glob("*.json"))[-30:]:
                data = read_redacted(p)
                if data is not None:
                    files[f"{d}/{p.name}"] = data
    snap = db_snapshot()
    if snap is not None:
        files["db_snapshot.json"] = snap
    return files


# ---------------------------------------------------------------- push / pull


def enc_name(name: str) -> str:
    return name.replace("/", "__") + ".enc"


def push(cfg: dict[str, Any], key: bytes) -> tuple[int, int]:
    base = Path(cfg["sync_root"]) / APP_DIR_NAME / cfg["device_id"]
    manifest_path = base / "manifest.json"
    prev = read_json(manifest_path, {}).get("files", {})
    files = collect()
    manifest_files: dict[str, Any] = {}
    uploaded = 0
    for name, plain in files.items():
        fp = fingerprint(key, plain)
        manifest_files[name] = {"hmac": fp, "size": len(plain)}
        target = base / enc_name(name)
        if prev.get(name, {}).get("hmac") == fp and target.is_file():
            continue
        atomic_write(target, encrypt(key, plain, f"{cfg['device_id']}/{name}".encode()))
        uploaded += 1
    # drop files that no longer exist locally (rolling windows)
    for name in set(prev) - set(files):
        try:
            (base / enc_name(name)).unlink()
        except OSError:
            pass
    manifest = {
        "schema": 1,
        "device_id": cfg["device_id"],
        "device_name": cfg["device_name"],
        "platform": sys.platform,
        "updated_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "files": manifest_files,
    }
    atomic_write(manifest_path, json.dumps(manifest, indent=1).encode("utf-8"))
    return uploaded, len(files)


def pull(cfg: dict[str, Any], key: bytes) -> list[dict[str, Any]]:
    root = Path(cfg["sync_root"]) / APP_DIR_NAME
    seen: list[dict[str, Any]] = []
    if not root.is_dir():
        return seen
    for dev_dir in sorted(p for p in root.iterdir() if p.is_dir()):
        dev_id = dev_dir.name
        if dev_id == cfg["device_id"]:
            continue
        manifest = read_json(dev_dir / "manifest.json", None)
        if not isinstance(manifest, dict):
            continue
        local = REMOTE_DIR / dev_id
        state_path = local / ".state.json"
        state = read_json(state_path, {})
        applied = 0
        failed = 0
        for name, meta in (manifest.get("files") or {}).items():
            if state.get(name) == meta.get("hmac") and (local / name).is_file():
                continue
            src = dev_dir / enc_name(name)
            try:
                plain = decrypt(key, src.read_bytes(), f"{dev_id}/{name}".encode())
            except InvalidTag:
                failed += 1
                log(f"pull {dev_id}/{name}: wrong key (pair devices with the same code)")
                continue
            except OSError:
                continue  # cloud client has not downloaded it yet; retry next cycle
            atomic_write(local / name, plain)
            state[name] = meta.get("hmac")
            applied += 1
        for stale in set(state) - set((manifest.get("files") or {})):
            (local / stale).unlink(missing_ok=True)
            state.pop(stale, None)
        if applied or not state_path.is_file():
            atomic_write(state_path, json.dumps(state).encode("utf-8"))
        seen.append({
            "device_id": dev_id,
            "device_name": manifest.get("device_name"),
            "platform": manifest.get("platform"),
            "updated_at": manifest.get("updated_at"),
            "files": len(manifest.get("files") or {}),
            "applied": applied,
            "failed": failed,
        })
    atomic_write(REMOTE_DIR / "devices.json", json.dumps({"devices": seen}, indent=1).encode("utf-8"))
    return seen


def sync_once(cfg: dict[str, Any], key: bytes) -> dict[str, Any]:
    status: dict[str, Any] = {
        "device_id": cfg["device_id"],
        "device_name": cfg["device_name"],
        "sync_root": cfg["sync_root"],
        "enabled": True,
        "ok": False,
        "updated_at": datetime.now().isoformat(timespec="seconds"),
    }
    try:
        if not Path(cfg["sync_root"]).is_dir():
            raise FileNotFoundError(f"sync root missing: {cfg['sync_root']}")
        uploaded, total = push(cfg, key)
        devices = pull(cfg, key)
        status.update(ok=True, uploaded=uploaded, files=total, remote_devices=devices)
    except Exception as exc:  # keep the daemon alive on any transient error
        status["error"] = f"{type(exc).__name__}: {exc}"
        log(f"sync error: {status['error']}")
    atomic_write(STATUS_PATH, json.dumps(status, indent=1).encode("utf-8"))
    return status


# ---------------------------------------------------------------- single instance


def single_instance() -> bool:
    if sys.platform != "win32":
        return True
    import ctypes
    ctypes.windll.kernel32.CreateMutexW(None, False, "Local\\CALT_FocusSync")
    return ctypes.windll.kernel32.GetLastError() != 183  # ERROR_ALREADY_EXISTS


def daemon(cfg: dict[str, Any], key: bytes) -> int:
    if not single_instance():
        print("focus_sync already running")
        return 0
    log(f"daemon start device={cfg['device_id']} root={cfg['sync_root']}")
    while True:
        cfg = load_config()  # pick up --disable / root changes without restart
        if not cfg.get("enabled"):
            log("sync disabled; daemon exiting")
            return 0
        k = load_key()
        if k and cfg.get("sync_root"):
            st = sync_once(cfg, k)
            if st.get("ok") and st.get("uploaded"):
                log(f"synced: uploaded {st['uploaded']}/{st['files']}, remote devices {len(st['remote_devices'])}")
        time.sleep(max(30, int(cfg.get("interval_sec") or 300)))


# ---------------------------------------------------------------- cli


def main() -> int:
    ap = argparse.ArgumentParser(description="CALT Focus encrypted cross-device sync")
    ap.add_argument("--init", action="store_true", help="enable sync (creates device id + key)")
    ap.add_argument("--root", help="folder synced by Drive/OneDrive/Syncthing (default: auto-detect)")
    ap.add_argument("--pairing-code", action="store_true", help="print the key code for another device")
    ap.add_argument("--pair", metavar="CODE", help="install the key from another device")
    ap.add_argument("--once", action="store_true")
    ap.add_argument("--daemon", action="store_true")
    ap.add_argument("--status", action="store_true")
    ap.add_argument("--disable", action="store_true")
    args = ap.parse_args()
    cfg = load_config()

    if args.pair:
        key = parse_pairing_code(args.pair)
        atomic_write(KEY_PATH, base64.urlsafe_b64encode(key).rstrip(b"="))
        print("Key installed. Now run: focus_sync.py --init --root <your synced folder>")
        return 0
    if args.pairing_code:
        print(pairing_code(ensure_key()))
        return 0
    if args.disable:
        cfg["enabled"] = False
        save_config(cfg)
        print("Sync disabled (key and remote copies kept).")
        return 0
    if args.init:
        root = Path(args.root) if args.root else None
        if root is None:
            found = detect_roots()
            if not found:
                print("No Drive/OneDrive/Dropbox folder found. Pass --root <folder>.")
                return 2
            print("Detected:", ", ".join(f"{n} ({p})" for n, p in found))
            root = found[0][1]
        root.mkdir(parents=True, exist_ok=True)
        cfg.update(enabled=True, sync_root=str(root))
        save_config(cfg)
        ensure_key()
        st = sync_once(cfg, ensure_key())
        print(json.dumps({k: st.get(k) for k in ("ok", "uploaded", "files", "error")}))
        print(f"Device {cfg['device_id']} syncing to {root}\\{APP_DIR_NAME}")
        print("Other devices: run --pairing-code here, then --pair <code> + --init there.")
        return 0 if st.get("ok") else 1

    key = load_key()
    if args.status:
        print(json.dumps({"config": {k: cfg[k] for k in ("enabled", "sync_root", "device_id", "device_name")},
                          "has_key": bool(key), "status": read_json(STATUS_PATH, {})}, indent=2))
        return 0
    if not cfg.get("enabled") or not cfg.get("sync_root") or not key:
        print("Sync is not enabled. Run: focus_sync.py --init --root <folder>")
        return 2
    if args.once:
        st = sync_once(cfg, key)
        print(json.dumps({k: st.get(k) for k in ("ok", "uploaded", "files", "remote_devices", "error")}, indent=2))
        return 0 if st.get("ok") else 1
    if args.daemon:
        return daemon(cfg, key)
    ap.print_help()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
