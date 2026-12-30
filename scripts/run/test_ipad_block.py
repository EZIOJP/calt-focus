"""iPad companion exposes PC focus mode for Screen Time shields."""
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

import ipad_companion as ipad  # noqa: E402

HOST = "calt-ipad.test:8443"
LOGIN = "owner@example.test"


class IpadBlockTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.behavior = Path(self.tmp.name)
        (self.behavior / "softland_policy.json").write_text(
            json.dumps({"softland_enabled": True, "goals": {}, "runtime": {}}),
            encoding="utf-8",
        )
        (self.behavior / "phone_blocker_profiles.json").write_text(
            json.dumps({"enabled": True, "profiles": {"focus": ["com.google.android.youtube"], "free": []}}),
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

    def test_blocker_follows_pc_mode(self):
        status, focus = self.get("/api/focus")
        self.assertEqual(status, 200)
        self.assertIn(focus.get("effective"), {"bible", "focus", "free", "open"})
        status, blocker = self.get("/api/blocker")
        self.assertEqual(status, 200)
        self.assertTrue(blocker["ok"])
        self.assertEqual(blocker["effective"], focus["effective"])
        if focus["effective"] in {"free", "open"}:
            self.assertFalse(blocker["blocked"])
        else:
            self.assertTrue(blocker["blocked"])


if __name__ == "__main__":
    unittest.main()
