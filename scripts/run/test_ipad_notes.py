"""iPad companion notes: same PC library, Tailscale owner auth."""
from __future__ import annotations

import json
import sys
import tempfile
import threading
import unittest
from http.client import HTTPConnection
from http.server import ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(Path(__file__).resolve().parent))

import ipad_companion as ipad  # noqa: E402
import wearables_hub as hub  # noqa: E402

HOST = "calt-ipad.test:8443"
LOGIN = "owner@example.test"


class IpadNotesTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.notes = Path(self.tmp.name)
        (self.notes / "data_foundations").mkdir()
        (self.notes / "data_foundations" / "L01.md").write_text("# Lecture 1\n\nOriginal\n", encoding="utf-8")
        self.old_root = hub.NOTES_ROOT
        hub.NOTES_ROOT = self.notes
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), ipad.Companion)
        self.server.login = LOGIN
        self.server.host_name = HOST
        self.server.behavior = ROOT / "data" / "productivity" / "behavior"
        self.server.pages = Path(self.tmp.name) / "pencil"
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.port = self.server.server_address[1]

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        hub.NOTES_ROOT = self.old_root
        self.tmp.cleanup()

    def request(self, method, path, body=None, headers=None, auth=True):
        conn = HTTPConnection("127.0.0.1", self.port, timeout=5)
        hdrs = {}
        if auth:
            hdrs["Host"] = HOST
            hdrs["Tailscale-User-Login"] = LOGIN
        if headers:
            hdrs.update(headers)
        payload = None
        if body is not None:
            payload = json.dumps(body).encode()
            hdrs["Content-Type"] = "application/json"
            hdrs["Origin"] = "https://" + HOST
            hdrs["X-CALT"] = "ipad"
        conn.request(method, path, body=payload, headers=hdrs)
        res = conn.getresponse()
        raw = res.read()
        conn.close()
        try:
            data = json.loads(raw.decode() or "{}")
        except json.JSONDecodeError:
            data = raw
        return res.status, data

    def test_notes_require_owner(self):
        status, _ = self.request("GET", "/api/notes/tree", auth=False)
        self.assertEqual(status, 403)

    def test_tree_and_save_roundtrip(self):
        status, tree = self.request("GET", "/api/notes/tree")
        self.assertEqual(status, 200)
        paths = [row["path"] for row in tree["files"]]
        self.assertIn("data_foundations/L01.md", paths)

        status, note = self.request("GET", "/api/notes/file?path=data_foundations/L01.md")
        self.assertEqual(status, 200)
        self.assertIn("Original", note["text"])

        status, saved = self.request(
            "POST",
            "/api/notes/file",
            {"path": "data_foundations/L01.md", "text": "# Lecture 1\n\nSaved from iPad\n"},
        )
        self.assertEqual(status, 200)
        self.assertTrue(saved["ok"])
        self.assertEqual(
            (self.notes / "data_foundations" / "L01.md").read_text(encoding="utf-8"),
            "# Lecture 1\n\nSaved from iPad\n",
        )

        status, created = self.request(
            "POST",
            "/api/notes/file",
            {"path": "ipad_notes/Note test.md", "text": "# New note\n"},
        )
        self.assertEqual(status, 200)
        self.assertTrue((self.notes / "ipad_notes" / "Note test.md").is_file())

    def test_rejects_path_escape(self):
        status, payload = self.request(
            "POST",
            "/api/notes/file",
            {"path": "../escape.md", "text": "nope"},
        )
        self.assertEqual(status, 400)
        self.assertFalse(payload.get("ok", True))
        self.assertFalse((self.notes.parent / "escape.md").exists())


if __name__ == "__main__":
    unittest.main()
