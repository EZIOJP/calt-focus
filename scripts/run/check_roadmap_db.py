#!/usr/bin/env python3
"""Inspect Math→ML roadmap rows in productivity.db (+ mirror)."""
from __future__ import annotations

import json
import os
import sqlite3
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DB = ROOT / "data" / "productivity" / "productivity.db"
MIRROR = ROOT / "data" / "productivity" / "behavior" / "jp_roadmap.json"


def main() -> int:
    print("DB:", DB, "exists=", DB.exists(), "size=", DB.stat().st_size if DB.exists() else 0)
    if not DB.exists():
        return 1
    con = sqlite3.connect(str(DB))
    cur = con.cursor()
    tables = {
        r[0]
        for r in cur.execute("SELECT name FROM sqlite_master WHERE type='table'")
    }
    for t in ("productivity_roadmap_state", "productivity_roadmap_attempts"):
        print(f"table {t}:", "yes" if t in tables else "MISSING")
    if "productivity_roadmap_state" in tables:
        row = cur.execute(
            "SELECT user_id, updated_at, length(document_json) FROM productivity_roadmap_state"
        ).fetchall()
        print("state rows:", row)
        doc = cur.execute(
            "SELECT document_json FROM productivity_roadmap_state WHERE user_id=1"
        ).fetchone()
        if doc:
            d = json.loads(doc[0])
            print(
                "summary:",
                {
                    "totalQuestionsAnswered": d.get("totalQuestionsAnswered"),
                    "totalCorrectAnswered": d.get("totalCorrectAnswered"),
                    "userXP": d.get("userXP"),
                    "dailyStreak": d.get("dailyStreak"),
                    "matrix_keys": len(d.get("proficiencyMatrix") or {}),
                },
            )
    if "productivity_roadmap_attempts" in tables:
        n = cur.execute("SELECT COUNT(*) FROM productivity_roadmap_attempts").fetchone()[0]
        print("attempt rows:", n)
        for r in cur.execute(
            "SELECT id, at, topic_id, level, correct, time_ms, mode, substr(prompt,1,60) "
            "FROM productivity_roadmap_attempts ORDER BY id DESC LIMIT 10"
        ):
            print(" ", r)
    print("mirror:", MIRROR, "exists=", MIRROR.exists())
    if MIRROR.exists():
        m = json.loads(MIRROR.read_text(encoding="utf-8"))
        print("mirror.summary:", m.get("summary"))
        print("mirror.updated_at:", m.get("updated_at"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
