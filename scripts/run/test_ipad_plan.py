"""iPad companion serves PC plan blocks, Bible slots, and journal."""
from __future__ import annotations

import json
import sys
import tempfile
import threading
import unittest
from datetime import datetime, timedelta, timezone
from http.client import HTTPConnection
from http.server import ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import ipad_companion as ipad  # noqa: E402

HOST = "calt-ipad.test:8443"
LOGIN = "owner@example.test"


class IpadPlanTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.behavior = Path(self.tmp.name)
        now = datetime.now(timezone.utc)
        (self.behavior / "plan_blocks.json").write_text(
            json.dumps(
                {
                    "blocks": [
                        {
                            "id": 1,
                            "title": "Deep Work",
                            "category": "study",
                            "start_at": (now - timedelta(minutes=10)).isoformat(),
                            "end_at": (now + timedelta(minutes=40)).isoformat(),
                            "status": "scheduled",
                        },
                        {
                            "id": 2,
                            "title": "Lunch",
                            "category": "food",
                            "start_at": (now + timedelta(hours=2)).isoformat(),
                            "end_at": (now + timedelta(hours=3)).isoformat(),
                            "status": "scheduled",
                        },
                    ],
                    "routines": [{"title": "Bath", "start_time": "06:30", "end_time": "07:00", "enabled": True}],
                }
            ),
            encoding="utf-8",
        )
        (self.behavior / "softland_policy.json").write_text(
            json.dumps({"softland_enabled": True, "goals": {}, "runtime": {}}),
            encoding="utf-8",
        )
        (self.behavior / "bible_devotion.json").write_text(
            json.dumps(
                {
                    "day": datetime.now().date().isoformat(),
                    "today_chapter": {"book": "Leviticus", "chapter": 23, "done": True},
                    "morning": {"done": True},
                    "afternoon": {"book": "Proverbs", "chapter": 16, "done": False},
                    "evening": {"book": "Psalms", "chapter": 28, "done": False},
                }
            ),
            encoding="utf-8",
        )
        (self.behavior / "journal_today.json").write_text(
            json.dumps({"day": datetime.now().date().isoformat(), "journal_written": False}),
            encoding="utf-8",
        )
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), ipad.Companion)
        self.server.login = LOGIN
        self.server.host_name = HOST
        self.server.behavior = self.behavior
        self.server.pages = self.behavior / "pencil"
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.port = self.server.server_address[1]

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.tmp.cleanup()

    def get(self, path):
        conn = HTTPConnection("127.0.0.1", self.port, timeout=5)
        conn.request("GET", path, headers={"Host": HOST, "Tailscale-User-Login": LOGIN})
        res = conn.getresponse()
        data = json.loads(res.read().decode() or "{}")
        conn.close()
        return res.status, data

    def test_plan_bible_and_today(self):
        status, plan = self.get("/api/plan?days=7")
        self.assertEqual(status, 200)
        self.assertTrue(plan["ok"])
        titles = [b["title"] for day in plan["days"] for b in day["blocks"]]
        self.assertIn("Deep Work", titles)
        self.assertEqual(plan["days"][0]["blocks"][0]["mode"], "study")
        status, bible = self.get("/api/bible")
        self.assertEqual(status, 200)
        self.assertEqual(bible["afternoon"]["book"], "Proverbs")
        status, today = self.get("/api/today")
        self.assertEqual(status, 200)
        self.assertTrue(today["plan"])
        self.assertEqual(today["bible"]["morning"]["book"], "Leviticus")
        self.assertIn("journal", today)


if __name__ == "__main__":
    unittest.main()
