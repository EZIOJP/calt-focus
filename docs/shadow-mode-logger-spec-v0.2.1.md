# Focus Shadow-Mode Logger Spec (v0.2.1)

**Goal:** For 5-7 days, silently log how an embedding gate *would* classify each page, next to what the existing domain rules say.

**Hard rules (v0 only logs):**
- No nudges, no blocking, no task checkoff, no scoring changes.
- No writes to `tracked_sessions`.
- Shadow code never runs inside, or can throw into, the enforcement path.
- With `shadow_mode` off, the extension registers no shadow listeners and does no work.

The output is a dataset for choosing thresholds and building an eval set. Acting features are built later, after the data is analysed.

**Changes in v0.2.1:** separate extension (decided); native host origin allowlist; timezone-explicit block times; `chrome.idle.setDetectionInterval(15)`; corrected native messaging size note; YouTube-only content script; empty-title skip; Step 0 spike.

## 0. Sequencing and Step 0 spike

1. Finish and merge the enforcer Settings PR (CF-1) first. Both touch `calt_msg_host`.
2. **Step 0 spike (about 30 minutes, before anything else):** in a throwaway extension, load bge-small in the offscreen document under Edge with the real CSP and bundled WASM, and score two strings. Pass when a goal and its near-paraphrase score clearly above an unrelated pair, no score is exactly 0 or 1, and there are no network requests. Do not build further until this passes.
3. Then build the logger.

## 1. Extension packaging (decision: separate extension)

The shadow logger is its **own Edge extension**, not part of Gate or SelfTracker. Reasons: a shadow error cannot reach enforcement, Gate keeps a small permission set, and the logger can be deleted cleanly.

- **Pin the extension ID.** Generate a key pair and put the public key in the manifest as `"key"`, so the ID is the same on every unpacked load.
- **Register it with the native host.** Add `chrome-extension://<shadow-id>/` to the `allowed_origins` of the `calt_msg_host` native host manifest. Without this the extension cannot connect.
- **Per-origin permissions in `calt_msg_host`.** The browser passes the caller's origin to the host as its first argument. The host must allow the shadow extension's origin to call **only** `get_mode`, `get_shadow_context` and `shadow_log`, and must reject any other op (especially anything that writes policy). Gate's origin must not be able to call `shadow_log`.
- Two extensions may be connected to the host at once. Keep `get_mode` read-only and keep per-connection state separate.
- Do not use SelfTracker for this: it feeds `tracked_sessions`.

## 2. Components

| Part | Role |
|---|---|
| Content script (YouTube only) | Detects YouTube navigation, waits for the correct title, emits `{navSeq, url, title}` |
| Service worker | Dwell timer, tab/idle/focus state, sequence checks, log queue |
| Offscreen document | Runs bge-small via Transformers.js, returns similarity scores |
| `calt_msg_host` | Serves `get_mode` and `shadow_context.json` (read-only); new `shadow_log` op appends rows to the log file |
| Study backend (:8000) | Writes `shadow_context.json` when goals or Study Loop blocks change |
| `calt_enforcer` / SoftLand policy | Source of live mode |

Phase 1 constraint: everything must work with :8000 stopped. `shadow_context.json` and the policy file persist on disk.

**Flag:** `shadow_mode` lives in `chrome.storage.local`, default `false`, set to `true` only on the developer's own install.

**Native calls:** use `sendNativeMessage`. Cache `get_mode` and the context in the service worker for about 10 s, and re-fetch the context when `written_at` changes, so a page visit doesn't spawn a host process every time.

## 3. `shadow_context.json` and anchors

- Written by the Study backend (whichever :8000 service owns goals and the Study Loop database) on startup and on every goal or block change, atomically: write `shadow_context.json.tmp`, then `os.replace()`.
- Windows: replace fails if a reader holds the file open without share-delete. `calt_msg_host` opens it with `FILE_SHARE_DELETE`, or reads and closes immediately and retries on failure. `calt_msg_host` never writes this file.
- Fields: `schema_version`, `written_at`, `goals[{id, text}]`, `blocks[{id, text, start, end}]`.
- **`start` and `end` are full ISO-8601 strings with an explicit offset** (e.g. `2026-11-19T09:00:00+05:30` or `Z`). Naive timestamps are not allowed: JavaScript parses them inconsistently and would misclassify `STUDY_BLOCK` as `NO_ACTIVE_BLOCK`. The extension logs the offset it used.
- `text` is the note title or a one-line description. **Never embed tag codes** like `MT1-T04`.
- **Anchors are static** and ship in a bundled `anchors.json` inside the extension (not in the context file).
- If the context file is missing or unreadable: set `context_missing: true` on rows and score anchors only.
- Every row records `context_written_at`.
- **Size:** the host's reply to the extension is limited to 1 MB by the browser (messages from the extension to the host may be far larger). Keep `shadow_context.json` well under that, and keep `shadow_log` acknowledgements tiny.

## 4. Mode and state

`get_mode` is served by `calt_msg_host` (reading the SoftLand policy file), not directly by the enforcer. With :8000 stopped the policy can go stale, so staleness must be detected.

Read the real mode values from `softland_decide.cpp` (they include `incubating`, `reward_day`, `free_win`). Log raw `softland_mode`, `reason`, `until` on every row.

Derive `state` by rule:

| Condition | `state` | Scoring |
|---|---|---|
| mode is `incubating` | `BREAK` | No similarity scoring. Log domain, cleaned title, rule verdict only |
| current time inside a block in `shadow_context.json` | `STUDY_BLOCK` | Score against block, all goals, all anchors |
| otherwise | `NO_ACTIVE_BLOCK` | Score goals and anchors; `block_id`, `block_text`, `sim_block` are null |
| mode source failed, or `until` already passed | `UNKNOWN` | Score like `NO_ACTIVE_BLOCK`, but flagged `enforcer_active: false` so it is filterable |

Reward days are not a separate state. Filter them offline using the raw `softland_mode` field.

## 5. Navigation capture

**Generic pages.** The service worker listens to `webNavigation.onHistoryStateUpdated`, `webNavigation.onCompleted`, and `tabs.onActivated`. Each event bumps a per-tab `navSeq`. At most **one row per `navSeq`**. No content script is needed on non-YouTube pages: the title comes from `tab.title` at fire time.

**Tab switch (`tabs.onActivated`).** `yt-navigate-finish` does not fire when returning to an existing tab. On activation:
1. `chrome.tabs.get(tabId)` for `url` and `title`.
2. Apply the title cleanup below.
3. Bump `navSeq`, start the 10 s dwell timer.
4. On deactivation or window blur, cancel the pending timer.

**YouTube (content script, matches `https://www.youtube.com/*` only).**
1. On `yt-navigate-finish`, bump `navSeq`, record `prevTitle = document.title`.
2. Attach a `MutationObserver` to the `<title>` element; resolve when the title differs from `prevTitle`, with a **3 s timeout fallback** (the same video can re-navigate with an unchanged title).
3. If the `<title>` node detaches (replaced rather than edited), re-query it.
4. Emit `{navSeq, url, title}` to the service worker.

Do **not** read `event.detail`: the event is fired by page scripts in the main world and the content script runs in an isolated world. Treat it as a signal only.

**Title cleanup:** strip a leading `(N) ` notification count and a trailing ` - YouTube`.

**Skip rows** whose cleaned title is empty or a placeholder (e.g. empty, `Loading…`, `New Tab`, `about:blank`, or the bare domain name).

**Sequence rule.** Every async step (title wait, dwell timer, embedding call, flush) captures `navSeq` at start and **discards its result if the tab's current `navSeq` differs**.

## 6. Dwell, focus, idle

- On startup (when `shadow_mode` is on), call **`chrome.idle.setDetectionInterval(15)`**. The default is 60 s, which would make `idle_state` read `active` almost always.
- Fire after **10 s** on the same `navSeq` with the tab active and the window focused.
- **Window blur** (`WINDOW_ID_NONE`): cancel always; start a fresh 10 s timer when focus returns.
- **Idle:** the minimum interval is 15 s, so idle cannot trigger inside a 10 s dwell. Log `idle_state` on each row. Cancel the timer only on `locked`. Filter idle rows offline.
- **Title at fire time:** re-read `tab.title` when the timer fires and run the same cleanup. Fall back to the dwell-start title only if empty. Log `title_source: "fire" | "start"`. This also covers title-hydration lag on other SPAs (GitHub, Reddit, Notion). Apps that keep one static title for every route just produce uninformative rows.
- **Churn after fire:** ignore. A new SPA navigation bumps `navSeq` and starts a new cycle.
- **Dedup:** per tab, per `navSeq`; additionally skip a repeat of the same `(tab_id, clean_url, clean_title)` within 60 s. **Do not deduplicate across tabs**: the same URL in two tabs is two real visits.

## 7. Eligibility, privacy, URL handling

- Skip `edge://`, `chrome://`, extension pages, `localhost:8000`, and InPrivate (leave "allow in InPrivate" off).
- Log the cleaned title only, never page text. (Readability is out of scope for v0.)
- **URL stored = origin + first path segment.** Drop query string and fragment. YouTube becomes `youtube.com/watch` with no `v=`. Allow two segments for `reddit.com/r/<sub>`. Redact any long token-like path segment.
- **Strict-porn tier:** a host is strict-tier if **either** Gate's deterministic predicate **or** the native mode reason says so (the two lists have drifted and the native seed is broader). Run this check **before** the title is read, embedded, or queued. For such hosts log only `domain` and `domain_rule_verdict`: no path, no title, no embedding.
- Reuse the Gate predicate read-only for `domain_rule_verdict`. Do not fork the list. Reading the predicate must not require loading anything into Gate.

## 8. Embedding

- Model: `bge-small-en-v1.5`, quantized (`dtype: 'q8'`), in the offscreen document.
- **Bundle the model and the ONNX Runtime WASM files inside the extension:**
  - `env.allowRemoteModels = false`, `env.localModelPath` pointing at the bundled model folder.
  - `env.backends.onnx.wasm.wasmPaths` pointing at the extension-local WASM directory (the default CDN load is blocked by MV3).
  - `env.backends.onnx.wasm.numThreads = 1` in v0 (multithreaded WASM needs cross-origin isolation).
  - No `host_permissions` needed; no runtime network requests.
- **Do not add `web_accessible_resources`.** The offscreen document is an extension page and loads its own files directly; exposing them would let websites probe for the extension.
- **No instruction prefix on any string** (titles, block text, goals, anchors all use identical formatting).
- **Pooling is `cls`, not mean.** `normalize: true`. Cosine similarity is then a dot product.
- Cache goal, block, and anchor embeddings in IndexedDB (inside the offscreen document; `chrome.storage` is unavailable there), keyed by `modelId + sha1(text)`.
- Log `model_id`, `model_revision`, and `pooling` on every row.
- **Model files:** a gitignored fetch script (`npm run fetch-models`) copies them into the build output (e.g. `models/bge-small-en-v1.5/`, `wasm/`). Pin a SHA-256 per file.
- **Offscreen lifecycle:** persist during use, recreate lazily via `ensureOffscreen()`, tear down after ~15 minutes with no eligible pages. Measure real RAM (runtime included); don't assume the model size.

## 9. Manifest and offscreen

```json
{
  "manifest_version": 3,
  "key": "<public key, pins the extension ID>",
  "permissions": ["tabs", "webNavigation", "idle", "offscreen", "storage", "nativeMessaging"],
  "content_scripts": [
    { "matches": ["https://www.youtube.com/*"], "js": ["content-youtube.js"], "run_at": "document_idle" }
  ],
  "content_security_policy": {
    "extension_pages": "script-src 'self' 'wasm-unsafe-eval'; object-src 'self';"
  }
}
```

`'wasm-unsafe-eval'` goes in `script-src`.

**`ensureOffscreen()`** keeps a module-level `creatingPromise`. If one is in flight, await it; otherwise check `chrome.runtime.getContexts` for an existing offscreen document, then call `chrome.offscreen.createDocument({ url, reasons: ['WORKERS'], justification })` and clear the promise in `finally`. Concurrent tab events must never double-create.

## 10. Negative anchors (initial set, in `anchors.json`)

Write them like page titles:
1. funny meme compilation
2. gaming stream highlights and gameplay footage
3. celebrity gossip and drama
4. short-form video feed (shorts, reels)
5. social media feed and trending posts
6. movie and TV trailers, reviews, and fan theories
7. sports scores and match highlights
8. online shopping deals and product reviews

Add anchors for the specific games and channels actually watched.

## 11. Row schema

```json
{
  "ts": "2026-11-19T14:30:12Z", "tab_id": 123, "nav_seq": 41,
  "state": "STUDY_BLOCK", "enforcer_active": true,
  "softland_mode": "…", "reason": "…", "until": "…",
  "domain": "youtube.com", "url": "youtube.com/watch", "title": "…", "title_source": "fire",
  "block_id": "MT2-T07", "block_text": "…", "context_written_at": "…", "context_missing": false,
  "tz_offset_used": "+05:30",
  "sim_block": 0.71,
  "sim_goals": {"goal_id": 0.64},
  "sim_anchors": {"meme_compilation": 0.22},
  "domain_rule_verdict": "WATCH",
  "idle_state": "active", "dwell_ms": 10040,
  "model_id": "bge-small-en-v1.5", "model_revision": "…", "pooling": "cls"
}
```

- Round floats to 4 decimals.
- Log **every** raw goal and anchor similarity, not just the max, so margins can be recomputed offline.
- No verdict field at log time. `domain_rule_verdict` is the domain-rules-only baseline.
- The log is **append-only**; labels live in a separate sidecar file (section 13).

## 12. Storage and flush

- Extension queue in IndexedDB; flush every 60 s or 20 rows via `shadow_log`; retry with backoff; cap at 5,000 rows.
- When draining a backlog, send **20-50 rows per call** (keeps each call small and retries cheap).
- `calt_msg_host` writes to a **fixed Focus data directory it chooses** (never visible to the extension, never inside the extension folder or policy repo), rotated daily: `shadow_classifications-YYYY-MM-DD.jsonl`.
- Each batch is written as **one append** so a crash can't leave a half-line.
- Cap scoring at about 1 page per 5 s per tab; batch encodes.

## 13. Human labeling (outside the extension)

- A **standalone local HTML tool** opens the JSONL files and writes labels to a **sidecar file** keyed by `ts + tab_id + nav_seq`. No labeling UI in the extension or enforcer.
- Labels: `ON_TRACK`, `DISTRACTED`, `WRONG_BLOCK`, `NEUTRAL`.
- Hand-label ~150 rows, sampled **stratified by domain** so YouTube doesn't dominate.
- **Hide similarity scores while labeling** to avoid anchoring.

## 14. Offline analysis (after the week)

- `margin = sim_block - max(sim_anchors)` (low = distraction candidate)
- `drift = max(sim_goals) - sim_block` (high with good margin = valid work in the wrong block)
- Compare against the domain-rules baseline on the labeled sample, choose thresholds from the observed distribution, and count rows per hour in the ambiguous band to size a Tier-2 call budget.
- Filter by `idle_state`, `softland_mode` (e.g. reward days), `state = UNKNOWN`, and `context_missing`.

## 15. Acceptance checks

0. Step 0 spike passed (section 0).
1. Click through 5 YouTube videos quickly: every logged title matches the video on screen at dwell time.
2. Navigate away before 10 s: nothing logged.
3. Switch back to an open YouTube tab: logged once with the correct cleaned title.
4. Blur the window mid-dwell: nothing logged; refocus starts a fresh timer.
5. `BREAK`/incubation pages log no similarity fields.
6. With `shadow_mode` off: no listeners registered, no offscreen document, no rows.
7. With :8000 stopped: rows still reach the JSONL; a stale policy yields `UNKNOWN`, not a confident state.
8. Replace `shadow_context.json` while `calt_msg_host` is running: no read error, no stale lock.
9. A strict-tier host logs only domain and rule verdict (no path, no title, nothing queued with page text).
10. A goal and its near-paraphrase score clearly higher than an unrelated pair; no scores stuck at exactly 0 or 1.
11. No network requests at runtime.
12. Throwing an error inside shadow code does not affect Gate or SoftLand behavior.
13. The host rejects `shadow_log` and any policy-writing op when called from Gate's origin, and rejects policy-writing ops from the shadow extension's origin.
14. A block written with a `+05:30` offset is classified as `STUDY_BLOCK` at the right local time; a naive timestamp is rejected or flagged.
15. Pages with empty or placeholder titles produce no rows.
