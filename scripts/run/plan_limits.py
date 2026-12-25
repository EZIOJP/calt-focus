"""Deterministic final pass shared by Gemini, revisions, local and restored drafts."""
import math
import re
from datetime import date, timedelta


STUDY = {"study", "review", "lecture", "reading", "focus", "deep_work", "homework",
         "assignment", "assignments", "revision", "coursework", "learning", "exam_prep"}


def study(row):
    category = str(row.get("category") or "").lower()
    kind = str(row.get("custom_type") or "").lower()
    if category in STUDY or kind in STUDY:
        return True
    if category in {"sleep", "spiritual", "food", "break", "exercise", "commute"}:
        return False
    return bool(re.search(r"\b(study|studying|lecture[s]?|homework|assignments?|coursework|deep work|exam prep)\b",
                          str(row.get("title", "")), re.I))


def budget_minutes(hours):
    value = float(0 if hours is None else hours)
    if not math.isfinite(value) or not 0 <= value <= 8:
        raise ValueError("Study hours must be between 0 and 8.")
    return round(value * 60)


def instruction(hours):
    return (f"Daily study budget: exactly {budget_minutes(hours)} minutes on EACH day, never more. "
            "Count study, lectures, assignments, review, reading and focus together. "
            "Keep all blocks disjoint. Reserve one overnight sleep at the selected bedtime. "
            "If time runs out leave extra tasks unscheduled.\n")


def _minutes(hm):
    h, m = map(int, hm.split(":"))
    if not (0 <= h < 24 and 0 <= m < 60):
        raise ValueError("Invalid schedule time")
    return h * 60 + m


def _clock(t):
    return f"{t // 60:02d}:{t % 60:02d}"


def fit(rows, tasks, first_day, horizon, hours, wake_hm, bed_hm, *, fill=True, earliest=0):
    """Reserve sleep and routines first. Consume only unoccupied, half-open minutes."""
    wake, bed = _minutes(wake_hm or "06:30"), _minutes(bed_hm or "23:00")
    if wake >= bed:
        raise ValueError("Choose bedtime after wake time.")
    budget = budget_minutes(hours)
    result, assignments, short = [], [], {}
    topics = [t for t in tasks if study(t) and t.get("title")]
    for offset in range(horizon):
        day = first_day + timedelta(days=offset)
        ymd = day.isoformat()
        candidates = [b for b in rows if b.get("date") == ymd and b.get("category") != "sleep"]
        free = [(wake, bed)]
        remaining = budget
        placed = []

        def put(row, start, end, productive):
            nonlocal remaining, free
            if productive and remaining == 0:
                return
            for lo, hi in free:
                a, b = max(start, lo), min(end, hi)
                if productive:
                    b = min(b, a + remaining)
                if b - a < 5:
                    continue
                block = {**row, "date": ymd, "start": _clock(a), "end": _clock(b),
                         "minutes": b-a, "overnight": False}
                block.pop("end_date", None)
                if productive:
                    remaining -= b-a
                    if block.get("category") not in {"study", "review", "lecture", "reading"}:
                        block["category"] = "study"
                placed.append(block)
                free = [(x, y) for l, r in free for x, y in
                        ((l, min(r, a)), (max(l, b), r)) if x < y]

        def priority(row):
            if study(row):
                return 1
            if row.get("title") in ("Open buffer", "Evening wind-down", "Free time"):
                return 2
            return 0

        ordered = sorted(candidates, key=lambda b: (priority(b), b["start"]))
        for row in ordered:
            if priority(row) == 2:
                continue
            start, end = _minutes(row["start"]), _minutes(row["end"])
            put(row, start, end if end > start else bed, study(row))

        if fill and remaining:
            for lo, hi in list(free):
                cursor = max(lo, earliest if offset == 0 else 0)
                while remaining >= 5 and hi - cursor >= 5:
                    take = min(60, remaining, hi - cursor)
                    idx = len(assignments) + sum(study(b) for b in placed)
                    topic = topics[idx % len(topics)] if topics else {}
                    put(dict(title=topic.get("title") or "Study", category="study",
                             id=f"fill-{ymd}-{cursor}"), cursor, cursor+take, True)
                    cursor += take
        for row in ordered:
            if priority(row) == 2:
                put(row, _minutes(row["start"]), _minutes(row["end"]), False)
        if remaining:
            short[ymd] = remaining
        for i, block in enumerate(sorted(placed, key=lambda b: b["start"])):
            block["id"] = f"{ymd}-{i}"
            result.append(block)
            if study(block):
                topic = next((t for t in topics if t["title"].casefold() in block["title"].casefold()), {})
                assignments.append(dict(block, task_id=topic.get("task_id") or block["id"],
                                        block_title=block["title"], slot_index=len(assignments),
                                        parent_block_id=None, parent_slot_start=block["start"],
                                        parent_slot_end=block["end"]))
        result.append(dict(id=f"sleep-{ymd}", date=ymd, end_date=(day+timedelta(days=1)).isoformat(),
                           start=_clock(bed), end=_clock(wake), overnight=True, category="sleep",
                           title=f"Sleep · {_clock(bed)}–{_clock(wake)}", minutes=1440-bed+wake))
    return result, assignments, short


def reconcile(proposal, *, fill=True, earliest=0):
    hours = proposal.get("study_hours_per_day")
    budget = budget_minutes(hours)
    tasks = (proposal.get("task_queue") or []) if budget else []
    rows, assignments, short = fit(
        proposal["day_blocks"], tasks, date.fromisoformat(proposal["generated_at"][:10]),
        proposal["horizon_days"], hours, proposal.get("wake_hm"), proposal.get("bedtime_hm"),
        fill=fill, earliest=earliest)
    counts = {}
    for row in assignments:
        key = row["category"]
        counts[key] = counts.get(key, 0) + 1
    scheduled = {}
    for a in assignments:
        key = a["task_id"]
        scheduled[key] = scheduled.get(key, 0) + a["minutes"]
    leftover = [t["title"] for t in tasks if study(t)
                and t.get("estimated_minutes", 0) > scheduled.get(t.get("task_id"), 0)]
    summary = dict(topics=len(tasks), slices=len(assignments), day_cap_minutes=budget,
                   days_with_work=len({b["date"] for b in assignments}), by_category=counts,
                   study_blocks_used=len(assignments), spilled_topics=len(leftover), spilled_titles=leftover[:8])
    return {**proposal, "day_blocks": rows, "proposed_blocks": rows, "assignments": assignments,
            "task_queue": tasks, "assign_summary": summary, "unfilled_minutes": short,
            "study_hours_per_day": budget/60, "study_blocks_in_range": len(assignments)}
