#!/usr/bin/env python3
"""
Focus phone hub (:8767, HTTPS :8768) — serves Focus status, plans, Bible,
notes, NutriNode, todos, and ZeppBridge-pulled life mirrors to the Android app.

Watch health data comes solely from scripts/run/pull_zeppbridge.py.

Env:
  TRACKER_HUB_PORT      default 8765 (start_phone_hub.bat sets 8767)
  TRACKER_HUB_HOST      default 0.0.0.0
  WEARABLES_INGEST_KEY  default calt-local-wearables
"""
from __future__ import annotations

import json
import http.client
import os
import secrets
import socket
import ssl
import subprocess
import sys
import threading
import base64
from uuid import UUID
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import parse_qs, urlparse

REPO = Path(__file__).resolve().parents[2]
STATIC_MOBILE = Path(__file__).resolve().parent / "static_mobile"
BEHAVIOR = REPO / "data" / "productivity" / "behavior"
if not BEHAVIOR.is_dir():
    BEHAVIOR = REPO / "data" / "behavior"

DAYS_DIR = BEHAVIOR / "wearable_days"
LIFE_DAYS_DIR = BEHAVIOR / "life_days"
SYNC_PATH = BEHAVIOR / "wearables_last_sync.json"
TODAY_MIRROR = BEHAVIOR / "wearable_day.json"
LIFE_TODAY = BEHAVIOR / "life_today.json"
_SCALE_LOG_LOCK = threading.Lock()
_VOICE_LOCK = threading.Lock()
_SCALE_METRIC_LIMITS = {
    "body_fat_percent": 100, "muscle_percent": 100,
    "muscle_kg": 1000, "fat_free_kg": 1000, "soft_lean_kg": 1000, "body_water_kg": 1000,
    "basal_metabolism_kj": 65534, "impedance_ohm": 6554, "bmi": 6554, "height_m": 200,
}
PLAN_BLOCKS = BEHAVIOR / "plan_blocks.json"
ASSISTANT_TODOS = BEHAVIOR / "assistant_todos.json"
NOTES_ROOT = Path(
    os.environ.get(
        "CALT_NOTES_DIR",
        r"C:\Users\Lenovo\Desktop\Cognitive-Aware Learning Tutor\data\notes",
    )
)
NOTE_EXTS = {
    ".md", ".markdown", ".mmd", ".mermaid", ".pdf", ".txt", ".docx", ".pptx", ".ipynb",
    ".html", ".htm", ".csv", ".tsv", ".json", ".yaml", ".yml", ".xml",
    ".py", ".js", ".ts", ".tsx", ".kt", ".java", ".cpp", ".c", ".h", ".sql", ".sh", ".ps1",
    ".png", ".jpg", ".jpeg", ".webp", ".gif",
}
BINARY_NOTE_EXTS = {"pdf", "docx", "pptx", "png", "jpg", "jpeg", "webp", "gif"}

_HUB_VERSION = "1.4.0-day-blocks"

sys.path.insert(0, str(Path(__file__).resolve().parent))
try:
    import focus_phone_bridge as phone_bridge
except ImportError:  # pragma: no cover
    phone_bridge = None  # type: ignore

try:
    from nutrition_focus import handle_nutrition
except ImportError:  # pragma: no cover
    def handle_nutrition(method, path, qs, body):  # type: ignore
        return 503, {"ok": False, "detail": "nutrition_focus missing"}


def hub_port() -> int:
    try:
        return max(1, int(os.environ.get("TRACKER_HUB_PORT", "8765")))
    except ValueError:
        return 8765


def hub_tls_port() -> int:
    """HTTPS port for Chrome camera (getUserMedia needs secure context)."""
    try:
        return max(1, int(os.environ.get("TRACKER_HUB_TLS_PORT", "8766")))
    except ValueError:
        return 8766


def hub_host() -> str:
    return (os.environ.get("TRACKER_HUB_HOST") or "0.0.0.0").strip() or "0.0.0.0"


def expected_key() -> str:
    return (os.environ.get("WEARABLES_INGEST_KEY") or "calt-local-wearables").strip()


def _now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


def _today_local() -> str:
    return datetime.now().date().isoformat()


def _read_json(path: Path) -> dict[str, Any]:
    try:
        if path.is_file():
            data = json.loads(path.read_text(encoding="utf-8"))
            return data if isinstance(data, dict) else {}
    except Exception:
        pass
    return {}


def _write_json(path: Path, data: Any) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(data, indent=2, ensure_ascii=False), encoding="utf-8")
    tmp.replace(path)


def _sync_scale_readings(raw: Any) -> int:
    if not isinstance(raw, list) or not 1 <= len(raw) <= 100:
        raise ValueError("Send between 1 and 100 weight readings")
    accepted = {}
    for row in raw:
        if not isinstance(row, dict):
            raise ValueError("Invalid weight reading")
        source = row.get("source")
        kg = row.get("kilograms")
        if source not in ("manual", "health_connect", "bluetooth"):
            raise ValueError("Invalid scale source")
        metrics = row.get("metrics", {})
        if not isinstance(metrics, dict):
            raise ValueError("Invalid scale metrics")
        for name, value in metrics.items():
            limit = _SCALE_METRIC_LIMITS.get(name)
            if limit is None or type(value) not in (int, float) or not 0 <= value <= limit:
                raise ValueError("Invalid scale metric")
        if kg is None:
            if not metrics:
                raise ValueError("A scale reading must include a measurement")
        elif type(kg) not in (float, int) or not 0 < kg <= 1000:
            raise ValueError("Invalid weight")
        try:
            reading_id = str(UUID(str(row.get("id"))))
            timestamp = datetime.fromisoformat(str(row.get("measured_at")).replace("Z", "+00:00"))
        except ValueError:
            raise ValueError("A reading needs a valid ID and measurement time") from None
        if timestamp.utcoffset() is None:
            raise ValueError("Measurement time must include a time zone")
        accepted[reading_id] = {
            "id": reading_id,
            "measured_at": timestamp.astimezone(timezone.utc).isoformat(),
            "kilograms": kg,
            "source": source,
            "metrics": metrics,
        }

    path = BEHAVIOR / "scale_measurements.json"
    with _SCALE_LOG_LOCK:
        stored = json.loads(path.read_text(encoding="utf-8")) if path.is_file() else {"readings": []}
        merged = {entry["id"]: entry for entry in stored["readings"]}
        merged.update(accepted)
        readings = sorted(
            merged.values(),
            key=lambda entry: datetime.fromisoformat(entry["measured_at"]),
            reverse=True,
        )
        _write_json(path, {"schema_version": 1, "readings": readings})
    return len(accepted)


def _lan_ips() -> list[str]:
    ips: list[str] = []
    try:
        hostname = socket.gethostname()
        for info in socket.getaddrinfo(hostname, None, socket.AF_INET):
            ip = info[4][0]
            if ip and not ip.startswith("127.") and ip not in ips:
                ips.append(ip)
    except Exception:
        pass
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        if ip and not ip.startswith("127.") and ip not in ips:
            ips.insert(0, ip)
    except Exception:
        pass
    return ips


def _as_int(v: Any) -> int | None:
    if v is None or v == "":
        return None
    try:
        return int(round(float(v)))
    except (TypeError, ValueError):
        return None


def _as_float(v: Any) -> float | None:
    if v is None or v == "":
        return None
    try:
        return float(v)
    except (TypeError, ValueError):
        return None


def _sleep_hours(sleep: Any) -> float | None:
    if not isinstance(sleep, dict):
        return None
    total = _as_int(sleep.get("total_min"))
    if total is None or total <= 0:
        return None
    return round(max(0.0, min(16.0, total / 60.0)), 2)


def _merge_day(prior: dict[str, Any], body: dict[str, Any]) -> dict[str, Any]:
    out = dict(prior or {})
    for key, value in (body or {}).items():
        if value is None:
            continue
        if key == "sleep" and isinstance(value, dict):
            total = _as_int(value.get("total_min"))
            if total is not None and total <= 0 and isinstance(out.get("sleep"), dict):
                continue
            merged = dict(out.get("sleep") or {}) if isinstance(out.get("sleep"), dict) else {}
            merged.update({k: v for k, v in value.items() if v is not None})
            out["sleep"] = merged
            continue
        if isinstance(value, dict) and isinstance(out.get(key), dict):
            merged = dict(out[key])
            merged.update({k: v for k, v in value.items() if v is not None})
            out[key] = merged
        else:
            out[key] = value
    return out


def _day_summary(day: str, payload: dict[str, Any], sync: dict[str, Any]) -> dict[str, Any]:
    sleep = payload.get("sleep") if isinstance(payload.get("sleep"), dict) else {}
    activity = payload.get("activity") if isinstance(payload.get("activity"), dict) else {}
    heart = payload.get("heart") if isinstance(payload.get("heart"), dict) else {}
    calorie = payload.get("calorie") if isinstance(payload.get("calorie"), dict) else {}
    distance = payload.get("distance") if isinstance(payload.get("distance"), dict) else {}
    spo2 = payload.get("spo2") if isinstance(payload.get("spo2"), dict) else {}
    stress = payload.get("stress") if isinstance(payload.get("stress"), dict) else {}
    pai = payload.get("pai") if isinstance(payload.get("pai"), dict) else {}
    stand = payload.get("stand") if isinstance(payload.get("stand"), dict) else {}
    sitting = payload.get("sitting") if isinstance(payload.get("sitting"), dict) else {}
    battery = payload.get("battery") if isinstance(payload.get("battery"), dict) else {}
    hours = _sleep_hours(sleep)
    deep = _as_int(sleep.get("deep_min"))
    return {
        "local_date": day,
        "source": payload.get("source") or sync.get("last_source"),
        "synced_at": sync.get("last_ingest_at") or sync.get("updated_at"),
        "sleep_hours": hours,
        "sleep_score": _as_int(sleep.get("score")),
        "sleep_deep_min": deep,
        "sleep_label": f"{hours}h" if hours is not None else None,
        "sleep_deep_label": f"{deep}m" if deep is not None else None,
        "steps": _as_int(activity.get("steps")),
        "step_target": _as_int(activity.get("target")),
        "calories": _as_int(calorie.get("kcal")),
        "calorie_target": _as_int(calorie.get("target")),
        "distance_m": _as_int(distance.get("meters")),
        "hr_last": _as_int(heart.get("last")),
        "hr_resting": _as_int(heart.get("resting")),
        "spo2": _as_int(spo2.get("value") or spo2.get("last_day_avg")),
        "stress": _as_int(stress.get("value")),
        "pai_today": _as_float(pai.get("today")),
        "pai_total": _as_float(pai.get("total")),
        "stand_hours": _as_int(stand.get("hours")),
        "stand_target": _as_int(stand.get("target")),
        "battery_pct": _as_int(battery.get("pct")),
        "sitting_min": _as_int(
            sitting.get("minutes")
            or sitting.get("min")
            or sitting.get("sitting_min")
            or sitting.get("value")
            or activity.get("sitting_min")
        ),
        "tz_offset_min": payload.get("tz_offset_min"),
        "watch_local_date": payload.get("local_date"),
        "captured_at": payload.get("captured_at"),
        "last_captured_at": payload.get("captured_at"),
        "last_dump_id": payload.get("dump_id") or sync.get("last_dump_id"),
        "last_chunk_id": payload.get("chunk_id") or sync.get("last_chunk_id"),
        "last_checksum": payload.get("checksum"),
        "capabilities": payload.get("capabilities")
        if isinstance(payload.get("capabilities"), dict)
        else None,
        "payload": payload,
    }


def _patch_sync_from_day(sync: dict[str, Any], day: str, payload: dict[str, Any], *, duplicate: bool) -> dict[str, Any]:
    summary = _day_summary(day, payload, sync)
    source = str(payload.get("source") or "").strip().lower()
    is_watch = source in _WATCH_SOURCES
    sync.update(
        {
            "updated_at": _now_iso(),
            "last_ingest_at": _now_iso(),
            "last_event": "ingest",
            "last_source": source or "unknown",
            "last_is_watch": is_watch,
            "last_wrote_life": is_watch,
            "last_local_date": day,
            "last_dump_id": summary.get("last_dump_id"),
            "last_chunk_id": summary.get("last_chunk_id"),
            "last_duplicate": duplicate,
            "last_manual_dump": bool(payload.get("dump")),
            "last_sleep_hours": summary.get("sleep_hours"),
            "last_sleep_quality": summary.get("sleep_score"),
            "last_steps": summary.get("steps"),
            "last_step_target": summary.get("step_target"),
            "last_calories": summary.get("calories"),
            "last_distance_m": summary.get("distance_m"),
            "last_hr": summary.get("hr_last"),
            "last_spo2": summary.get("spo2"),
            "last_stress": summary.get("stress"),
            "last_pai": summary.get("pai_today"),
            "last_stand": summary.get("stand_hours"),
            "last_sitting_min": summary.get("sitting_min"),
            "last_battery": summary.get("battery_pct"),
            "last_tz_offset_min": summary.get("tz_offset_min"),
            "last_watch_local_date": summary.get("watch_local_date"),
            "last_captured_at": summary.get("captured_at"),
        }
    )
    return sync


def _load_day(day: str) -> dict[str, Any]:
    return _read_json(DAYS_DIR / f"{day}.json")


def _save_day(day: str, payload: dict[str, Any]) -> None:
    _write_json(DAYS_DIR / f"{day}.json", payload)


def _stress_to_life(stress: int | None) -> int | None:
    if stress is None or stress <= 0:
        return None
    return max(1, min(5, int(round(stress / 20)) or 1))


def _score_to_quality(score: int | None) -> int | None:
    if score is None or score <= 0:
        return None
    return max(1, min(5, int(round(score / 20)) or 1))


def write_sleep_windows(day: str, payload: dict[str, Any] | None, summary: dict[str, Any] | None) -> None:
    """Calendar sleep blocks — real start/end when known; else bedtime-anchored overnight."""
    from datetime import timedelta

    sleep = (payload or {}).get("sleep") if isinstance((payload or {}).get("sleep"), dict) else {}
    windows: list[dict[str, Any]] = []
    for w in sleep.get("windows") or []:
        if isinstance(w, dict) and w.get("start") and w.get("end"):
            windows.append(
                {
                    "date": day,
                    "start": str(w["start"])[:19],
                    "end": str(w["end"])[:19],
                    "minutes": int(w.get("minutes") or 0) or None,
                }
            )
    if not windows and sleep.get("start_iso") and sleep.get("end_iso"):
        windows.append(
            {
                "date": day,
                "start": str(sleep["start_iso"])[:19],
                "end": str(sleep["end_iso"])[:19],
                "minutes": _as_int(sleep.get("total_min")),
            }
        )
    if not windows:
        start_m = _as_int(sleep.get("start_min"))
        end_m = _as_int(sleep.get("end_min"))
        total = _as_int(sleep.get("total_min"))
        hours = (summary or {}).get("sleep_hours")
        if start_m is not None and end_m is not None and end_m != start_m:
            # Zepp often sends absolute minutes from local_date midnight (>1440).
            # Do not clamp to 0..1439 — that becomes a fake 23:59 all-day bar.
            y, mo, d = (int(x) for x in day.split("-"))
            base = datetime(y, mo, d, 0, 0, 0)
            if start_m >= 1440 or end_m >= 1440:
                start = base + timedelta(minutes=start_m)
                end = base + timedelta(minutes=end_m)
            elif end_m <= start_m:
                end = base + timedelta(minutes=end_m)
                start = base + timedelta(minutes=start_m) - timedelta(days=1)
            else:
                start = base + timedelta(minutes=start_m)
                end = base + timedelta(minutes=end_m)
            mins = int((end - start).total_seconds() // 60)
            if mins <= 0 and total:
                mins = int(total)
            windows.append(
                {
                    "date": end.strftime("%Y-%m-%d"),
                    "start": start.strftime("%Y-%m-%dT%H:%M:%S"),
                    "end": end.strftime("%Y-%m-%dT%H:%M:%S"),
                    "minutes": mins,
                }
            )
        elif (total and total > 0) or (isinstance(hours, (int, float)) and hours > 0):
            mins = int(total or round(float(hours) * 60))
            mins = max(1, min(16 * 60, mins))
            y, mo, d = (int(x) for x in day.split("-"))
            start = datetime(y, mo, d, 23, 0, 0) - timedelta(days=1)
            end = start + timedelta(minutes=mins)
            windows.append(
                {
                    "date": day,
                    "start": start.strftime("%Y-%m-%dT%H:%M:%S"),
                    "end": end.strftime("%Y-%m-%dT%H:%M:%S"),
                    "minutes": mins,
                }
            )
    # Naps as extra windows
    for nap in sleep.get("naps") or []:
        if not isinstance(nap, dict):
            continue
        if nap.get("start") and nap.get("end"):
            windows.append(
                {
                    "date": day,
                    "start": str(nap["start"])[:19],
                    "end": str(nap["end"])[:19],
                    "minutes": _as_int(nap.get("minutes") or nap.get("total_min")),
                }
            )
    _write_json(
        SLEEP_WINDOWS,
        {
            "schema_version": 1,
            "source": (summary or {}).get("source") or (payload or {}).get("source") or "calt_zepp",
            "updated_at": (summary or {}).get("synced_at"),
            "windows": windows,
        },
    )


def wearable_to_life(day: str, summary: dict[str, Any] | None, payload: dict[str, Any] | None = None) -> dict[str, Any]:
    """Map Fit/HC/watch dump → Life Tracker daily row (Focus mirrors)."""
    s = summary or {}
    p = payload or {}
    steps = _as_int(s.get("steps"))
    exercise = min(180, int(steps) // 100) if steps is not None else None
    # Prefer workout/active_minutes when present
    workouts = p.get("workouts") if isinstance(p.get("workouts"), list) else []
    workout_min = 0
    for w in workouts:
        if isinstance(w, dict):
            workout_min += _as_int(w.get("duration_min") or w.get("minutes")) or 0
    active = p.get("active_minutes") if isinstance(p.get("active_minutes"), dict) else {}
    active_min = _as_int(active.get("minutes"))
    if workout_min > 0:
        exercise = workout_min
    elif active_min is not None:
        exercise = active_min
    sleep_hours = s.get("sleep_hours")
    sleep_score = _as_int(s.get("sleep_score"))
    stress = _as_int(s.get("stress"))
    empty = sleep_hours is None and steps is None and exercise is None and stress is None
    return {
        "date": day,
        "empty": empty,
        "source": s.get("source") or p.get("source") or "calt_zepp",
        "sleep_hours": sleep_hours,
        "sleep_quality": _score_to_quality(sleep_score),
        "exercise_minutes": exercise if exercise is not None else 0,
        "water_glasses": 0,
        "meals_healthy": 0,
        "study_minutes": 0,
        "tasks_completed": 0,
        "deep_work_blocks": 0,
        "screen_time_hours": 0,
        "social_media_minutes": 0,
        "outdoor_minutes": 0,
        "mood_score": 3,
        "stress_level": _stress_to_life(stress) or 3,
        "meditation_minutes": 0,
        "steps": steps,
        "hr_last": s.get("hr_last"),
        "spo2": s.get("spo2"),
        "synced_at": s.get("synced_at"),
    }


def _save_life(day: str, life: dict[str, Any]) -> None:
    LIFE_DAYS_DIR.mkdir(parents=True, exist_ok=True)
    _write_json(LIFE_DAYS_DIR / f"{day}.json", life)
    if day == _today_local():
        _write_json(LIFE_TODAY, life)


def load_life(day: str) -> dict[str, Any]:
    life = _load_life_base(day)
    phone = _read_json(BEHAVIOR / "phone_days" / f"{day}.json")
    if phone:
        life = {**life, "phone": phone}
        life.pop("empty", None)
    return life


def _load_life_base(day: str) -> dict[str, Any]:
    path = LIFE_DAYS_DIR / f"{day}.json"
    life = _read_json(path)
    if life:
        synced_day = str(life.get("synced_at") or "")[:10]
        stale_derived = life.get("maintained_by") == "calt_enforcer" and bool(synced_day) and synced_day < day
        if not stale_derived:
            return life
    # Derive on the fly from wearable dump
    payload = _load_day(day)
    sync = _read_json(SYNC_PATH)
    if payload:
        summary = _day_summary(day, payload, sync)
        return wearable_to_life(day, summary, payload)
    if day == _today_local():
        mirror = _read_json(TODAY_MIRROR)
        if mirror and (mirror.get("local_date") or mirror.get("watch_local_date")) == day:
            return wearable_to_life(day, mirror, mirror.get("payload") if isinstance(mirror.get("payload"), dict) else {})
    return {"date": day, "empty": True}


def _note_rel_ok(rel: str) -> str | None:
    raw = (rel or "").replace("\\", "/").lstrip("/")
    if not raw or raw.startswith("rules/") or any(part == ".." for part in raw.split("/")):
        return None
    return raw


def _note_under_root(rel: str) -> Path | None:
    raw = _note_rel_ok(rel)
    if raw is None:
        return None
    root = NOTES_ROOT.resolve()
    path = (NOTES_ROOT / raw).resolve()
    try:
        path.relative_to(root)
    except ValueError:
        return None
    if path.suffix.lower() not in NOTE_EXTS or not path.is_file():
        return None
    return path


def _note_dir_path(rel: str) -> Path | None:
    """Resolve a directory path under NOTES_ROOT (excluding rules/)."""
    raw = _note_rel_ok(rel)
    if raw is None:
        return None
    parts = Path(raw).parts
    if not parts or parts[0].lower() == "rules":
        return None
    root = NOTES_ROOT.resolve()
    path = (NOTES_ROOT / raw).resolve()
    try:
        path.relative_to(root)
    except ValueError:
        return None
    if path == root:
        return None
    return path


def _note_target_path(rel: str) -> Path | None:
    """Resolve a writable note file path anywhere under NOTES_ROOT (excluding rules/)."""
    raw = _note_rel_ok(rel)
    if raw is None:
        return None
    parts = Path(raw).parts
    if not parts or parts[0].lower() == "rules":
        return None
    root = NOTES_ROOT.resolve()
    path = (NOTES_ROOT / raw).resolve()
    try:
        path.relative_to(root)
    except ValueError:
        return None
    if path.suffix.lower() not in NOTE_EXTS:
        return None
    return path


def note_write(rel: str, *, text: str | None = None, b64: str | None = None) -> dict[str, Any]:
    path = _note_target_path(rel)
    if path is None:
        return {"ok": False, "detail": "invalid path (use phone_imports/… under notes)"}
    if text is None and not b64:
        return {"ok": False, "detail": "missing text or base64"}
    try:
        if b64:
            raw = base64.b64decode(b64, validate=False)
        else:
            raw = (text or "").encode("utf-8")
        if len(raw) > 15_000_000:
            return {"ok": False, "detail": "file too large (max 15 MB)"}
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(path.suffix + ".tmp")
        tmp.write_bytes(raw)
        os.replace(tmp, path)
        return {
            "ok": True,
            "path": path.relative_to(NOTES_ROOT.resolve()).as_posix(),
            "bytes": len(raw),
        }
    except Exception as e:  # noqa: BLE001
        return {"ok": False, "detail": f"write failed: {e}"}


def note_delete(rel: str) -> dict[str, Any]:
    raw = _note_rel_ok(rel)
    if raw is None:
        return {"ok": False, "detail": "invalid path"}
    parts = Path(raw).parts
    if not parts or parts[0].lower() == "rules":
        return {"ok": False, "detail": "cannot delete protected path"}
    root = NOTES_ROOT.resolve()
    path = (NOTES_ROOT / raw).resolve()
    try:
        rel_posix = path.relative_to(root).as_posix()
    except ValueError:
        return {"ok": False, "detail": "invalid path"}
    if path == root or not path.exists():
        return {"ok": False, "detail": "not found"}
    try:
        if path.is_dir():
            import shutil
            shutil.rmtree(path)
        else:
            path.unlink(missing_ok=True)
        return {"ok": True, "path": rel_posix, "deleted": True}
    except Exception as e:  # noqa: BLE001
        return {"ok": False, "detail": f"delete failed: {e}"}


def note_mkdir(rel: str) -> dict[str, Any]:
    path = _note_dir_path(rel)
    if path is None:
        return {"ok": False, "detail": "invalid folder path"}
    try:
        path.mkdir(parents=True, exist_ok=True)
        rel_posix = path.relative_to(NOTES_ROOT.resolve()).as_posix()
        return {"ok": True, "path": rel_posix}
    except Exception as e:  # noqa: BLE001
        return {"ok": False, "detail": f"mkdir failed: {e}"}


def note_move(src_rel: str, dst_rel: str) -> dict[str, Any]:
    src_raw = _note_rel_ok(src_rel)
    dst_raw = _note_rel_ok(dst_rel)
    if not src_raw or not dst_raw:
        return {"ok": False, "detail": "invalid path"}
    root = NOTES_ROOT.resolve()
    src = (NOTES_ROOT / src_raw).resolve()
    dst = (NOTES_ROOT / dst_raw).resolve()
    try:
        s_rel = src.relative_to(root).as_posix()
        d_rel = dst.relative_to(root).as_posix()
    except ValueError:
        return {"ok": False, "detail": "path escapes notes root"}
    if s_rel.startswith("rules/") or d_rel.startswith("rules/") or src == root or dst == root:
        return {"ok": False, "detail": "protected path"}
    if not src.exists():
        return {"ok": False, "detail": "source not found"}
    if src.is_file() and dst.suffix.lower() not in NOTE_EXTS:
        return {"ok": False, "detail": "unsupported note extension"}
    try:
        dst.parent.mkdir(parents=True, exist_ok=True)
        src.rename(dst)
        return {"ok": True, "src": s_rel, "dst": d_rel}
    except Exception as e:  # noqa: BLE001
        return {"ok": False, "detail": f"move failed: {e}"}


def note_dirs() -> list[str]:
    if not NOTES_ROOT.is_dir():
        return []
    out: list[str] = []
    for path in NOTES_ROOT.rglob("*"):
        if not path.is_dir():
            continue
        rel = path.relative_to(NOTES_ROOT).as_posix()
        if rel == "rules" or rel.startswith("rules/") or rel.startswith("."):
            continue
        out.append(rel)
    out.sort()
    return out


def note_tree() -> list[dict[str, str]]:
    if not NOTES_ROOT.is_dir():
        return []
    out: list[dict[str, str]] = []
    for path in NOTES_ROOT.rglob("*"):
        if not path.is_file() or path.suffix.lower() not in NOTE_EXTS:
            continue
        rel = path.relative_to(NOTES_ROOT).as_posix()
        if rel.startswith("rules/"):
            continue
        out.append({"path": rel, "ext": path.suffix.lower().lstrip("."), "name": path.name})
    out.sort(key=lambda row: row["path"])
    return out


def note_file_payload(rel: str) -> dict[str, Any] | None:
    path = _note_under_root(rel)
    if path is None:
        return None
    ext = path.suffix.lower().lstrip(".")
    if ext in BINARY_NOTE_EXTS:
        raw = path.read_bytes()
        if len(raw) > 15_000_000:
            return {"ok": False, "detail": "file too large (max 15 MB)"}
        return {
            "ok": True,
            "path": path.relative_to(NOTES_ROOT).as_posix(),
            "ext": ext,
            "base64": base64.b64encode(raw).decode("ascii"),
        }
    text = path.read_text(encoding="utf-8", errors="replace")
    return {
        "ok": True,
        "path": path.relative_to(NOTES_ROOT).as_posix(),
        "ext": ext,
        "text": text[:400_000],
    }


# Whitelisted PC actions the phone may trigger over Tailscale. Nothing else can run.
PC_ACTIONS: dict[str, str] = {
    "open_desktop": "run_calt_desktop.bat",
}
DESKTOP_EXE = "calt_focus.exe"


def _desktop_running() -> bool:
    try:
        out = subprocess.run(
            ["tasklist", "/FI", f"IMAGENAME eq {DESKTOP_EXE}", "/NH"],
            capture_output=True, text=True, timeout=5,
        ).stdout
        return DESKTOP_EXE.lower() in out.lower()
    except Exception:
        return False


def _pc_launch(action: str) -> tuple[int, dict[str, Any]]:
    script_name = PC_ACTIONS.get(action)
    if script_name is None:
        return 400, {"ok": False, "detail": f"unknown action: {action or 'none'}"}
    if action == "open_desktop" and _desktop_running():
        return 200, {"ok": True, "status": "already_running", "detail": "CALT Focus is already open on the PC"}
    script = Path(__file__).resolve().parent / script_name
    if not script.is_file():
        return 500, {"ok": False, "detail": f"missing {script_name}"}
    flags = getattr(subprocess, "DETACHED_PROCESS", 0x00000008) | getattr(subprocess, "CREATE_NEW_PROCESS_GROUP", 0x00000200)
    try:
        subprocess.Popen(["cmd", "/c", str(script)], cwd=str(script.parent), creationflags=flags, close_fds=True)
    except OSError as e:
        return 500, {"ok": False, "detail": f"could not start: {e}"}
    return 200, {"ok": True, "status": "starting", "detail": "Starting CALT Focus on the PC"}


# Whitelisted media / volume / power controls over Tailscale (key-protected).
_VK_CODES: dict[str, tuple[int, int, str]] = {
    "vol_up": (0xAF, 2, "Volume up"),
    "vol_down": (0xAE, 2, "Volume down"),
    "vol_mute": (0xAD, 1, "Toggled PC mute"),
    "media_play_pause": (0xB3, 1, "Toggled play / pause"),
    "media_next": (0xB0, 1, "Next track"),
    "media_prev": (0xB1, 1, "Previous track"),
}


def _pc_control(action: str) -> tuple[int, dict[str, Any]]:
    import ctypes
    if action == "lock":
        try:
            ok = bool(ctypes.windll.user32.LockWorkStation())
            return (200, {"ok": True, "detail": "PC locked"}) if ok else (500, {"ok": False, "detail": "LockWorkStation returned false"})
        except Exception as e:
            return 500, {"ok": False, "detail": f"Lock failed: {e}"}
    if action == "sleep":
        try:
            # Run sleep on a short background thread so the HTTP 200 reaches the phone first.
            def _do_sleep() -> None:
                import time
                time.sleep(0.4)
                ctypes.windll.powrprof.SetSuspendState(0, 1, 0)
            threading.Thread(target=_do_sleep, daemon=True).start()
            return 200, {"ok": True, "detail": "Putting PC to sleep"}
        except Exception as e:
            return 500, {"ok": False, "detail": f"Sleep failed: {e}"}
    if action in ("power_off", "power_off_cancel"):
        # 30 second delay so a stray tap can be cancelled from the phone widget.
        flags = getattr(subprocess, "CREATE_NO_WINDOW", 0x08000000)
        args = (
            ["shutdown", "/s", "/t", "30", "/c", "Shutdown requested from CALT phone"]
            if action == "power_off"
            else ["shutdown", "/a"]
        )
        try:
            res = subprocess.run(args, capture_output=True, timeout=10, creationflags=flags)
            if action == "power_off_cancel" and res.returncode == 1116:
                # 1116 = no shutdown in progress (already ran or never started).
                return 200, {"ok": True, "detail": "No shutdown was pending"}
            if res.returncode != 0:
                detail = (res.stderr or res.stdout or b"").decode("utf-8", errors="replace").strip()
                return 500, {"ok": False, "detail": f"shutdown failed: {detail or res.returncode}"}
            label = "Shutting down in 30s" if action == "power_off" else "Shutdown cancelled"
            return 200, {"ok": True, "detail": label}
        except Exception as e:
            return 500, {"ok": False, "detail": f"Power command failed: {e}"}
    spec = _VK_CODES.get(action)
    if spec is not None:
        vk, repeats, label = spec
        try:
            user32 = ctypes.windll.user32
            KEYEVENTF_KEYUP = 0x0002
            for _ in range(repeats):
                user32.keybd_event(vk, 0, 0, 0)
                user32.keybd_event(vk, 0, KEYEVENTF_KEYUP, 0)
            return 200, {"ok": True, "detail": label}
        except Exception as e:
            return 500, {"ok": False, "detail": f"Control failed: {e}"}
    return 400, {"ok": False, "detail": f"unknown control: {action or 'none'}"}


def _pc_clipboard_get() -> tuple[int, dict[str, Any]]:
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0x08000000)
    try:
        res = subprocess.run(
            ["powershell", "-NoProfile", "-NonInteractive", "-Command",
             "[Console]::OutputEncoding = [Text.Encoding]::UTF8; Get-Clipboard -Raw -ErrorAction SilentlyContinue"],
            capture_output=True, timeout=5, creationflags=flags,
        )
        text = res.stdout.decode("utf-8", errors="replace").rstrip("\r\n")
        return 200, {"ok": True, "text": text[:50_000]}
    except Exception as e:
        return 500, {"ok": False, "detail": f"Clipboard read failed: {e}"}


def _pc_clipboard_set(text: str) -> tuple[int, dict[str, Any]]:
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0x08000000)
    clean = text[:50_000]
    try:
        subprocess.run(
            ["powershell", "-NoProfile", "-NonInteractive", "-Command",
             "[Console]::InputEncoding = [Text.Encoding]::UTF8; $s = [Console]::In.ReadToEnd(); Set-Clipboard -Value $s"],
            input=clean.encode("utf-8"), capture_output=True, timeout=5, creationflags=flags, check=True,
        )
        return 200, {"ok": True, "chars": len(clean), "detail": f"Copied {len(clean)} chars to PC clipboard"}
    except Exception as e:
        return 500, {"ok": False, "detail": f"Clipboard write failed: {e}"}


def _pc_clipboard_set_image(image_b64: str, mime: str = "image/png") -> tuple[int, dict[str, Any]]:
    """Decodes a base64 image and places it on the Windows clipboard as a bitmap (Ctrl+V ready)."""
    import base64
    import tempfile

    b64 = image_b64.strip()
    if b64.startswith("data:") and "," in b64:
        b64 = b64.split(",", 1)[1]
    try:
        raw = base64.b64decode(b64, validate=False)
    except Exception as e:
        return 400, {"ok": False, "detail": f"Invalid base64 image: {e}"}
    if not raw or len(raw) > 12_000_000:
        return 400, {"ok": False, "detail": "Image is empty or exceeds 12 MB limit"}

    ext = ".jpg" if "jpeg" in mime.lower() or "jpg" in mime.lower() else ".png"
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0x08000000)
    tmp_path = None
    try:
        with tempfile.NamedTemporaryFile(prefix="calt_clip_", suffix=ext, delete=False) as tf:
            tf.write(raw)
            tmp_path = tf.name
        env = dict(os.environ)
        env["CALT_CLIP_IMG"] = tmp_path
        ps = (
            "Add-Type -AssemblyName System.Windows.Forms; "
            "Add-Type -AssemblyName System.Drawing; "
            "$img = [System.Drawing.Image]::FromFile($env:CALT_CLIP_IMG); "
            "$bmp = New-Object System.Drawing.Bitmap($img); "
            "$img.Dispose(); "
            "[System.Windows.Forms.Clipboard]::SetImage($bmp); "
            "$bmp.Dispose()"
        )
        res = subprocess.run(
            ["powershell", "-STA", "-NoProfile", "-NonInteractive", "-Command", ps],
            capture_output=True, timeout=12, creationflags=flags, env=env,
        )
        if res.returncode != 0:
            err = (res.stderr or res.stdout or b"").decode("utf-8", errors="replace").strip()
            return 500, {"ok": False, "detail": f"Image clipboard failed: {err[:160] or res.returncode}"}
        kb = max(1, len(raw) // 1024)
        return 200, {"ok": True, "bytes": len(raw), "detail": f"Image copied to PC clipboard ({kb} KB · Ctrl+V ready)"}
    except Exception as e:
        return 500, {"ok": False, "detail": f"Image clipboard failed: {e}"}
    finally:
        if tmp_path:
            try:
                os.unlink(tmp_path)
            except OSError:
                pass


_PLAN_GEMINI_LOCK = threading.Lock()

# Encrypted envelopes uploaded by the phone (CALT-BK-1). The PC only stores and decrypts them
# with the passphrase it keeps via Windows DPAPI; it never sees plaintext over the wire.
BACKUP_DIR = BEHAVIOR / "backup"
BACKUP_FILE_NAMES = frozenset({"calt-focus-backup.enc", "calt-focus-rules.enc"})
BACKUP_MAX_BYTES = 8_000_000
_BACKUP_LOCK = threading.Lock()


def _after_backup_write(name: str) -> None:
    """Runs in a background thread after the phone uploads. Errors are logged, never raised."""
    try:
        import gdrive_sync as gs  # same folder; needs requests + cryptography (already installed)

        passphrase = gs.load_passphrase(None)
        if not passphrase:
            sys.stderr.write(f"[backup] {name} stored; no PC passphrase yet (run gdrive_sync --save-passphrase)\n")
            return
        with _BACKUP_LOCK:
            if name == "calt-focus-backup.enc":
                gs.restore_phone_local(passphrase)
            elif name == "calt-focus-rules.enc":
                gs.sync_rules_local(passphrase)
    except Exception as exc:
        sys.stderr.write(f"[backup] {name} post-processing failed: {type(exc).__name__}: {exc}\n")


def _plan_advisor() -> Any:
    """Lazy import so the hub still starts if the advisor (or its deps) is broken."""
    try:
        import plan_gemini_advisor as adv

        return adv
    except Exception as exc:
        sys.stderr.write(f"[plan_gemini] import failed: {type(exc).__name__}\n")
        return None


def _plan_gemini_allowed(handler: BaseHTTPRequestHandler) -> bool:
    """The advisor spends API quota and reads goals: this PC only, plus the ingest key."""
    host = str(handler.client_address[0]) if handler.client_address else ""
    if host not in ("127.0.0.1", "::1", "::ffff:127.0.0.1"):
        handler._json(403, {"ok": False, "detail": "plan advisor is local to this PC"})  # type: ignore[attr-defined]
        return False
    if not _auth_ok(handler):
        handler._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})  # type: ignore[attr-defined]
        return False
    return True


def _auth_ok(handler: BaseHTTPRequestHandler) -> bool:
    expected = expected_key()
    provided = (handler.headers.get("X-CALT-Wearable-Key") or "").strip()
    if not provided:
        auth = (handler.headers.get("Authorization") or "").strip()
        parts = auth.split(None, 1)
        if len(parts) == 2 and parts[0].lower() == "bearer":
            provided = parts[1].strip()
    if not provided:
        return False
    try:
        return secrets.compare_digest(provided, expected)
    except Exception:
        return provided == expected


def _plans(horizon_hours: int = 24, past_hours: int = 1, limit: int = 40) -> list[dict[str, Any]]:
    raw = _read_json(PLAN_BLOCKS)
    blocks = raw.get("blocks") if isinstance(raw.get("blocks"), list) else []
    now = datetime.now(timezone.utc)
    until = now + timedelta(hours=max(1, horizon_hours))
    since = now - timedelta(hours=max(0, past_hours))
    out: list[dict[str, Any]] = []
    for b in blocks:
        if not isinstance(b, dict):
            continue
        start_s = str(b.get("start_at") or "")
        try:
            start = datetime.fromisoformat(start_s.replace("Z", "+00:00"))
            if start.tzinfo is None:
                start = start.replace(tzinfo=timezone.utc)
        except ValueError:
            continue
        if start < since or start > until:
            continue
        out.append(
            {
                "id": b.get("id"),
                "title": b.get("title") or "Block",
                "category": b.get("category") or "focus",
                "start_at": b.get("start_at"),
                "end_at": b.get("end_at"),
                "status": b.get("status") or "scheduled",
                "source": "focus_plan_blocks",
            }
        )
    out.sort(key=lambda x: str(x.get("start_at") or ""))
    return out[: max(1, limit)]


class Handler(BaseHTTPRequestHandler):
    server_version = f"CALTFocusWearables/{_HUB_VERSION}"

    def log_message(self, fmt: str, *args: Any) -> None:
        if sys.stderr is None:  # pythonw / hidden launch has no console
            return
        sys.stderr.write("[%s] %s\n" % (self.log_date_time_string(), fmt % args))

    def _cors(self) -> None:
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "Authorization, Content-Type, X-CALT-Wearable-Key")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")

    def _json(self, code: int, payload: Any) -> None:
        raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self._cors()
        self.end_headers()
        self.wfile.write(raw)

    def _bytes(self, code: int, raw: bytes, content_type: str, *, cache: str = "no-cache") -> None:
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", cache)
        self._cors()
        self.end_headers()
        self.wfile.write(raw)

    def _serve_mobile(self, path: str) -> bool:
        """Phone Chrome NutriNode UI on LAN — /n and static assets."""
        p = path.rstrip("/") or "/"
        if p in ("/n", "/nutri", "/nutrition/app", "/mobile"):
            html = STATIC_MOBILE / "nutri.html"
            if not html.is_file():
                self._json(404, {"ok": False, "detail": "mobile UI missing"})
                return True
            self._bytes(200, html.read_bytes(), "text/html; charset=utf-8")
            return True
        if p == "/n/manifest.webmanifest":
            mf = STATIC_MOBILE / "manifest.webmanifest"
            if mf.is_file():
                self._bytes(200, mf.read_bytes(), "application/manifest+json; charset=utf-8", cache="max-age=300")
                return True
        if p == "/n/icon.svg":
            icon = STATIC_MOBILE / "icon.svg"
            if icon.is_file():
                self._bytes(200, icon.read_bytes(), "image/svg+xml; charset=utf-8", cache="max-age=86400")
                return True
        return False

    def _read_body(self, *, max_bytes: int = 200_000) -> dict[str, Any]:
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0:
            return {}
        if length > max_bytes:
            raise ValueError("payload too large")
        raw = self.rfile.read(length)
        data = json.loads(raw.decode("utf-8"))
        return data if isinstance(data, dict) else {}

    def do_OPTIONS(self) -> None:  # noqa: N802
        self.send_response(204)
        self._cors()
        self.end_headers()

    def do_GET(self) -> None:  # noqa: N802
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"
        qs = parse_qs(parsed.query)

        if self._serve_mobile(parsed.path.split("?", 1)[0]):
            return

        if path in ("/", "/health"):
            ips = _lan_ips()
            port = hub_port()
            tls_port = hub_tls_port()
            phone_urls = [f"http://{ip}:{port}/n" for ip in ips[:4]]
            camera_urls = [f"https://127.0.0.1:{tls_port}/n"] + [
                f"https://{ip}:{tls_port}/n" for ip in ips[:4]
            ]
            self._json(
                200,
                {
                    "ok": True,
                    "service": "calt.focus.wearables_hub",
                    "version": _HUB_VERSION,
                    "port": port,
                    "tls_port": tls_port,
                    "lan_ips": ips,
                    "phone_nutri": phone_urls,
                    "camera_nutri": camera_urls,
                    "hint": (
                        "Windows Chrome webcam → https://127.0.0.1:8766/n "
                        "(accept cert once). Amazfit still uses http://:8765"
                    ),
                },
            )
            return

        # Life Tracker daily (Focus) — same shape as Study /api/life/daily/{day}
        if path.startswith("/api/life/daily"):
            day_part = path[len("/api/life/daily") :].lstrip("/") or "today"
            day = _today_local() if day_part in ("", "today") else day_part[:10]
            self._json(200, load_life(day))
            return

        # NutriNode (Focus-local meal log + food search)
        if path.startswith("/api/nutrition"):
            code, payload = handle_nutrition("GET", path, qs, None)
            self._json(code, payload)
            return

        if path == "/api/assistant/todos":
            data = _read_json(ASSISTANT_TODOS)
            items = data.get("items") if isinstance(data.get("items"), list) else []
            sealed = data.get("sealed") if isinstance(data.get("sealed"), str) else ""
            self._json(200, {"ok": True, "items": items, "sealed": sealed})
            return

        if path == "/api/backup/file":
            # Encrypted phone backup + rules envelope kept on this PC (no cloud account).
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            name = (qs.get("name") or [""])[0]
            if name not in BACKUP_FILE_NAMES:
                self._json(400, {"ok": False, "detail": "unknown backup file"})
                return
            target = BACKUP_DIR / name
            if not target.is_file():
                self._json(404, {"ok": False, "detail": "no backup yet"})
                return
            self._bytes(200, target.read_bytes(), "application/octet-stream")
            return

        if path == "/api/plan/gemini":
            # Plan-phase advisor state: latest proposal + saved goals. PC-local only.
            if not _plan_gemini_allowed(self):
                return
            adv = _plan_advisor()
            if adv is None:
                self._json(503, {"ok": False, "detail": "plan advisor unavailable"})
                return
            self._json(200, {"ok": True, "goals": adv.goals_text_for_ui(), "proposal": adv.preview_proposal(adv.latest_proposal())})
            return

        if path in ("/api/focus/now", "/api/focus/bible", "/api/screen/summary", "/api/goals/today", "/api/blocker/profiles") and phone_bridge is not None:
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            if path == "/api/focus/now":
                snapshot = phone_bridge.focus_now(BEHAVIOR)
                try:
                    from _gw_pipe import gateway

                    reading = gateway("reading_goal.status", timeout_ms=500)
                    if reading.get("ok"):
                        snapshot["reading_goal"] = reading.get("reading_goal")
                except Exception:
                    pass  # Older enforcers and offline PCs can still report the focus snapshot.
                self._json(200, snapshot)
            elif path == "/api/focus/bible":
                self._json(200, phone_bridge.bible_today(BEHAVIOR))
            elif path == "/api/screen/summary":
                try:
                    days = int((qs.get("days") or ["10"])[0])
                except ValueError:
                    days = 10
                self._json(200, phone_bridge.screen_summary(BEHAVIOR, days))
            elif path == "/api/blocker/profiles":
                self._json(200, phone_bridge.blocker_profiles_get(BEHAVIOR))
            else:
                self._json(200, phone_bridge.goals_today(BEHAVIOR))
            return

        if path == "/screen" and phone_bridge is not None:
            html = phone_bridge.screen_html(BEHAVIOR).encode("utf-8")
            self.send_response(200)
            self._cors()
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(html)))
            self.end_headers()
            self.wfile.write(html)
            return

        if path == "/api/pc/clipboard":
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            code, payload = _pc_clipboard_get()
            self._json(code, payload)
            return

        if path == "/api/notes/tree":
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            self._json(200, {"ok": True, "files": note_tree(), "dirs": note_dirs()})
            return

        if path.startswith("/api/srs/"):
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            import urllib.request

            sub = path[len("/api/srs/"):]
            qstr = f"?{parsed.query}" if parsed.query else ""
            try:
                with urllib.request.urlopen(f"http://127.0.0.1:8000/api/learn/srs/{sub}{qstr}", timeout=10) as resp:
                    self._json(resp.status, json.loads(resp.read().decode("utf-8")))
            except Exception as exc:
                self._json(502, {"ok": False, "detail": f"Learning Service :8000 unavailable: {exc}"})
            return

        if path == "/api/notes/file":
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            rel = (qs.get("path") or [""])[0]
            payload = note_file_payload(rel)
            if payload is None:
                self._json(404, {"ok": False, "detail": "note not found"})
                return
            self._json(200 if payload.get("ok", True) else 413, payload)
            return

        if path.startswith("/api/wearables/zepp"):
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return

            if path.endswith("/health") or path == "/api/wearables/zepp/health":
                self._json(
                    200,
                    {
                        "ok": True,
                        "service": "calt.focus.phone_hub",
                        "hub": "focus",
                        "version": _HUB_VERSION,
                        "last_sync": _read_json(SYNC_PATH),
                    },
                )
                return

            if path.endswith("/plans") or path == "/api/wearables/zepp/plans":
                try:
                    hours = int((qs.get("horizon_hours") or ["24"])[0])
                    past = int((qs.get("past_hours") or ["1"])[0])
                except ValueError:
                    hours, past = 24, 1
                # Watch keeps the short list; the phone calendar asks for a week (past_hours > 1).
                plans = _plans(min(hours, 24 * 31), min(past, 24 * 31), limit=40 if past <= 1 else 400)
                sync = _read_json(SYNC_PATH)
                sync["last_plans_at"] = _now_iso()
                sync["last_plan_count"] = len(plans)
                _write_json(SYNC_PATH, sync)
                self._json(200, {"ok": True, "plans": plans, "count": len(plans)})
                return

            self._json(404, {"ok": False, "detail": "unknown wearables route"})
            return

        self._json(404, {"ok": False, "detail": "not found"})

    def do_PUT(self) -> None:  # noqa: N802
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"
        qs = parse_qs(parsed.query)
        if path != "/api/backup/file":
            self._json(404, {"ok": False, "detail": "not found"})
            return
        if not _auth_ok(self):
            self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
            return
        name = (qs.get("name") or [""])[0]
        if name not in BACKUP_FILE_NAMES:
            self._json(400, {"ok": False, "detail": "unknown backup file"})
            return
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0:
            self._json(400, {"ok": False, "detail": "empty body"})
            return
        if length > BACKUP_MAX_BYTES:
            self._json(413, {"ok": False, "detail": "backup too large"})
            return
        raw = self.rfile.read(length)
        BACKUP_DIR.mkdir(parents=True, exist_ok=True)
        tmp = BACKUP_DIR / (name + ".tmp")
        with _BACKUP_LOCK:
            tmp.write_bytes(raw)
            os.replace(tmp, BACKUP_DIR / name)
        threading.Thread(target=_after_backup_write, args=(name,), daemon=True).start()
        self._json(200, {"ok": True, "bytes": len(raw), "updated_at": _now_iso()})

    def do_POST(self) -> None:  # noqa: N802
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"
        qs = parse_qs(parsed.query)

        if path == "/api/voice/tts":
            # Phone narration proxy: same neural voice as desktop (Learning Service :8000).
            if not _auth_ok(self):
                return self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
            try:
                size = int(self.headers.get("Content-Length") or 0)
            except ValueError:
                size = 0
            if size <= 0 or size > 16384:
                return self._json(400, {"ok": False, "detail": "Bad TTS request"})
            body = self.rfile.read(size)
            try:
                import urllib.request
                req = urllib.request.Request(
                    "http://127.0.0.1:8000/api/voice/tts",
                    data=body,
                    headers={"Content-Type": "application/json"},
                    method="POST",
                )
                with urllib.request.urlopen(req, timeout=30) as upstream:
                    audio = upstream.read()
            except Exception:
                return self._json(502, {"ok": False, "detail": "Learning service TTS unavailable"})
            self.send_response(200)
            self.send_header("Content-Type", "audio/mpeg")
            self.send_header("Content-Length", str(len(audio)))
            self._cors()
            self.end_headers()
            self.wfile.write(audio)
            return

        if path == "/api/voice/transcribe":
            voice = REPO / ".cache" / "voice"
            token = self.headers.get("X-Calt-Voice", "")
            try:
                expected = (voice/"token").read_text(encoding="ascii").strip()
            except OSError:
                expected = ""
            if (not isinstance(self.connection, ssl.SSLSocket) or self.headers.get("Origin")
                    or not token.isascii() or len(expected) != 43 or not secrets.compare_digest(token, expected)):
                return self._json(403, {"ok": False})
            try:
                size = int(self.headers.get("Content-Length", "0"))
            except ValueError:
                size = 0
            if not 6400 <= size <= 960000 or size % 2:
                return self._json(400, {"ok": False})
            if not _VOICE_LOCK.acquire(blocking=False):
                return self._json(429, {"ok": False})
            try:
                self.connection.settimeout(10)
                pcm = self.rfile.read(size)
                if len(pcm) != size:
                    return self._json(400, {"ok": False})
                result = subprocess.run(
                    [str(voice/"env/Scripts/python.exe"), str(REPO/"scripts/run/voice_worker.py")],
                    input=pcm, capture_output=True, timeout=70, check=True,
                    creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
                return self._json(200, json.loads(result.stdout))
            except (subprocess.SubprocessError, OSError, ValueError):
                return self._json(503, {"ok": False})
            finally:
                _VOICE_LOCK.release()

        if path == "/api/bodycare/legs":
            if not isinstance(self.connection, ssl.SSLSocket) or self.headers.get("Origin"):
                return self._json(403, {"ok": False})
            token = self.headers.get("X-Calt-Session", "")
            size = self.headers.get("Content-Length")
            if len(token) != 32 or not token.isascii() or size not in ("76800", "0"):
                return self._json(400, {"ok": False})
            local = http.client.HTTPConnection("127.0.0.1", 8766, timeout=2)
            try:
                self.connection.settimeout(3)
                data = self.rfile.read(int(size))
                if len(data) != int(size):
                    return self._json(400, {"ok": False})
                local.request("POST", "/phone-frame", data, {"X-Calt-Session": token})
                response = local.getresponse()
                return self._json(response.status, json.loads(response.read(2048)))
            except (OSError, http.client.HTTPException, ValueError):
                return self._json(503, {"ok": False})
            finally:
                local.close()

        if path == "/api/health/scale":
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid PC Hub key"})
                return
            try:
                body = self._read_body(max_bytes=32768)
                received = _sync_scale_readings(body.get("readings"))
            except (OSError, KeyError, TypeError, json.JSONDecodeError):
                self._json(400, {"ok": False, "detail": "Could not read the scale measurements"})
                return
            except ValueError as exc:
                self._json(400, {"ok": False, "detail": str(exc)})
                return
            self._json(200, {"ok": True, "received": received})
            return

        if path == "/api/goals/reading/webhook":
            if self.client_address[0] not in ("127.0.0.1", "::1", "::ffff:127.0.0.1"):
                self._json(403, {"ok": False, "detail": "Reading webhook is local to the PC"})
                return
            token = os.environ.get("CALT_READING_WEBHOOK_TOKEN", "")
            provided = self.headers.get("Authorization", "")
            if not token or not secrets.compare_digest(
                provided.encode("utf-8"), ("Bearer " + token).encode("utf-8")
            ):
                self._json(401, {"ok": False, "detail": "Invalid reading webhook token"})
                return
            try:
                body = self._read_body(max_bytes=1024)
            except ValueError:
                self._json(400, {"ok": False, "detail": "Invalid webhook body"})
                return
            minutes = body.get("minutes") if isinstance(body, dict) else None
            if type(minutes) is not int or not 0 <= minutes <= 1440:
                self._json(400, {"ok": False, "detail": "minutes must be an integer from 0 to 1440"})
                return
            try:
                from _gw_pipe import gateway

                result = gateway("reading_goal.set_minutes", {"minutes": minutes})
            except Exception:
                self._json(503, {"ok": False, "detail": "Enforcer unavailable"})
                return
            self._json(200 if result.get("ok") else 503, result)
            return

        if path == "/api/notes/mkdir":
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            try:
                body = self._read_body(max_bytes=16_000)
            except Exception:
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            payload = note_mkdir(str(body.get("path") or "").strip())
            self._json(200 if payload.get("ok") else 400, payload)
            return

        if path == "/api/notes/move":
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            try:
                body = self._read_body(max_bytes=16_000)
            except Exception:
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            payload = note_move(str(body.get("src") or "").strip(), str(body.get("dst") or "").strip())
            self._json(200 if payload.get("ok") else 400, payload)
            return

        if path == "/api/notes/file":
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            try:
                body = self._read_body(max_bytes=16_000_000)
            except ValueError as e:
                self._json(413, {"ok": False, "detail": str(e)})
                return
            except json.JSONDecodeError:
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            rel = str(body.get("path") or (qs.get("path") or [""])[0] or "").strip()
            text = body.get("text") if isinstance(body.get("text"), str) else None
            b64 = body.get("base64") if isinstance(body.get("base64"), str) else None
            payload = note_write(rel, text=text, b64=b64)
            self._json(200 if payload.get("ok") else 400, payload)
            return

        if path == "/api/assistant/todos":
            try:
                body = self._read_body(max_bytes=600_000)
            except ValueError as e:
                self._json(413, {"ok": False, "detail": str(e)})
                return
            except json.JSONDecodeError:
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            items = body.get("items") if isinstance(body.get("items"), list) else []
            sealed = body.get("sealed") if isinstance(body.get("sealed"), str) else ""
            if sealed:
                _write_json(
                    ASSISTANT_TODOS,
                    {"ok": True, "updated_at": _now_iso(), "items": [], "sealed": sealed[:500_000]},
                )
                self._json(200, {"ok": True, "sealed": True})
                return
            _write_json(
                ASSISTANT_TODOS,
                {"ok": True, "updated_at": _now_iso(), "items": items[:200]},
            )
            self._json(200, {"ok": True, "count": len(items[:200])})
            return

        if path == "/api/pc/launch":
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            try:
                body = self._read_body(max_bytes=4_000)
            except (ValueError, json.JSONDecodeError):
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            body = body if isinstance(body, dict) else {}
            code, payload = _pc_launch(str(body.get("action") or ""))
            self._json(code, payload)
            return

        if path == "/api/pc/control":
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            try:
                body = self._read_body(max_bytes=4_000)
            except (ValueError, json.JSONDecodeError):
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            body = body if isinstance(body, dict) else {}
            code, payload = _pc_control(str(body.get("action") or ""))
            self._json(code, payload)
            return

        if path == "/api/pc/clipboard":
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            try:
                body = self._read_body(max_bytes=60_000)
            except (ValueError, json.JSONDecodeError):
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            body = body if isinstance(body, dict) else {}
            text = body.get("text")
            if not isinstance(text, str):
                self._json(400, {"ok": False, "detail": "missing text"})
                return
            code, payload = _pc_clipboard_set(text)
            self._json(code, payload)
            return

        if path == "/api/pc/clipboard/image":
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            try:
                body = self._read_body(max_bytes=16_500_000)
            except ValueError as e:
                self._json(413, {"ok": False, "detail": str(e)})
                return
            except json.JSONDecodeError:
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            body = body if isinstance(body, dict) else {}
            b64 = body.get("image_b64")
            if not isinstance(b64, str) or not b64.strip():
                self._json(400, {"ok": False, "detail": "missing image_b64"})
                return
            mime = str(body.get("mime") or "image/png")
            code, payload = _pc_clipboard_set_image(b64, mime)
            self._json(code, payload)
            return

        if path == "/api/plan/gemini":
            if not _plan_gemini_allowed(self):
                return
            adv = _plan_advisor()
            if adv is None:
                self._json(503, {"ok": False, "detail": "plan advisor unavailable"})
                return
            try:
                body = self._read_body(max_bytes=400_000)
            except (ValueError, json.JSONDecodeError):
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            goals = body.get("goals")
            if goals is not None and not isinstance(goals, str):
                self._json(400, {"ok": False, "detail": "goals must be text"})
                return
            try:
                days = max(1, min(30, int(body.get("days") or 14)))
            except (TypeError, ValueError):
                days = 14
            wake_hm = body.get("wake_hm") if isinstance(body.get("wake_hm"), str) else None
            bedtime_hm = body.get("bedtime_hm") if isinstance(body.get("bedtime_hm"), str) else None
            try:
                study_hours = body.get("study_hours_per_day")
                study_hours_per_day = float(study_hours) if study_hours is not None else None
            except (TypeError, ValueError):
                study_hours_per_day = None
            study_blocks = body.get("study_blocks")
            if study_blocks is not None and not isinstance(study_blocks, list):
                self._json(400, {"ok": False, "detail": "study_blocks must be a list"})
                return
            day_blocks = body.get("day_blocks")
            if day_blocks is not None and not isinstance(day_blocks, list):
                self._json(400, {"ok": False, "detail": "day_blocks must be a list"})
                return
            if not _PLAN_GEMINI_LOCK.acquire(blocking=False):
                self._json(429, {"ok": False, "detail": "a plan is already being generated"})
                return
            try:
                proposal = adv.run(
                    local_only=body.get("local_only") is True,
                    goals=goals,
                    days=days,
                    wake_hm=wake_hm,
                    bedtime_hm=bedtime_hm,
                    study_hours_per_day=study_hours_per_day,
                    study_blocks=study_blocks,
                    day_blocks=day_blocks,
                )
            except ValueError as exc:
                self._json(400, {"ok": False, "detail": str(exc)})
            except RuntimeError as exc:
                self._json(502, {"ok": False, "detail": f"Gemini unavailable: {exc}"})
            except Exception as exc:  # never leak internals/keys; log type only
                sys.stderr.write(f"[plan_gemini] {type(exc).__name__}\n")
                self._json(500, {"ok": False, "detail": "plan generation failed"})
            else:
                self._json(200, {"ok": True, "goals": adv.goals_text_for_ui(), "proposal": adv.preview_proposal(proposal)})
            finally:
                _PLAN_GEMINI_LOCK.release()
            return

        if path == "/api/plan/gemini/chat":
            if not _plan_gemini_allowed(self):
                return
            adv = _plan_advisor()
            if adv is None:
                self._json(503, {"ok": False, "detail": "plan advisor unavailable"})
                return
            try:
                body = self._read_body(max_bytes=400_000)
            except (ValueError, json.JSONDecodeError):
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            message = body.get("message")
            if not isinstance(message, str):
                self._json(400, {"ok": False, "detail": "message must be text"})
                return
            try:
                days = body.get("days")
                days_n = max(1, min(30, int(days))) if days is not None else None
            except (TypeError, ValueError):
                days_n = None
            wake_hm = body.get("wake_hm") if isinstance(body.get("wake_hm"), str) else None
            bedtime_hm = body.get("bedtime_hm") if isinstance(body.get("bedtime_hm"), str) else None
            try:
                study_hours = body.get("study_hours_per_day")
                study_hours_per_day = float(study_hours) if study_hours is not None else None
            except (TypeError, ValueError):
                study_hours_per_day = None
            study_blocks = body.get("study_blocks")
            if study_blocks is not None and not isinstance(study_blocks, list):
                self._json(400, {"ok": False, "detail": "study_blocks must be a list"})
                return
            day_blocks = body.get("day_blocks")
            if day_blocks is not None and not isinstance(day_blocks, list):
                self._json(400, {"ok": False, "detail": "day_blocks must be a list"})
                return
            if not _PLAN_GEMINI_LOCK.acquire(blocking=False):
                self._json(429, {"ok": False, "detail": "a plan is already being generated"})
                return
            try:
                proposal = adv.chat(
                    message,
                    days=days_n,
                    wake_hm=wake_hm,
                    bedtime_hm=bedtime_hm,
                    study_hours_per_day=study_hours_per_day,
                    study_blocks=study_blocks,
                    day_blocks=day_blocks,
                )
            except ValueError as exc:
                self._json(400, {"ok": False, "detail": str(exc)})
            except RuntimeError as exc:
                self._json(502, {"ok": False, "detail": f"Gemini unavailable: {exc}"})
            except Exception as exc:
                sys.stderr.write(f"[plan_gemini] chat {type(exc).__name__}\n")
                self._json(500, {"ok": False, "detail": "plan chat failed"})
            else:
                self._json(200, {"ok": True, "goals": adv.goals_text_for_ui(), "proposal": adv.preview_proposal(proposal)})
            finally:
                _PLAN_GEMINI_LOCK.release()
            return

        if path == "/api/plan/gemini/applied":
            if not _plan_gemini_allowed(self):
                return
            adv = _plan_advisor()
            if adv is None:
                self._json(503, {"ok": False, "detail": "plan advisor unavailable"})
                return
            try:
                body = self._read_body(max_bytes=500_000)
            except (ValueError, json.JSONDecodeError):
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            assignments = body.get("assignments")
            if assignments is not None and not isinstance(assignments, list):
                self._json(400, {"ok": False, "detail": "assignments must be a list"})
                return
            proposal_id = body.get("proposal_id") if isinstance(body.get("proposal_id"), str) else None
            current = adv.preview_proposal(adv.latest_proposal())
            if not current or current.get("proposal_id") != proposal_id:
                return self._json(409, {"ok": False, "detail": "Draft changed. Reload the plan."})
            try:
                saved = adv.mark_assignments_applied(assignments=assignments, proposal_id=proposal_id)
            except Exception as exc:
                sys.stderr.write(f"[plan_gemini] applied {type(exc).__name__}\n")
                self._json(500, {"ok": False, "detail": "could not save assignments"})
                return
            self._json(200, {"ok": True, "assignments": saved})
            return

        if path in ("/api/focus/bible/done", "/api/phone/day", "/api/blocker/profiles") and phone_bridge is not None:
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            try:
                # /api/phone/day carries recent spend events + todos + journal; allow more room.
                body = self._read_body(max_bytes=150_000 if path == "/api/phone/day" else 50_000)
            except (ValueError, json.JSONDecodeError):
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            body = body if isinstance(body, dict) else {}
            if path == "/api/focus/bible/done":
                code, payload = phone_bridge.bible_mark(str(body.get("slot") or ""), bool(body.get("done", True)))
                self._json(code, payload)
            elif path == "/api/blocker/profiles":
                self._json(200, phone_bridge.blocker_profiles_save(BEHAVIOR, body))
            else:
                self._json(200, phone_bridge.save_phone_day(BEHAVIOR, body))
            return

        if path.startswith("/api/nutrition"):
            # Photo analyze sends base64 JPEG/PNG — allow ~8MB JSON for that route only.
            max_bytes = 10_000_000 if path.rstrip("/").endswith("/analyze-photo") else 200_000
            try:
                body = self._read_body(max_bytes=max_bytes)
            except ValueError as e:
                self._json(413, {"ok": False, "detail": str(e)})
                return
            except json.JSONDecodeError:
                self._json(400, {"ok": False, "detail": "invalid JSON"})
                return
            code, payload = handle_nutrition("POST", path, qs, body)
            self._json(code, payload)
            return

        self._json(404, {"ok": False, "detail": "not found"})

    def do_DELETE(self) -> None:  # noqa: N802
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"
        qs = parse_qs(parsed.query)
        if path == "/api/notes/file":
            if not _auth_ok(self):
                self._json(401, {"ok": False, "detail": "Invalid wearable ingest key"})
                return
            rel = (qs.get("path") or [""])[0]
            payload = note_delete(rel)
            self._json(200 if payload.get("ok") else 400, payload)
            return
        if path.startswith("/api/nutrition"):
            code, payload = handle_nutrition("DELETE", path, qs, None)
            self._json(code, payload)
            return
        self._json(404, {"ok": False, "detail": "not found"})


def _start_https(host: str, tls_port: int) -> ThreadingHTTPServer | None:
    try:
        from hub_tls import ensure_hub_cert
    except ImportError:
        print("  HTTPS camera port skipped (hub_tls missing)", flush=True)
        return None
    try:
        cert, key = ensure_hub_cert()
        https = ThreadingHTTPServer((host, tls_port), Handler)
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.minimum_version = ssl.TLSVersion.TLSv1_2
        ctx.load_cert_chain(certfile=str(cert), keyfile=str(key))
        https.socket = ctx.wrap_socket(https.socket, server_side=True)
        t = threading.Thread(target=https.serve_forever, name="hub-https", daemon=True)
        t.start()
        return https
    except Exception as exc:
        print(f"  HTTPS camera port failed: {exc}", flush=True)
        return None


def main() -> int:
    BEHAVIOR.mkdir(parents=True, exist_ok=True)
    DAYS_DIR.mkdir(parents=True, exist_ok=True)
    LIFE_DAYS_DIR.mkdir(parents=True, exist_ok=True)
    host = hub_host()
    port = hub_port()
    tls_port = hub_tls_port()
    server = ThreadingHTTPServer((host, port), Handler)
    https = _start_https(host, tls_port)
    try:
        from ipad_companion import start_ipad
        start_ipad(BEHAVIOR)
    except Exception as exc:
        print(f"iPad companion unavailable ({type(exc).__name__})", flush=True)
    ips = _lan_ips()
    print(f"Focus phone hub v{_HUB_VERSION} on http://{host}:{port}", flush=True)
    if https:
        print(f"  camera HTTPS     -> https://127.0.0.1:{tls_port}/n  (Windows Chrome — accept cert once)", flush=True)
        for ip in ips[:4]:
            print(f"  camera HTTPS LAN -> https://{ip}:{tls_port}/n", flush=True)
    print(f"  PC HTTP fallback -> http://127.0.0.1:{port}/n", flush=True)
    for ip in ips[:4]:
        print(f"  phone HTTP       -> http://{ip}:{port}/n", flush=True)
    print(f"  token -> {expected_key()}", flush=True)
    print(f"  mirrors -> {BEHAVIOR}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nstopped", flush=True)
        if https:
            https.shutdown()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
