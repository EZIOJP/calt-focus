"""iPad telemetry sync stays separate from Android phone_today.json."""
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


class IpadTelemetryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.behavior = Path(self.tmp.name)
        (self.behavior / "phone_today.json").write_text(
            json.dumps({"date": "keep", "screen_minutes": 41}),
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

    def post(self, body):
        conn = HTTPConnection("127.0.0.1", self.port, timeout=5)
        payload = json.dumps(body).encode()
        conn.request(
            "POST",
            "/api/ipad/day",
            body=payload,
            headers={
                "Host": HOST,
                "Tailscale-User-Login": LOGIN,
                "Origin": "https://" + HOST,
                "X-CALT": "ipad",
                "Content-Type": "application/json",
            },
        )
        res = conn.getresponse()
        data = json.loads(res.read().decode() or "{}")
        conn.close()
        return res.status, data

    def test_sync_writes_ipad_day_and_keeps_phone(self):
        status, payload = self.post(
            {
                "date": bridge.datetime.now().date().isoformat(),
                "calt_minutes": 18,
                "screen_minutes": 95,
                "opens": 4,
                "journal": "iPad notes block",
                "top_apps": [{"label": "Notes", "minutes": 12}],
            }
        )
        self.assertEqual(status, 200)
        self.assertTrue(payload["ok"])
        saved = json.loads((self.behavior / "ipad_today.json").read_text(encoding="utf-8"))
        self.assertEqual(saved["screen_minutes"], 95)
        self.assertEqual(saved["calt_minutes"], 18)
        self.assertEqual(saved["journal"], "iPad notes block")
        phone = json.loads((self.behavior / "phone_today.json").read_text(encoding="utf-8"))
        self.assertEqual(phone["screen_minutes"], 41)
        summary = bridge.screen_summary(self.behavior, days=1)["today"]
        self.assertEqual(summary["ipad_minutes"], 95)
        self.assertGreaterEqual(summary["combined_minutes"], 95)

        status, kept = self.post(
            {
                "date": bridge.datetime.now().date().isoformat(),
                "calt_minutes": 22,
                "opens": 5,
            }
        )
        self.assertEqual(status, 200)
        saved = json.loads((self.behavior / "ipad_today.json").read_text(encoding="utf-8"))
        self.assertEqual(saved["screen_minutes"], 95)
        self.assertEqual(saved["journal"], "iPad notes block")
        self.assertEqual(saved["calt_minutes"], 22)


if __name__ == "__main__":
    unittest.main()
