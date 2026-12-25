"""Pre-cache CALT Focus greetings & interactive voice lines using NVIDIA NIM Magpie TTS.

Writes WAV files + manifest.json to:
  data/productivity/behavior/tts_cache/

The Focus WebView (focusJarvis.ts) checks this disk cache first (via calt-data) before
falling back to IndexedDB or live NVIDIA NIM calls — giving instant, offline-ready
NVIDIA voice playback for all standard greetings and interactive lines.

Usage:
  python scripts/run/precache_nvidia_tts.py
  python scripts/run/precache_nvidia_tts.py --voice Magpie-Multilingual.EN-US.Jason
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
CACHE_DIR = REPO / "data" / "productivity" / "behavior" / "tts_cache"
MANIFEST_PATH = CACHE_DIR / "manifest.json"
STUDY_JARVIS_TS = REPO.parent / "Cognitive-Aware Learning Tutor" / "src" / "lib" / "focusJarvis.ts"

DEFAULT_URL = (
    "https://877104f7-e885-42b9-8de8-f6e4c6303969.invocation.api.nvcf.nvidia.com/v1/audio/synthesize"
)
DEFAULT_VOICE = "Magpie-Multilingual.EN-US.Aria"

# Standard CALT Focus greetings + interactive lines (kept in sync with focusJarvis.ts)
STANDARD_LINES = [
    # Morning / Afternoon / Evening canned briefs (exact matches)
    "Good morning. Bible first — then the day opens.",
    "Good afternoon. Bible first — then the day opens.",
    "Good evening. Bible first — then the day opens.",
    "Good morning. Confirm today's plan when you're ready.",
    "Good afternoon. Confirm today's plan when you're ready.",
    "Good evening. Confirm today's plan when you're ready.",
    "Good morning. Day is open. SoftLand and Arm stay separate. Follow today's plan blocks.",
    "Good afternoon. Day is open. SoftLand and Arm stay separate. Follow today's plan blocks.",
    "Good evening. Day is open. SoftLand and Arm stay separate. Follow today's plan blocks.",
    # Short greetings
    "Good morning.",
    "Good afternoon.",
    "Good evening.",
    "Welcome back.",
    # Day loop & interactive cues
    "Bible devotion complete. Now confirm today's plan when you're ready.",
    "Today's plan is confirmed. SoftLand and Arm are active. Have a focused day.",
    "Focus sprint started. Stay locked in until the break.",
    "Focus sprint complete. Step away, rest your eyes, and stretch.",
    "Break is over. Ready for your next focus sprint.",
    "Time for an eye rest. Look twenty feet away for twenty seconds.",
    "Posture check. Sit tall or stand up for a few minutes.",
    "Controlled play session started. Enjoy your break — the enforcer will resume automatically.",
    "Five minutes left in your play session. Start wrapping up.",
    "Play session ended. Focus mode is back on.",
    "Bedtime wind-down has started. Close up for the night and get good rest.",
    "Good evening. Close out your day and log tomorrow's one fix.",
    "AI brain is off to save memory. Only Gemini in the Plan phase is active.",
    "Hello. NVIDIA voice cache is active and ready.",
]


def normalize_text(text: str) -> str:
    return re.sub(r"\s+", " ", text.strip()).lower()


def cache_key(voice: str, text: str) -> str:
    raw = f"{voice}|{normalize_text(text)}"
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()[:20]


def resolve_api_key() -> str:
    for env in ("NVIDIA_TTS_API_KEY", "NVCF_API_KEY", "NVIDIA_API_KEY"):
        val = (os.environ.get(env) or "").strip()
        if val:
            return val
    if STUDY_JARVIS_TS.is_file():
        m = re.search(r'DEFAULT_NVIDIA_TTS_API_KEY\s*=\s*"([^"]+)"', STUDY_JARVIS_TS.read_text(encoding="utf-8"))
        if m:
            return m.group(1).strip()
    return ""


def lang_for_voice(voice: str) -> str:
    for code in ("HI-IN", "FR-FR", "DE-DE", "ES-US", "JA-JP", "IT-IT", "ZH-CN"):
        if code in voice:
            return code.lower()[:2] + "-" + code[3:]
    return "en-US"


def synthesize(text: str, voice: str, api_key: str) -> bytes:
    body = urllib.parse.urlencode(
        {
            "text": text,
            "language": lang_for_voice(voice),
            "voice": voice,
            "encoding": "LINEAR_PCM",
            "sample_rate_hz": "44100",
        }
    ).encode("utf-8")
    for attempt in range(3):
        req = urllib.request.Request(
            DEFAULT_URL,
            data=body,
            headers={
                "Authorization": f"Bearer {api_key}",
                "Content-Type": "application/x-www-form-urlencoded",
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=35) as resp:
                return resp.read()
        except urllib.error.HTTPError as exc:
            detail = ""
            try:
                detail = exc.read().decode("utf-8", errors="ignore")[:200]
            except Exception:
                pass
            if exc.code == 429 and attempt < 2:
                time.sleep(2.5 * (attempt + 1))
                continue
            raise RuntimeError(f"HTTP {exc.code}: {detail}") from exc
    raise RuntimeError("exhausted retries")


def main() -> int:
    ap = argparse.ArgumentParser(description="Pre-cache CALT Focus NVIDIA TTS lines")
    ap.add_argument("--voice", default=DEFAULT_VOICE)
    ap.add_argument("--force", action="store_true", help="Re-synthesize even if already cached")
    args = ap.parse_args()

    api_key = resolve_api_key()
    if not api_key:
        print("ERROR: No NVIDIA TTS API key found (set NVIDIA_TTS_API_KEY).", file=sys.stderr)
        return 1

    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    manifest: dict = {"schema": 1, "voice": args.voice, "updated_at": "", "entries": {}}
    if MANIFEST_PATH.is_file():
        try:
            old = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
            if isinstance(old, dict) and isinstance(old.get("entries"), dict):
                manifest["entries"] = old["entries"]
        except Exception:
            pass

    generated = 0
    skipped = 0
    failed = 0
    for idx, line in enumerate(STANDARD_LINES, 1):
        k = cache_key(args.voice, line)
        fname = f"{k}.wav"
        fpath = CACHE_DIR / fname
        if not args.force and fpath.is_file() and fpath.stat().st_size > 1000 and k in manifest["entries"]:
            skipped += 1
            continue
        try:
            wav = synthesize(line, args.voice, api_key)
            if len(wav) < 500:
                raise RuntimeError(f"tiny audio ({len(wav)} bytes)")
            tmp = fpath.with_suffix(".wav.tmp")
            tmp.write_bytes(wav)
            os.replace(tmp, fpath)
            manifest["entries"][k] = {
                "file": fname,
                "voice": args.voice,
                "text": line,
                "norm": normalize_text(line),
                "bytes": len(wav),
            }
            generated += 1
            print(f"  [{idx:02d}/{len(STANDARD_LINES)}] cached {fname} ({len(wav)//1024} KB): {line[:55]}")
            time.sleep(0.75)
        except Exception as exc:
            failed += 1
            print(f"  [{idx:02d}/{len(STANDARD_LINES)}] FAILED: {line[:55]} -> {exc}", file=sys.stderr)

    manifest["voice"] = args.voice
    manifest["updated_at"] = datetime.now().isoformat(timespec="seconds")
    tmp_m = MANIFEST_PATH.with_suffix(".json.tmp")
    tmp_m.write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    os.replace(tmp_m, MANIFEST_PATH)

    print(f"Done: generated={generated}, skipped={skipped}, failed={failed}, total_entries={len(manifest['entries'])}")
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
