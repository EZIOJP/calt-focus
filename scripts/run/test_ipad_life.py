"""iPad companion serves analytics, Bible chapter text, health, and spend."""
from __future__ import annotations

import json
import sys
import tempfile
import threading
import unittest
from http.client import HTTPConnection
from http.server import ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import focus_phone_bridge as bridge  # noqa: E402
import ipad_companion as ipad  # noqa: E402

HOST = "calt-ipad.test:8443"
LOGIN = "owner@example.test"


class IpadLifeTest(unittest.TestCase):
    def test_bible_chapter_reads_web_corpus(self):
        verses = bridge.bible_chapter("Leviticus", 23)
        self.assertTrue(verses)
        self.assertTrue(verses[0]["text"])

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.behavior = Path(self.tmp.name)
        (self.behavior / "life_today.json").write_text(
            json.dumps({"study_minutes": 6, "water_glasses": 2, "mood_score": 3}),
            encoding="utf-8",
        )
        (self.behavior / "wearable_day.json").write_text(
            json.dumps({"sleep": {"score": 80, "total_min": 420, "start_at": "2026-11-18T01:32:00"}}),
            encoding="utf-8",
        )
        (self.behavior / "phone_snapshot.json").write_text(
            json.dumps({"month": "2026-12", "month_spend_inr": 10, "budget": {"total": 100}, "by_category_inr": {"food": 10}, "total_events": 1}),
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
        conn = HTTPConnection("127.0.0.1", self.port, timeout=8)
        conn.request("GET", path, headers={"Host": HOST, "Tailscale-User-Login": LOGIN})
        res = conn.getresponse()
        data = json.loads(res.read().decode() or "{}")
        conn.close()
        return res.status, data

    def test_life_endpoints(self):
        status, health = self.get("/api/health")
        self.assertEqual(status, 200)
        self.assertEqual(health["life"]["study_minutes"], 6)
        self.assertEqual(health["sleep_date"], "2026-11-18")
        status, spend = self.get("/api/spend")
        self.assertEqual(status, 200)
        self.assertEqual(spend["month_spend_inr"], 10)
        status, analytics = self.get("/api/analytics")
        self.assertEqual(status, 200)
        self.assertTrue(analytics["ok"])


if __name__ == "__main__":
    unittest.main()
