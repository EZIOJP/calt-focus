# CALT Focus: complete the shell feature checklist (SOLID, ask questions first)

> **Status (9 Oct 2026):** Q0 answered — **React SPA only**. HTML shell stays deleted. Living click-test / order-check matrix: **[`docs/FE_FLOWS.md`](../FE_FLOWS.md)** (Live 16 · Partial 3 · Backend only 4 · Stub 0). This prompt remains for SOLID refactor phases; do not resurrect `frontend/shell`.

> **Required first step: read this before anything else.**
>
> Before writing any code, read the codebase (start with the files listed in §3 and §4), then ask me ALL your clarifying questions in ONE message, grouped by checklist item, numbered, each with your proposed default answer. Wait for my answers, then implement phase by phase without asking more questions unless something is blocking.
>
> §7 has a starter list of questions. Use it, trim what the code already answers, and add anything else you find. Do not edit any file until I have answered.

---

## 0. The most important fact (read first)

The checklist below was written for the **vanilla-JS HTML shell** (`frontend/shell/js/pages/*.js` and `frontend/shell/js/status-bus.js`). That shell **no longer exists at HEAD**:

| Commit | Date (IST) | What it did |
|---|---|---|
| `ac72f0d` | 3 Oct 2026, 8:53 PM | Added the HTML shell: `frontend/shell/{index.html,css/*,js/bridge.js,router.js,status-bus.js,day-loop.js,mirrors.js,main.js,pages/{home,morning,plan,calendar,bible,journal,settings}.js}` |
| `a6b90b2` (HEAD) | 4 Oct 2026, 10:56 AM | **Deleted the HTML shell and wireframes** "in favor of the React WebView SPA". `AGENTS.md` now says: *"No HTML shell UI."* |

The **live Focus UI** is the React/TypeScript SPA. Its source is **not in this repo**. It lives in the Study sibling repo:

- Source: `C:\Users\Lenovo\Desktop\Cognitive-Aware Learning Tutor\src\` (separate git repo; it has 39 uncommitted changes under `src/`, so be careful)
- Entry: `...\Cognitive-Aware Learning Tutor\calt-focus\frontend\app\FocusApp.tsx` (the copy in this repo at `frontend/app/FocusApp.tsx` is a mirror)
- Build: `npm run build:focus` in Study writes `Study\dist-focus`. Then run `scripts\build\sync_react_dist_from_study.bat` in this repo to copy it to `calt-focus\dist-focus\`, which WebView2 loads as `https://calt.app`.
- Dev host: Study `npm run dev:focus` serves `http://127.0.0.1:5180/`

**So question Q0 below decides the whole job.** In the React SPA most checklist items are already built. In the deleted HTML shell they were stubs. Do not resurrect the HTML shell, and do not start on React, until I answer Q0.

Canonical repo root: `C:\Users\Lenovo\Desktop\calt-focus` (git, branch with uncommitted backend work: `cmd_gateway.cpp`, `day_loop.cpp`, `kill.*`, `productivity_store.*`, `session_db.*`, `status_writer.*`, `win_service.cpp`, `calt_focus/src/app.cpp`, `status_badge.*`, `softland_decide.cpp`, plus new `app_limits.*` and `work_session.*`). **Do not revert or reformat these.** The `calt-focus/` folder inside Study is **legacy** (see its `MOVED.md`), so do not edit it except `calt-focus/frontend/` (vite config/entry), which the build uses.

---

## 1. Goal

Finish every checklist item end to end (UI to gateway to enforcer to SQLite/mirror), following SOLID. Do not weaken any enforcement.

## 2. Checklist with verified paths

Legend: **HTML-shell path** = the original checklist target (deleted at HEAD, recoverable via `git show ac72f0d:<path>`). **React path** = the live equivalent in the Study repo (`src/...`).

| # | Feature | What | HTML-shell path (deleted) | React path (live, Study `src/`) | Gateway / backend (`backend/calt_enforcer/src/`) | Checklist status | Note |
|---|---|---|---|---|---|---|---|
| 1 | Home glance | productive min / bible / plan + Confirm CTA + work session | `frontend/shell/js/pages/home.js` (deleted) | `HomeModeBoard`, `GlanceBar`, `ConfirmPlanButton`, `DayLoopLanding`, `HomeAllowBlockRail`, `focusStatusBus` | `day.loop_snapshot`, mirrors, `session.set` | **Live (React)** | See `docs/FE_FLOWS.md` |
| 2 | Calendar CRUD / DnD | Day/week/month, plan upsert/delete, DnD | `js/pages/calendar.js` (deleted stub) | `PlannerCalendar.tsx` + `plannerClient` | `plan.list/upsert/delete/...` | **Live (React)** | |
| 3 | Plan tab (drafts) | Routines + propose merge | `js/pages/plan.js` | Plan tab panels; LLM propose still Study `:8000` | `routine.*` / `plan.*` | **Partial** | Propose week disabled in Focus |
| 4 | Bible reader | Corpus + mark devotion | `js/pages/bible.js` | `BibleReaderPage`, `MorningBibleOverlay` | `bible.devotion.*` | **Live (React)** | |
| 5 | Journal | Today entry editor | `js/pages/journal.js` | `JournalPage` | `journal.*` | **Partial** | Manual Save; no autosave yet |
| 6 | Settings SoftLand lists | allow/watch/block + enable | `js/pages/settings.js` | `SoftLandSiteRulesPanel`, MakeSettingsApp | `softland.patch_*` / `set_enabled` | **Live (React)** | Free-day gated for list/enable |
| 7 | Settings Arm | armed, exes, lock | `js/pages/settings.js` | `FocusControlPanel`, Apps | `arm.set` | **Live (React)** | Free-day gated |
| 8 | Device lock (hosts) | DEVICE LOCK confirm | missing in shell | `DeviceBlockPanel` | `device_block.*` | **Live (React)** | Free-day gated |
| 9 | Quit / watchdog | Quit refused while SoftLand or Arm on | native tray | native | `FocusApp::Quit` + `focus_watchdog` | Backend only | |

## 3. Current-state findings (verified, read-only, 9 Oct 2026)

**Transport (FE).** `src/lib/enforcerNativeCmd.ts` sends `chrome.webview.postMessage({type:"enforcer_cmd",v:1,id,op,payload})`. `calt_focus` forwards that to the named pipe, and the enforcer replies `{type:"enforcer_cmd_result",ok,error,...}`. It uses a serialized queue, coalesces status probes, caps the backlog at 8, has a 5 s timeout, and returns `null` outside WebView. Domain clients already exist in `src/api/` (`plannerClient` 1067 lines, `bibleClient` 586, `journalClient` 146, `deviceBlockClient` 103, `dayLoopClient`, `behaviorClient`). **Dependency-inversion leaks:** `SoftLandSiteRulesPanel`, `SoftLandModeFlagsPanel`, `GateSchedulesPanel`, `ProductivityGoalsPanel`, `ProductivityPolicyPanel`, `FocusControlPanel`, `BedtimeOverlay`, `EnforcerWriteGate`, `HomeModeBoard`, `MorningBibleOverlay`, `DayLoopLanding`, `PlanVsActualDashboard`, `AppSidebar`, and `FocusSidebar` import `enforcerNativeCmd` directly. Several clients also keep Study `:8000` `fetch(resolveApiUrl(...))` fallbacks, which `AGENTS.md` forbids as defaults.

**Reads.** Pages read the `data/productivity/behavior/*.json` mirrors via `/calt-data/`, Bible from `/calt-bible/`, and the status bus is `src/lib/focusStatusBus.ts` (393 lines; push listener installed in `FocusApp`).

**Backend dispatch.** `cmd_gateway.cpp::HandleOp` is a single ~960-line `if (op == "...")` chain (lines ~392–1357) ending in `return "unknown_op"`. The free-day gate is `OpNeedsFreeDay()` (arm.set, app_limits.set, softland.set_enabled/patch_site_rules/patch_schedules/patch_mode_flags, device_block.save/apply/remove, pending.add). The response envelope is built in `CmdGatewayPoll`.

**Gateway ops that EXIST:** `status.snapshot`; `day.{confirm_plan,loop_snapshot,evaluate_close,task_list,task_upsert,task_set_done,task_delete,grant_pass,mark_event,status}`; `plan.{list,get,upsert,delete,clear_day,apply_gate,start,complete,roll_forward(returns carry_disabled),overlay,adherence,import_from_date}`; `routine.{list,upsert,delete,apply}`; `softland.{set_enabled,set_incubation,clear_incubation,spend_free(retired),patch_site_rules,patch_schedules,patch_mode_flags,patch_goals,set_reward_day,set_day_pass,set_bedtime,emergency_winddown}`; `journal.{summary,log,upsert}`; `bible.{today,state,tick,heartbeat}`, `bible.devotion.{today,done,notes,assign,step,prayer}`; `device_block.{status,save,apply,remove,refresh_list}`; `arm.set`; `session.set`; `app_limits.set`; `pending.{add,list,cancel}`.

**Ops that are MISSING (only if the chosen design needs them):** `plan.draft.*` or `plan.propose_merge` (drafts), `journal.today`/`journal.get`/`journal.delete`, `arm.get`/`softland.get` (reads currently go through mirrors, which may be fine), any `focus.quit_check` op (Quit is native-only).

**DB (`data/productivity/productivity.db`).** Tables: `productivity_softland`, `productivity_ledger`, `productivity_pending_changes`, `productivity_gateway_meta`, `productivity_day_passes`, `productivity_reward_credits`, `productivity_reward_meta`, `productivity_day_events`, `productivity_day_tasks`, `planner_blocks`, `planner_routines`, `productivity_planner_meta`, `productivity_journal`, `productivity_bible_day`, `productivity_bible_reader`, plus enforcer runtime tables (`policy_db.cpp`, `session_db.cpp`). Note that `planner_blocks`/`planner_routines` DDL appears twice in `productivity_store.cpp` (~632 and ~1446).

**Tests / QA available.** Python QA: `scripts/run/focus_qa_suite.py` + `scripts/run/focus_qa/{gateway,arm,softland,ui}.py`, `scripts/run/block_mode_suite.py`, `_gw_pipe.py`. Smoke: `scripts/run/smoke_plan_6a.ps1`, `smoke_plan_6b.ps1`, `smoke_plan_restore.ps1`, `smoke_p5a.ps1`. Gateway CLI: `scripts/run/gateway_cmd.ps1`. FE: Study has `*.test.ts` files written for **vitest**, but `vitest` is **not installed** and there is no `test` script.

**Docs / rules.** `AGENTS.md`, `README.md`, `docs/SETTINGS.md` (every Settings control), `docs/BLOCKING_RULES.md`, `docs/superpowers/specs/*`, `docs/superpowers/plans/2026-10-03-calt-focus-hybrid-html-shell.md` (Phase 0/1a–1e/2–3 plan for the HTML shell). There is no `.cursor/rules` in this repo. Study has `.cursor/rules/frontend-react.mdc`, `project-core.mdc`, and others.

## 4. SOLID architecture for THIS codebase

Use the stack that matches Q0: **TypeScript/React in Study `src/`** (default) or **vanilla ES modules in `frontend/shell/js/`** (if the shell is restored). The rules are the same.

### 4.1 Frontend layering (single responsibility)
Each page/feature splits into three parts:
- **View**: pure render (React component, or a `render*(el, vm)` function in the shell). No `enforcerNativeCmd`, no `fetch`, no business rules.
- **Controller / hook**: e.g. `useCalendarController`, `useSoftlandSettings`. Owns state, optimistic updates, error mapping (`free_day_required`, `confirm_required`, `unlock_failed`, `timeout`), and keeps the prior UI visible while refetching (an AGENTS.md UX rule).
- **Domain service**: the only layer that knows op names and payload shapes.

Suggested layout (React default):
```
src/focus/transport/GatewayTransport.ts      // interface
src/focus/transport/WebViewGatewayTransport.ts // wraps enforcerNativeCmd (queue/coalesce stays here)
src/focus/transport/FakeGatewayTransport.ts  // in-memory for tests / :5180 design host
src/focus/mirrors/MirrorReader.ts            // interface over /calt-data/*.json + /calt-bible/*
src/focus/services/{PlanService,SoftlandService,ArmService,BibleService,JournalService,DeviceBlockService,DayLoopService}.ts
src/focus/errors/gatewayErrors.ts            // error code → user copy, one place
```
For the HTML shell the equivalent is `frontend/shell/js/{transport,services,controllers,views}/`.

### 4.2 Dependency inversion
```ts
interface GatewayTransport {
  send<T = unknown>(op: string, payload?: object, opts?: { timeoutMs?: number }): Promise<GatewayResult<T>>;
  readonly available: boolean;
}
type GatewayResult<T> = { ok: true; data: T; seq?: number } | { ok: false; error: GatewayError };
```
Services take a `GatewayTransport` (and a `MirrorReader` for reads) in their constructor or a React context. Pages and components **never** import `enforcerNativeCmd` or call raw op strings. Migrate the direct importers listed in §3 behind services, only within the files you touch for a checklist item. Do not rewrite unrelated files.

### 4.3 Interface segregation
Keep service interfaces small and role-based. Split reads from writes where it helps, e.g. `PlanReader { list(from,to); overlay(); adherence(day) }` vs `PlanWriter { upsert(block); delete(id); clearDay(date) }`. Do the same for `SoftlandListsEditor { patchSiteRules(lists) }` vs `SoftlandToggle { setEnabled(on, confirm?) }`, and `ArmControl { arm(exes, lockMode); disarm(providedUnlock) }`. `DeviceBlockService { status(); save(patch, confirm?); apply(confirm); remove(confirm) }`.

### 4.4 Liskov-safe views
Day / Week / Month calendar views implement one `CalendarView` contract, for example:
```ts
interface CalendarViewProps { range: {from: Date; to: Date}; blocks: PlanBlock[]; snapMinutes: number;
  onCreate(slot): void; onMove(id, start, end): void; onResize(id, start, end): void; onSelect(id): void; }
```
Any view must be substitutable without the controller special-casing it (same callbacks, same units, same timezone handling). The same applies to Settings sections (`SettingsSection` contract: `title`, `requiresFreeDay`, `render`) and to list editors (allow/watch/block share one `HostListEditor`).

### 4.5 Open/closed on the backend
Replace growth of the `HandleOp` if-chain with a **command registry**, introduced incrementally:
```cpp
using OpHandler = std::function<std::string(const OpContext&, const std::string& payload, std::string* extraOut)>;
struct OpSpec { OpHandler fn; bool needsFreeDay; };
void RegisterPlanOps(OpRegistry&); void RegisterSoftlandOps(OpRegistry&); /* ... */
```
- `OpContext` carries `behaviorDir`, the derived `dataDir`/`dbPath`/`bibleDir` (removes the repeated `find_last_of` blocks) and `userId`.
- Move the `needsFreeDay` flag into `OpSpec`, which replaces the hard-coded `OpNeedsFreeDay` list. **Its behavior must stay identical**: every op currently in that list must still require a free day.
- New ops (e.g. drafts, journal.today) are added by registering, not by editing a switch. Keep the response envelope in `CmdGatewayPoll` unchanged so existing clients don't break.
- Do this refactor as a separate, behavior-preserving commit, verified with `focus_qa_suite.py`, `block_mode_suite.py`, and the smoke scripts **before** adding new ops. If I answer "no backend refactor", only register new ops in the new style and leave the old chain alone.

### 4.6 Snappy-product rules from AGENTS.md
Keep prior UI while refetching. Share fetches across sibling panels. No O(n²) per-sample DOM. Mirrors for reads, enforcer for writes. Free-day-gated writes show a clear "free day required" state instead of failing silently.

## 5. Safety constraints (non-negotiable)

1. **Do not weaken or remove** the enforcer, SoftLand, Arm / hard-block, kill loop, sticky lock, anti-tamper, owner lock, focus watchdog, or uninstall protection (`uninstall_protect.json`, `protect_uninstall`).
2. Turning SoftLand **off** must keep the typed `UNLOCK` confirm (server-enforced in `softland.set_enabled`). Disarming or weakening a strong `lock_mode` must keep `provided_unlock` → `RequirePersistedUnlock`. The UI may add friction but must never bypass it or send a pre-filled confirm.
3. Keep `OpNeedsFreeDay` semantics exactly as they are (Arm, SoftLand lists/schedules/mode flags/enable, device_block writes, app_limits, pending.add).
4. **Device lock / hosts**: every apply or remove needs an explicit typed `DEVICE LOCK` confirm. Changes must be reversible: back up `hosts` before the first write, use marker-delimited blocks so removal restores the exact prior file, and handle elevation via the existing `device_block_apply.bat`/`device_block_remove.bat` path. Never write `hosts` silently and never touch lines outside the CALT markers.
5. **Never hard-code `cursor.exe`** (or any IDE/editor) into kill lists, seeds, or tests.
6. **Flag, don't fix:** `backend/calt_enforcer/src/day_loop.cpp` `ArmHardBlock()` seeds `cursor.exe` first in `kSeed[]` and, if the list is non-empty, **appends `cursor.exe`** ("study-temp until goal; cleared on free" via `DayLoopClearStudyTempKills`). `day.confirm_plan` calls this, so Arm can kill Cursor itself mid-session. Raise it as a question (Q-S1). Do not change it unless I tell you to.
7. Quit stays refused while `softland_enabled || hard_block_armed`. Don't add a UI path that stops the enforcer service. `stop_calt_enforcer.bat` stays a manual, admin-side escape hatch.
8. Don't add Study `:8000` SoftLand/Arm fallbacks. Don't add Electron/Qt/Python for arm/kill/track/status. Don't commit runtime mirrors under `data/productivity/behavior/`.
9. Don't revert or reformat the existing uncommitted changes in either repo. Don't run destructive git commands.
10. Don't stop, disarm, or uninstall the running enforcer on this machine to test. Use `FakeGatewayTransport`, the console enforcer (`scripts/run/run_native_enforcer_console.bat`) against a **copy** of `data/productivity`, or ask me first.

## 6. Phased plan with acceptance criteria

Each phase ends with: build green (`scripts\build\build_native_enforcer.bat` if C++ changed; `npm run build:focus` + `sync:focus-ui` if FE changed), the listed tests passing, and a short summary to me.

**Phase A: shared gateway layer**
- Add `GatewayTransport` + `WebViewGatewayTransport` (wrapping the existing queue) + `FakeGatewayTransport` + `MirrorReader` + `gatewayErrors`. Add domain services by wrapping/refactoring the existing `src/api/*Client.ts`, keeping their exports as thin shims so nothing breaks.
- (Optional, per Q-G2) backend `OpRegistry` refactor, behavior-preserving.
- *Accept:* no component touched in later phases imports `enforcerNativeCmd`. Unit tests for services against the fake transport cover error mapping (`free_day_required`, `confirm_required`, `unlock_failed`, `timeout`, `null` bridge). `focus_qa_suite.py` and `block_mode_suite.py` give the same results before and after.

**Phase B: Calendar + Plan (items 2, 3)**
- Day/week/month all go through `CalendarView`. Create/edit/delete via `PlanService`. DnD move/resize with snap, which persists via `plan.upsert`, rolls back optimistically on error, and republishes the `plan_blocks.json` mirror. Plan tab drafts are stored per Q3.x and "Propose merge" runs `resolveProposedOverlaps` before writing.
- *Accept:* create, drag, resize, delete in each view round-trip to `planner_blocks` (verify with `plan.list` and `smoke_plan_6a/6b.ps1`). Drafts never touch `planner_blocks` until merge. A merge with overlaps shows the conflict UI. Confirm still works and `day.confirm_plan` still enforces its rules.

**Phase C: Settings SoftLand + Arm (items 6, 7)**
- `HostListEditor` for allow/watch/block_extra (validation matching `SanitizedHostArray`). Enable toggle with an UNLOCK prompt for off. Arm panel: `hard_block_armed`, exes editor, `lock_mode` (none/password/phrase/timer per policy_db), unlock flow.
- *Accept:* lists persist to `softland_policy.json` and the DB. Turning off without UNLOCK is rejected by the server and shown as such. Outside a free day, every gated control shows a disabled state with a reason. Disarm with a wrong secret gives `unlock_failed`. `focus_qa/softland.py` and `focus_qa/arm.py` pass.

**Phase D: Bible reader (item 4)**
- Reader over the corpus per Q4.x, chapter navigation, `bible.heartbeat`/`bible.tick` progress, devotion slots with `done/notes/prayer/step/assign`.
- *Accept:* marking done in the reader matches morning-overlay state (same `bible_devotion.json`, same `bible_done` in `day.loop_snapshot`). Reading time accrues only while focused.

**Phase E: Journal (item 5)**
- Today editor with autosave per Q5.x through `journal.upsert`, plus history via `journal.log`. Add any missing op via the registry.
- *Accept:* reload restores today's text. Empty content handling matches Q5.x (the server currently rejects empty). No data loss on rapid typing or app close.

**Phase F: Device lock (item 8)**
- Status, save, apply, remove with a typed `DEVICE LOCK` dialog. Elevation via the existing bats. Show the backup location. Refresh the list.
- *Accept:* apply then remove leaves `hosts` byte-identical to the backup (outside markers). It is gated by free day. Without confirm it is rejected. Nothing in this flow touches SoftLand state.

**Phase G: Quit / watchdog (item 9)**
- Surface why Quit is refused (read `enforcer_status.json` `softland_or_armed`, `focus_relaunch_*`) in the in-app Focus menu and Settings. Optionally add a "How to quit" helper that links to the SoftLand-off and Disarm flows. No new bypass.
- *Accept:* tray and in-app Quit are both refused while SoftLand or Arm is on, and work when both are off. The watchdog relaunches Focus after a kill and the relaunch count increments. The suppression behavior is unchanged.

**Phase H: Home numbers verification (item 1)**
- One `DayLoopService.snapshot()` feeds Home. Productive minutes, bible, and plan values come from the same source as `day_rollup.json` and the goals in `softland_policy.json`.
- *Accept:* a test fixture day shows Home values equal to `day_rollup.json` and the goals. `scripts/run/_refresh_day_rollup.py` then a reload gives matching numbers. The Confirm CTA's enabled state matches `day.loop_snapshot` `plan_required/bible_required`.

## 7. Starter clarifying questions (ask these, plus your own, in ONE message)

Format: number, question, **proposed default**.

**Global / scope**
- **Q0.** Which UI surface should I build in: (a) the live React SPA in Study `src/` (per AGENTS.md "No HTML shell UI"), or (b) restore the vanilla-JS HTML shell from `ac72f0d` (`frontend/shell/js/pages/*.js`) and continue its Phase 1 plan? **Default: (a) React SPA. Treat the checklist as "verify, finish, and refactor to SOLID" for the React components mapped in §2.**
- **Q-G1.** Should I add a `.code-workspace` with both repos (calt-focus + Study) so edits and builds span both? **Default: yes, but don't commit it.**
- **Q-G2.** Should I do the behavior-preserving `HandleOp` → `OpRegistry` refactor now, or only register new ops in the new style? **Default: incremental. Register new ops in the new style and migrate one domain (plan.*) as proof, in a separate commit.**
- **Q-G3.** Testing: should I install `vitest` (+ `@testing-library/react`) in Study and add a `test:focus` script, and keep the Python `focus_qa` suites for gateway/C++? **Default: yes to both.**
- **Q-G4.** Can I run the console enforcer against a copied data dir for integration tests, never against the live service/data? **Default: yes, copy only.**
- **Q-G5.** Should I remove the Study `:8000` `fetch` fallbacks in the clients I touch? **Default: keep them behind `!isFocusDesktopShell()` only, and never as the desktop default.**
- **Q-G6.** Commits: one commit per phase, in each repo affected, with no pushes? **Default: yes. Local commits only, and I'll ask before pushing.**

**1. Home glance**
- **Q1.1.** Is the source of truth for "productive minutes" `day_rollup.json` or `day.loop_snapshot` (if they disagree, which wins)? **Default: `day.loop_snapshot` for live, reconciled against `day_rollup.json`. Any mismatch counts as a bug to fix in the backend.**
- **Q1.2.** How often should Home refresh? **Default: push via the status bus plus a 60 s fallback poll. No polling faster than 15 s.**

**2. Calendar**
- **Q2.1.** Week start day? **Default: Monday (current `weekStartsOn: 1`).**
- **Q2.2.** DnD snap interval for week/day? **Default: 15 min (day create keeps 1 min, as today).**
- **Q2.3.** Should dragging into the past or onto an already-confirmed day be allowed? **Default: block past-time moves. Allow moves on today after Confirm but warn that it changes the confirmed plan.**
- **Q2.4.** On overlap during drag/create: allow, auto-shift, or reject? **Default: allow, with an overlap highlight.**
- **Q2.5.** Should month view be editable (DnD across days) or read-only? **Default: allow moving across days (keep the time). Create opens the day view.**
- **Q2.6.** Delete confirmation? **Default: a 5 s undo toast instead of a modal.**

**3. Plan tab drafts**
- **Q3.1.** Where should drafts live: localStorage, a new `planner_drafts` table plus `plan.draft.*` ops, or `planner_blocks` with a `status='draft'` column? **Default: new `planner_drafts` table plus `plan.draft.{list,upsert,delete,merge}` via the registry, so drafts survive reloads and stay out of the enforcement path.**
- **Q3.2.** Merge conflict rule when a draft overlaps existing blocks? **Default: show `resolveProposedOverlaps` preview. Per-block choice: keep existing, replace, or shift draft. Nothing is written until "Apply".**
- **Q3.3.** Should merging re-require Confirm if the day was already confirmed? **Default: no re-confirm, but log a `day.mark_event`.**
- **Q3.4.** The LLM "propose week" depends on Study `:8000`. Drop it from the desktop shell, or keep it as disabled with a hint? **Default: disabled with a hint. Rules-only proposal stays local.**

**4. Bible reader**
- **Q4.1.** Which corpus format/location: `data/productivity/bible/structured/web.json` (WEB) served at `/calt-bible/`? Is the GNB PDF only for reference? **Default: yes, WEB structured JSON. The PDF is not parsed.**
- **Q4.2.** Should marking devotion done require minimum reading time (heartbeat seconds) or a manual tick? **Default: keep current backend rules. The manual button calls `bible.devotion.done` and the server decides.**
- **Q4.3.** Should the reader remember last position per user (`reader_1.json`)? **Default: yes.**

**5. Journal**
- **Q5.1.** Storage: `productivity_journal` via `journal.upsert` (one entry per day, or multiple)? **Default: one entry per local day, overwritten by upsert.**
- **Q5.2.** Autosave cadence? **Default: debounce 1.5 s after typing stops, plus save on blur/unload. Show a "Saved hh:mm" indicator.**
- **Q5.3.** Empty content: the server rejects `content:""`. Should clearing mean delete (new `journal.delete`) or be disallowed? **Default: add `journal.delete` for today only.**
- **Q5.4.** Can past days be edited? **Default: read-only after the day ends.**

**6. Settings SoftLand lists**
- **Q6.1.** Host validation: bare domains only (`example.com`), allow wildcards (`*.example.com`) or paths? **Default: bare hostnames and `*.` prefix, lowercase, strip scheme/path, matching `SanitizedHostArray`. Show rejected entries inline.**
- **Q6.2.** Should a host appear in two lists at once (allow + block)? **Default: reject and tell me which list already has it.**
- **Q6.3.** List size cap? **Default: 500 per list.**
- **Q6.4.** Outside a free day the lists are read-only (server `free_day_required`). Should I offer a "queue change" via `pending.add`? **Default: show read-only plus a "request change for next free day" that uses `pending.add`.**

**7. Settings Arm**
- **Q7.1.** Unlock friction for disarm: keep server `provided_unlock` only, or add UI friction (typed phrase + countdown)? **Default: server unlock plus a 10 s countdown in the UI. Never pre-fill.**
- **Q7.2.** Exes editor validation: `.exe` only, lowercase, no paths, and block adding system-critical processes (explorer.exe, csrss.exe, winlogon.exe, calt_*.exe)? **Default: yes, with a deny-list.**
- **Q7.3.** Which `lock_mode` values to expose (none/password/phrase/timer)? **Default: whatever `policy_db.cpp`/`LockModeIsStrong` supports, nothing new.**

**8. Device lock**
- **Q8.1.** Where should the hosts backup go? **Default: `data/productivity/behavior/hosts.calt.bak` plus a timestamped copy, and show the path in the UI.**
- **Q8.2.** Elevation: reuse `device_block_apply.bat` / `device_block_remove.bat` UAC prompts from `webview_host.cpp`, or route through the service (already SYSTEM)? **Default: use whatever `device_block.cpp` does today and don't add a new elevation path.**
- **Q8.3.** Should removing device lock also be free-day gated (it currently is)? **Default: yes, unchanged.**
- **Q8.4.** Which categories should the UI expose (`block_porn`, `block_watch`, `block_social`)? **Default: porn only in the UI for now. Leave the others as backend-only toggles.**

**9. Quit / watchdog**
- **Q9.1.** Watchdog relaunch policy (delay, max relaunches, suppression window)? **Default: unchanged from `focus_watchdog.cpp`. Only surface the status in the UI.**
- **Q9.2.** Should the refused-Quit message deep-link to Settings → SoftLand / Arm? **Default: yes.**

**Safety**
- **Q-S1.** `day_loop.cpp ArmHardBlock()` seeds and force-appends `cursor.exe` to the Arm kill list on `day.confirm_plan` (removed only on goal-free via `DayLoopClearStudyTempKills`). Keep it, make it configurable, or remove it? **Default: leave the code untouched in this job and only report it. I'll decide separately.**
- **Q-S2.** Can I touch `kill.cpp` / `policy_db.cpp` / `win_service.cpp` at all? **Default: no, unless a checklist item can't be done otherwise. Then I'll ask first.**

(That is 41 starter questions. Add your own. Don't drop the safety ones.)

## 8. How to test (summary)
- **FE unit:** vitest on services/controllers with `FakeGatewayTransport` (after Q-G3).
- **Gateway:** `powershell -File scripts\run\gateway_cmd.ps1 <op> '<json>'`, `python scripts\run\_gw_pipe.py`, `python scripts\run\focus_qa_suite.py`, `python scripts\run\block_mode_suite.py`, `scripts\run\smoke_plan_6a.ps1|6b|restore`.
- **Manual:** `npm run dev:focus` (Study) → `http://127.0.0.1:5180/` for layout. Run `npm run build:focus` and `npm run sync:focus-ui`, then tray **Reload UI** for real WebView + pipe.
- **C++:** `scripts\build\build_native_enforcer.bat`, `scripts\build\build_native_focus.bat`. Redeploy only with my OK (`scripts\run\_redeploy_enforcer_service.ps1` needs admin).
