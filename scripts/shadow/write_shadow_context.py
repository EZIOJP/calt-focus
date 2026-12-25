#!/usr/bin/env python3
"""
Atomic writer for data/productivity/behavior/shadow_context.json.

Study :8000 (or Focus Plan) should call this on startup and whenever goals
or Study Loop blocks change. calt_msg_host never writes this file.

Usage:
  python scripts/shadow/write_shadow_context.py
  python scripts/shadow/write_shadow_context.py --goals-json goals.json --blocks-json blocks.json

start/end on blocks MUST be ISO-8601 with explicit offset (e.g. +05:30 or Z).
"""

from __future__ import annotations

import argparse
import json
import os
import sys
from datetime import datetime, timezone
from pathlib import Path
from typing import Any


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def behavior_dir() -> Path:
    env = os.environ.get("CALT_DATA_DIR")
    if env:
        return Path(env) / "behavior"
    root = os.environ.get("CALT_ROOT")
    if root:
        return Path(root) / "data" / "productivity" / "behavior"
    return repo_root() / "data" / "productivity" / "behavior"


def has_offset(iso: str) -> bool:
    s = (iso or "").strip()
    if not s:
        return False
    if s.endswith("Z"):
        return True
    # +HH:MM or -HH:MM at end
    if len(s) >= 6 and (s[-6] in "+-") and s[-3] == ":":
        return True
    return False


def validate_blocks(blocks: list[dict[str, Any]]) -> None:
    for i, b in enumerate(blocks):
        for key in ("start", "end"):
            v = b.get(key)
            if not isinstance(v, str) or not has_offset(v):
                raise SystemExit(
                    f"block[{i}].{key} must be ISO-8601 with explicit offset (got {v!r})"
                )
        text = b.get("text") or ""
        if any(tok in str(text) for tok in ("MT1-", "MT2-", "MT3-")) and len(str(text)) < 24:
            # Soft warn: tag-only text is discouraged
            print(f"warn: block[{i}] text looks like a tag code; prefer a one-line description", file=sys.stderr)


def atomic_write(path: Path, doc: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    data = json.dumps(doc, ensure_ascii=False, indent=2) + "\n"
    tmp.write_text(data, encoding="utf-8")
    os.replace(tmp, path)


def main() -> int:
    ap = argparse.ArgumentParser(description="Write shadow_context.json atomically")
    ap.add_argument("--goals-json", help="JSON file: [{id,text}, ...]")
    ap.add_argument("--blocks-json", help="JSON file: [{id,text,start,end}, ...]")
    ap.add_argument(
        "--demo",
        action="store_true",
        help="Write a small demo context (offset +05:30) for smoke tests",
    )
    args = ap.parse_args()

    goals: list[dict[str, Any]] = []
    blocks: list[dict[str, Any]] = []

    if args.goals_json:
        goals = json.loads(Path(args.goals_json).read_text(encoding="utf-8"))
    if args.blocks_json:
        blocks = json.loads(Path(args.blocks_json).read_text(encoding="utf-8"))

    if args.demo:
        # Fixed offset example from the spec (+05:30).
        goals = [
            {
                "id": "g_demo",
                "text": "Complete Scaler Day 8 Amazon sales data analysis homework",
            }
        ]
        blocks = [
            {
                "id": "b_demo",
                "text": "Scaler homework block — Amazon sales plots",
                "start": "2026-11-19T09:00:00+05:30",
                "end": "2026-11-19T23:59:00+05:30",
            }
        ]

    validate_blocks(blocks)
    doc = {
        "schema_version": 1,
        "written_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "goals": goals,
        "blocks": blocks,
    }
    out = behavior_dir() / "shadow_context.json"
    atomic_write(out, doc)
    print(f"wrote {out} goals={len(goals)} blocks={len(blocks)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
