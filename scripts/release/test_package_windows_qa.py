import json
from io import BytesIO
from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

from package_windows_qa import assemble


class PackagingTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        self.native, self.ui = root / "native", root / "ui"
        self.native.mkdir()
        (self.ui / "assets").mkdir(parents=True)
        # Minimal PE header sufficient for architecture unit check; not executable.
        pe = b"MZ" + b"\0" * 58 + b"\x40\0\0\0PE\0\0\x64\x86"
        for name in ("calt_focus.exe", "WebView2Loader.dll"):
            (self.native / name).write_bytes(pe)
        (self.ui / "index.html").write_text('<script type="module" src="/assets/index-12345678.js"></script>')
        (self.ui / "assets/index-12345678.js").write_text("export {};")

    def build(self):
        return assemble(self.native, self.ui, "a"*40, "b"*40)

    def test_excludes_unlisted_trees_and_files(self):
        (self.ui / "backup.db").write_bytes(b"private")
        (self.native / "runtime.log").write_bytes(b"private")
        with ZipFile(BytesIO(self.build())) as archive:
            self.assertNotIn("dist-focus/backup.db", archive.namelist())
            self.assertNotIn("runtime.log", archive.namelist())
            self.assertIn("QA-MANIFEST.json", archive.namelist())
            self.assertIn("data/productivity/bible/structured/web.json", archive.namelist())

    def test_requires_assets_and_x64_loader(self):
        asset = self.ui / "assets/index-12345678.js"
        asset.unlink()
        with self.assertRaisesRegex(ValueError, "missing"):
            self.build()
        asset.write_text("export {};")
        (self.native / "WebView2Loader.dll").write_bytes(b"not PE")
        with self.assertRaisesRegex(ValueError, "Not a PE"):
            self.build()

    def test_rejects_unexpected_files_inside_assets(self):
        (self.ui / "assets/debug.log").write_text("unexpected")
        with self.assertRaisesRegex(ValueError, "Unexpected generated asset"):
            self.build()

    def test_archive_readme_documents_confirm_preflight_and_exact_verse(self):
        with ZipFile(BytesIO(self.build())) as archive:
            readme = archive.read("README-QA.txt").decode()
            corpus = json.loads(
                archive.read("data/productivity/bible/structured/web.json")
            )
            verse = corpus["books"][0]["chapters"][0][0]
            self.assertIn(verse, readme)
            self.assertIn("before and\nafter Confirm", readme)
            self.assertIn("stop if the list is empty, missing, or different", readme)
            self.assertIn("No policy is bundled", readme)
