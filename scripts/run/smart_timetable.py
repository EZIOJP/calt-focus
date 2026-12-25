"""Smart Anti-Burnout Timetable Allocator for CALT Focus.

Combines:
  1. Desktop tracking history from data/productivity/productivity.db (last 14 days):
     - Hourly productive yield vs distraction ratio
     - Median sustained focus streak (burnout onset detection)
     - Planned vs actual completion ratio
  2. Camera posture + attention + eye-rest history from data/productivity/behavior/body_care*.json:
     - Hourly attention_pct and posture_score / slouch_ratio (when camera sidecar has data)
     - Sedentary sit/stand balance and eye-rest nudge load

Produces 3 distinct anti-burnout timetable combinations in:
  data/productivity/behavior/smart_timetable.json
    - steady : Steady Sustainable (matched to your real streak + best hours)
    - gentle : Gentle Play-First Start (Plan + controlled 30m gaming pass + shorter sprints)
    - deep   : Deep Peak Sprints + Long Recovery (strictly in your top attention hours)

Usage:
  python scripts/run/smart_timetable.py
  python scripts/run/smart_timetable.py --target-hours 4.5 --wake 08:30 --bed 23:00
  python scripts/run/smart_timetable.py --apply gentle --date 2026-11-30
"""
from __future__ import annotations

import argparse
import json
import os
import sqlite3
import statistics
import subprocess
import sys
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any


REPO_ROOT = Path(__file__).resolve().parents[2]
DB_PATH = REPO_ROOT / "data" / "productivity" / "productivity.db"
BEHAVIOR_DIR = REPO_ROOT / "data" / "productivity" / "behavior"
OUT_PATH = BEHAVIOR_DIR / "smart_timetable.json"
GATEWAY_PS1 = REPO_ROOT / "scripts" / "run" / "gateway_cmd.ps1"


def _atomic_write(path: Path, payload: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(payload, indent=2), encoding="utf-8")
    os.replace(tmp, path)


def _hm_to_min(hm: str, fallback: int) -> int:
    try:
        h, m = hm.strip().split(":")
        return max(0, min(23 * 60 + 59, int(h) * 60 + int(m)))
    except Exception:
        return fallback


def _min_to_hm(total: int) -> str:
    total = max(0, min(23 * 60 + 59, total))
    return f"{total // 60:02d}:{total % 60:02d}"


def _load_softland_defaults() -> dict[str, Any]:
    path = BEHAVIOR_DIR / "softland_policy.json"
    out = {"wake_hm": "08:00", "bedtime_hm": "23:00", "daily_focus_minutes": 240, "pre_study_game_cap_min": 45}
    if not path.is_file():
        return out
    try:
        doc = json.loads(path.read_text(encoding="utf-8"))
        rt = doc.get("runtime") if isinstance(doc.get("runtime"), dict) else {}
        goals = doc.get("goals") if isinstance(doc.get("goals"), dict) else {}
        if rt.get("wake_hm"):
            out["wake_hm"] = str(rt["wake_hm"])
        if rt.get("bedtime_hm"):
            out["bedtime_hm"] = str(rt["bedtime_hm"])
        if isinstance(goals.get("daily_focus_minutes"), (int, float)) and goals["daily_focus_minutes"] > 0:
            out["daily_focus_minutes"] = int(goals["daily_focus_minutes"])
        if isinstance(rt.get("pre_study_game_cap_min"), (int, float)):
            out["pre_study_game_cap_min"] = int(rt["pre_study_game_cap_min"])
    except Exception:
        pass
    return out


def _load_classify_rules() -> list[tuple[str, int]]:
    path = BEHAVIOR_DIR / "classify_rules.json"
    rules: list[tuple[str, int]] = []
    if not path.is_file():
        return rules
    try:
        doc = json.loads(path.read_text(encoding="utf-8"))
        for r in (doc.get("rules") or []):
            pat = str(r.get("pattern") or "").strip().lower()
            score = int(r.get("score") if r.get("score") is not None else 50)
            if pat:
                rules.append((pat, score))
    except Exception:
        pass
    return rules


def _score_session(app_name: str, title: str, override_prod: Any, rules: list[tuple[str, int]]) -> int:
    if override_prod is not None:
        return 90 if int(override_prod) else 10
    hay = f"{app_name or ''} {title or ''}".lower()
    for pat, score in rules:
        if pat in hay:
            return score
    # Sensible defaults matching desktop_tracker
    for kw in ("code.exe", "cursor.exe", "pycharm", "idea", "devenv", "terminal", "cmd.exe", "powershell", "obsidian", "anki", "notion", "leetcode", "github"):
        if kw in hay:
            return 85
    for kw in ("steam", "netflix", "youtube", "twitch", "discord", "reddit", "valorant", "game"):
        if kw in hay:
            return 10
    return 40


def _analyze_sessions(days: int = 14) -> dict[str, Any]:
    hourly_prod = [0.0] * 24
    hourly_total = [0.0] * 24
    streaks: list[float] = []
    daily_prod: dict[str, float] = {}
    daily_planned: dict[str, float] = {}

    if not DB_PATH.is_file():
        return {
            "days_analyzed": 0,
            "hourly_prod_min": hourly_prod,
            "hourly_total_min": hourly_total,
            "median_streak_min": 40,
            "avg_productive_min_per_day": 180,
            "completion_ratio": None,
        }

    rules = _load_classify_rules()
    cutoff = (datetime.now() - timedelta(days=days)).strftime("%Y-%m-%d")
    con = sqlite3.connect(str(DB_PATH))
    con.row_factory = sqlite3.Row
    try:
        tables = {r[0] for r in con.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()}
        if "tracked_sessions" in tables:
            rows = con.execute(
                """
                SELECT start_time, end_time, app_name, window_title, override_productive
                FROM tracked_sessions
                WHERE start_time >= ?
                ORDER BY start_time ASC
                """,
                (cutoff,),
            ).fetchall()

            cur_streak_sec = 0.0
            for r in rows:
                s_str = str(r["start_time"] or "")
                e_str = str(r["end_time"] or "")
                try:
                    dt_s = datetime.fromisoformat(s_str.replace("Z", "+00:00"))
                    dt_e = datetime.fromisoformat(e_str.replace("Z", "+00:00"))
                    dur = (dt_e - dt_s).total_seconds()
                    if dur <= 0 or dur > 4 * 3600:
                        continue
                    local_s = dt_s.astimezone() if dt_s.tzinfo is not None else dt_s
                    hr = local_s.hour
                    day_key = local_s.strftime("%Y-%m-%d")
                except Exception:
                    continue

                score = _score_session(r["app_name"], r["window_title"], r["override_productive"], rules)
                is_prod = score >= 60
                mins = dur / 60.0
                hourly_total[hr] += mins
                if is_prod:
                    hourly_prod[hr] += mins
                    daily_prod[day_key] = daily_prod.get(day_key, 0.0) + mins
                    cur_streak_sec += dur
                else:
                    if cur_streak_sec >= 8 * 60:
                        streaks.append(cur_streak_sec / 60.0)
                    cur_streak_sec = 0.0
            if cur_streak_sec >= 8 * 60:
                streaks.append(cur_streak_sec / 60.0)

        if "planner_blocks" in tables:
            prows = con.execute(
                """
                SELECT start_at, end_at, category
                FROM planner_blocks
                WHERE start_at >= ?
                """,
                (cutoff,),
            ).fetchall()
            for r in prows:
                cat = str(r["category"] or "").lower()
                # Not "focus work": sleep blocks (8h/day) and routine blocks would otherwise
                # swamp planned-vs-done and the completion ratio.
                if cat in ("break", "free", "meal", "food", "gaming", "game", "play", "rest",
                           "sleep", "personal", "spiritual", "commute"):
                    continue
                try:
                    a = datetime.fromisoformat(str(r["start_at"]).replace("Z", "+00:00"))
                    b = datetime.fromisoformat(str(r["end_at"]).replace("Z", "+00:00"))
                    dm = max(0.0, (b - a).total_seconds() / 60.0)
                    day_key = a.astimezone().strftime("%Y-%m-%d") if a.tzinfo else a.strftime("%Y-%m-%d")
                    daily_planned[day_key] = daily_planned.get(day_key, 0.0) + dm
                except Exception:
                    continue
    finally:
        con.close()

    med_streak = int(round(statistics.median(streaks))) if streaks else 40
    active_days = [v for v in daily_prod.values() if v >= 20]
    avg_prod_day = int(round(sum(active_days) / len(active_days))) if active_days else 180

    ratios = []
    for d, pm in daily_planned.items():
        if pm >= 60 and d in daily_prod:
            ratios.append(min(1.5, daily_prod[d] / pm))
    comp_ratio = round(sum(ratios) / len(ratios), 2) if ratios else None

    return {
        "days_analyzed": len(daily_prod),
        "hourly_prod_min": [round(x, 1) for x in hourly_prod],
        "hourly_total_min": [round(x, 1) for x in hourly_total],
        "median_streak_min": max(20, min(75, med_streak)),
        "avg_productive_min_per_day": avg_prod_day,
        "completion_ratio": comp_ratio,
        # Real per-day numbers (additive). avg_productive_min_per_day above falls back to a
        # 180 default when there is no active day; callers that must not invent data should
        # check `active_days` / these maps instead.
        "active_days": len(active_days),
        "daily_prod_min": {d: round(v, 1) for d, v in sorted(daily_prod.items())},
        "daily_planned_min": {d: round(v, 1) for d, v in sorted(daily_planned.items())},
    }


def _analyze_body_care(days: int = 14) -> dict[str, Any]:
    days_dir = BEHAVIOR_DIR / "body_care_days"
    files: list[Path] = []
    if days_dir.is_dir():
        files = sorted(days_dir.glob("*.json"))[-days:]

    total_present = 0.0
    total_slouch = 0.0
    attn_sum = 0.0
    attn_n = 0
    post_sum = 0.0
    post_n = 0
    sit_sec = 0.0
    stand_sec = 0.0
    eye_nudges = 0

    hourly_attn: dict[int, list[float]] = {h: [] for h in range(24)}
    hourly_slouch_ratio: dict[int, list[float]] = {h: [] for h in range(24)}

    for p in files:
        try:
            d = json.loads(p.read_text(encoding="utf-8"))
        except Exception:
            continue
        total_present += float(d.get("present_sec") or 0)
        total_slouch += float(d.get("slouch_sec") or 0)
        attn_sum += float(d.get("attention_sum") or 0)
        attn_n += int(d.get("attention_n") or 0)
        post_sum += float(d.get("posture_sum") or 0)
        post_n += int(d.get("posture_n") or 0)
        sit_sec += float(d.get("sit_hint_sec") or 0)
        stand_sec += float(d.get("stand_hint_sec") or 0)
        eye_nudges += int(d.get("eye_rest_nudges") or 0)

        by_hour = d.get("by_hour")
        if isinstance(by_hour, dict):
            for hk, hb in by_hour.items():
                try:
                    h = int(hk)
                except Exception:
                    continue
                if not (0 <= h <= 23) or not isinstance(hb, dict):
                    continue
                an = int(hb.get("attention_n") or 0)
                if an > 0:
                    hourly_attn[h].append(float(hb.get("attention_sum") or 0) / an)
                ps = float(hb.get("present_sec") or 0)
                if ps >= 60:
                    hourly_slouch_ratio[h].append(float(hb.get("slouch_sec") or 0) / ps)

    has_camera = total_present >= 120 or attn_n > 0 or post_n > 0
    slouch_ratio = round(total_slouch / total_present, 3) if total_present > 0 else None
    attn_avg = round(attn_sum / attn_n, 1) if attn_n > 0 else None
    post_avg = round(post_sum / post_n, 1) if post_n > 0 else None
    sit_ratio = round(sit_sec / (sit_sec + stand_sec), 3) if (sit_sec + stand_sec) > 60 else None

    return {
        "has_camera_data": has_camera,
        "days_with_camera": len(files),
        "present_minutes": round(total_present / 60.0, 1),
        "attention_pct_avg": attn_avg,
        "posture_score_avg": post_avg,
        "slouch_ratio": slouch_ratio,
        "sit_ratio": sit_ratio,
        "eye_rest_nudges": eye_nudges,
        "hourly_attention": {
            f"{h:02d}": round(sum(v) / len(v), 1) for h, v in hourly_attn.items() if v
        },
        "hourly_slouch_ratio": {
            f"{h:02d}": round(sum(v) / len(v), 3) for h, v in hourly_slouch_ratio.items() if v
        },
    }


def _score_hours(
    sess: dict[str, Any], body: dict[str, Any], wake_h: int, bed_h: int
) -> list[dict[str, Any]]:
    prod = sess["hourly_prod_min"]
    tot = sess["hourly_total_min"]
    max_prod = max(prod) if max(prod) > 0 else 1.0
    h_attn = body["hourly_attention"]
    h_slouch = body["hourly_slouch_ratio"]

    scores = []
    for h in range(24):
        if h < wake_h or h >= bed_h:
            continue
        # Prior circadian curve (gentle mid-morning + late-afternoon lift when sparse)
        prior = 0.55
        if 9 <= h <= 12:
            prior = 0.72
        elif 14 <= h <= 18:
            prior = 0.68
        elif 19 <= h <= 21:
            prior = 0.60
        elif h == 13:
            prior = 0.42  # post-lunch dip

        if tot[h] >= 10:
            yield_ratio = prod[h] / tot[h]
            vol = prod[h] / max_prod
            desk_score = 0.55 * yield_ratio + 0.45 * vol
        else:
            desk_score = prior

        # Blend camera attention & posture fatigue when available for this hour
        hk = f"{h:02d}"
        cam_bonus = 0.0
        if hk in h_attn:
            cam_bonus += ((h_attn[hk] - 60.0) / 100.0) * 0.30
        if hk in h_slouch:
            cam_bonus -= h_slouch[hk] * 0.25

        final = round(max(0.05, min(1.0, desk_score + cam_bonus)), 3)
        scores.append({"hour": h, "score": final, "prod_min": prod[h], "total_min": tot[h]})
    return scores


def _build_plan(
    preset: str,
    target_study_min: int,
    wake_min: int,
    bed_min: int,
    streak_min: int,
    body: dict[str, Any],
    hour_scores: list[dict[str, Any]],
    pre_study_game_cap: int,
) -> dict[str, Any]:
    slouch_high = (body.get("slouch_ratio") or 0) > 0.25
    sit_heavy = (body.get("sit_ratio") or 0) > 0.80
    low_attn = body.get("attention_pct_avg") is not None and body["attention_pct_avg"] < 62

    if preset == "steady":
        block_min = max(35, min(50, streak_min))
        if slouch_high or low_attn:
            block_min = max(30, block_min - 5)
        break_min = 15 if (slouch_high or sit_heavy) else 10
        start_with_play = False
        study_budget = target_study_min
        title = "Steady Sustainable"
        tagline = "Matched to your real focus streak with automatic posture & eye-rest recovery."
    elif preset == "gentle":
        block_min = max(30, min(40, streak_min - 5))
        break_min = 12 if not slouch_high else 15
        start_with_play = True
        study_budget = max(120, int(round(target_study_min * 0.80)))
        title = "Gentle Start (Play-First)"
        tagline = "Commit your Plan, take a controlled warm-up game pass, then ease into shorter sprints."
    else:  # deep
        block_min = max(45, min(60, streak_min + 10))
        if slouch_high:
            block_min = min(block_min, 50)
        break_min = 20
        start_with_play = False
        study_budget = target_study_min
        title = "Deep Peak Sprints + Long Recovery"
        tagline = "Fewer, deeper sessions placed strictly in your highest-attention hours with 20m resets."

    blocks: list[dict[str, Any]] = []
    cursor = wake_min

    # 1. Morning anchor: Bible + Plan (15 min)
    blocks.append({
        "start_hm": _min_to_hm(cursor),
        "end_hm": _min_to_hm(cursor + 15),
        "duration_min": 15,
        "title": "Morning Anchor: Bible + Commit Plan",
        "category": "spiritual",
        "posture_cue": "Hydrate + set desk height before starting",
    })
    cursor += 15

    # 2. Controlled warm-up gaming pass for Gentle Start
    if start_with_play and pre_study_game_cap >= 15:
        play_min = min(30, pre_study_game_cap)
        blocks.append({
            "start_hm": _min_to_hm(cursor),
            "end_hm": _min_to_hm(cursor + play_min),
            "duration_min": play_min,
            "title": f"Controlled Warm-Up Play ({play_min}m cap)",
            "category": "gaming",
            "posture_cue": "Enforcer auto-resumes when timer ends",
        })
        cursor += play_min + 10  # 10m transition buffer

    # Pick study slots guided by top-scoring hours (skipping lunch window 13:00-13:45)
    lunch_start = max(cursor + 30, 13 * 60)
    lunch_added = False
    study_placed = 0
    sprint_idx = 1

    score_by_hour = {x["hour"]: x["score"] for x in hour_scores}
    peak_hours = [x["hour"] for x in sorted(hour_scores, key=lambda x: x["score"], reverse=True)[:4]]

    while study_placed < study_budget and cursor + block_min <= bed_min - 60:
        # Insert lunch reset near 13:00
        if not lunch_added and cursor >= lunch_start - 15 and cursor <= 14 * 60:
            blocks.append({
                "start_hm": _min_to_hm(cursor),
                "end_hm": _min_to_hm(cursor + 45),
                "duration_min": 45,
                "title": "Lunch + Screen-Off Reset",
                "category": "meal",
                "posture_cue": "Step away from desk + sunlight / walk",
            })
            cursor += 45
            lunch_added = True
            continue

        cur_h = cursor // 60
        # For 'deep' preset, skip low-yield midday trough if we have plenty of time left
        if preset == "deep" and cur_h not in peak_hours and score_by_hour.get(cur_h, 0.5) < 0.52:
            if (bed_min - 60 - (cursor + 30)) >= (study_budget - study_placed) * 1.4:
                cursor += 30
                continue

        dur = min(block_min, max(25, study_budget - study_placed))
        cue = "Stand for first 15m" if (sit_heavy and sprint_idx % 2 == 0) else "Keep screen at eye level"
        if slouch_high:
            cue = "Posture check: sit tall / stand + relax shoulders"

        blocks.append({
            "start_hm": _min_to_hm(cursor),
            "end_hm": _min_to_hm(cursor + dur),
            "duration_min": dur,
            "title": f"Focus Sprint {sprint_idx}",
            "category": "study",
            "posture_cue": cue,
        })
        cursor += dur
        study_placed += dur
        sprint_idx += 1

        if study_placed < study_budget and cursor + break_min <= bed_min - 60:
            # Every 3rd sprint gets a longer recovery break
            b_dur = break_min + 10 if (sprint_idx - 1) % 3 == 0 else break_min
            blocks.append({
                "start_hm": _min_to_hm(cursor),
                "end_hm": _min_to_hm(cursor + b_dur),
                "duration_min": b_dur,
                "title": "Recovery Break (Eyes + Stretch)" if b_dur < 20 else "Long Recharge Break",
                "category": "break",
                "posture_cue": "20-20-20 eye rest + stand/walk away from desk",
            })
            cursor += b_dur

    # Evening earned reward window
    if cursor + 45 <= bed_min - 30:
        blocks.append({
            "start_hm": _min_to_hm(cursor),
            "end_hm": _min_to_hm(min(cursor + 60, bed_min - 30)),
            "duration_min": min(60, bed_min - 30 - cursor),
            "title": "Earned Unwind / Gaming",
            "category": "gaming",
            "posture_cue": "Guilt-free leisure after hitting study sprints",
        })

    # Compute burnout risk (0..100, lower is healthier)
    total_break = sum(b["duration_min"] for b in blocks if b["category"] in ("break", "meal"))
    break_ratio = total_break / max(1, study_placed)
    burnout = 30
    if block_min > streak_min + 10:
        burnout += 18
    if break_ratio < 0.20:
        burnout += 20
    elif break_ratio >= 0.30:
        burnout -= 10
    if slouch_high and block_min > 45:
        burnout += 15
    if start_with_play:
        burnout -= 8
    burnout = max(10, min(90, burnout))

    reasons = [
        f"{block_min}m sprints / {break_min}m breaks (your measured median focus streak is {streak_min}m).",
        f"Peak focus windows detected around: {', '.join(f'{h:02d}:00' for h in sorted(peak_hours[:3]))}."
        if peak_hours else "Balanced daytime windows.",
    ]
    if body.get("has_camera_data"):
        if slouch_high:
            reasons.append(f"Camera detected {int((body['slouch_ratio'] or 0)*100)}% slouching -> shortened blocks & added posture resets.")
        if body.get("attention_pct_avg") is not None:
            reasons.append(f"Camera avg attention: {body['attention_pct_avg']}% (posture avg {body.get('posture_score_avg')}).")
    else:
        reasons.append("Camera sidecar has no recent samples yet — start Body Care sidecar to personalize breaks by posture & attention.")

    return {
        "id": preset,
        "title": title,
        "tagline": tagline,
        "total_study_minutes": study_placed,
        "total_break_minutes": total_break,
        "sprint_minutes": block_min,
        "break_minutes": break_min,
        "burnout_risk_score": burnout,
        "why": reasons,
        "blocks": blocks,
    }


def _apply_preset(plan: dict[str, Any], target_date: str) -> None:
    """Push blocks of the chosen preset into Focus Plan via gateway_cmd.ps1."""
    if not GATEWAY_PS1.is_file():
        raise RuntimeError(f"Missing {GATEWAY_PS1}")
    created = 0
    for b in plan["blocks"]:
        sh, sm = map(int, b["start_hm"].split(":"))
        eh, em = map(int, b["end_hm"].split(":"))
        y, mo, d = map(int, target_date.split("-"))
        local_start = datetime(y, mo, d, sh, sm).astimezone()
        local_end = datetime(y, mo, d, eh, em).astimezone()
        utc_start = local_start.astimezone(tz=None)
        # Convert local to UTC ISO
        from datetime import timezone
        s_utc = local_start.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        e_utc = local_end.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        payload = json.dumps({
            "title": b["title"],
            "category": b["category"],
            "start_at": s_utc,
            "end_at": e_utc,
        })
        tmp = BEHAVIOR_DIR / "_smart_plan_block.tmp.json"
        tmp.write_text(payload, encoding="utf-8")
        try:
            res = subprocess.run(
                [
                    "powershell", "-NoProfile", "-ExecutionPolicy", "Bypass",
                    "-File", str(GATEWAY_PS1),
                    "-Op", "plan.create",
                    "-PayloadFile", str(tmp),
                ],
                capture_output=True, text=True, timeout=10,
            )
            if res.returncode == 0 and '"ok":true' in res.stdout:
                created += 1
        finally:
            tmp.unlink(missing_ok=True)
    print(f"Applied preset '{plan['id']}' for {target_date}: {created}/{len(plan['blocks'])} blocks added to Plan.")


def main() -> int:
    ap = argparse.ArgumentParser(description="CALT Focus Smart Anti-Burnout Timetable Allocator")
    ap.add_argument("--days", type=int, default=14, help="Lookback days (default 14)")
    ap.add_argument("--target-hours", type=float, default=None, help="Override target study hours")
    ap.add_argument("--wake", type=str, default=None, help="Wake time HH:MM")
    ap.add_argument("--bed", type=str, default=None, help="Bedtime HH:MM")
    ap.add_argument("--apply", choices=["steady", "gentle", "deep"], default=None, help="Apply chosen preset to Plan")
    ap.add_argument("--date", type=str, default=date.today().isoformat(), help="Target date YYYY-MM-DD for --apply")
    ap.add_argument("--gemini", action="store_true", help="Use Gemini (Plan phase only, zero local RAM) to add a tailored coaching note")
    args = ap.parse_args()

    defaults = _load_softland_defaults()
    sess = _analyze_sessions(args.days)
    body = _analyze_body_care(args.days)

    wake_hm = args.wake or defaults["wake_hm"]
    bed_hm = args.bed or defaults["bedtime_hm"]
    wake_min = _hm_to_min(wake_hm, 8 * 60)
    bed_min = _hm_to_min(bed_hm, 23 * 60)
    if bed_min <= wake_min + 240:
        bed_min = wake_min + 14 * 60

    if args.target_hours is not None:
        target_min = int(round(max(1.0, min(10.0, args.target_hours)) * 60))
    else:
        # Blend configured goal with realistic historical output to avoid burnout over-planning
        cfg = int(defaults["daily_focus_minutes"])
        hist = int(sess["avg_productive_min_per_day"])
        target_min = max(120, min(420, int(round(0.6 * cfg + 0.4 * hist))))

    hour_scores = _score_hours(sess, body, wake_min // 60, bed_min // 60)
    presets = [
        _build_plan(p, target_min, wake_min, bed_min, sess["median_streak_min"], body, hour_scores, defaults["pre_study_game_cap_min"])
        for p in ("steady", "gentle", "deep")
    ]

    output = {
        "schema_version": 1,
        "generated_at": datetime.now().isoformat(timespec="seconds"),
        "gemini_plan_note": None,
        "inputs": {
            "wake_hm": wake_hm,
            "bedtime_hm": bed_hm,
            "target_study_minutes": target_min,
            "sessions": {
                "days_analyzed": sess["days_analyzed"],
                "median_streak_min": sess["median_streak_min"],
                "avg_productive_min_per_day": sess["avg_productive_min_per_day"],
                "completion_ratio": sess["completion_ratio"],
            },
            "body_care": {
                "has_camera_data": body["has_camera_data"],
                "days_with_camera": body["days_with_camera"],
                "attention_pct_avg": body["attention_pct_avg"],
                "posture_score_avg": body["posture_score_avg"],
                "slouch_ratio": body["slouch_ratio"],
                "sit_ratio": body["sit_ratio"],
            },
        },
        "peak_hours": sorted(hour_scores, key=lambda x: x["score"], reverse=True)[:5],
        "presets": presets,
    }
    if args.gemini:
        try:
            sys.path.insert(0, str(Path(__file__).resolve().parent))
            import nutrition_vision as nv  # reuses existing Gemini key resolver (no local RAM)
            prompt = (
                "You are CALT Focus's Plan-phase coach. Given this user's last-14d stats: "
                f"median_streak={sess['median_streak_min']}m, avg_productive={sess['avg_productive_min_per_day']}m/day, "
                f"completion_ratio={sess['completion_ratio']}, peak_hours={[h['hour'] for h in output['peak_hours'][:3]]}, "
                f"camera_slouch={body['slouch_ratio']}, camera_attention={body['attention_pct_avg']}. "
                "In 2 short, practical sentences (no markdown), recommend which preset (steady / gentle / deep) "
                "best avoids burnout today and why."
            )
            note = nv._gemini_generate_parts(
                [{"text": prompt}],
                model="gemini-flash-latest",
                max_tokens=160,
                timeout=20,
            )
            if note:
                output["gemini_plan_note"] = note.strip()
        except Exception as exc:
            output["gemini_plan_note"] = f"(Gemini unavailable: {exc})"

    _atomic_write(OUT_PATH, output)
    print(f"Wrote {OUT_PATH}")
    for p in presets:
        print(
            f"  [{p['id']:6s}] {p['title']} | {p['total_study_minutes']}m study / {p['total_break_minutes']}m breaks "
            f"| {p['sprint_minutes']}m sprints | burnout_risk={p['burnout_risk_score']}/100"
        )

    if args.apply:
        chosen = next(p for p in presets if p["id"] == args.apply)
        _apply_preset(chosen, args.date)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
