#!/usr/bin/env python3
"""Quick loopback probe for Plan Gemini hub routes."""
from __future__ import annotations

import json
import urllib.error
import urllib.request

BASE = "http://127.0.0.1:8767"
KEY = "calt-local-wearables"


def call(method: str, path: str, body: dict | None = None) -> None:
    data = None if body is None else json.dumps(body).encode("utf-8")
    req = urllib.request.Request(
        BASE + path,
        data=data,
        method=method,
        headers={"X-CALT-Wearable-Key": KEY, "Content-Type": "application/json"},
    )
    try:
        with urllib.request.urlopen(req, timeout=8) as res:
            raw = res.read()[:240]
            print(f"{method} {path} -> {res.status} {raw!r}")
    except urllib.error.HTTPError as e:
        print(f"{method} {path} -> {e.code} {e.read()[:240]!r}")
    except Exception as e:
        print(f"{method} {path} -> ERR {e}")


if __name__ == "__main__":
    call("GET", "/api/plan/gemini")
    call("POST", "/api/plan/gemini/chat", {"message": "hi"})
