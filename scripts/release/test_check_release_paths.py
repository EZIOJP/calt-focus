from contextlib import redirect_stdout, redirect_stderr
import io
from pathlib import Path
import subprocess
import tempfile
import unittest

from check_release_paths import main, reason


class ReleasePathsTest(unittest.TestCase):
    def test_path_policy(self):
        cases = {
            "data/productivity/behavior/hub_tls/hub.key": "key or credential file",
            "data/productivity/behavior/day activities.json": "local runtime state",
            "DATA/Productivity/a.csv": "local runtime state",
            ".env.production": "local environment file",
            "backend/calt_focus/build_ship/bin.exe": "generated output",
            "android/app/build.log.1": "runtime log",
            "build/manifest.json": "generated output",
            "scripts/build/build_native_enforcer.bat": None,
            "scripts/test_fixtures/calt_test_safe.c": None,
            "docs/.env.example": None,
        }
        for path, expected in cases.items():
            with self.subTest(path=path):
                self.assertEqual(reason(path), expected)

    def test_staged_and_committed_checks_use_separate_git_snapshots(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)

            def git(*args):
                subprocess.run(
                    ["git", "-C", temp, *args], check=True, capture_output=True
                )

            git("init", "-q")
            git("config", "user.name", "Fixture")
            git("config", "user.email", "fixture@example.invalid")
            file = root / "local state.db"
            file.write_bytes(b"synthetic")
            git("add", "--", file.name)
            output = io.StringIO()
            with redirect_stdout(output):
                self.assertEqual(main([], root=root), 1)
            self.assertNotIn(file.name, output.getvalue())
            git("-c", "commit.gpgsign=false", "commit", "-qm", "synthetic fixture")
            git("rm", "--", file.name)
            (root / "README.md").write_text("safe source", encoding="utf-8")
            git("add", "--", "README.md")
            with redirect_stdout(io.StringIO()):
                self.assertEqual(main([], root=root), 0)
                self.assertEqual(main(["--tree", "HEAD"], root=root), 1)
            with redirect_stderr(io.StringIO()):
                self.assertEqual(main(["--tree", "missing-ref"], root=root), 2)


if __name__ == "__main__":
    unittest.main()
