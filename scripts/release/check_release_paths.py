"""Check Git paths for private runtime state or generated release inputs.

No file contents are read. This is a path guard, not a secret scanner.
"""
from __future__ import annotations

import argparse
from collections import Counter
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
KEY_SUFFIXES = (".key", ".pem", ".pfx", ".p12", ".dpapi")
STATE_SUFFIXES = (".db", ".db-shm", ".db-wal", ".sqlite", ".sqlite3")


def reason(path: str) -> str | None:
    parts = path.casefold().split("/")
    name = parts[-1]
    if name.endswith(KEY_SUFFIXES) or name in {"id_rsa", "id_ed25519"}:
        return "key or credential file"
    if name == ".env" or (
        name.startswith(".env.") and name not in {".env.example", ".env.sample", ".env.template"}
    ):
        return "local environment file"
    if parts[:2] == ["data", "productivity"] or name.endswith(STATE_SUFFIXES):
        return "local runtime state"
    if name.endswith(".log") or ".log." in name:
        return "runtime log"
    if parts[0] in {"build", "dist-focus", ".cache"} or any(
        part in {"node_modules", "__pycache__", ".venv", "cmakefiles"} for part in parts[:-1]
    ) or (parts[0] == "backend" and any(
        part == "build" or part.startswith("build_") for part in parts[1:-1]
    )):
        return "generated output"
    return None


def git(root: Path, *args: str) -> bytes:
    return subprocess.run(
        ["git", "-C", str(root), *args], check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE
    ).stdout


def paths(root: Path, tree: str | None) -> list[str]:
    if tree is None:
        raw = git(root, "diff", "--cached", "--no-renames", "--diff-filter=ACMRT",
                  "--name-only", "-z", "--")
    else:
        obj = git(root, "rev-parse", "--verify", "--end-of-options",
                  f"{tree}^{{tree}}").decode("ascii").strip()
        raw = git(root, "ls-tree", "-r", "--name-only", "-z", obj)
    return [p.decode("utf-8", errors="surrogateescape") for p in raw.split(b"\0") if p]


def main(argv: list[str] | None = None, *, root: Path = ROOT) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tree", metavar="REF", help="check a full committed tree instead of staged changes")
    parser.add_argument("--show-paths", action="store_true", help="print paths locally; do not share the output")
    args = parser.parse_args(argv)
    scope = "committed tree" if args.tree is not None else "staged changes"
    try:
        entries = paths(root, args.tree)
    except (OSError, subprocess.CalledProcessError):
        print(f"Release check could not read {scope}; verify Git, the repository and the ref.", file=sys.stderr)
        return 2
    blocked = [(path, why) for path in entries if (why := reason(path))]
    if not blocked:
        print(f"Release path check passed for {scope} ({len(entries)} paths checked).")
        return 0
    print(f"Release path check blocked {len(blocked)} of {len(entries)} paths in {scope}.")
    for why, count in sorted(Counter(why for _, why in blocked).items()):
        print(f"  {why}: {count}")
    if args.show_paths:
        for path, why in blocked:
            print(f"  {ascii(path)}: {why}")
    return 1


if __name__ == "__main__":
    sys.exit(main())
