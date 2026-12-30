# CALT Focus — finalized product

**Status:** Owner-locked · 2026-11-16  
**Door:** `calt_focus.exe` only (WebView2 → `dist-focus`)

## What Focus is

A **unified desktop productivity + learning shell**: SoftLand site gates, Arm kill list, Plan/Calendar, Bible/Journal mornings, Gate extension SoftLand, wearables (ZeppBridge preferred), body care, plus lazy-loaded **Learn Harness** (`/learn`), **Math Tutor + Math Canvas + Question Bank** (`/math-tutor`), and unified **Notes + Transcript Studio** (`/notes`).

**Enforcement lock:** SoftLand ≠ Arm, kill, track, and Plan/Confirm remain 100% C++ `calt_enforcer` + `calt_msg_host`. The optional Python Learning Service (`:8000`) serves only learning content (Math OCR/SymPy, Agent Harness, Knowledge Graph, Notes/Studio, Voice STT/TTS) and never touches SoftLand/Arm.

## Owns (locked)

| Surface | Runtime |
|---------|---------|
| SoftLand ≠ Arm | `calt_enforcer` + mirrors |
| Plan / Calendar / Routines | enforcer SQLite + mirrors |
| Bible / Journal / morning gates | enforcer + overlays — **Bible → Plan → Apply/Confirm** (plan-first; no Home short-session create) |
| Browser SoftLand | Gate + `calt_msg_host` |
| Wearables | **ZeppBridge** pull → mirrors; CALT Sync `:8765` optional |
| Android companion | Phone hub `:8767` / `:8768`; ingest key + TLS; on-device SMS, notification, and Gmail parsing. See [`ANDROID_COMPANION.md`](ANDROID_COMPANION.md) |
| Export / import SoftLand lists / update check | Settings → **Data** |
| **Body care** | Settings → **Day** — sit/stand + eye rest; optional Human.js webcam **or** Python MediaPipe sidecar → `body_care.json` (Health + export) |
| **Game sleeper** | Settings → Unlock — low-CPU Focus while gaming (unload attention models, slow polls, optional tray hide). SoftLand ≠ Arm unchanged |
| **End-of-day wrap** | Home — plan vs actual + off-plan-in-blocks + sleep + sit/stand; **Tomorrow’s one fix** + Close-the-day seal (local) |

## Day path (locked)

```text
Bible → Plan (Apply routines / edit blocks) → Confirm → day runs
```

During unconfirmed plan: Plan tab only; **Planning prefs** sheet on the gate (not full Settings). SoftLand/Arm list edits need free day / pass after Confirm. Home does **not** create short/dynamic work sessions (End leftover only).

## Explicit non-goals

- Cold Turkey / Electron / Qt shell  
- Python enforcer for kill/track/status  
- Study plugins, GRE, mermaid, Math/Nutrition routes, CommunityRanks, full Life “hub graph”  
- Study `:8000` SoftLand / distraction-gate HTTP (Gate = native msg_host only)  
- Replacing SoftLand with “willpower only”  
- Home work-session create as the daily focus loop (End leftover only)

## Master-app strip (locked)

| Area | Focus behavior |
|------|----------------|
| Tray | Rebuild / Focus / Quit — no Start API / FE / Math |
| Routes | SoftLand, Arm, Plan, Calendar, Bible, Journal, Settings, Watch — no Math/Nutri/Community |
| Wearables | ZeppBridge pull first; CALT Sync `:8765` optional under details |
| Gate | `studyHttpFallback` forced off; clears stored `:8000` opt-in flags |
| Day loop | Bible → Plan → Apply/Confirm; Home does not create short sessions |

## Body care (the one addition)

| Piece | Behavior |
|-------|----------|
| **Sit / stand** | Local interval: after N minutes seated, notify to stand; optional stand hold; daily stand hint from wearable when present. With camera on + **presence pause**: no face freezes the sit clock (stepped away). Without camera: input-idle heuristic. |
| **Eye rest** | 20–20–20 style: every N minutes, short “look away” nudge |
| **Eye focus (attention reader)** | Opt-in. Prefer **bodycare_sidecar** (MediaPipe gaze + EMA + calibration); Human.js WebView is fallback. No SoftLand coupling. |
| **Posture coach** | Sidecar neck/torso angles + head pitch; Runtime warns after sustained poor posture. Not Electron/Tauri. |

Prefs: `localStorage` `calt:bodycare:*`. Mirrors: `behavior/body_care.json` + `body_care_days/`. Optional Python **body-care sidecar only** — still zero Python for SoftLand/arm/kill/status. See [`BODY_CARE.md`](BODY_CARE.md).

## Architecture reminder

```text
UI (React) ──reads──► calt-data mirrors
         ──writes──► enforcerNamedPipe (SoftLand/Arm/plan/…)
Wearables ◄── ZeppBridge DB pull (preferred)
Body care ◄── BodyCareRuntime nudges + optional Human.js
           ◄── bodycare_sidecar.py → body_care.json (preferred math)
```

## Build

- Enforcer: `scripts\build\build_native_enforcer.bat`  
- UI: Study `npm run build:focus` → `sync:focus-ui`  
- Focus shell: `backend\calt_focus\build\calt_focus.exe`
