"""Assemble a local x64 Windows QA ZIP from fresh build outputs, not a checkout."""
from __future__ import annotations

import argparse
from hashlib import sha256
from html.parser import HTMLParser
from io import BytesIO
import json
from pathlib import Path
import re
import stat
import struct
from zipfile import ZipFile, ZIP_DEFLATED


class EntryAssets(HTMLParser):
    def __init__(self, html: bytes):
        super().__init__()
        self.refs = set()
        self.feed(html.decode("utf-8"))

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if (tag == "script" and attrs.get("type") == "module") or (
            tag == "link" and attrs.get("rel") in {"stylesheet", "modulepreload"}
        ):
            self.refs.add(attrs.get("src" if tag == "script" else "href", "").lstrip("/"))


def plain(path: Path, *, directory=False) -> None:
    s = path.lstat()
    if (getattr(s, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
            or not (stat.S_ISDIR(s.st_mode) if directory else stat.S_ISREG(s.st_mode))):
        raise ValueError(f"Unexpected file type: {path.name}")


def pe64(path: Path) -> bytes:
    plain(path)
    data = path.read_bytes()
    if len(data) < 64 or data[:2] != b"MZ":
        raise ValueError(f"Not a PE binary: {path.name}")
    e = struct.unpack_from("<I", data, 60)[0]
    if e < 64 or data[e:e+6] != b"PE\0\0\x64\x86":
        raise ValueError(f"Not a Windows x64 binary: {path.name}")
    return data


def assemble(native: Path, ui: Path, focus: str, study: str) -> bytes:
    for rev in (focus, study):
        if not re.fullmatch(r"[a-f0-9]{40}", rev):
            raise ValueError("Provide both 40-character base commit IDs")
    plain(native, directory=True)
    plain(ui, directory=True)
    assets = ui / "assets"
    plain(assets, directory=True)
    index = ui / "index.html"
    plain(index)
    payload = {n: pe64(native / n) for n in ("calt_focus.exe", "WebView2Loader.dll")}
    payload["dist-focus/index.html"] = index.read_bytes()
    for path in sorted(assets.iterdir()):
        if not re.fullmatch(r"[A-Za-z0-9_.-]+-[A-Za-z0-9_-]{8}\.(?:js|css)", path.name):
            raise ValueError(f"Unexpected generated asset: {path.name}")
        plain(path)
        payload[f"dist-focus/assets/{path.name}"] = path.read_bytes()
    refs = EntryAssets(payload["dist-focus/index.html"]).refs
    if not any(ref.endswith(".js") for ref in refs) or any("dist-focus/" + ref not in payload for ref in refs):
        raise ValueError("UI entry has missing or non-local assets")
    payload["data/productivity/bible/chapter_index.json"] = b'[{"book":"Genesis","chapter":1}]\n'
    payload["data/productivity/bible/structured/web.json"] = json.dumps({
        "version": "qa", "versionName": "Synthetic QA fixture (not Scripture)",
        "books": [{"name": "Genesis", "testament": "Old",
                   "chapters": [["Synthetic reading fixture for the CALT Focus daily-loop test."]]}],
    }).encode()
    payload["README-QA.txt"] = (
        "Internal QA only. Do not run this on a Windows host with an existing CALT setup.\n"
        "Use an isolated, disposable x64 Windows guest with WebView2 Evergreen Runtime.\n"
        "Extract to a writable folder (not Program Files). With no host data mapped,\n"
        "prepare the inert-only policy in docs/WINDOWS_QA_PACKAGE.md before launching.\n"
        "If you do not have the guide or cannot verify the effective policy, stop.\n"
        "Confirm arms the process blocker. An empty list adds real apps. The effective\n"
        "process list must contain only the dedicated inert test executable before and\n"
        "after Confirm; stop if the list is empty, missing, or different. No policy is bundled.\n"
        "Launch only in the guest. Do not use the host restart script.\n"
        "In the Bible reader, verify the exact fixture verse appears (not just the heading):\n"
        "Synthetic reading fixture for the CALT Focus daily-loop test.\n"
        "Reject an empty plan, confirm a study block, record progress, quit via tray,\n"
        "reopen, and compare plan and progress. No test result is implied by this ZIP.\n"
        "Browser extension, full Scripture corpus, installer and optional assets are not included.\n"
    ).encode()
    hashes = {name: sha256(data).hexdigest() for name, data in payload.items()}
    payload["QA-MANIFEST.json"] = json.dumps({
        "kind": "internal QA, not for distribution", "source_may_include_local_changes": True,
        "focus_base": focus, "study_base": study, "sha256": hashes,
    }, indent=2).encode()
    output = BytesIO()
    with ZipFile(output, "w", ZIP_DEFLATED) as archive:
        for name in sorted(payload):
            archive.writestr(name, payload[name])
    with ZipFile(output) as archive:
        assert archive.namelist() == sorted(payload)
        for name, data in payload.items():
            if archive.read(name) != data:
                raise ValueError(f"Archive mismatch: {name}")
    return output.getvalue()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--native", type=Path, required=True)
    p.add_argument("--ui", type=Path, required=True)
    p.add_argument("--focus-base", required=True)
    p.add_argument("--study-base", required=True)
    p.add_argument("--output", type=Path, required=True)
    a = p.parse_args()
    try:
        data = assemble(a.native, a.ui, a.focus_base, a.study_base)
        with a.output.open("xb") as f:
            f.write(data)
    except (OSError, ValueError) as e:
        p.exit(1, f"QA packaging failed: {e}\n")
    print(f"Verified QA ZIP: {a.output.name} ({len(data):,} bytes)")


if __name__ == "__main__":
    main()
