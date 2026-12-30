"""
Phone bridge for the Calt Focus Android app (served by wearables_hub.py on the phone port).

Reads the same mirrors the enforcer publishes (plan_blocks.json, softland_policy.json,
bible_devotion.json) so the phone shows the PC's current block and Bible slots, and
forwards Bible "done" marks to calt_enforcer over its command pipe so the PC gate clears.

Block → mode mapping must stay in step with GateModeForBlock in
backend/calt_enforcer/src/plan_gate.cpp.
"""
from __future__ import annotations

import json
import os
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any

_SKIP_STATUS = {"done", "cancelled", "rolled"}


def gate_mode_for_block(category: str, title: str) -> str:
    c = (category or "").lower()
    t = (title or "").lower()
    if c == "spiritual" or any(k in t for k in ("bible", "prayer", "proverbs", "psalm")):
        return "study"
    if c in ("study", "coursework", "work") or "scaler" in t:
        return "study"
    if "sleep" in t:
        return "study"
    if c in ("break", "free", "reward", "leisure", "rest", "downtime", "relax", "buffer") or any(
        k in t for k in ("free time", "freetime", "relax", "break", "chill")
    ):
        return "free"
    if c in ("food", "meal") or any(k in t for k in ("breakfast", "lunch", "dinner", "meal", "snack")):
        return "free"
    return "none"


def _read(path: Path) -> dict[str, Any]:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except Exception:
        return {}


def _parse_utc(s: Any) -> datetime | None:
    if not s:
        return None
    try:
        d = datetime.fromisoformat(str(s).replace("Z", "+00:00"))
    except ValueError:
        return None
    return d if d.tzinfo else d.replace(tzinfo=timezone.utc)


def _parse_local(s: Any) -> datetime | None:
    if not s or s == "null":
        return None
    try:
        return datetime.fromisoformat(str(s)[:19])
    except ValueError:
        return None


def _block_view(b: dict[str, Any], start: datetime, end: datetime) -> dict[str, Any]:
    ls, le = start.astimezone(), end.astimezone()
    return {
        "id": b.get("id"),
        "title": b.get("title") or "Block",
        "category": b.get("category") or "",
        "mode": gate_mode_for_block(str(b.get("category") or ""), str(b.get("title") or "")),
        "start_at": start.isoformat(),
        "end_at": end.isoformat(),
        "start_clock": ls.strftime("%H:%M"),
        "end_clock": le.strftime("%H:%M"),
    }


def focus_now(behavior: Path) -> dict[str, Any]:
    now = datetime.now(timezone.utc)
    local_now = datetime.now()
    today = local_now.date().isoformat()

    blocks = _read(behavior / "plan_blocks.json").get("blocks") or []
    current = None
    upcoming = None
    for b in blocks:
        if not isinstance(b, dict) or str(b.get("status") or "").lower() in _SKIP_STATUS:
            continue
        start, end = _parse_utc(b.get("start_at")), _parse_utc(b.get("end_at"))
        if not start or not end:
            continue
        if start <= now < end and current is None:
            current = _block_view(b, start, end)
        elif start > now and (upcoming is None or start.isoformat() < upcoming["start_at"]):
            upcoming = _block_view(b, start, end)

    soft = _read(behavior / "softland_policy.json")
    goals = soft.get("goals") if isinstance(soft.get("goals"), dict) else {}
    runtime = soft.get("runtime") if isinstance(soft.get("runtime"), dict) else {}
    enabled = bool(soft.get("softland_enabled"))

    morning = bool(goals.get("bible_done")) and goals.get("bible_done_for_date") == today
    afternoon = goals.get("bible_afternoon_for_date") == today
    evening = goals.get("bible_evening_for_date") == today
    minutes = local_now.hour * 60 + local_now.minute
    bible_pending = (not morning) or (minutes >= 12 * 60 and not afternoon) or (
        minutes >= 17 * 60 and not evening
    )
    plan_confirmed = goals.get("plan_confirmed_for_date") == today

    free_until = _parse_local(runtime.get("free_until"))
    free_open = bool(runtime.get("reward_day_active")) or (free_until is not None and free_until > local_now)

    if not enabled:
        effective, reason = "open", "SoftLand is off on the PC"
    elif bible_pending:
        effective, reason = "bible", "Read your Bible slot to open the day"
    elif current and current["mode"] == "free" and plan_confirmed:
        effective, reason = "free", f"{current['title']} until {current['end_clock']}"
    elif free_open:
        effective, reason = "free", "Free time" + (f" until {free_until:%H:%M}" if free_until else "")
    elif current and current["mode"] == "study":
        effective, reason = "focus", f"{current['title']} until {current['end_clock']}"
    else:
        effective, reason = "focus", "Distractions blocked outside free blocks"

    cur_title = str((current or {}).get("title") or "").lower()
    cur_tag = str((current or {}).get("tag") or (current or {}).get("mode") or "").lower()
    if effective in ("free", "open"):
        blocker_profile = "free"
    elif effective == "bible":
        blocker_profile = "bible"
    elif effective == "bedtime":
        blocker_profile = "bedtime"
    elif any(k in f"{cur_title} {cur_tag}" for k in ("strict", "deep", "exam", "sprint", "lock")):
        blocker_profile = "strict"
    else:
        blocker_profile = "focus"

    return {
        "ok": True,
        "now": now.isoformat(),
        "effective": effective,
        "blocker_profile": blocker_profile,
        "reason": reason,
        "block": current,
        "next": upcoming,
        "plan_confirmed": plan_confirmed,
        "softland_enabled": enabled,
        "free_until": runtime.get("free_until"),
        "bible": {"morning": morning, "afternoon": afternoon, "evening": evening},
    }


_BIBLE_BOOKS: list[dict[str, Any]] | None = None


def _bible_books() -> list[dict[str, Any]]:
    global _BIBLE_BOOKS
    if _BIBLE_BOOKS is not None:
        return _BIBLE_BOOKS
    path = Path(__file__).resolve().parents[2] / "data" / "productivity" / "bible" / "structured" / "web.json"
    try:
        doc = json.loads(path.read_text(encoding="utf-8"))
        books = doc.get("books") if isinstance(doc, dict) else []
        _BIBLE_BOOKS = books if isinstance(books, list) else []
    except Exception:
        _BIBLE_BOOKS = []
    return _BIBLE_BOOKS


def bible_chapter(book: str, chapter: Any) -> list[dict[str, Any]]:
    needle = "".join(ch for ch in str(book or "").lower() if ch.isalnum())
    try:
        number = int(chapter)
    except (TypeError, ValueError):
        return []
    for item in _bible_books():
        if not isinstance(item, dict):
            continue
        names = "".join(ch for ch in str(item.get("name") or item.get("id") or "").lower() if ch.isalnum())
        if names != needle:
            continue
        chapters = item.get("chapters") if isinstance(item.get("chapters"), list) else []
        if number < 1 or number > len(chapters):
            return []
        raw = chapters[number - 1] if isinstance(chapters[number - 1], list) else []
        verses = []
        for i, verse in enumerate(raw, start=1):
            if isinstance(verse, str):
                verses.append({"number": i, "text": verse})
            elif isinstance(verse, dict):
                verses.append({"number": int(verse.get("number") or i), "text": str(verse.get("text") or "").strip()})
        return verses
    return []


def bible_today(behavior: Path) -> dict[str, Any]:
    doc = _read(behavior / "bible_devotion.json")

    def slot(name: str, chapter: Any) -> dict[str, Any]:
        part = doc.get(name) if isinstance(doc.get(name), dict) else {}
        ch = chapter if isinstance(chapter, dict) else part
        book = (ch or {}).get("book") or part.get("book")
        chapter_no = (ch or {}).get("chapter") or part.get("chapter")
        return {
            "book": book,
            "chapter": chapter_no,
            "label": (ch or {}).get("label") or part.get("label") or (f"{book} {chapter_no}" if book else ""),
            "done": bool(part.get("done") or (ch or {}).get("done")),
            "prayer": part.get("prayer") or part.get("lords_prayer") or "",
            "notes": part.get("notes") or "",
            "note": part.get("note") or "",
            "verses": bible_chapter(str(book or ""), chapter_no),
        }

    return {
        "ok": bool(doc),
        "day": doc.get("day"),
        "morning": slot("morning", doc.get("today_chapter")),
        "afternoon": slot("afternoon", None),
        "evening": slot("evening", None),
    }


def journal_today(behavior: Path) -> dict[str, Any]:
    doc = _read(behavior / "journal_today.json")
    entry = doc.get("journal_entry")
    if isinstance(entry, dict):
        text = str(entry.get("content") or "")
    else:
        text = str(entry or "")
    return {
        "ok": bool(doc),
        "day": doc.get("day"),
        "written": bool(doc.get("journal_written")),
        "entry": text,
    }


def journal_save(text: str) -> tuple[int, dict[str, Any]]:
    content = (text or "").strip()
    if not content:
        return 400, {"ok": False, "detail": "journal is empty"}
    try:
        from _gw_pipe import gateway
    except Exception as e:  # pragma: no cover
        return 503, {"ok": False, "detail": f"enforcer pipe client unavailable: {e}"}
    try:
        res = gateway(
            "journal.upsert",
            {"user_id": 1, "title": "iPad", "content": content[:8000], "entry_date": datetime.now().date().isoformat()},
        )
    except Exception as e:
        return 503, {"ok": False, "detail": f"Calt Focus enforcer not reachable: {e}"}
    ok = bool(res.get("ok", not res.get("error")))
    return (200 if ok else 409), {"ok": ok, "result": res}


def analytics_today(behavior: Path) -> dict[str, Any]:
    return {"ok": True, "goals": goals_today(behavior), "screen": screen_summary(behavior, days=7)}


def health_today(behavior: Path) -> dict[str, Any]:
    life = _read(behavior / "life_today.json")
    wearable = _read(behavior / "wearable_day.json")
    sleep = wearable.get("sleep") if isinstance(wearable.get("sleep"), dict) else {}
    body = _read(behavior / "body_care.json")
    sleep_date = str(sleep.get("start_at") or wearable.get("date") or wearable.get("synced_at") or "")[:10]
    return {
        "ok": True,
        "life": life,
        "sleep_score": sleep.get("score"),
        "sleep_minutes": sleep.get("total_min"),
        "sleep_date": sleep_date or None,
        "body_care": {
            "stands": body.get("stands") or body.get("stand_count"),
            "sit_minutes": body.get("sit_minutes"),
        },
    }


def spend_today(behavior: Path) -> dict[str, Any]:
    snap = _read(behavior / "phone_snapshot.json")
    budget = snap.get("budget") if isinstance(snap.get("budget"), dict) else {}
    return {
        "ok": True,
        "month": snap.get("month"),
        "month_spend_inr": snap.get("month_spend_inr") or 0,
        "budget_total_inr": budget.get("total") or snap.get("budget_total_inr") or 0,
        "by_category_inr": snap.get("by_category_inr") or {},
        "event_count": snap.get("total_events") or 0,
    }


def plan_calendar(behavior: Path, days: int = 7) -> dict[str, Any]:
    raw = _read(behavior / "plan_blocks.json")
    blocks = raw.get("blocks") if isinstance(raw.get("blocks"), list) else []
    local_now = datetime.now().astimezone()
    start_day = local_now.date()
    end_day = start_day + timedelta(days=max(1, min(days, 14)) - 1)
    days_map: dict[str, list[dict[str, Any]]] = {}
    cursor = start_day
    while cursor <= end_day:
        days_map[cursor.isoformat()] = []
        cursor += timedelta(days=1)

    now_utc = datetime.now(timezone.utc)
    for b in blocks:
        if not isinstance(b, dict):
            continue
        start, end = _parse_utc(b.get("start_at")), _parse_utc(b.get("end_at"))
        if not start or not end:
            continue
        local_start = start.astimezone()
        day = local_start.date()
        if day < start_day or day > end_day:
            # Overnight sleep that started yesterday still belongs on today if it ends today.
            local_end = end.astimezone()
            if not (local_start.date() < start_day <= local_end.date()):
                continue
            day = start_day
        view = _block_view(b, start, end)
        view["status"] = str(b.get("status") or "scheduled")
        view["category"] = str(b.get("category") or "")
        view["current"] = start <= now_utc < end
        days_map.setdefault(day.isoformat(), []).append(view)

    for items in days_map.values():
        items.sort(key=lambda item: str(item.get("start_at") or ""))

    routines = raw.get("routines") if isinstance(raw.get("routines"), list) else []
    return {
        "ok": True,
        "from": start_day.isoformat(),
        "to": end_day.isoformat(),
        "days": [{"date": day, "blocks": days_map[day]} for day in days_map],
        "routines": [
            {
                "title": r.get("title"),
                "category": r.get("category"),
                "start_time": r.get("start_time"),
                "end_time": r.get("end_time"),
                "days": r.get("days") or [],
                "enabled": bool(r.get("enabled", True)),
            }
            for r in routines
            if isinstance(r, dict)
        ],
    }


def bible_mark(slot: str, done: bool) -> tuple[int, dict[str, Any]]:
    if slot not in ("morning", "afternoon", "evening"):
        return 400, {"ok": False, "detail": "slot must be morning, afternoon or evening"}
    try:
        from _gw_pipe import gateway  # pywin32 named-pipe client
    except Exception as e:  # pragma: no cover
        return 503, {"ok": False, "detail": f"enforcer pipe client unavailable: {e}"}
    try:
        res = gateway("bible.devotion.done", {"user_id": 1, "slot": slot, "done": bool(done)})
    except Exception as e:
        return 503, {"ok": False, "detail": f"Calt Focus enforcer not reachable: {e}"}
    ok = bool(res.get("ok", not res.get("error")))
    return (200 if ok else 409), {"ok": ok, "result": res}


def save_phone_day(behavior: Path, body: dict[str, Any]) -> dict[str, Any]:
    day = str(body.get("date") or datetime.now().date().isoformat())[:10]
    record = {
        "date": day,
        "received_at": datetime.now(timezone.utc).isoformat(),
        "screen_minutes": int(body.get("screen_minutes") or 0),
        "distraction_minutes": int(body.get("distraction_minutes") or 0),
        "unlocks": int(body.get("unlocks") or 0),
        "top_apps": [
            {"label": str(a.get("label") or "")[:60], "minutes": int(a.get("minutes") or 0)}
            for a in (body.get("top_apps") or [])[:12]
            if isinstance(a, dict)
        ],
        "spend_inr": float(body.get("spend_inr") or 0),
        # Live month view (phone computes it; PC shows it without waiting for Drive).
        "month_spend_inr": float(body.get("month_spend_inr") or 0),
        "budget_total_inr": float(body.get("budget_total_inr") or 0),
        "spend_by_category_inr": {
            str(k)[:40]: float(v or 0)
            for k, v in (body.get("spend_by_category_inr") or {}).items()
            if isinstance(v, (int, float))
        } if isinstance(body.get("spend_by_category_inr"), dict) else {},
        "bible": body.get("bible") if isinstance(body.get("bible"), dict) else {},
    }
    out_dir = behavior / "phone_days"
    out_dir.mkdir(parents=True, exist_ok=True)
    text = json.dumps(record, indent=2)
    (out_dir / f"{day}.json").write_text(text, encoding="utf-8")
    if day == datetime.now().date().isoformat():
        (behavior / "phone_today.json").write_text(text, encoding="utf-8")
        _save_phone_snapshot(behavior, body, record)
    return {"ok": True, "date": day}


def _save_phone_snapshot(behavior: Path, body: dict[str, Any], record: dict[str, Any]) -> None:
    """Live phone spend rows / todos / journal for the PC Spend page (same shape as the Drive summary).

    Fields the phone leaves out (e.g. todos while its Personal Vault is on) keep their last value
    instead of being wiped, so a vault toggle never blanks the PC view.
    """
    path = behavior / "phone_snapshot.json"
    try:
        snap = json.loads(path.read_text(encoding="utf-8")) if path.is_file() else {}
    except Exception:
        snap = {}
    if not isinstance(snap, dict):
        snap = {}

    snap["synced_at"] = record["received_at"]
    snap["month"] = record["date"][:7]
    snap["month_spend_inr"] = record["month_spend_inr"]
    snap["budget"] = {"total": record["budget_total_inr"]}
    snap["by_category_inr"] = record["spend_by_category_inr"]

    events = body.get("recent_events")
    if isinstance(events, list):
        clean = []
        for e in events[:150]:
            if not isinstance(e, dict):
                continue
            try:
                amt = float(e.get("amount_inr"))
            except (TypeError, ValueError):
                continue
            clean.append(
                {
                    "id": str(e.get("id") or "")[:64],
                    "category": str(e.get("category") or "OTHER")[:40],
                    "title": str(e.get("title") or "")[:120],
                    "amount_inr": amt,
                    "time": str(e.get("time") or "")[:32],
                    "start_ms": int(e.get("start_ms") or 0),
                    "source": str(e.get("source") or "")[:24],
                }
            )
        snap["recent_events"] = clean
        snap["total_events"] = len(clean)

    todos = body.get("todos")
    if isinstance(todos, list):
        snap["todos"] = [
            {"text": str(t.get("title") or "")[:200], "done": bool(t.get("done"))}
            for t in todos[:60]
            if isinstance(t, dict) and str(t.get("title") or "").strip()
        ]
    journal = body.get("journal")
    if isinstance(journal, str):
        snap["journal"] = journal[:4000]

    tmp = path.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(snap, ensure_ascii=False), encoding="utf-8")
    os.replace(tmp, path)


_PC_DISTRACTION_CATS = frozenset(
    {"video streaming", "social media", "gaming", "entertainment", "distraction", "reddit", "youtube"}
)
_PC_STUDY_CATS = frozenset({"study", "coursework", "coding", "development", "reading", "productivity", "work"})


def _pc_screen_by_day(behavior: Path, days: int = 10) -> tuple[dict[str, dict[str, Any]], dict[str, int]]:
    """Reads PC tracked_sessions (read-only) + fg_live.json for per-day PC totals & today's top apps."""
    import sqlite3

    db_path = behavior.parent / "productivity.db"
    today_str = datetime.now().date().isoformat()
    cutoff = (datetime.now(timezone.utc) - timedelta(days=max(1, days) + 1)).isoformat()
    by_day: dict[str, dict[str, Any]] = {}
    today_apps: dict[str, float] = {}

    if db_path.is_file():
        try:
            con = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True, timeout=2.0)
            rows = con.execute(
                "SELECT start_time, end_time, app_name, category FROM tracked_sessions "
                "WHERE start_time >= ? AND end_time IS NOT NULL",
                (cutoff,),
            ).fetchall()
            con.close()
        except Exception:
            rows = []

        for st_s, en_s, app, cat in rows:
            st = _parse_utc(st_s)
            en = _parse_utc(en_s)
            if not st or not en or en <= st:
                continue
            dur_s = min((en - st).total_seconds(), 4 * 3600.0)
            local_day = st.astimezone().date().isoformat()
            d = by_day.setdefault(local_day, {"total_s": 0.0, "study_s": 0.0, "distract_s": 0.0})
            d["total_s"] += dur_s
            c = str(cat or "").strip().lower()
            if any(k in c for k in _PC_DISTRACTION_CATS):
                d["distract_s"] += dur_s
            elif any(k in c for k in _PC_STUDY_CATS):
                d["study_s"] += dur_s
            if local_day == today_str:
                label = str(app or "PC App").strip()
                if label.lower().endswith(".exe"):
                    label = label[:-4]
                today_apps[label] = today_apps.get(label, 0.0) + dur_s

    # Add open foreground window from fg_live.json if fresh and not idle
    fg = _read(behavior / "fg_live.json")
    if fg and not fg.get("idle"):
        try:
            s_ms = int(fg.get("started_unix_ms") or 0)
            u_ms = int(fg.get("updated_unix_ms") or 0)
            if u_ms > s_ms and (datetime.now().timestamp() * 1000 - u_ms) < 120_000:
                dur_s = min((u_ms - s_ms) / 1000.0, 2 * 3600.0)
                d = by_day.setdefault(today_str, {"total_s": 0.0, "study_s": 0.0, "distract_s": 0.0})
                d["total_s"] += dur_s
                exe = str(fg.get("exe") or "PC App").strip()
                if exe.lower().endswith(".exe"):
                    exe = exe[:-4]
                today_apps[exe] = today_apps.get(exe, 0.0) + dur_s
        except Exception:
            pass

    top_pc = {k: int(round(v / 60.0)) for k, v in sorted(today_apps.items(), key=lambda kv: -kv[1])[:12] if v >= 30}
    return by_day, top_pc


def _clamp_minutes(value: Any, cap: int = 1440) -> int:
    try:
        n = int(value or 0)
    except (TypeError, ValueError):
        n = 0
    return max(0, min(cap, n))


def load_ipad_day(behavior: Path, day: str | None = None) -> dict[str, Any]:
    day = (day or datetime.now().date().isoformat())[:10]
    doc = _read(behavior / "ipad_days" / f"{day}.json")
    if day == datetime.now().date().isoformat() and not doc:
        doc = _read(behavior / "ipad_today.json")
    return doc if isinstance(doc, dict) else {}


def save_ipad_day(behavior: Path, body: dict[str, Any]) -> dict[str, Any]:
    """Store iPad telemetry separately so Android phone_today.json stays intact."""
    day = str(body.get("date") or datetime.now().date().isoformat())[:10]
    prev = load_ipad_day(behavior, day)
    surfaces = body.get("surfaces") if isinstance(body.get("surfaces"), dict) else {}
    top_apps = body.get("top_apps") if isinstance(body.get("top_apps"), list) else []
    if not top_apps:
        top_apps = [
            {"label": str(label)[:60], "minutes": _clamp_minutes(minutes)}
            for label, minutes in surfaces.items()
        ]
    calt_minutes = _clamp_minutes(body.get("calt_minutes", prev.get("calt_minutes")))
    if "screen_minutes" in body and body.get("screen_minutes") is not None:
        screen_minutes = _clamp_minutes(body.get("screen_minutes"))
    else:
        screen_minutes = _clamp_minutes(prev.get("screen_minutes"))
    record = {
        "date": day,
        "received_at": datetime.now(timezone.utc).isoformat(),
        "device": "ipad",
        "screen_minutes": screen_minutes,
        "calt_minutes": calt_minutes,
        "distraction_minutes": _clamp_minutes(body.get("distraction_minutes", prev.get("distraction_minutes"))),
        "opens": _clamp_minutes(body.get("opens", prev.get("opens")), cap=10_000),
        "reading_minutes": _clamp_minutes(body.get("reading_minutes", prev.get("reading_minutes"))),
        "notes_minutes": _clamp_minutes(body.get("notes_minutes", prev.get("notes_minutes"))),
        "pencil_minutes": _clamp_minutes(body.get("pencil_minutes", prev.get("pencil_minutes"))),
        "top_apps": [
            {"label": str(a.get("label") or "")[:60], "minutes": _clamp_minutes(a.get("minutes"))}
            for a in (top_apps or prev.get("top_apps") or [])[:12]
            if isinstance(a, dict)
        ],
        "journal": str((body.get("journal") or prev.get("journal") or "")[:4000]),
        "last_note": str((body.get("last_note") or prev.get("last_note") or "")[:180]),
        "added": body.get("added") if isinstance(body.get("added"), list) else (prev.get("added") or []),
    }
    if record["screen_minutes"] <= 0:
        record["screen_minutes"] = record["calt_minutes"]
    out_dir = behavior / "ipad_days"
    out_dir.mkdir(parents=True, exist_ok=True)
    text = json.dumps(record, indent=2)
    (out_dir / f"{day}.json").write_text(text, encoding="utf-8")
    if day == datetime.now().date().isoformat():
        (behavior / "ipad_today.json").write_text(text, encoding="utf-8")
    return {"ok": True, "date": day, "ipad": record}


def screen_summary(behavior: Path, days: int = 10) -> dict[str, Any]:
    """Combined PC + Phone + iPad screen time for today and the last N days."""
    days = max(1, min(30, int(days)))
    today = datetime.now().date()
    today_str = today.isoformat()
    pc_by_day, pc_top = _pc_screen_by_day(behavior, days)

    history: list[dict[str, Any]] = []
    today_phone_doc: dict[str, Any] = {}
    today_ipad_doc: dict[str, Any] = {}
    for back in range(days - 1, -1, -1):
        d_str = (today - timedelta(days=back)).isoformat()
        pc_min = int(round((pc_by_day.get(d_str) or {}).get("total_s", 0.0) / 60.0))
        ph_doc = _read(behavior / "phone_days" / f"{d_str}.json")
        ip_doc = load_ipad_day(behavior, d_str)
        if d_str == today_str:
            today_phone_doc = ph_doc
            today_ipad_doc = ip_doc
        ph_min = int(ph_doc.get("screen_minutes") or 0)
        ip_min = int(ip_doc.get("screen_minutes") or 0)
        history.append(
            {
                "date": d_str,
                "pc_minutes": pc_min,
                "phone_minutes": ph_min,
                "ipad_minutes": ip_min,
                "combined_minutes": pc_min + ph_min + ip_min,
                "pc_hours": round(pc_min / 60.0, 2),
                "phone_hours": round(ph_min / 60.0, 2),
                "ipad_hours": round(ip_min / 60.0, 2),
                "combined_hours": round((pc_min + ph_min + ip_min) / 60.0, 2),
            }
        )

    pc_today = pc_by_day.get(today_str) or {}
    pc_min_today = int(round(pc_today.get("total_s", 0.0) / 60.0))
    pc_dist_today = int(round(pc_today.get("distract_s", 0.0) / 60.0))
    pc_study_today = int(round(pc_today.get("study_s", 0.0) / 60.0))
    ph_min_today = int(today_phone_doc.get("screen_minutes") or 0)
    ph_dist_today = int(today_phone_doc.get("distraction_minutes") or 0)
    ip_min_today = int(today_ipad_doc.get("screen_minutes") or 0)
    ip_dist_today = int(today_ipad_doc.get("distraction_minutes") or 0)
    ph_apps = today_phone_doc.get("top_apps") if isinstance(today_phone_doc.get("top_apps"), list) else []
    ip_apps = today_ipad_doc.get("top_apps") if isinstance(today_ipad_doc.get("top_apps"), list) else []
    pc_apps_list = [{"label": k, "minutes": v} for k, v in pc_top.items()]

    combined_apps = sorted(
        [{"label": f"PC · {a['label']}", "minutes": a["minutes"], "device": "pc"} for a in pc_apps_list]
        + [{"label": f"Phone · {a.get('label', '')}", "minutes": int(a.get("minutes") or 0), "device": "phone"} for a in ph_apps if isinstance(a, dict)]
        + [{"label": f"iPad · {a.get('label', '')}", "minutes": int(a.get("minutes") or 0), "device": "ipad"} for a in ip_apps if isinstance(a, dict)],
        key=lambda x: -x["minutes"],
    )[:16]

    return {
        "ok": True,
        "date": today_str,
        "today": {
            "pc_minutes": pc_min_today,
            "pc_study_minutes": pc_study_today,
            "pc_distraction_minutes": pc_dist_today,
            "phone_minutes": ph_min_today,
            "phone_distraction_minutes": ph_dist_today,
            "phone_unlocks": int(today_phone_doc.get("unlocks") or 0),
            "ipad_minutes": ip_min_today,
            "ipad_calt_minutes": int(today_ipad_doc.get("calt_minutes") or 0),
            "ipad_distraction_minutes": ip_dist_today,
            "ipad_opens": int(today_ipad_doc.get("opens") or 0),
            "combined_minutes": pc_min_today + ph_min_today + ip_min_today,
            "combined_distraction_minutes": pc_dist_today + ph_dist_today + ip_dist_today,
            "pc_top_apps": pc_apps_list,
            "phone_top_apps": ph_apps,
            "ipad_top_apps": ip_apps,
            "combined_top_apps": combined_apps,
        },
        "history": history,
    }


def goals_today(behavior: Path) -> dict[str, Any]:
    """Unified PC + Phone daily goal progress."""
    sc = screen_summary(behavior, days=1)["today"]
    fn = focus_now(behavior)
    soft = _read(behavior / "softland_policy.json")
    goals_cfg = soft.get("goals") if isinstance(soft.get("goals"), dict) else {}
    configured_focus = goals_cfg.get("daily_focus_minutes")
    focus_goal_min = configured_focus if type(configured_focus) is int and configured_focus >= 0 else 180
    distraction_cap_min = int(goals_cfg.get("combined_distraction_cap_minutes") or 90)
    screen_cap_min = int(goals_cfg.get("combined_screen_cap_minutes") or 480)

    bible_map = fn.get("bible") or {}
    bible_done = sum(1 for k in ("morning", "afternoon", "evening") if bible_map.get(k))
    pc_study = int(sc["pc_study_minutes"])
    comb_dist = int(sc["combined_distraction_minutes"])
    comb_screen = int(sc["combined_minutes"])

    # Simple 0..100 unified score: focus 40%, low distraction 30%, Bible 30%
    focus_pts = min(40, round(40 * pc_study / focus_goal_min)) if focus_goal_min else 0
    dist_pts = max(0, 30 - int(round(30 * max(0, comb_dist - distraction_cap_min / 2) / max(1, distraction_cap_min))))
    bible_pts = int(round(30 * bible_done / 3.0))

    return {
        "ok": True,
        "date": datetime.now().date().isoformat(),
        "score": min(100, focus_pts + dist_pts + bible_pts),
        "focus_minutes": pc_study,
        "focus_goal_minutes": focus_goal_min,
        "pc_distraction_minutes": sc["pc_distraction_minutes"],
        "phone_distraction_minutes": sc["phone_distraction_minutes"],
        "ipad_minutes": sc.get("ipad_minutes", 0),
        "ipad_calt_minutes": sc.get("ipad_calt_minutes", 0),
        "ipad_opens": sc.get("ipad_opens", 0),
        "combined_distraction_minutes": comb_dist,
        "distraction_cap_minutes": distraction_cap_min,
        "distraction_over": comb_dist > distraction_cap_min,
        "combined_screen_minutes": comb_screen,
        "screen_cap_minutes": screen_cap_min,
        "bible_done": bible_done,
        "bible_total": 3,
        "plan_confirmed": bool(fn.get("plan_confirmed")),
        "effective_mode": fn.get("effective"),
    }


def screen_html(behavior: Path) -> str:
    """Lightweight read-only PC browser view of PC / Phone / Combined screen time & goals."""
    sc = screen_summary(behavior, days=10)
    g = goals_today(behavior)
    t = sc["today"]

    def fmt(m: int) -> str:
        return f"{m // 60}h {m % 60}m" if m >= 60 else f"{m}m"

    def rows_html(items: list[dict[str, Any]]) -> str:
        if not items:
            return "<p class='muted'>No app data yet.</p>"
        peak = max(1, max(int(x.get("minutes") or 0) for x in items))
        out = []
        for x in items:
            m = int(x.get("minutes") or 0)
            pct = max(3, int(round(100 * m / peak)))
            lbl = str(x.get("label") or "").replace("<", "&lt;")
            out.append(
                f"<div class='row'><span class='lbl'>{lbl}</span>"
                f"<div class='bar'><div style='width:{pct}%'></div></div>"
                f"<span class='val'>{fmt(m)}</span></div>"
            )
        return "".join(out)

    return f"""<!doctype html>
<html><head><meta charset="utf-8"><title>Calt Focus — PC & Phone Screen Time</title>
<style>
body{{background:#0d0e10;color:#f2f2f0;font-family:system-ui,sans-serif;max-width:860px;margin:24px auto;padding:0 16px}}
.cards{{display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:12px;margin:16px 0}}
.card{{background:#16181c;border:1px solid #262930;border-radius:14px;padding:14px}}
.big{{font-size:28px;font-weight:700;color:#8fd6cc}}.muted{{color:#8e8e8a;font-size:12px}}
.tabs button{{background:#1c1f24;color:#f2f2f0;border:1px solid #2c3038;border-radius:999px;padding:6px 14px;margin-right:6px;cursor:pointer}}
.tabs button.on{{background:#8fd6cc;color:#000;font-weight:600}}
.row{{display:flex;align-items:center;gap:10px;margin:8px 0}}.lbl{{width:200px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}}
.bar{{flex:1;height:10px;background:#23262d;border-radius:5px;overflow:hidden}}.bar div{{height:100%;background:#8fd6cc}}
.val{{width:64px;text-align:right;color:#8fd6cc;font-weight:600}}
.pane{{display:none}}.pane.on{{display:block}}
</style></head><body>
<h2>Calt Focus — Screen Time &amp; Combined Goals ({sc['date']})</h2>
<div class="cards">
  <div class="card"><div class="muted">Combined Today</div><div class="big">{fmt(t['combined_minutes'])}</div><div class="muted">PC {fmt(t['pc_minutes'])} · Phone {fmt(t['phone_minutes'])} · iPad {fmt(t.get('ipad_minutes') or 0)}</div></div>
  <div class="card"><div class="muted">Combined Distraction</div><div class="big" style="color:{'#e05252' if g['distraction_over'] else '#8fd6cc'}">{fmt(g['combined_distraction_minutes'])} / {fmt(g['distraction_cap_minutes'])}</div><div class="muted">PC {fmt(g['pc_distraction_minutes'])} · Phone {fmt(g['phone_distraction_minutes'])}</div></div>
  <div class="card"><div class="muted">Daily Goal Score</div><div class="big">{g['score']}/100</div><div class="muted">Study {fmt(g['focus_minutes'])}/{fmt(g['focus_goal_minutes'])} · Bible {g['bible_done']}/3</div></div>
</div>
<div class="tabs">
  <button class="on" onclick="sw('comb',this)">Combined</button>
  <button onclick="sw('pc',this)">PC ({fmt(t['pc_minutes'])})</button>
  <button onclick="sw('ph',this)">Phone ({fmt(t['phone_minutes'])})</button>
</div>
<div class="card" style="margin-top:12px">
  <div id="comb" class="pane on">{rows_html(t['combined_top_apps'])}</div>
  <div id="pc" class="pane">{rows_html(t['pc_top_apps'])}</div>
  <div id="ph" class="pane">{rows_html(t['phone_top_apps'])}</div>
</div>
<div class="card" style="margin-top:12px;display:flex;gap:16px;align-items:center;flex-wrap:wrap">
  <img src="https://api.qrserver.com/v1/create-qr-code/?size=140x140&data=calt%3A%2F%2Fpair%3Furl%3Dhttp%253A%252F%252F100.104.103.47%253A8767%26key%3Dcalt-local-wearables" width="140" height="140" style="border-radius:10px;background:#fff;padding:6px" alt="Pair QR"/>
  <div>
    <div style="font-weight:600;margin-bottom:4px">Instant Phone Pairing</div>
    <div class="muted">In CALT Focus on Android, open Settings → Scan PC QR to auto-fill Hub URL &amp; key.</div>
    <div class="muted" style="margin-top:6px;font-family:monospace;font-size:11px">http://100.104.103.47:8767</div>
  </div>
</div>
<script>function sw(id,b){{document.querySelectorAll('.pane').forEach(p=>p.classList.remove('on'));document.getElementById(id).classList.add('on');document.querySelectorAll('.tabs button').forEach(x=>x.classList.remove('on'));b.classList.add('on');}}</script>
</body></html>"""


def blocker_profiles_get(behavior: Path) -> dict[str, Any]:
    path = behavior / "phone_blocker_profiles.json"
    doc = _read(path)
    profiles = doc.get("profiles") if isinstance(doc.get("profiles"), dict) else {}
    return {
        "ok": True,
        "updated_at": doc.get("updated_at"),
        "enabled": doc.get("enabled"),
        "profiles": profiles,
    }


def blocker_profiles_save(behavior: Path, body: dict[str, Any]) -> dict[str, Any]:
    path = behavior / "phone_blocker_profiles.json"
    clean: dict[str, list[str]] = {}
    raw = body.get("profiles") if isinstance(body.get("profiles"), dict) else {}
    for name in ("focus", "bible", "bedtime", "strict", "free"):
        pkgs = raw.get(name)
        if isinstance(pkgs, list):
            clean[name] = sorted({str(p).strip() for p in pkgs if str(p).strip()})[:200]
    doc = {
        "updated_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "enabled": bool(body.get("enabled", False)),
        "profiles": clean,
    }
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(doc, indent=2), encoding="utf-8")
    tmp.replace(path)
    return {"ok": True, **doc}


