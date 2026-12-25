import tempfile
import json
import unittest
from datetime import datetime
from pathlib import Path
from unittest.mock import patch

import plan_gemini_advisor as advisor
import plan_limits


class PlanRecoveryTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        for key in ("PROPOSAL_PATH", "ASSIGNMENTS_PATH", "HISTORY_PATH", "GOALS_PATH"):
            self.enterContext(patch.object(advisor, key, Path(tmp.name) / key))
        self.enterContext(patch.object(advisor, "_window", return_value={}))
        self.enterContext(patch.object(advisor, "gather_context", return_value={"measured": {}}))
        self.enterContext(patch.object(advisor, "_build_user_prompt", return_value="test"))
        self.today = datetime.now().date().isoformat()
        self.rows = [
            dict(date=self.today, category="food", start="13:00", end="13:45", title="Lunch"),
            dict(date=self.today, category="personal", start="20:15", end="20:45",
                 title="Get ready to sleep"),
        ]

    def test_timeout_keeps_routines_and_respects_zero(self):
        with patch.object(advisor, "_ask_gemini", side_effect=RuntimeError("timeout")):
            p = advisor.run("Example lecture", days=1, study_hours_per_day=0, day_blocks=self.rows)
        self.assertFalse(p["applied"])
        self.assertEqual(p["model"], "CALT local")
        self.assertEqual(p["study_hours_per_day"], 0)
        self.assertEqual([b["category"] for b in p["day_blocks"]], ["food", "personal", "sleep"])
        self.assertEqual(p["assignments"], [])

    def test_local_budget_and_lunch(self):
        *_, rows = advisor.local_schedule("Topic A\nTopic B", 1, {"study_hours_per_day": 3},
                                          self.rows, datetime.fromisoformat(self.today + "T11:35"))
        self.assertEqual(sum(b["minutes"] for b in rows if b["category"] == "study"), 180)
        for left, right in zip(rows, rows[1:]):
            self.assertLessEqual(left["end"], right["start"])

    def test_legacy_hours_follow_saved_policy_and_respect_explicit_zero(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(advisor, "BEHAVIOR", Path(folder)):
            p = dict(generated_at=self.today, day_blocks=self.rows)
            for minutes in (150, 0, 75):
                (Path(folder) / "softland_policy.json").write_text(json.dumps(
                    {"goals": {"daily_focus_minutes": minutes}}))
                self.assertEqual(advisor.preview_proposal(p)["study_hours_per_day"], minutes / 60)
                self.assertEqual(advisor.preview_proposal(dict(p, study_hours_per_day=0))["study_hours_per_day"], 0)

    def test_stale_and_duplicate_nights(self):
        yesterday = advisor._ymd_plus(self.today, -1)
        p = dict(generated_at=yesterday, day_blocks=self.rows)
        self.assertIsNone(advisor.preview_proposal(p))
        p["generated_at"] = self.today
        p["day_blocks"] = [
            dict(date=yesterday, category="sleep", start="23:00"),
            dict(date=self.today, category="sleep", start="20:15"),
            dict(date=self.today, category="sleep", start="23:00"),
        ]
        self.assertEqual(advisor.preview_proposal(p)["day_blocks"], [p["day_blocks"][-1]])
        self.assertEqual(len(p["day_blocks"]), 3)

    def hostile_plan(self, days=1):
        rows = []
        for day in range(days):
            ymd = advisor._ymd_plus(self.today, day)
            for start, end, category, title in [
                ("06:30", "08:00", "lecture", "First lecture"),
                ("07:00", "07:30", "food", "Breakfast"),
                ("07:15", "07:45", "personal", "Morning routine"),
                ("08:00", "10:00", "review", "Revision"),
                ("09:00", "11:00", "custom", "Study exercises"),
                ("11:00", "13:00", "reading", "Reading"),
                ("19:00", "20:00", "food", "Dinner"),
                ("20:00", "20:45", "study", "Study"),
                ("20:15", "06:30", "sleep", "Sleep"),
                ("20:45", "21:30", "deep_work", "Homework"),
                ("21:45", "23:00", "study", "Lecture"),
                ("23:00", "06:30", "sleep", "Sleep"),
            ]:
                rows.append(dict(date=ymd, start=start, end=end, category=category, title=title))
        return {"day_blocks": rows, "task_queue": [dict(title="Homework", estimated_minutes=400)]}

    def check_fit(self, p, minutes, days=1):
        rows = p["day_blocks"]
        self.assertEqual(rows, p["proposed_blocks"])
        for left, right in zip(rows, rows[1:]):
            self.assertLessEqual((left.get("end_date", left["date"]), left["end"]),
                                 (right["date"], right["start"]))
        for offset in range(days):
            ymd = advisor._ymd_plus(self.today, offset)
            blocks = [b for b in rows if b["date"] == ymd]
            self.assertEqual([b["start"] for b in blocks if b["category"] == "sleep"], ["23:00"])
            self.assertEqual(sum(b["minutes"] for b in blocks if plan_limits.study(b)), minutes)
            self.assertEqual(sum(b["minutes"] for b in p["assignments"] if b["date"] == ymd), minutes)
        if not minutes:
            self.assertFalse(p["task_queue"])
            self.assertFalse(p["assignments"])

    def test_generate_and_revise_ignore_excess_study(self):
        for hours in (3, 0, 0.5):
            with self.subTest(hours=hours), patch.object(advisor, "_ask_gemini",
                    return_value=("mock", self.hostile_plan(2))):
                p = advisor.run("Practice lecture", days=2, study_hours_per_day=hours, day_blocks=[])
                self.check_fit(p, hours * 60, 2)
                self.assertEqual(json.loads(advisor.ASSIGNMENTS_PATH.read_text(encoding="utf8"))["assignments"],
                                 p["assignments"])
                p = advisor.chat("Add more lectures")
                self.check_fit(p, hours * 60, 2)
                self.check_fit(advisor.preview_proposal(advisor.latest_proposal()), hours * 60, 2)

    def test_restore_old_draft_without_changing_file(self):
        old = dict(self.hostile_plan(), generated_at=self.today, horizon_days=1)
        original = json.dumps(old)
        with patch.object(advisor, "saved_study_hours", return_value=2.5):
            self.check_fit(advisor.preview_proposal(old), 150)
        self.assertEqual(json.dumps(old), original)

    def test_partial_capacity_reports_shortfall(self):
        p = plan_limits.reconcile(dict(generated_at=self.today, horizon_days=1, day_blocks=[
            dict(date=self.today, start="06:30", end="22:30", category="personal", title="Travel")],
            study_hours_per_day=3))
        self.check_fit(p, 30)
        self.assertEqual(p["unfilled_minutes"], {self.today: 150})


if __name__ == "__main__":
    unittest.main()
