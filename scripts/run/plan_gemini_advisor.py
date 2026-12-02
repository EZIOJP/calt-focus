#!/usr/bin/env python3
"""Plan-phase Gemini advisor: full-day JSON blocks + optional task queue packing.

Token-cheap design
  1. FE sends CURRENT_DAY_BLOCKS (sleep overnight, food, study, …) as JSON.
  2. Gemini returns revised day_blocks (may move/rename/add/remove any block)
     plus an optional task_queue for study content.
  3. Deterministic packer still fills study windows when useful; merges into day_blocks.
  4. Nothing is applied until the Plan UI writes blocks (enforcer gates).

Overnight sleep: end < start on the evening date (e.g. 23:00→06:30).

Usage
  python scripts/run/plan_gemini_advisor.py
  python scripts/run/plan_gemini_advisor.py --days 21
  python scripts/run/plan_gemini_advisor.py --dry-run
"""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
import uuid
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

REPO = HERE.parents[1]
BEHAVIOR = Path(os.environ.get("CALT_SYNC_BEHAVIOR") or REPO / "data" / "productivity" / "behavior")
GOALS_PATH = BEHAVIOR / "plan_goals_input.txt"
PLAN_BLOCKS_PATH = BEHAVIOR / "plan_blocks.json"
PROPOSAL_PATH = BEHAVIOR / "gemini_plan_proposal.json"
ASSIGNMENTS_PATH = BEHAVIOR / "gemini_task_assignments.json"
HISTORY_PATH = BEHAVIOR / "gemini_plan_history.jsonl"
EXPORT_PATH = BEHAVIOR / "productivity_export.json"
HISTORY_KEEP = 30
MAX_HORIZON_DAYS = 30
MAX_SLICES = 240

MODEL_CANDIDATES = ["gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-flash-latest"]

ROUTINE_CATEGORIES = {"personal", "spiritual", "food", "break", "commute", "exercise", "study"}
# Calendar / SoftLand-friendly task categories Gemini may assign.
TASK_CATEGORIES = {
    "study",
    "break",
    "personal",
    "food",
    "spiritual",
    "exercise",
    "commute",
    "review",
    "reading",
    "lecture",
    "sleep",
}
DAY_BLOCK_CATEGORIES = TASK_CATEGORIES | {"focus", "deep_work", "custom"}
MAX_DAY_BLOCKS = 80
# Categories that consume the productive day_cap when packing.
PRODUCTIVE_CATEGORIES = {"study", "review", "reading", "lecture"}
WEEKDAYS = ["mon", "tue", "wed", "thu", "fri", "sat", "sun"]
_CUSTOM_TYPE_RE = re.compile(r"[^a-z0-9]+")
# "Business Case Question 12" / "Q12" / "problem #7" — label, not duration.
_PROBLEM_LABEL_RE = re.compile(
    r"(?:^|[\s\-·])(?:question|case|problem|q)\s*#?\s*(\d{1,3})\s*$",
    re.IGNORECASE,
)

GOALS_TEMPLATE = """# Write your goals / topics here. Gemini reads this during Plan → AI.
# Example:
# - Finish Ch 4 lab report (about 6 focused hours)
# - Topic: proofs · Topic: graphs · Topic: DP
# - Gym 3x / week, Bible every morning
"""

SYSTEM_PROMPT = """You are the planning brain inside CALT Focus — not a passive packer.
Compare STATED GOALS with MEASURED export_context. Be honest. Do not flatter.

Take real leeway. Redesign the day. CURRENT_DAY_BLOCKS / routines are a starting sketch,
not a cage. Move breakfast, shorten lunch, shift spiritual, cut weak blocks, invent new
custom blocks (errands, calls, gym, deep-work labels), and lay MORE study blocks in a
sensible order so the calendar becomes a finished day the human can Apply.

Rules:
- day_blocks: FULL ordered wake→bed schedule per horizon day:
  {id?, date, end_date?, start, end, title, category, custom_type?}
  Times HH:MM 24h. Sleep MUST include both dates, e.g.
  date=evening, end_date=next morning, start=23:00, end=06:30
  (NEVER omit end_date or use 23:00→00:00).
- Be bold: edit routines freely; add/remove/resize; invent custom_type when useful
  (e.g. category "custom", custom_type "deep_work" / "errands" / "calls").
- Prefer many concrete study blocks from goals (25–90m each) with 10–20m breaks between,
  not one vague "Study" blob and empty hours. Labels like Q12–20 are problem IDs, not minutes
  (~25–50 min each unless the user gave a time).
- Dense chronological day — no multi-hour voids. Soft personal/wind-down only when topics
  are honestly exhausted for that day.
- task_queue mirrors the study story; every queue item should appear as day_blocks study slices.
- Max 80 day_blocks, max 24 tasks. No SoftLand rule changes; never disable porn filter /
  bedtime / device block.

Return ONLY JSON:
{
  "realism_score": 0-100,
  "confidence": "low"|"medium"|"high",
  "reality_check": "2-4 sentences with numbers",
  "day_blocks": [{"id":"sleep1","date":"YYYY-MM-DD","end_date":"YYYY-MM-DD","start":"23:00","end":"06:30","title":"Sleep","category":"sleep"}],
  "task_queue": [{"task_id":"t1","title":"…","estimated_minutes":60,"priority":1,"category":"study","custom_type":null}],
  "block_suggestions": [],
  "rule_suggestions": [],
  "questions": ["…"]
}
"""

CHAT_SYSTEM_PROMPT = """You are the planning brain refining a CALT Focus day via chat.
CURRENT_DAY_BLOCKS are editable clay — take leeway.

Rules:
- Return the SAME JSON contract as generate with a FULL revised day_blocks list.
- Freely edit routines, add custom blocks, reorder, split/merge study, invent titles.
- Fill the day with ordered study from goals; gaps ≥ 30m get real blocks, not emptiness.
- Overnight sleep: always set date + end_date (bed night → wake morning),
  e.g. date=2026-12-02 end_date=2026-12-03 start=23:00 end=06:30 — never →00:00.
- Q12–Q20 are problem labels, NOT minutes (~40 min each unless user says otherwise).
- Stable ids when the same logical block remains; new ids for new inventions.
- reply: 1–3 plain sentences (no markdown). questions: optional (max 3).

Return ONLY JSON:
{
  "reply": "…",
  "realism_score": 0-100,
  "confidence": "low"|"medium"|"high",
  "reality_check": "2-4 sentences with numbers",
  "day_blocks": [{"id":"…","date":"YYYY-MM-DD","end_date":"YYYY-MM-DD","start":"HH:MM","end":"HH:MM","title":"…","category":"sleep"}],
  "task_queue": [{"task_id":"t1","title":"…","estimated_minutes":60,"priority":1,"category":"study"}],
  "block_suggestions": [],
  "rule_suggestions": [],
  "questions": ["…"]
}
"""


def _read_json(path: Path) -> Any:
    try:
        return json.loads(path.read_text(encoding="utf-8-sig"))
    except (OSError, ValueError):
        return None


def _atomic_write(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(text, encoding="utf-8")
    os.replace(tmp, path)


def _hm_to_min(hm: str | None) -> int | None:
    m = re.fullmatch(r"\s*(\d{1,2}):(\d{2})\s*", hm or "")
    if not m:
        return None
    h, mi = int(m.group(1)), int(m.group(2))
    if h > 23 or mi > 59:
        return None
    return h * 60 + mi


def _min_to_hm(m: int) -> str:
    m = max(0, min(24 * 60 - 1, int(m)))
    return f"{m // 60:02d}:{m % 60:02d}"


def goals_text_for_ui() -> str:
    try:
        text = GOALS_PATH.read_text(encoding="utf-8-sig")
    except OSError:
        return ""
    lines = [ln for ln in text.splitlines() if not ln.lstrip().startswith("#")]
    return "\n".join(lines).strip()


def save_goals(text: str) -> None:
    body = (text or "").strip()[:6000]
    _atomic_write(GOALS_PATH, GOALS_TEMPLATE + "\n" + body + "\n")


def _clean_goals(text: str) -> str:
    lines = [ln for ln in (text or "").splitlines() if ln.strip() and not ln.lstrip().startswith("#")]
    goals = "\n".join(lines).strip()
    if len(goals) < 10:
        raise ValueError("No goals yet. Write a few lines about what you want to get done.")
    return goals[:6000]


def _read_goals(path: Path) -> str:
    if not path.is_file():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(GOALS_TEMPLATE, encoding="utf-8")
        raise ValueError(f"Write your goals in {path} first (template created), then run again.")
    return _clean_goals(path.read_text(encoding="utf-8-sig"))


def _window() -> dict[str, Any]:
    loop = _read_json(BEHAVIOR / "day_loop.json") or {}
    rollup = _read_json(BEHAVIOR / "day_rollup.json") or {}
    return {
        "wake": loop.get("wake_hm") or "06:30",
        "bed": loop.get("bedtime_hm") or "23:00",
        "daily_focus_goal_min": rollup.get("daily_focus_minutes") or loop.get("threshold_minutes"),
        "pre_study_game_cap_min": loop.get("pre_study_game_cap_min"),
    }


def _existing_routines() -> list[dict[str, Any]]:
    raw = _read_json(PLAN_BLOCKS_PATH)
    routines = raw.get("routines") if isinstance(raw, dict) else None
    out: list[dict[str, Any]] = []
    for r in routines or []:
        if not isinstance(r, dict) or r.get("enabled") is False:
            continue
        out.append({
            "id": r.get("id"),
            "title": str(r.get("title") or "")[:60],
            "category": str(r.get("category") or "").lower(),
            "start_time": r.get("start_time") or r.get("start"),
            "end_time": r.get("end_time") or r.get("end"),
            "days": r.get("days") or ["daily"],
        })
    return out[:20]


def _actuals(days: int) -> dict[str, Any]:
    try:
        import smart_timetable as st

        a = st._analyze_sessions(days=days)
    except Exception as exc:
        return {"tracked_data": f"unavailable ({type(exc).__name__})"}
    active = int(a.get("active_days") or 0)
    if not a.get("days_analyzed") or active == 0:
        return {"tracked_data": "none yet (no active tracked days in the window)"}
    prod = a.get("daily_prod_min") or {}
    hourly = a.get("hourly_prod_min") or [0] * 24
    return {
        "tracked_data": "ok",
        "active_days": active,
        "avg_productive_min_per_active_day": a.get("avg_productive_min_per_day"),
        "best_day_productive_min": max(prod.values()) if prod else None,
        "median_focus_streak_min": a.get("median_streak_min"),
        "planned_vs_done_ratio": a.get("completion_ratio"),
        "peak_productive_hours": sorted(range(24), key=lambda h: hourly[h], reverse=True)[:3],
    }


def _health_row(day: str) -> dict[str, Any]:
    """Mirror of productivity_export HealthRow — omit empty fields."""
    row: dict[str, Any] = {"date": day}
    life = _read_json(BEHAVIOR / "life_days" / f"{day}.json") or {}
    wear = _read_json(BEHAVIOR / "wearable_days" / f"{day}.json") or {}
    body = _read_json(BEHAVIOR / "body_care_days" / f"{day}.json") or {}
    phone = _read_json(BEHAVIOR / "phone_days" / f"{day}.json") or {}

    def put(key: str, val: Any) -> None:
        if val is None or val == "" or val == 0 or val == 0.0:
            return
        row[key] = val

    if isinstance(life, dict):
        put("sleep_hours", life.get("sleep_hours"))
        put("sleep_quality", life.get("sleep_quality"))
        put("steps", life.get("steps"))
        put("hr_last", life.get("hr_last"))
        put("stress", life.get("stress_level"))
        put("exercise_minutes", life.get("exercise_minutes"))
        put("study_minutes", life.get("study_minutes"))
        put("mood_score", life.get("mood_score"))
        put("meditation_minutes", life.get("meditation_minutes"))
        put("outdoor_minutes", life.get("outdoor_minutes"))
    if isinstance(wear, dict):
        put("sleep_hours", wear.get("sleep_hours") or row.get("sleep_hours"))
        put("sleep_score", wear.get("sleep_score"))
        put("steps", wear.get("steps") or row.get("steps"))
        put("hr_last", wear.get("hr_last") or row.get("hr_last"))
        put("stress", wear.get("stress") or row.get("stress"))
        put("calories", wear.get("calories"))
        put("distance_m", wear.get("distance_m"))
    if isinstance(body, dict):
        put("body_attention_avg", body.get("attention_pct_avg"))
        put("body_posture_avg", body.get("posture_score_avg"))
        put("body_present_minutes", body.get("present_minutes"))
        put("body_slouch_minutes", body.get("slouch_minutes"))
        put("body_distance_avg", body.get("distance_avg"))
        put("body_samples", body.get("samples"))
    if isinstance(phone, dict):
        put("phone_screen_min", phone.get("screen_minutes"))
        put("phone_distraction_min", phone.get("distraction_minutes"))
        put("spend_inr", phone.get("spend_inr"))
    return row if len(row) > 1 else {}


def _phone_snapshot_extras() -> dict[str, Any]:
    snap = _read_json(BEHAVIOR / "phone_drive_summary.json") or _read_json(BEHAVIOR / "phone_snapshot.json") or {}
    if not isinstance(snap, dict):
        return {}
    out: dict[str, Any] = {}
    if snap.get("month_spend_inr") is not None:
        out["month_spend_inr"] = snap.get("month_spend_inr")
    by_cat = snap.get("by_category_inr") or snap.get("spend_by_category_inr")
    if isinstance(by_cat, dict) and by_cat:
        out["spend_by_category_inr"] = {str(k)[:40]: v for k, v in list(by_cat.items())[:12]}
    todos = snap.get("todos")
    if isinstance(todos, list):
        titles = []
        for t in todos[:20]:
            if isinstance(t, dict) and t.get("title") and not t.get("done"):
                titles.append(str(t["title"])[:80])
            elif isinstance(t, str) and t.strip():
                titles.append(t.strip()[:80])
        if titles:
            out["open_todos"] = titles
    return out


def _day_metrics_from_export_or_mirrors(days: int) -> list[dict[str, Any]]:
    """Prefer fresh productivity_export.json by_day; else assemble from mirrors + smart_timetable."""
    export = _read_json(EXPORT_PATH)
    rows: list[dict[str, Any]] = []
    today = datetime.now().astimezone().date()
    start = today - timedelta(days=days - 1)

    if isinstance(export, dict):
        by_day = (export.get("by_day") or (export.get("tables") or {}).get("day_metrics") or [])
        health = {(h.get("date")): h for h in ((export.get("tables") or {}).get("health_days") or []) if isinstance(h, dict)}
        for d in by_day if isinstance(by_day, list) else []:
            if not isinstance(d, dict) or not d.get("date"):
                continue
            try:
                day = datetime.strptime(str(d["date"])[:10], "%Y-%m-%d").date()
            except ValueError:
                continue
            if not (start <= day <= today):
                continue
            row = {k: d.get(k) for k in ("date", "weekday", "planned_minutes", "actual_minutes", "productive_minutes", "session_count", "block_count") if d.get(k) is not None}
            h = health.get(d["date"])
            if isinstance(h, dict):
                for k, v in h.items():
                    if k in ("date", "weekday", "source", "synced_at", "has_life", "has_wearable", "has_body_care"):
                        continue
                    if v not in (None, "", 0, 0.0, False):
                        row[k] = v
            phone = _health_row(str(d["date"]))
            for k in ("phone_screen_min", "phone_distraction_min", "spend_inr"):
                if k in phone:
                    row[k] = phone[k]
            rows.append(row)
        if rows:
            rows.sort(key=lambda r: r.get("date") or "")
            return rows[-days:]

    prod: dict[str, float] = {}
    planned: dict[str, float] = {}
    try:
        import smart_timetable as st

        a = st._analyze_sessions(days=days)
        prod = a.get("daily_prod_min") or {}
        planned = a.get("daily_planned_min") or {}
    except Exception:
        pass
    for i in range(days):
        day = (start + timedelta(days=i)).isoformat()
        row = _health_row(day)
        if day in prod:
            row["productive_minutes"] = round(prod[day])
        if day in planned:
            row["planned_minutes"] = round(planned[day])
        if len(row) > 1:
            rows.append(row)
    return rows


def _previous_proposals(n: int = 3) -> list[dict[str, Any]]:
    try:
        lines = HISTORY_PATH.read_text(encoding="utf-8").splitlines()
    except OSError:
        return []
    out: list[dict[str, Any]] = []
    for ln in lines[-n:]:
        try:
            p = json.loads(ln)
        except ValueError:
            continue
        out.append({
            "when": p.get("generated_at"),
            "realism_score": p.get("realism_score"),
            "reality_check": str(p.get("reality_check") or "")[:400],
            "task_count": len(p.get("task_queue") or []),
        })
    return out


def gather_context(days: int = 14) -> dict[str, Any]:
    lookback = min(max(days, 7), 21)
    return {
        "window": _window(),
        "measured": _actuals(lookback),
        "export_context": {
            "lookback_days": lookback,
            "by_day": _day_metrics_from_export_or_mirrors(lookback),
            "phone_summary": _phone_snapshot_extras(),
        },
        "existing_routines": _existing_routines(),
        "previous_proposals": _previous_proposals(),
    }


def _build_user_prompt(
    goals: str,
    ctx: dict[str, Any],
    horizon_days: int,
    overrides: dict[str, Any],
    study_blocks: list[dict[str, Any]],
    day_blocks: list[dict[str, Any]] | None = None,
) -> str:
    def j(x: Any) -> str:
        return json.dumps(x, ensure_ascii=False)

    now = datetime.now().astimezone()
    ov = {k: v for k, v in overrides.items() if v is not None}
    capacity = 0
    for b in study_blocks:
        s, e = _hm_to_min(b.get("start")), _hm_to_min(b.get("end"))
        if s is not None and e is not None and e > s:
            capacity += e - s
    compact_study = [
        {
            "id": b.get("id"),
            "date": b.get("date"),
            "start": b.get("start"),
            "end": b.get("end"),
            "title": str(b.get("title") or "")[:40],
        }
        for b in study_blocks[:80]
    ]
    compact_day = [
        {
            "id": b.get("id"),
            "date": b.get("date"),
            **({"end_date": b["end_date"]} if b.get("end_date") else {}),
            "start": b.get("start"),
            "end": b.get("end"),
            "title": str(b.get("title") or "")[:48],
            "category": b.get("category"),
            **({"custom_type": b["custom_type"]} if b.get("custom_type") else {}),
        }
        for b in (day_blocks or [])[:MAX_DAY_BLOCKS]
    ]
    return (
        f"TODAY: {now.strftime('%Y-%m-%d (%A)')}, local time {now.strftime('%H:%M')}\n"
        f"HORIZON_DAYS: {horizon_days}\n"
        f"STUDY_CAPACITY_HINT_MINUTES: {capacity} across {len(study_blocks)} study windows\n\n"
        f"STATED GOALS / TOPICS:\n{goals}\n\n"
        f"PACING HINTS:\n{j(ov) if ov else 'none'}\n"
        f"CURRENT WAKE/BED + TARGETS:\n{j(ctx['window'])}\n\n"
        f"PACE / MEASURED:\n{j(ctx['measured'])}\n\n"
        f"EXPORT_CONTEXT (day metrics + health + phone; aggregates only):\n{j(ctx['export_context'])}\n\n"
        f"CURRENT_DAY_BLOCKS (clay — redesign freely; fill gaps; sleep overnight end<start):\n"
        f"{j(compact_day) if compact_day else 'none — invent a full ordered day from wake/bed + goals'}\n\n"
        f"STUDY WINDOWS (hint only — you may ignore and place study wherever it fits):\n{j(compact_study)}\n\n"
        f"EXISTING ROUTINES (editable — move/resize/drop/replace with better custom blocks):\n"
        f"{j(ctx['existing_routines']) if ctx['existing_routines'] else 'none'}\n\n"
        f"PREVIOUS PROPOSALS:\n{j(ctx['previous_proposals']) if ctx['previous_proposals'] else 'none'}\n\n"
        "Take leeway: more ordered study blocks from goals, edited routines, custom types as needed.\n"
    )


def _parse_json(text: str) -> dict[str, Any] | None:
    if not text:
        return None
    m = re.search(r"\{.*\}", text, re.S)
    if not m:
        return None
    try:
        obj = json.loads(m.group(0))
    except ValueError:
        return None
    return obj if isinstance(obj, dict) else None


def _ask_gemini(
    user_prompt: str,
    *,
    system_prompt: str | None = None,
    max_tokens: int = 2400,
    timeout: float = 45.0,
) -> tuple[str, dict[str, Any]]:
    import nutrition_vision as nv

    last_err = "no model answered"
    for model in [os.environ.get("NUTRITION_VISION_MODEL"), *MODEL_CANDIDATES]:
        if not model:
            continue
        text = nv._gemini_generate_parts(
            [{"text": user_prompt}],
            system_prompt=system_prompt or SYSTEM_PROMPT,
            model=model,
            timeout=timeout,
            max_tokens=max_tokens,
        )
        if text:
            parsed = _parse_json(text)
            if parsed is not None:
                return model, parsed
            last_err = f"{model} returned non-JSON"
        else:
            last_err = f"{model} failed"
    raise RuntimeError(last_err)


def _proposal_from_result(
    *,
    model: str,
    result: dict[str, Any],
    task_queue: list[dict[str, Any]],
    assignments: list[dict[str, Any]],
    summary: dict[str, Any],
    horizon: int,
    blocks: list[dict[str, Any]],
    measured: dict[str, Any],
    chat: list[dict[str, str]] | None = None,
    proposal_id: str | None = None,
    day_blocks: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    proposed_blocks = [
        {
            "date": a["date"],
            "start": a["start"],
            "end": a["end"],
            "title": a["block_title"],
            "category": a.get("category") or "study",
            "task_id": a["task_id"],
            "parent_block_id": a.get("parent_block_id"),
            **({"custom_type": a["custom_type"]} if a.get("custom_type") else {}),
        }
        for a in assignments
    ]
    day_out = [
        {
            k: b[k]
            for k in (
                "id", "date", "end_date", "start", "end", "title",
                "category", "custom_type", "overnight", "minutes",
            )
            if k in b and b[k] is not None
        }
        for b in (day_blocks or [])
    ]
    # Prefer full-day JSON for calendar paint when present.
    if day_out:
        proposed_blocks = [
            {
                "date": b["date"],
                **({"end_date": b["end_date"]} if b.get("end_date") else {}),
                "start": b["start"],
                "end": b["end"],
                "title": b["title"],
                "category": b.get("category") or "personal",
                **({"custom_type": b["custom_type"]} if b.get("custom_type") else {}),
                **({"overnight": True} if b.get("overnight") else {}),
            }
            for b in day_out
        ]
    proposal = {
        "generated_at": datetime.now().isoformat(timespec="seconds"),
        "model": model,
        "horizon_days": horizon,
        "measured": measured,
        "applied": False,
        "note": (
            "Gemini redesigns the full day (routines, custom blocks, ordered study). "
            "Clarify can reshape anything. SoftLand follows categories/times after Apply."
        ),
        "realism_score": result.get("realism_score"),
        "confidence": result.get("confidence"),
        "reality_check": result.get("reality_check"),
        "study_blocks_in_range": len(blocks),
        "day_blocks": day_out,
        "task_queue": [
            {
                k: t[k]
                for k in ("task_id", "title", "estimated_minutes", "priority", "category", "custom_type")
                if k in t and t[k] is not None
            }
            for t in task_queue
        ],
        "assignments": assignments,
        "assign_summary": summary,
        "proposed_blocks": proposed_blocks,
        "block_suggestions": result.get("block_suggestions")
        if isinstance(result.get("block_suggestions"), list)
        else [],
        "rule_suggestions": result.get("rule_suggestions")
        if isinstance(result.get("rule_suggestions"), list)
        else [],
        "questions": result.get("questions") if isinstance(result.get("questions"), list) else [],
        "chat": chat or [],
        "proposal_id": proposal_id or str(uuid.uuid4())[:8],
    }
    _atomic_write(PROPOSAL_PATH, json.dumps(proposal, indent=2, ensure_ascii=False))
    _atomic_write(
        ASSIGNMENTS_PATH,
        json.dumps(
            {
                "generated_at": proposal["generated_at"],
                "proposal_id": proposal["proposal_id"],
                "horizon_days": horizon,
                "applied": False,
                "assignments": assignments,
                "summary": summary,
            },
            indent=2,
            ensure_ascii=False,
        ),
    )
    _append_history(proposal)
    return proposal


def _normalize_days(raw: Any) -> list[str]:
    if raw is None:
        return ["daily"]
    if isinstance(raw, str):
        raw = [raw]
    if not isinstance(raw, list):
        return ["daily"]
    out: list[str] = []
    for d in raw:
        s = str(d).strip().lower()[:3]
        if s in ("dai", "all", "eve"):
            return ["daily"]
        if s in WEEKDAYS and s not in out:
            out.append(s)
        elif str(d).strip().lower() == "daily":
            return ["daily"]
    return out or ["daily"]


def validate_skeleton(raw: Any, window: dict[str, Any], overrides: dict[str, Any]) -> dict[str, Any]:
    wake = _hm_to_min(overrides.get("wake_hm")) or _hm_to_min((raw or {}).get("wake_hm") if isinstance(raw, dict) else None) or _hm_to_min(window.get("wake")) or 6 * 60 + 30
    bed = _hm_to_min(overrides.get("bedtime_hm")) or _hm_to_min((raw or {}).get("bedtime_hm") if isinstance(raw, dict) else None) or _hm_to_min(window.get("bed")) or 23 * 60
    if bed <= wake:
        bed = min(24 * 60 - 1, wake + 16 * 60)

    routines_in = (raw or {}).get("routines") if isinstance(raw, dict) else []
    routines: list[dict[str, Any]] = []
    occupied: list[tuple[int, int]] = []
    for r in routines_in if isinstance(routines_in, list) else []:
        if not isinstance(r, dict):
            continue
        s, e = _hm_to_min(r.get("start_time") or r.get("start")), _hm_to_min(r.get("end_time") or r.get("end"))
        title = str(r.get("title") or "").strip()[:60]
        cat = str(r.get("category") or "personal").lower()
        if s is None or e is None or e <= s or not title:
            continue
        if cat == "sleep" or cat not in ROUTINE_CATEGORIES:
            cat = "personal"
        if s < wake or e > bed:
            continue
        if any(s < te and e > ts for ts, te in occupied):
            continue
        occupied.append((s, e))
        routines.append({
            "title": title,
            "category": cat,
            "start_time": _min_to_hm(s),
            "end_time": _min_to_hm(e),
            "days": _normalize_days(r.get("days")),
        })
        if len(routines) >= 8:
            break

    slots_in = (raw or {}).get("study_slots") if isinstance(raw, dict) else []
    study_hours = overrides.get("study_hours_per_day")
    study_budget = int(round(float(study_hours) * 60)) if study_hours is not None else None
    slots: list[dict[str, Any]] = []
    used = 0
    for sl in slots_in if isinstance(slots_in, list) else []:
        if not isinstance(sl, dict):
            continue
        s, e = _hm_to_min(sl.get("start")), _hm_to_min(sl.get("end"))
        if s is None or e is None or e - s < 25:
            continue
        if s < wake or e > bed:
            continue
        if any(s < te and e > ts for ts, te in occupied):
            continue
        dur = e - s
        if study_budget is not None and used + dur > study_budget + 15:
            e = s + max(25, study_budget - used)
            if e - s < 25:
                continue
            dur = e - s
        occupied.append((s, e))
        used += dur
        slots.append({
            "start": _min_to_hm(s),
            "end": _min_to_hm(e),
            "title": str(sl.get("title") or "Study")[:40],
            "category": "study",
        })
        if len(slots) >= 4:
            break

    # Fallback: one midday study slot if Gemini forgot.
    if not slots:
        s = max(wake + 60, 9 * 60)
        e = min(bed - 60, s + (study_budget or 120))
        if e - s >= 25:
            slots.append({"start": _min_to_hm(s), "end": _min_to_hm(e), "title": "Study", "category": "study"})

    return {
        "wake_hm": _min_to_hm(wake),
        "bedtime_hm": _min_to_hm(bed),
        "routines": routines,
        "study_slots": slots,
    }


def _normalize_task_category(raw_cat: Any, custom_type: Any = None) -> tuple[str, str | None]:
    """Return (calendar_category, custom_type_or_none)."""
    cat = str(raw_cat or "study").strip().lower()
    ctype_raw = str(custom_type or "").strip().lower()[:32] or None
    if cat == "custom" or (cat and cat not in TASK_CATEGORIES and cat != "focus"):
        slug_src = ctype_raw or (cat if cat not in ("custom", "focus", "") else "task")
        slug = _CUSTOM_TYPE_RE.sub("_", slug_src).strip("_")[:24] or "task"
        # Keep SoftLand-safe: unknown cats paint as personal-colored custom label,
        # but we still store the slug as category so the calendar can show it.
        if slug in TASK_CATEGORIES:
            return slug, None
        return slug, slug
    if cat == "focus" or cat == "deep_work":
        return "study", None
    if cat not in TASK_CATEGORIES:
        return "study", None
    if cat == "break":
        return "break", None
    return cat, ctype_raw if cat == "personal" and ctype_raw else None


def _block_title_for(category: str, title: str, custom_type: str | None = None) -> str:
    label = {
        "study": "Study",
        "break": "Break",
        "personal": "Personal",
        "food": "Food",
        "spiritual": "Spiritual",
        "exercise": "Exercise",
        "commute": "Commute",
        "review": "Review",
        "reading": "Reading",
        "lecture": "Lecture",
    }.get(category)
    if not label:
        pretty = (custom_type or category or "Task").replace("_", " ").strip()
        label = pretty[:1].upper() + pretty[1:] if pretty else "Task"
    return f"{label} · {title}"[:80]


def validate_task_queue(raw: Any, measured: dict[str, Any]) -> list[dict[str, Any]]:
    best = measured.get("best_day_productive_min")
    avg = measured.get("avg_productive_min_per_active_day")
    pace_cap = None
    try:
        base = float(best or avg or 90)
        pace_cap = int(base * 1.25)
    except (TypeError, ValueError):
        pace_cap = 120

    out: list[dict[str, Any]] = []
    for i, t in enumerate(raw if isinstance(raw, list) else []):
        if not isinstance(t, dict):
            continue
        title = str(t.get("title") or "").strip()[:80]
        if not title:
            continue
        cat, ctype = _normalize_task_category(t.get("category"), t.get("custom_type") or t.get("type"))
        try:
            mins = int(t.get("estimated_minutes") or t.get("minutes") or (15 if cat == "break" else 45))
        except (TypeError, ValueError):
            mins = 15 if cat == "break" else 45
        # Problem/case numbers in the title are labels — never treat them as minutes.
        # Cap per-item estimates when the title clearly ends with Q12 / Case 7 / etc.
        if cat != "break" and _PROBLEM_LABEL_RE.search(title) and mins > 50:
            mins = 40
        # Breaks can be short; focus work stays ≥25.
        lo = 10 if cat == "break" else 25
        mins = max(lo, min(240, mins))
        tid = str(t.get("task_id") or f"t{i + 1}").strip()[:32] or f"t{i + 1}"
        # Prefer Q12-style title so "Question 12" + "40 min" never reads as "1240".
        m_label = _PROBLEM_LABEL_RE.search(title)
        if m_label and re.search(r"(?:question|case|problem)\s*#?\s*\d+\s*$", title, re.I):
            stem = _PROBLEM_LABEL_RE.sub("", title).strip(" -·")
            title = f"{stem} Q{m_label.group(1)}".strip()[:80] if stem else f"Q{m_label.group(1)}"
        try:
            pri = int(t.get("priority") or i + 1)
        except (TypeError, ValueError):
            pri = i + 1
        item = {
            "task_id": tid,
            "title": title,
            "estimated_minutes": mins,
            "priority": pri,
            "category": cat,
            "remaining_minutes": mins,
        }
        if ctype:
            item["custom_type"] = ctype
        out.append(item)
        if len(out) >= 24:
            break
    out.sort(key=lambda x: x["priority"])
    # Soft clamp total queue vs horizon capacity is done in assigner.
    _ = pace_cap
    return out


def normalize_study_blocks(raw: Any) -> list[dict[str, Any]]:
    """Accept FE/hub list of existing study blocks: id, date, start, end, title, category."""
    out: list[dict[str, Any]] = []
    for b in raw if isinstance(raw, list) else []:
        if not isinstance(b, dict):
            continue
        date_s = str(b.get("date") or "")[:10]
        start = str(b.get("start") or "").strip()
        end = str(b.get("end") or "").strip()
        # Also accept start_at / end_at ISO
        if (not start or not end) and b.get("start_at"):
            sa = str(b.get("start_at") or "")
            ea = str(b.get("end_at") or "")
            if "T" in sa:
                date_s = date_s or sa[:10]
                start = start or sa[11:16]
            if "T" in ea:
                end = end or ea[11:16]
        s_m, e_m = _hm_to_min(start), _hm_to_min(end)
        if not date_s or s_m is None or e_m is None or e_m - s_m < 25:
            continue
        cat = str(b.get("category") or "study").lower()
        title = str(b.get("title") or "Study")
        if cat not in ("study", "focus", "deep_work") and "study" not in title.lower():
            # Only study-like capacity
            if cat not in ("", "study"):
                continue
        try:
            bid = int(b["id"]) if b.get("id") is not None else None
        except (TypeError, ValueError):
            bid = None
        out.append({
            "id": bid,
            "date": date_s,
            "start": _min_to_hm(s_m),
            "end": _min_to_hm(e_m),
            "title": title[:80],
            "category": "study",
        })
    out.sort(key=lambda x: (x["date"], x["start"], x["id"] if x["id"] is not None else 0))
    return out


def _ymd_plus(date_s: str, days: int) -> str:
    try:
        d = datetime.strptime(date_s[:10], "%Y-%m-%d").date()
    except ValueError:
        return date_s[:10]
    return (d + timedelta(days=days)).isoformat()


def normalize_day_blocks(
    raw: Any,
    *,
    max_n: int = MAX_DAY_BLOCKS,
    wake_hm: str | None = None,
    bedtime_hm: str | None = None,
) -> list[dict[str, Any]]:
    """Full-day blocks. Sleep uses date + end_date (bed night → wake morning).

    Accepts legacy overnight (end < start, same date) and repairs short 23:00→00:00 stubs.
    """
    wake_default = _hm_to_min(wake_hm) or _hm_to_min(_window().get("wake")) or 6 * 60 + 30
    bed_default = _hm_to_min(bedtime_hm) or _hm_to_min(_window().get("bed")) or 23 * 60
    out: list[dict[str, Any]] = []
    for b in raw if isinstance(raw, list) else []:
        if not isinstance(b, dict):
            continue
        date_s = str(b.get("date") or "")[:10]
        end_date_s = str(b.get("end_date") or b.get("endDate") or "")[:10]
        start = str(b.get("start") or "").strip()
        end = str(b.get("end") or "").strip()
        if (not start or not end) and b.get("start_at"):
            sa = str(b.get("start_at") or "")
            ea = str(b.get("end_at") or "")
            if "T" in sa:
                date_s = date_s or sa[:10]
                start = start or sa[11:16]
            if "T" in ea:
                end_date_s = end_date_s or ea[:10]
                end = end or ea[11:16]
        s_m, e_m = _hm_to_min(start), _hm_to_min(end)
        if not date_s or s_m is None or e_m is None:
            continue
        raw_cat = str(b.get("category") or "personal").strip().lower()
        title_raw = str(b.get("title") or "")
        is_sleep = raw_cat == "sleep" or "sleep" in title_raw.lower()

        # Explicit end_date crossing midnight is the source of truth.
        if end_date_s and end_date_s > date_s:
            overnight = True
            try:
                d0 = datetime.strptime(date_s, "%Y-%m-%d").date()
                d1 = datetime.strptime(end_date_s, "%Y-%m-%d").date()
                day_span = (d1 - d0).days
            except ValueError:
                day_span = 1
            dur = day_span * 24 * 60 + e_m - s_m
        else:
            overnight = e_m <= s_m
            dur = (e_m + 24 * 60 - s_m) if overnight else (e_m - s_m)
            if overnight:
                end_date_s = _ymd_plus(date_s, 1)

        # Sleep must span bed→wake. Gemini often emits 23:00→00:00 (1h) — repair.
        if is_sleep:
            if not overnight or dur < 3 * 60:
                s_m = s_m if s_m >= 20 * 60 else bed_default
                e_m = wake_default
                overnight = True
                end_date_s = _ymd_plus(date_s, 1)
                dur = e_m + 24 * 60 - s_m
            elif not end_date_s or end_date_s <= date_s:
                end_date_s = _ymd_plus(date_s, 1)
            title_raw = title_raw or f"Sleep · {_min_to_hm(s_m)}—{_min_to_hm(e_m)}"

        if dur < 5 or dur > 16 * 60:
            continue
        cat, ctype = _normalize_task_category(raw_cat, b.get("custom_type"))
        if is_sleep:
            cat, ctype = "sleep", None
        title = (title_raw or cat.title())[:80]
        if is_sleep and overnight:
            title = f"Sleep · {_min_to_hm(s_m)}—{_min_to_hm(e_m)}"
        bid = b.get("id")
        if bid is not None:
            bid = str(bid)[:40]
        item: dict[str, Any] = {
            "id": bid,
            "date": date_s,
            "start": _min_to_hm(s_m),
            "end": _min_to_hm(e_m),
            "title": title,
            "category": cat,
            "overnight": overnight,
            "minutes": dur,
        }
        if overnight or (end_date_s and end_date_s != date_s):
            item["end_date"] = end_date_s or _ymd_plus(date_s, 1)
        if ctype:
            item["custom_type"] = ctype
        out.append(item)
        if len(out) >= max_n:
            break
    out.sort(key=lambda x: (x["date"], x["start"], str(x.get("id") or "")))
    return out


def load_day_blocks_from_mirror(horizon_days: int) -> list[dict[str, Any]]:
    """All plan_blocks.json entries in horizon (any category)."""
    data = _read_json(PLAN_BLOCKS_PATH)
    blocks = (data or {}).get("blocks") if isinstance(data, dict) else None
    if not isinstance(blocks, list):
        return []
    today = datetime.now().astimezone().date()
    end = today + timedelta(days=max(0, horizon_days - 1))
    raw: list[dict[str, Any]] = []
    for b in blocks:
        if not isinstance(b, dict):
            continue
        sa = str(b.get("start_at") or "")
        if len(sa) < 16:
            continue
        try:
            day = datetime.strptime(sa[:10], "%Y-%m-%d").date()
        except ValueError:
            continue
        if not (today <= day <= end):
            continue
        raw.append(b)
    return normalize_day_blocks(raw)


def study_blocks_from_day_blocks(day_blocks: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Study-like windows extracted from full day JSON for the packer."""
    studyish = []
    for b in day_blocks:
        cat = str(b.get("category") or "").lower()
        title = str(b.get("title") or "").lower()
        if cat in PRODUCTIVE_CATEGORIES or cat in ("study", "focus", "deep_work") or "study" in title:
            if b.get("overnight"):
                continue
            studyish.append({
                "id": int(b["id"]) if str(b.get("id") or "").isdigit() else None,
                "date": b["date"],
                "start": b["start"],
                "end": b["end"],
                "title": b.get("title") or "Study",
                "category": "study",
            })
    return normalize_study_blocks(studyish)


def _merge_day_blocks_with_assignments(
    day_blocks: list[dict[str, Any]],
    assignments: list[dict[str, Any]],
) -> list[dict[str, Any]]:
    """Keep non-study day blocks; replace study windows with packed assignment slices."""
    kept = [
        b for b in day_blocks
        if str(b.get("category") or "").lower() not in PRODUCTIVE_CATEGORIES
        and str(b.get("category") or "").lower() not in ("study", "focus", "deep_work")
    ]
    for a in assignments:
        cat = str(a.get("category") or "study").lower()
        item: dict[str, Any] = {
            "id": a.get("task_id") or f"a{len(kept)}",
            "date": a["date"],
            "start": a["start"],
            "end": a["end"],
            "title": a.get("block_title") or a.get("title") or "Study",
            "category": cat,
            "overnight": False,
            "minutes": int(a.get("minutes") or 0) or None,
        }
        if a.get("custom_type"):
            item["custom_type"] = a["custom_type"]
        kept.append(item)
    kept.sort(key=lambda x: (x["date"], x["start"], str(x.get("id") or "")))
    return kept[:MAX_DAY_BLOCKS]


def solidify_day_blocks(
    day_blocks: list[dict[str, Any]],
    task_queue: list[dict[str, Any]],
    overrides: dict[str, Any],
    *,
    gap_min: int = 30,
) -> list[dict[str, Any]]:
    """Fill wake→bed holes ≥ gap_min with ordered study/break blocks from the queue.

    Gemini often returns islands (breakfast, lunch, a few study slices) and leaves
    multi-hour voids. This pass solidifies each date into a continuous day.
    """
    window = _window()
    wake = _hm_to_min(overrides.get("wake_hm")) or _hm_to_min(window.get("wake")) or 6 * 60 + 30
    bed = _hm_to_min(overrides.get("bedtime_hm")) or _hm_to_min(window.get("bed")) or 23 * 60
    if bed <= wake:
        bed = min(24 * 60 - 1, wake + 16 * 60)

    # Remaining topic minutes to place into gaps (priority order).
    queue: list[dict[str, Any]] = []
    for t in task_queue:
        if not isinstance(t, dict):
            continue
        cat = str(t.get("category") or "study").lower()
        if cat not in PRODUCTIVE_CATEGORIES and cat not in ("study", "focus", ""):
            continue
        try:
            mins = int(t.get("estimated_minutes") or t.get("remaining_minutes") or 0)
        except (TypeError, ValueError):
            mins = 0
        if mins < 15:
            continue
        queue.append({
            "task_id": str(t.get("task_id") or f"t{len(queue)+1}"),
            "title": str(t.get("title") or "Study")[:80],
            "remaining": mins,
            "category": "study" if cat in ("", "focus", "deep_work") else cat,
        })
    # If the model under-specified study, invent focus chunks from study_hours so
    # solidify still lays real study instead of only personal buffers.
    try:
        study_h = float(overrides.get("study_hours_per_day") or 0)
    except (TypeError, ValueError):
        study_h = 0.0
    study_budget = max(0, min(8 * 60, int(round(study_h * 60)))) if study_h else 0
    queued_study = sum(t["remaining"] for t in queue)
    if study_budget and queued_study < study_budget * 0.6:
        need = study_budget - queued_study
        n = max(1, (need + 44) // 45)
        chunk = max(25, min(90, need // n))
        for i in range(n):
            if need < 25:
                break
            take = min(chunk, need)
            queue.append({
                "task_id": f"focus{i + 1}",
                "title": f"Deep focus {i + 1}",
                "remaining": take,
                "category": "study",
            })
            need -= take

    by_date: dict[str, list[dict[str, Any]]] = {}
    sleep_blocks: list[dict[str, Any]] = []
    for b in day_blocks:
        cat = str(b.get("category") or "").lower()
        if cat == "sleep" or b.get("overnight"):
            sleep_blocks.append(dict(b))
            continue
        date_s = str(b.get("date") or "")[:10]
        if not date_s:
            continue
        by_date.setdefault(date_s, []).append(dict(b))

    # Ensure every date that has daytime blocks (or today..) gets sleep.
    dates = sorted(by_date.keys())
    if not dates:
        today = datetime.now().astimezone().date().isoformat()
        dates = [today]
        by_date[today] = []

    filled: list[dict[str, Any]] = []
    q_i = 0
    fill_i = 0
    for date_s in dates:
        day_list = by_date.get(date_s) or []
        # Clip awake-span segments; drop anything outside wake..bed for gap math.
        segs: list[tuple[int, int, dict[str, Any]]] = []
        for b in day_list:
            s = _hm_to_min(b.get("start"))
            e = _hm_to_min(b.get("end"))
            if s is None or e is None or e <= s:
                continue
            s2, e2 = max(s, wake), min(e, bed)
            if e2 - s2 >= 5:
                segs.append((s2, e2, b))
        segs.sort(key=lambda x: (x[0], x[1]))

        # Merge overlaps for gap detection (keep originals for output).
        occupied: list[tuple[int, int]] = []
        for s, e, _ in segs:
            if occupied and s <= occupied[-1][1]:
                occupied[-1] = (occupied[-1][0], max(occupied[-1][1], e))
            else:
                occupied.append((s, e))

        cursor = wake
        out_day: list[dict[str, Any]] = [b for _, _, b in segs]
        gaps: list[tuple[int, int]] = []
        for s, e in occupied:
            if s - cursor >= gap_min:
                gaps.append((cursor, s))
            cursor = max(cursor, e)
        if bed - cursor >= gap_min:
            gaps.append((cursor, bed))

        for gs, ge in gaps:
            gap_left = ge - gs
            pos = gs
            # Prefer study from queue; insert a short break after every ~70m of study.
            studied_streak = 0
            while gap_left >= gap_min and pos < ge:
                # Break if we just placed a long study and gap still has room
                if studied_streak >= 70 and gap_left >= 15 + gap_min:
                    br_end = pos + 15
                    out_day.append({
                        "id": f"brk{fill_i}",
                        "date": date_s,
                        "start": _min_to_hm(pos),
                        "end": _min_to_hm(br_end),
                        "title": "Break",
                        "category": "break",
                        "overnight": False,
                        "minutes": 15,
                    })
                    fill_i += 1
                    pos = br_end
                    gap_left = ge - pos
                    studied_streak = 0
                    continue

                topic = None
                while q_i < len(queue):
                    if queue[q_i]["remaining"] >= 15:
                        topic = queue[q_i]
                        break
                    q_i += 1
                if topic is None:
                    # No more topics — one personal block for the rest of this gap
                    # (avoid a string of 45m "Open buffer" chips into the evening).
                    chunk = gap_left
                    if chunk < gap_min:
                        break
                    title = "Evening wind-down" if pos >= 17 * 60 else "Open buffer"
                    end = pos + chunk
                    out_day.append({
                        "id": f"buf{fill_i}",
                        "date": date_s,
                        "start": _min_to_hm(pos),
                        "end": _min_to_hm(end),
                        "title": title,
                        "category": "personal",
                        "overnight": False,
                        "minutes": chunk,
                    })
                    fill_i += 1
                    pos = end
                    gap_left = 0
                    continue

                chunk = min(90, topic["remaining"], gap_left)
                if chunk < 15:
                    break
                end = pos + chunk
                title = topic["title"]
                out_day.append({
                    "id": f"{topic['task_id']}-g{fill_i}",
                    "date": date_s,
                    "start": _min_to_hm(pos),
                    "end": _min_to_hm(end),
                    "title": f"Study · {title}" if not title.lower().startswith("study") else title,
                    "category": topic["category"],
                    "overnight": False,
                    "minutes": chunk,
                })
                topic["remaining"] -= chunk
                fill_i += 1
                studied_streak += chunk
                pos = end
                gap_left = ge - pos

        out_day.sort(key=lambda b: (_hm_to_min(b.get("start")) or 0, _hm_to_min(b.get("end")) or 0))
        filled.extend(out_day)

        # Sleep for this evening if missing
        has_sleep = any(
            str(s.get("date") or "")[:10] == date_s and str(s.get("category") or "").lower() == "sleep"
            for s in sleep_blocks
        )
        if not has_sleep:
            sleep_blocks.append({
                "id": f"sleep-{date_s}",
                "date": date_s,
                "end_date": _ymd_plus(date_s, 1),
                "start": _min_to_hm(bed),
                "end": _min_to_hm(wake),
                "title": f"Sleep · {_min_to_hm(bed)}—{_min_to_hm(wake)}",
                "category": "sleep",
                "overnight": True,
                "minutes": wake + 24 * 60 - bed,
            })

    filled.extend(sleep_blocks)
    filled.sort(key=lambda x: (x.get("date") or "", x.get("start") or "", str(x.get("id") or "")))
    return normalize_day_blocks(
        filled,
        wake_hm=overrides.get("wake_hm"),
        bedtime_hm=overrides.get("bedtime_hm"),
    )[:MAX_DAY_BLOCKS]


def _pacing_slot_windows(wake: int, bed: int, study_budget: int) -> list[tuple[int, int]]:
    """Same shape as FE pacingStudySlots: 1–2 study windows inside wake..bed."""
    day_len = bed - wake
    if day_len < 90 or study_budget < 40:
        return []
    if study_budget <= 90:
        mid = wake + day_len * 35 // 100
        s = max(wake + 45, mid - study_budget // 2)
        e = min(bed - 30, s + study_budget)
        return [(s, e)] if e - s >= 40 else []
    morning = min(90, study_budget * 45 // 100)
    afternoon = study_budget - morning
    m_start = wake + 90
    m_end = min(bed - 120, m_start + morning)
    slots: list[tuple[int, int]] = []
    if m_end - m_start >= 40:
        slots.append((m_start, m_end))
    a_start = max(m_end + 60, wake + day_len * 55 // 100)
    a_end = min(bed - 45, a_start + afternoon)
    if a_end - a_start >= 40:
        slots.append((a_start, a_end))
    return slots


def _synthetic_pacing_blocks(horizon_days: int, overrides: dict[str, Any]) -> list[dict[str, Any]]:
    """Build study capacity from wake/bed + study_hours when calendar is empty."""
    window = _window()
    wake = _hm_to_min(overrides.get("wake_hm")) or _hm_to_min(window.get("wake")) or 6 * 60 + 30
    bed = _hm_to_min(overrides.get("bedtime_hm")) or _hm_to_min(window.get("bed")) or 23 * 60
    if bed <= wake:
        bed = min(24 * 60 - 1, wake + 16 * 60)
    try:
        hours = float(overrides.get("study_hours_per_day") or 3)
    except (TypeError, ValueError):
        hours = 3.0
    budget = max(45, min(8 * 60, int(round(hours * 60))))
    slots = _pacing_slot_windows(wake, bed, budget)
    if not slots:
        return []
    today = datetime.now().astimezone().date()
    out: list[dict[str, Any]] = []
    for day_i in range(horizon_days):
        day_s = (today + timedelta(days=day_i)).isoformat()
        for s, e in slots:
            out.append({
                "id": None,
                "date": day_s,
                "start": _min_to_hm(s),
                "end": _min_to_hm(e),
                "title": "Study",
                "category": "study",
            })
    return normalize_study_blocks(out)


def load_study_blocks_from_mirror(horizon_days: int) -> list[dict[str, Any]]:
    """Fallback: read plan_blocks.json mirror for CLI / hub without FE list."""
    data = _read_json(PLAN_BLOCKS_PATH)
    blocks = (data or {}).get("blocks") if isinstance(data, dict) else None
    if not isinstance(blocks, list):
        return []
    today = datetime.now().astimezone().date()
    end = today + timedelta(days=max(0, horizon_days - 1))
    raw: list[dict[str, Any]] = []
    for b in blocks:
        if not isinstance(b, dict):
            continue
        sa = str(b.get("start_at") or "")
        if len(sa) < 16:
            continue
        try:
            day = datetime.strptime(sa[:10], "%Y-%m-%d").date()
        except ValueError:
            continue
        if not (today <= day <= end):
            continue
        raw.append(b)
    return normalize_study_blocks(raw)


def assign_tasks_to_blocks(
    task_queue: list[dict[str, Any]],
    study_blocks: list[dict[str, Any]],
    measured: dict[str, Any],
) -> tuple[list[dict[str, Any]], dict[str, Any]]:
    """Walk study windows in date order; fill with typed tasks; spill leftovers; split long blocks."""
    now = datetime.now().astimezone()
    today_s = now.date().isoformat()
    now_min = now.hour * 60 + now.minute
    best = measured.get("best_day_productive_min") or measured.get("avg_productive_min_per_active_day") or 90
    try:
        day_cap = int(float(best) * 1.25)
    except (TypeError, ValueError):
        day_cap = 120
    day_cap = max(50, min(8 * 60, day_cap))

    queue = [dict(t, remaining_minutes=int(t["estimated_minutes"])) for t in task_queue]
    assignments: list[dict[str, Any]] = []
    day_used: dict[str, int] = {}  # productive minutes only

    for block_i, bl in enumerate(study_blocks):
        date_s = bl["date"]
        s = _hm_to_min(bl["start"])
        e = _hm_to_min(bl["end"])
        if s is None or e is None or e - s < 10:
            continue
        if date_s == today_s and e <= now_min:
            continue
        cursor = s
        if date_s == today_s and cursor < now_min:
            cursor = ((now_min + 4) // 5) * 5
        used = day_used.get(date_s, 0)

        def _ready(t: dict[str, Any], *, soft_only: bool = False) -> bool:
            c = str(t.get("category") or "study")
            need = 10 if c == "break" else 25
            if t["remaining_minutes"] < need:
                return False
            if soft_only and c in PRODUCTIVE_CATEGORIES:
                return False
            return True

        while cursor + 10 <= e:
            soft_only = used + 25 > day_cap
            task = next((t for t in queue if _ready(t, soft_only=soft_only)), None)
            if task is None:
                break
            cat = str(task.get("category") or "study")
            ctype = task.get("custom_type")
            min_take = 10 if cat == "break" else 25
            productive = cat in PRODUCTIVE_CATEGORIES
            room_slot = e - cursor
            room_cap = (day_cap - used) if productive else room_slot
            room = min(room_slot, room_cap, task["remaining_minutes"])
            take = min(90 if productive else 60, room)
            if take < min_take:
                break
            end = cursor + take
            row = {
                "task_id": task["task_id"],
                "title": task["title"],
                "date": date_s,
                "parent_block_id": bl.get("id"),
                "slot_index": block_i,
                "parent_slot_start": bl["start"],
                "parent_slot_end": bl["end"],
                "start": _min_to_hm(cursor),
                "end": _min_to_hm(end),
                "minutes": take,
                "category": cat,
                "block_title": _block_title_for(
                    cat, task["title"], ctype if isinstance(ctype, str) else None
                ),
            }
            if ctype:
                row["custom_type"] = ctype
            assignments.append(row)
            task["remaining_minutes"] -= take
            if productive:
                used += take
            cursor = end  # consecutive slices inside parent window
            if len(assignments) >= MAX_SLICES:
                break
        day_used[date_s] = used
        if len(assignments) >= MAX_SLICES:
            break

    leftover = [
        t
        for t in queue
        if t["remaining_minutes"] >= (10 if str(t.get("category")) == "break" else 25)
    ]
    by_cat: dict[str, int] = {}
    for a in assignments:
        c = str(a.get("category") or "study")
        by_cat[c] = by_cat.get(c, 0) + 1
    summary = {
        "topics": len(task_queue),
        "slices": len(assignments),
        "days_with_work": len({a["date"] for a in assignments}),
        "spilled_topics": len(leftover),
        "spilled_titles": [t["title"] for t in leftover[:8]],
        "day_cap_minutes": day_cap,
        "study_blocks_used": len({a.get("parent_block_id") for a in assignments if a.get("parent_block_id") is not None}),
        "by_category": by_cat,
    }
    return assignments, summary


def assign_tasks_to_horizon(
    task_queue: list[dict[str, Any]],
    skeleton: dict[str, Any],
    horizon_days: int,
    measured: dict[str, Any],
) -> tuple[list[dict[str, Any]], dict[str, Any]]:
    """Legacy: expand skeleton study_slots across days (kept for tests / dry fallback)."""
    today = datetime.now().astimezone().date()
    synthetic: list[dict[str, Any]] = []
    for day_i in range(horizon_days):
        day_s = (today + timedelta(days=day_i)).isoformat()
        for sl in skeleton.get("study_slots") or []:
            synthetic.append({
                "id": None,
                "date": day_s,
                "start": sl.get("start"),
                "end": sl.get("end"),
                "title": sl.get("title") or "Study",
                "category": "study",
            })
    return assign_tasks_to_blocks(task_queue, normalize_study_blocks(synthetic), measured)


def latest_proposal() -> dict[str, Any] | None:
    p = _read_json(PROPOSAL_PATH)
    return p if isinstance(p, dict) else None


def _append_history(proposal: dict[str, Any]) -> None:
    try:
        lines = HISTORY_PATH.read_text(encoding="utf-8").splitlines()
    except OSError:
        lines = []
    keep = {k: proposal.get(k) for k in (
        "generated_at", "model", "realism_score", "confidence", "reality_check", "task_queue", "assign_summary")}
    lines.append(json.dumps(keep, ensure_ascii=False))
    _atomic_write(HISTORY_PATH, "\n".join(lines[-HISTORY_KEEP:]) + "\n")


def mark_assignments_applied(
    assignments: list[dict[str, Any]] | None = None,
    proposal_id: str | None = None,
) -> dict[str, Any]:
    """Persist applied slices (with created block ids) into the assignment mirror."""
    existing = _read_json(ASSIGNMENTS_PATH)
    if not isinstance(existing, dict):
        existing = {}
    if assignments is not None:
        existing["assignments"] = assignments
    existing["applied"] = True
    existing["applied_at"] = datetime.now().isoformat(timespec="seconds")
    if proposal_id:
        existing["proposal_id"] = proposal_id
    _atomic_write(ASSIGNMENTS_PATH, json.dumps(existing, indent=2, ensure_ascii=False))
    prop = latest_proposal()
    if isinstance(prop, dict):
        prop["applied"] = True
        if assignments is not None:
            prop["assignments"] = assignments
        _atomic_write(PROPOSAL_PATH, json.dumps(prop, indent=2, ensure_ascii=False))
    return existing


def run(
    goals: str | None = None,
    days: int = 14,
    dry_run: bool = False,
    persist_goals: bool = True,
    wake_hm: str | None = None,
    bedtime_hm: str | None = None,
    study_hours_per_day: float | None = None,
    study_blocks: list[dict[str, Any]] | None = None,
    day_blocks: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    horizon = max(1, min(MAX_HORIZON_DAYS, int(days or 14)))
    overrides = {
        "wake_hm": wake_hm,
        "bedtime_hm": bedtime_hm,
        "study_hours_per_day": study_hours_per_day,
    }

    if goals is not None and goals.strip():
        if persist_goals:
            save_goals(goals)
        goals_text = _clean_goals(goals)
    else:
        goals_text = _read_goals(GOALS_PATH)

    _nb = lambda raw: normalize_day_blocks(
        raw, wake_hm=wake_hm, bedtime_hm=bedtime_hm,
    )
    current_day = _nb(day_blocks) if day_blocks is not None else load_day_blocks_from_mirror(horizon)

    if study_blocks is not None:
        blocks = normalize_study_blocks(study_blocks)
    else:
        blocks = study_blocks_from_day_blocks(current_day) or load_study_blocks_from_mirror(horizon)
    if not blocks:
        # Pacing fallback: invent study windows from wake/bed + study_hours (same idea as FE preview).
        blocks = _synthetic_pacing_blocks(horizon, overrides)
    if not blocks and not current_day:
        raise ValueError(
            "Need study capacity: set wake/bed + study hours, or stamp study slots in Manual → Range."
        )

    ctx = gather_context(horizon)
    prompt = _build_user_prompt(goals_text, ctx, horizon, overrides, blocks, current_day)
    if dry_run:
        return {
            "dry_run": True,
            "system": SYSTEM_PROMPT,
            "prompt": prompt,
            "study_blocks": len(blocks),
            "day_blocks": len(current_day),
        }

    model, result = _ask_gemini(prompt, max_tokens=3600, timeout=60.0)
    task_queue = validate_task_queue(result.get("task_queue"), ctx["measured"])
    if not task_queue:
        # Derive crude queue from goals lines if model forgot.
        for i, ln in enumerate(goals_text.splitlines()):
            t = ln.strip().lstrip("-•* ").strip()
            if len(t) < 3:
                continue
            task_queue.append({
                "task_id": f"g{i + 1}",
                "title": t[:80],
                "estimated_minutes": 45,
                "priority": i + 1,
                "remaining_minutes": 45,
                "category": "study",
            })
            if len(task_queue) >= 12:
                break
    assignments, summary = assign_tasks_to_blocks(task_queue, blocks, ctx["measured"]) if blocks else ([], {
        "topics": len(task_queue),
        "slices": 0,
        "days_with_work": 0,
        "spilled_topics": 0,
    })

    day_out = _nb(result.get("day_blocks"))
    if not day_out and current_day:
        day_out = _merge_day_blocks_with_assignments(current_day, assignments)
    elif not day_out and assignments:
        day_out = _merge_day_blocks_with_assignments([], assignments)
    # Always solidify: fill ≥30m wake→bed gaps with queue topics / buffers.
    day_out = solidify_day_blocks(day_out or current_day, task_queue, overrides)

    seed_chat: list[dict[str, str]] = []
    qs = result.get("questions") if isinstance(result.get("questions"), list) else []
    for q in qs[:3]:
        text = str(q or "").strip()
        if text:
            seed_chat.append({"role": "assistant", "text": text[:400]})

    return _proposal_from_result(
        model=model,
        result=result,
        task_queue=task_queue,
        assignments=assignments,
        summary=summary,
        horizon=horizon,
        blocks=blocks,
        measured=ctx["measured"],
        chat=seed_chat,
        day_blocks=day_out,
    )


def chat(
    message: str,
    *,
    days: int | None = None,
    wake_hm: str | None = None,
    bedtime_hm: str | None = None,
    study_hours_per_day: float | None = None,
    study_blocks: list[dict[str, Any]] | None = None,
    day_blocks: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    """Clarify / revise the latest proposal via a short chat turn, then re-pack."""
    msg = (message or "").strip()[:2000]
    if len(msg) < 2:
        raise ValueError("Type a clarification (e.g. move sleep to 23:00–06:30, or Q12 ≈ 40 min).")

    prop = latest_proposal()
    if not isinstance(prop, dict) or not (prop.get("task_queue") or prop.get("day_blocks")):
        raise ValueError("Generate a plan first, then chat to refine blocks.")

    horizon = max(1, min(MAX_HORIZON_DAYS, int(days or prop.get("horizon_days") or 14)))
    overrides = {
        "wake_hm": wake_hm,
        "bedtime_hm": bedtime_hm,
        "study_hours_per_day": study_hours_per_day,
    }
    _nb = lambda raw: normalize_day_blocks(
        raw, wake_hm=wake_hm, bedtime_hm=bedtime_hm,
    )
    current_day = (
        _nb(day_blocks)
        if day_blocks is not None
        else _nb(prop.get("day_blocks")) or load_day_blocks_from_mirror(horizon)
    )
    if study_blocks is not None:
        blocks = normalize_study_blocks(study_blocks)
    else:
        blocks = study_blocks_from_day_blocks(current_day) or load_study_blocks_from_mirror(horizon)
    if not blocks:
        blocks = _synthetic_pacing_blocks(horizon, overrides)
    if not blocks and not current_day:
        raise ValueError(
            "Need study capacity: set wake/bed + study hours, or stamp study slots in Manual → Range."
        )

    ctx = gather_context(horizon)
    prior_chat = prop.get("chat") if isinstance(prop.get("chat"), list) else []
    transcript: list[dict[str, str]] = []
    for turn in prior_chat[-12:]:
        if not isinstance(turn, dict):
            continue
        role = str(turn.get("role") or "").strip().lower()
        text = str(turn.get("text") or "").strip()
        if role in ("user", "assistant") and text:
            transcript.append({"role": role, "text": text[:600]})

    j = lambda o: json.dumps(o, ensure_ascii=False, default=str)[:8000]
    chat_lines = "\n".join(f"{t['role'].upper()}: {t['text']}" for t in transcript) or "(none yet)"
    user_prompt = (
        f"CURRENT_DAY_BLOCKS:\n{j(current_day)}\n\n"
        f"CURRENT TASK QUEUE:\n{j(prop.get('task_queue'))}\n\n"
        f"ASSIGN SUMMARY:\n{j(prop.get('assign_summary'))}\n\n"
        f"REALITY CHECK:\n{prop.get('reality_check') or ''}\n\n"
        f"STUDY CAPACITY: {len(blocks)} blocks · HORIZON_DAYS: {horizon}\n"
        f"PACE / MEASURED:\n{j(ctx['measured'])}\n\n"
        f"CHAT SO FAR:\n{chat_lines}\n\n"
        f"USER:\n{msg}\n\n"
        "Return a full revised day_blocks list (edit any block) plus task_queue; reply briefly.\n"
        "Sleep MUST be overnight end<start spanning to morning wake (e.g. 23:00→06:30), never 23:00→00:00."
    )

    model, result = _ask_gemini(
        user_prompt,
        system_prompt=CHAT_SYSTEM_PROMPT,
        max_tokens=3600,
        timeout=60.0,
    )
    task_queue = validate_task_queue(result.get("task_queue"), ctx["measured"])
    if not task_queue:
        # Keep prior queue if model forgot
        task_queue = validate_task_queue(prop.get("task_queue"), ctx["measured"])

    assignments, summary = assign_tasks_to_blocks(task_queue, blocks, ctx["measured"]) if blocks and task_queue else ([], {
        "topics": len(task_queue or []),
        "slices": 0,
        "days_with_work": 0,
        "spilled_topics": 0,
    })
    day_out = _nb(result.get("day_blocks"))
    if not day_out and current_day:
        day_out = _merge_day_blocks_with_assignments(current_day, assignments) if assignments else current_day
    elif not day_out and assignments:
        day_out = _merge_day_blocks_with_assignments([], assignments)
    day_out = solidify_day_blocks(day_out or current_day, task_queue, overrides)
    if not day_out and not task_queue:
        raise ValueError("Could not revise the plan — try rephrasing.")

    reply = str(result.get("reply") or "").strip()[:600]
    if not reply:
        reply = "Updated the day blocks from your note."
    # Acknowledge solidify intent when user asked to fill gaps
    if any(w in msg.lower() for w in ("solidify", "fill", "gap", "empty", "dense")) and "gap" not in reply.lower():
        reply = (reply + " Filled open gaps wake→bed with study/breaks.").strip()[:600]

    next_chat = [*transcript, {"role": "user", "text": msg}, {"role": "assistant", "text": reply}]
    return _proposal_from_result(
        model=model,
        result=result,
        task_queue=task_queue,
        assignments=assignments,
        summary=summary,
        horizon=horizon,
        blocks=blocks,
        measured=ctx["measured"],
        chat=next_chat,
        proposal_id=str(prop.get("proposal_id") or "")[:8] or None,
        day_blocks=day_out,
    )


def main() -> int:
    ap = argparse.ArgumentParser(description="Plan-phase Gemini skeleton + task assigner")
    ap.add_argument("--days", type=int, default=14, help="horizon days to fill (1-30)")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--goals-file", type=Path, default=None)
    ap.add_argument("--wake", default=None)
    ap.add_argument("--bed", default=None)
    ap.add_argument("--study-hours", type=float, default=None)
    args = ap.parse_args()

    goals = None
    if args.goals_file:
        goals = args.goals_file.read_text(encoding="utf-8-sig")
    try:
        out = run(
            goals=goals,
            days=args.days,
            dry_run=args.dry_run,
            persist_goals=False,
            wake_hm=args.wake,
            bedtime_hm=args.bed,
            study_hours_per_day=args.study_hours,
        )
    except ValueError as exc:
        print(str(exc), file=sys.stderr)
        return 2
    except RuntimeError as exc:
        print(f"Gemini unavailable: {exc}", file=sys.stderr)
        return 1
    if args.dry_run:
        print(out["system"])
        print("----")
        print(out["prompt"])
        return 0
    print(json.dumps({
        k: out.get(k) for k in ("model", "realism_score", "confidence", "reality_check", "assign_summary")
    }, indent=2, ensure_ascii=False))
    print(f"Wrote {PROPOSAL_PATH}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
