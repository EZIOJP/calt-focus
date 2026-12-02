#!/usr/bin/env python3
"""Verify chat refine actually changes task_queue + assignments."""
from __future__ import annotations

import json
import urllib.request

BASE = "http://127.0.0.1:8767"
KEY = "calt-local-wearables"


def call(method: str, path: str, body: dict | None = None) -> dict:
    data = None if body is None else json.dumps(body).encode("utf-8")
    req = urllib.request.Request(
        BASE + path,
        data=data,
        method=method,
        headers={"X-CALT-Wearable-Key": KEY, "Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=120) as res:
        return json.loads(res.read().decode("utf-8"))


def summarize(prop: dict | None) -> str:
    if not prop:
        return "(no proposal)"
    tq = prop.get("task_queue") or []
    asg = prop.get("assignments") or []
    chat = prop.get("chat") or []
    titles = [f"{t.get('task_id')}:{t.get('title')}:{t.get('estimated_minutes')}m/{t.get('category')}" for t in tq[:8]]
    slices = [f"{a.get('start')}-{a.get('end')} {a.get('block_title')}" for a in asg[:6]]
    return (
        f"tq={len(tq)} asg={len(asg)} chat={len(chat)}\n"
        f"  queue: {titles}\n"
        f"  slices: {slices}\n"
        f"  reply/q: {(prop.get('questions') or [])[:1]}"
    )


if __name__ == "__main__":
    before = call("GET", "/api/plan/gemini").get("proposal")
    print("BEFORE\n", summarize(before))
    after = call(
        "POST",
        "/api/plan/gemini/chat",
        {
            "message": (
                "Those are business-case problem numbers 12-20, not minutes. "
                "Keep one task per question at 40 minutes each, insert a 15-minute "
                "break after every two study tasks, today only."
            ),
            "days": 1,
            "wake_hm": "06:30",
            "bedtime_hm": "23:00",
            "study_hours_per_day": 6,
        },
    ).get("proposal")
    print("AFTER\n", summarize(after))
    same_titles = [t.get("title") for t in (before or {}).get("task_queue") or []] == [
        t.get("title") for t in (after or {}).get("task_queue") or []
    ]
    same_mins = [t.get("estimated_minutes") for t in (before or {}).get("task_queue") or []] == [
        t.get("estimated_minutes") for t in (after or {}).get("task_queue") or []
    ]
    print("same_titles", same_titles, "same_mins", same_mins)
    print("chat_tail", (after or {}).get("chat", [])[-2:])
