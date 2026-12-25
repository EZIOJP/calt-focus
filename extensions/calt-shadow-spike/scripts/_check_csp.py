import base64
import hashlib
import pathlib

root = pathlib.Path(__file__).resolve().parents[1]
html = (root / "offscreen.html").read_text(encoding="utf-8")
print("HTML:\n", html)
print("src=offscreen-boot" in html or "offscreen-boot.js" in html)

old = """      try {
        await import("./offscreen.js");
      } catch (e) {
        const payload = {
          pass: false,
          error: "import_failed: " + String(e && e.message ? e.message : e),
        };
        console.error("[shadow-spike] import", e);
        try {
          chrome.runtime.sendMessage({ type: "SPIKE_RESULT", payload });
        } catch (_) {}
      }
"""
target = "/GGcRiOEo7FOcUMk5BlFMpyNZSGRlLD4HZvmY9X6R+U="
for label, s in [("old", old), ("old_strip", old.strip()), ("old_nl", old.strip() + "\n")]:
    b64 = base64.b64encode(hashlib.sha256(s.encode()).digest()).decode()
    print(label, b64, "MATCH" if b64 == target else "")

env = (root / "node_modules/@huggingface/transformers/src/env.js").read_text(encoding="utf-8")
for line in env.splitlines():
    if "BrowserCache" in line or "useFS" in line or "cache" in line.lower():
        print(line)
