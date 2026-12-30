# How blocking actually works

Written from the code, not from intent. If this file and the code disagree, the
code wins and this file is a bug. Last checked against source **2026-10-14**.

Read [The 60-second version](#the-60-second-version) if you just need to explain
it to someone. Everything after that is the exact rule, with the file that
decides it.

---

## The 60-second version

You have **two separate weapons**. They share intent in the UI; they do **not**
share a decision function:

| | Site block (SoftLand engine) | Arm |
|---|---|---|
| UI name | **Blocker** → sites (Allow / Block) | **Blocker** → apps (kill list) |
| Blocks | **websites**, in the browser | **apps**, at the OS level |
| Decided by | `calt_msg_host.exe` (`softland_decide.cpp`) via Gate | `calt_enforcer.exe` kill loop |
| Switch | `softland_enabled` | `hard_block_armed` |
| Reads | `data/productivity/behavior/softland_policy.json` | `data/productivity/behavior/enforcer_policy.json` |
| Can it kill Steam? | Never | Yes |
| Can it block YouTube? | Yes | Never |
| Knows mode / free / incubation? | Yes — stateful | Yes for kill gate: needs `gate_locked` or `incubation_active`; free/study-free pauses kills |

**Site block ON is not Armed.** Turning site blocking on does not arm anything,
and SoftLand / msg-host code is structurally forbidden from setting
`hard_block_armed`. That split is a **safety** decision (annoying vs
destructive), not a leftover from the old Python/extension split.

**Edge without Gate:** While SoftLand is on (and not free/reward),
`calt_enforcer` closes `msedge.exe` if `gate_heartbeat.json` is missing or
older than ~3 minutes (two-strike + startup grace). Heartbeat is written by
`calt_msg_host` on ping / get_mode / track_tab. This is SoftLand companion
enforcement — not Arm. Focus WebView2 (`msedgewebview2.exe`) is not closed.

Site block is **stateful**: the same URL is allowed or blocked depending on
*mode*. Mode is not “study vs unlocked” — it is a **three-step override**:

1. Schedule (default `study` if no window)
2. Reward day or free window → `free`
3. **Incubation** → back to `study` (wins over free)

Site block is a **blocklist, not an allowlist**. An unlisted site is allowed.
Blocking comes from: SoftLand porn **heuristic**, your `block_extra`, and (in
study, when watch is on) `watch_extra` + the built-in distractor list.

**Porn is two layers** (do not conflate them in UI copy):

| Layer | Where | Respects SoftLand Allow? | Respects free / goal unlock? |
|-------|--------|---------------------------|------------------------------|
| SoftLand porn **heuristic** | Host ladder rule 2 in `softland_decide.cpp` | Yes — `allow_extra` beats it | No — stays on in free (with `block_porn`) |
| Windows **hosts-file** device block | `calt_enforcer` `device_block.*` → `hosts` | **No** | **No** — always on for those domains |

**The day gets unlocked three ways, and only three:** hit your daily minutes
*and* tick a Bible chapter; spend a reward day (4 qualifying days buys one); or
spend a day pass (2 a week). Separately, small chores pay out **earned minutes**
(15 for Bible, 10 for the plan, 30 for the goal, 60/day cap) that you spend in
15-minute chunks. Passes, reward claim, earn events and incubation limits are
enforced by `calt_enforcer` (work with `:8000` stopped). **P5c (2026-09-11):**
Study `distraction_gate` / `goals_alerts` **read** `data/productivity/behavior/day_rollup.json`
when present and fresh (legacy recompute only as fallback). Native qualification
/ streak credit without `:8000` remains a later P5c slice.

---

## Naming (UI vs code)

| User-facing | Code / SoT / gateway (keep forever) |
|-------------|-------------------------------------|
| **Site block** / **Blocker** (sites) | SoftLand: `softland_enabled`, `softland_policy.json`, `softland_decide.cpp`, `softland.*` ops |
| **Arm** / **Blocker** (apps) | `hard_block_armed`, `enforcer_policy.json` `exes`, `kill.cpp` |
| Device porn (hosts) | Settings only — not Plan Goals Blocker copy |

“SoftLand” was the name for browser-site blocking when it was split across
extension + Python. The decide path is now Gate → `calt_msg_host` → C++. Prefer
plain terms in UI and docs for humans; keep `softland_*` identifiers in code so
migrations and mirrors stay stable.

**Do not merge** site decide and Arm kill into one verdict function. Wrong site
verdict self-corrects on the next navigation; wrong kill is destructive. If you
share code later, share only a **mode resolver** (schedule / free / incubation →
current mode) — not the host ladder and the kill-list check.

---

## Goals / Settings “Blocks” board (product shape)

Settings → Blocks → **Board** (and Plan Goals cue linking there) is one **UX
table**, not one engine. SoftLand decide and Arm kill stay separate.

| Column | Sites (SoftLand) | Apps (Arm) |
|--------|------------------|------------|
| **Focus** | → `site_rules.watch_extra` (study-only; open in free/reward) | On kill list while Armed |
| **Normal** | → `site_rules.allow_extra` | Off kill list |
| **Block fully** | → `site_rules.block_extra` | On kill list (same `exes` list as Focus today) |

- **Focus** includes study-only SoftLand (`watch_extra`). Built-in distractor
  hosts still come from engine defaults, not this table.
- **Block fully** sites stay closed even on reward / SoftLand free. SoftLand free
  does **not** disarm Arm — apps on the kill list stay killable while Armed.
- **Normal** (Allow) always wins on the SoftLand host ladder (including SoftLand
  porn heuristic). It does **not** punch through the hosts-file device block.
- Device porn (hosts) and app **time limits** stay off this board (Filters /
  Limits tabs).
- Safe short copy: *“Focus / Normal / Block fully — sites via SoftLand, apps via
  Arm. SoftLand ≠ Arm. Device porn (hosts) is separate.”*
  Do not say “Allow always wins over porn” without meaning the SoftLand
  heuristic only.

---

## SoftLand (Site block): the exact decision ladder

One file decides: `calt-focus/backend/calt_msg_host/src/softland_decide.cpp`
(`SoftlandGetMode`). The Gate extension asks it per navigation and blocks only
when the answer is `action: "block"` **and** `enforce` is not `false`.

### Step 0 — can the policy be read at all?

| Situation | Result | `reason` |
|-----------|--------|----------|
| `softland_policy.json` missing | **Block everything** | `softland_policy_missing` |
| File there but `softland_enabled` unreadable | **Block everything** | `softland_policy_corrupt` |
| `softland_enabled: false` | Allow everything, `enforce: false` | `softland_off` |

Missing or corrupt policy **fails closed** — a broken file must not open the
whole web. This is deliberate.

### Step 1 — what mode is it right now?

In this order, each line able to overwrite the one above:

1. **Schedule window (legacy).** If `schedules.enabled`, the **first** window whose
   `days` include today (Mon=0 … Sun=6) and whose `start`–`end` contains now
   supplies the mode. Windows may cross midnight (`22:00`–`06:00` works).
   No match, or schedules off → `study`. Product UI no longer edits schedules;
   prefer schedules off and let the day loop own the clock.
2. **Reward day or free window** → `free`.
   A free window means `runtime.free_until` is in the future, **or** the clock
   has passed `runtime.free_after_hm`.
3. **Incubation** (`runtime.incubation_until` in the future) → back to `study`.
   Incubation always wins; it is the "you just tried to relapse, sit still"
   state.
4. **Bedtime** (`runtime.bedtime_active`) → force `study` (unless emergency).
   Leftover free/reward does not open Focus sites until wake.

The banner text picks its reason in the same priority: incubation, then reward
day, then free window — so during a cooldown you always see *why* you are stuck,
not the nicer reason underneath it.

**UI copy:** do not reduce this to only “study vs after unlock.” A user in
incubation during an earned free window will see distractors closed again; the
reason is incubation, not “study schedule.”

### Locked-page / voice reason vocabulary (Phase 3)

Native SoftLand decide (`softland_decide.cpp`) and the Gate extension
(`blockKindForUrl`) historically used overlapping but not identical tokens.
Shared tokens today: `porn`, `watch_list`, `incubation`.

| Native `reason` | Extension `blockKind` / voice alias |
|-----------------|-------------------------------------|
| `porn` | `porn` |
| `watch_list` | `watch_list` / `watch` |
| `incubation` | `incubation` |
| `block_extra` | maps to `watch_site_block` in voice |
| `not_listed` / study catch-all | extension uses `study_block` / `softland_block` |
| `free_window` / `reward_day` / `allow_list` | allow paths (no lock page) |
| `morning_bible` / `morning_plan` | Gate interstitial / Focus morning overlay |

The Gate lock page (`locked.html`) now shows the live redirect token, mode,
bedtime, incubation, current plan block, and today’s routine blocks so a block
can be checked against the real rule. Cards on that page are learning only and
never change SoftLand or Arm.

Prefer those live fields over a generic “site blocked” line. HTTP fallback stays
off for Focus.

Voice canonicalization: `backend/behavior/voice_agent/block_dialogues.py` → `KIND_ALIASES`.

### Step 2 — the host ladder, first match wins

Host is lowercased with scheme, port and a leading `www.` stripped. Matching is
exact host **or** any subdomain (`docs.google.com` matches `*.docs.google.com`).

| # | Rule | Verdict | `reason` |
|---|------|---------|----------|
| 1 | `site_rules.allow_extra`, or `localhost` / `127.0.0.1` | **Allow** | `allow_list` |
| 2 | SoftLand on and Bible or Confirm **not done for local today** (and not emergency) | **Block** | `morning_bible` / `morning_plan` |
| 3 | Looks like porn, and the mode's `block_porn` is on | **Block** | `porn` |
| 4 | `site_rules.block_extra` | **Block** | `block_extra` |
| 5 | Mode is `free` and not incubating | **Allow** | `reward_day` / `free_window` / `free_mode` |
| 6 | Mode's `block_watch_sites` is on, and host is in `watch_extra` **or** the built-in list | **Block** | `watch_list` |
| 7 | Anything else | **Allow** | `not_listed` / `default_allow` |

### Reason vocabulary (native SoftLand vs Gate `blockKind`)

Native `get_mode` replies with short SoftLand `reason` tokens from
`softland_decide.cpp`. Gate’s `blockKindForUrl` (locked interstitial / voice)
uses a related but not identical set. Reconcile when comparing logs:

| Native SoftLand `reason` | Typical Gate `blockKind` / voice alias |
|--------------------------|----------------------------------------|
| `allow_list` | (allow — not blocked) |
| `porn` | `porn` / `keyword` |
| `block_extra` | `softland_block` / `generic_rule_break` |
| `reward_day` / `free_window` / `free_mode` | (allow in free) |
| `watch_list` | `watch` / `watch_list` |
| `not_listed` / `default_allow` | (allow) |
| `incubation` | `incubation` |
| `softland_off` | SoftLand disabled |
| `softland_policy_missing` / `_corrupt` | fail-closed |

Voice `KIND_ALIASES` in `backend/behavior/voice_agent/block_dialogues.py` maps
these native tokens into dialogue pools so Jarvis does not fall through on
unknown reasons.

Consequences worth saying out loud, because they surprise people:

- **Porn stays blocked after the study goal.** The heuristic and the hosts file
  do not open. `block_extra` does open once today's study goal free window is
  active, so the only site block left is porn. A reward day still leaves
  `block_extra` closed. Emergency wind-down and incubation keep their tighter rules.
- **`watch_extra` is study-only.** A reward day, a free window or a `free`
  schedule window lets everything on the watch list through (rule 4 fires
  first). If you want a site blocked *even on a reward day*, it belongs in
  `block_extra`, not `watch_extra`.
- **`allow_extra` beats the SoftLand porn heuristic** (not the hosts file).
  Rule 1 is above rule 2. See [Sharp edges](#sharp-edges).
- **While incubating, every block reads `incubation`**, even if what technically
  matched was the watch list — the urgent reason is not overwritten by a
  lesser one. Incubation re-closes watch/built-in distractors even if free was
  already earned.
- **Study goal met → only porn stays blocked.** Watch, social, games sites, and
  `block_extra` open. Hosts-file porn stays dead. Arm pauses for that window, so
  games and the other kill-list apps can run. The kill list itself is not cleared,
  and editing it still needs a reward day or day pass. Incubation and emergency
  wind-down keep the kills.

### The built-in watch list

Hardcoded in `softland_decide.cpp`, always in effect when
`block_watch_sites` is on, and **not editable from Settings**:

`youtube.com`, `youtu.be`, `netflix.com`, `primevideo.com`, `hotstar.com`,
`disneyplus.com`, `hulu.com`, `twitch.tv`, `reddit.com`, `twitter.com`, `x.com`,
`instagram.com`, `facebook.com`, `tiktok.com`, `discord.com`

The only way to unblock one of these in study mode is to put it in
`allow_extra`.

### The SoftLand porn heuristic (not hosts)

Heuristic, not a list: host ends in `.xxx` / `.porn` / `.sex`, or contains
`porn`, `xvideos`, `pornhub`, or `perchance` (`perchance.org`, `perchance.ai`).
It is on by default in **both** study and free mode. It is **not** the same
thing as the hosts-file porn block (see [Hosts porn block](#hosts-porn-block)).
SoftLand Allow can override this heuristic; SoftLand Allow **cannot** override hosts.

### Sensitivity

`block_sensitive` (default on, including free) blocks hosts that are not tubes
but routinely surface adult content: `grok.com`, `grok.x.ai`, `reddit.com`,
`redd.it`, `venice.ai`. An `allow_extra` entry still opens that host.
Turn it off with `mode_flags.<mode>.block_sensitive: false`.

### Mode flags

`mode_flags.<mode>` overrides the defaults per mode. Unknown modes
(`planning`, `bible`) fall back to the `study` block.

| Flag | Study default | Free default | Actually used? |
|------|---------------|--------------|----------------|
| `block_porn` | on | on | **Yes** — rule 2 |
| `block_sensitive` | on | on | **Yes** — Grok, Reddit, Venice, including free |
| `block_watch_sites` | on | off | **Yes** — rule 5 |
| `block_social` | on | off | No — social sites are covered by the built-in watch list |
| `block_keywords` | on | on | No — no keyword rule exists in the decide path |
| `block_other` | on | off | No real effect |
| `strict_allowlist` | on | off | No real effect — see below |

`strict_allowlist` does **not** create allowlist-only browsing. Unknown sites
are allowed regardless (rule 6). If you want allowlist-only study mode, that is
a feature to build, not a checkbox to flip.

---

## Arm: the exact kill rules

`calt_enforcer.exe` owns this end to end and needs **no Python running**.
Arm does **not** use SoftLand’s site mode ladder (Allow / Watch / Block). It has
its **own** kill gate in `win_service.cpp` `TickKills`. Do not merge site decide
and kill into one verdict.

- Reads `data/productivity/behavior/enforcer_policy.json` every tick (~1.5s). The JSON is
  authoritative; the SQLite row is a fallback when the file is missing.
- **Kill condition (code wins):** kills run only when

  ```
  !pauseArm && hard_block_armed && (gate_locked || incubation_active)
  ```

  where `pauseArm` is true if a productivity free day / day-pass / reward day is
  open, or the day-loop study goal has opened study-free (`ProductivityFreeDayOpen`
  || `DayLoopStudyFreeOpen`). So:

  | State | Kills? |
  |-------|--------|
  | Armed, unlocked, not incubating | **No** |
  | Armed + `gate_locked` | Yes (unless pauseArm) |
  | Armed + `incubation_active` | Yes (unless pauseArm) |
  | Free / study-free open | **No** — Arm paused; SoftLand porn rules still apply |
  | Game Session active | **No** — Arm paused; FG tracking sleeps; app time-limit kills skipped |
  | Disarmed | No |

  Armed alone is **not** enough. The old line “while `hard_block_armed` is true,
  terminate matching exes” was wrong and is removed.
- When `willKill` is true, it enumerates processes and terminates any whose
  executable base name matches your `exes` list, then appends to
  `data/productivity/behavior/enforcer_kills.log`.
- **Protected, never killed:** core Windows processes (`explorer.exe`,
  `csrss.exe`, `winlogon.exe`, `services.exe`, `lsass.exe`, `svchost.exe`,
  `smss.exe`, `fontdrvhost.exe`, …) plus `calt_focus.exe` and
  `calt_msg_host.exe`. Browsers are *not* blanket-protected — list a browser and
  it dies.
- **Lock modes** (`lock_mode`): `none`, `timer` (until `lock_until_unix`),
  `password`, `phrase`. A disarm that does not satisfy the lock is refused and
  the enforcer forces `armed + locked` back on, so editing the JSON by hand does
  not get you out. A **gateway** disarm that passes `provided_unlock` clears
  `lock_mode` to `none` (keeps the stored password/phrase for the next Arm) so
  sticky lock cannot immediately re-arm after a valid unlock.
- **Focus watchdog:** while SoftLand is on *or* Arm is on, `calt_focus.exe` and
  `calt_msg_host.exe` are relaunched if they die — at most 3 times in a **fixed**
  60s window (not sliding); after the window elapses the counter resets. While
  the cap is hit, relaunching is suppressed (`focus_relaunch_suppressed` in
  status) so a crash loop cannot spin forever.
- **Focus refuses to quit** from the tray while SoftLand is on or Arm is armed.
  Turn SoftLand off and disarm first.

---

## App time limits

A third app control, separate from the Arm kill list. Arm closes every exe on the
list the whole time it is on. A time limit lets that exe run until today's
foreground minutes are used, then closes it until local midnight.

- SoT: `data/productivity/behavior/app_limits.json` (`enabled`, `limits[]` of
  `{exe, daily_minutes}`). The enforcer rewrites `usage[]` on the same file
  (used / remaining / blocked) for the Settings panel.
- Gateway: `app_limits.set`. UI: Settings → Blocks → Limits.
- Kill loop (`app_limits.cpp`, same ~1.5s tick as Arm) sums today's
  `tracked_sessions` for that exe and adds the open window from
  `fg_live.json` (written by the tracker so a long session is not invisible
  until it flushes). When `enabled` and used seconds ≥ daily minutes, that exe
  is terminated. Toast reason is `time_up`.
- **Does not read Arm.** Limits enforce while Disarmed. A free window, reward
  day, or pass does not give the minutes back.
- **Earned balance no longer buys app time.** `softland.spend_free` returns
  `spend_retired`. The study-goal free window pauses Arm, so games and apps on
  the kill list can open. A plan free block (below) also pauses Arm for its
  length. The 1-hour closeout still opens sites only. Time limits still close
  an app once its own minutes are spent.

---

## Work session

Dashboard → **Work session**. The user picks a few programs and websites, then
starts the session (25 / 50 / 90 minutes, or until they stop).

- SoT: `data/productivity/behavior/work_session.json`. Gateway: `session.set`.
- Idle draft saves (`active: false` while no session is live) keep the payload
  `apps` / `sites` so Home Allow/Block can update the allowlist without starting.
  Ending a live session still preserves the lists that were in force.
- While `active` (and `ends_at` is still ahead, if set):
  - The foreground program is closed unless it is on `apps`, a shell process
    CALT always leaves alone (Explorer, the Focus app), or a browser when at
    least one site was chosen.
  - Sites: only `sites` plus `localhost`. Allow-extra and free mode do not add
    hosts. An empty site list closes the rest of the web. Enforced by
    `calt_msg_host` (`session_block` / `session_site`), including when Site
    block is off.
- Morning Bible / Confirm still blocks the web before the session list applies.
- Time limits still close an allowed app once its own minutes are gone.
- **Does not use the site ladder.** Browsers are refused at save
  (`browser_exe`). Protected processes (`explorer.exe`, `calt_focus.exe`, …)
  are refused (`protected_exe`).
- Missing usage data fails open (the app stays open). A bad limit file is
  skipped for that tick.
- Budgets persist across days. The counter itself is "today" only, so it
  starts over at local midnight without a separate reset command.

---

## When rules and the plan can change

A **free day** (reward day claimed today) or a **day pass** spent today is the
only time the user can change Arm, site rules, and device block. Hitting the
daily goal opens sites until midnight. It does not open those editors.

Plan blocks and routines are also open during the **initial planning of a new
day** — until today's plan is confirmed. That is Confirm plan, or auto-confirm
once Bible is done and today has at least one planned minute. After that, the
same edits need a free day or day pass. Sleep (bed / wake) stays open.

On a free day or day pass, SoftLand runs in free mode until midnight, and **Arm
pauses** so games and apps on the kill list can open. The daily goal minutes
setting is left alone — SoftLand shows zero remaining because the day is already
unlocked. A study-goal free window does the same for play: sites open except
porn, and Arm pauses until midnight. Time limits still close an app once its
own minutes are spent. Editing Arm, site rules, and the plan still needs the
free day or day pass.

Gated writes return `free_day_required`:

- Arm on/off and the kill list (`arm.set`)
- App time limits (`app_limits.set`)
- Site rules, schedules, goals, mode flags, and the site-block switch
- Device block save / apply / remove
- Plan blocks and routines (`plan.upsert`, `plan.delete`, `plan.clear_day`,
  `routine.apply`, and the other plan edits) — after today's plan is confirmed.
  While the new day is still being planned, these stay open.
- Starting a work session (`session.set` with `active: true`)

Still open on a normal day: confirming today's plan, Bible, journal, checking
off a task, running a block that is already on the plan, saving sleep, building
today's plan while it is not confirmed yet, and **ending** a work session.
Ending does not rewrite the session's program or site list.

---

## Hosts porn block (Device lock)

A third, independent thing, easy to confuse with the SoftLand porn heuristic.
**UI:** Focus → Settings → **Filters** → Device lock. Type `DEVICE LOCK` to enable or remove.
**SoT (native):** `data/productivity/behavior/device_block.json` + `porn_blocklist.json`, mutated only by
`calt_enforcer` (`device_block.*` gateway ops + elevated `--device-block-* --confirm`).
**Apply:** Admin via `scripts\device_block_apply.bat` / `remove` (pass confirm; bats re-pass after UAC).
Study `/api/behavior/device-block*` returns **410** (retired). Tracker hourly Python sync is a no-op.

So a porn domain can be blocked by up to three separate things at once: the
hosts file, the SoftLand porn heuristic, and the extension's own rules. Turning
one off does not turn the others off.

**Out of scope for Plan Goals Blocker copy** — keep hosts porn in Settings /
Filters only. Saying “Allow always wins” on the Goals board must not imply
hosts is overridden.

---

## Goals, earning and unlocks

Day passes, reward credits, earned-minute rates/caps, and incubation limits are
**enforced by `calt_enforcer`** (gateway ops on `\\.\pipe\calt_enforcer_cmd`) and
work with `:8000` stopped. SoftLand decide already honours `runtime.free_until`
and `reward_day_active`. **P5c reader path (2026-09-11):** productive minutes for
Study UI come from enforcer `day_rollup.json` when fresh; Python still combines
them with Bible chapter for unlock / streak recording until native qualification
owns that end-to-end.

### Focus day loop (2026-09-11; finalize 2026-10-03)

Morning (Focus React SPA, offline SoftLand + Arm) — see also [`docs/FE_FLOWS.md`](FE_FLOWS.md):

```text
New calendar day (DayLoopTick)
  → clear sticky bible/plan/goal flags; clear stale free_until / goal_free_granted_date
  → SoftLand get_mode: non-allow hosts → morning_bible / afternoon_bible / evening_bible / morning_plan
  → Focus stays on /bible until the due slot is marked (morning; afternoon from 12:00; evening from 17:00)
  → Planning is required: Confirm plan (≥1 non-free min) → SoftLand ON + Arm ON
    No plan yet → planning stays open, Arm stays off (yesterday's enforcer does not stay active)
  → Plan-first: Apply / Confirm on Plan tab (no Home short-session create)
  → Seed kill list (games/social presets + cursor.exe) if empty / missing cursor
  → Sites + cursor blocked until productive minutes ≥ daily_focus
  → Confirmed study blocks set daily_focus. A 0 target is not kept while those blocks exist, and it does not grant free time.
  → DayLoopMaybeGrantGoalFree → free_until EOD; drop cursor.exe; pause Arm (porn stays)
```

**Cursor trade-off:** Cursor is on the kill list until goal met. Rollup forces
`cursor.exe` productive score to **0** (classify_rules also scores it 15) so
editor/agent idle cannot inflate `productive_minutes` or dual-gate free.

**Sleep windows:** `sleep_windows.json` (from ZeppBridge pull) **clips** productive
intervals that overlap sleep. It must not subtract full sleep duration from the
day total (that wrongly zeroed daytime Colab/study after a watch sync). Naive sleep
timestamps are **local wall time**; session stamps use `Z` — do not parse both as UTC.

**Reward / day pass:** `reward.claim` and `day.grant_pass` require Bible done
today (`bible_required`); both clear study-temp kills (cursor) when granting free.

Landing: `DayLoopLanding` — tasks, SoftLand/Site-block mode, planned vs tracked.

**Dual-gate 1h free** (`day.evaluate_close`, **manual only**): checkboxes done (or zero tasks) **and** tracked ≥ 50% of today’s planned non-free block minutes **and** tracked ≥ daily focus goal → `free_until = now+60m` once per day. Dual-gate alone must not open YouTube while the daily goal is unmet. No SoftLand time-extend on incomplete tasks. **No plan carry-forward** — `plan.import_from_date` / `plan.roll_forward` return `carry_disabled`; shutdown may drop or leave-on-today only.

**Confirm plan** is required. Due Bible slots (morning always, afternoon from 12:00, evening from 17:00) **and** ≥1 non-free planned minute (`plan_required` / `bible_required`). `planning_enabled` is forced on. An empty confirm is reopened and does not keep a goal-free window. Arm stays off until Confirm. SoftLand stays **on** for the host gate. **Follow** (`ApplyActivePlanToSoftland`) runs only when `plan_confirmed_for_date == today`.

**Block-based gate (Follow).** Every 60s the enforcer finds the planner block running now (`planner_blocks` are stored in UTC, so the lookup compares against UTC now) and writes `runtime.plan_block {id, mode, title, category, until}`. `until` is local time like the other runtime fields. `GateModeForBlock` maps the block, checking rules in this order:
- **study**: category `spiritual`, or a Bible, prayer, Proverbs, or psalm title.
- **study**: category `study`, `coursework`, or `work`, or a "scaler" title.
- **study**: a sleep title.
- **free**: category `break`, `free`, `reward`, `leisure`, `rest`, `downtime`, `relax`, or `buffer`, or a free time, relax, break, or chill title.
- **free**: category `food` or `meal`, or a breakfast, lunch, dinner, meal, or snack title.
- **none** otherwise. The block doesn't change SoftLand mode; time rules apply.

A **free** block extends `free_until` to the block end, so sites open, and `DayLoopPlanFreeBlockOpen()` pauses Arm kills (`TickKills`) for the block's length. Lunch and breaks are real free time. A free block does **not** open anything while any of these hold: bedtime, incubation, emergency, the Bible ritual is pending, or the plan isn't confirmed today. Porn and sensitive-host rules and daily app limits stay on in free blocks.

**Phone bridge.** The Python phone hub (`scripts/run/start_phone_hub.bat`, port **8767** and HTTPS 8768; `calt_sync_host` keeps 8765) serves read-only `GET /api/focus/now` (effective gate mode, block, next block) and `GET /api/focus/bible`. `POST /api/focus/bible/done` goes through the enforcer pipe op `bible.devotion.done`, so slot timing rules still apply. `POST /api/phone/day` writes `behavior/phone_days/{date}.json` (phone screen minutes, unlocks, top apps, spend). The phone cannot arm, disarm, or change SoftLand.

**Bedtime (strict sleep):** `softland.set_bedtime` → tick sets `bedtime_active` → Focus `BedtimeOverlay`. While active: SoftLand mode forced to **study** (Focus / watch sites blocked; SoftLand kept on); Arm kill pause from free/study-free is **suppressed** so Armed apps stay killed. **Emergency:** `softland.emergency_winddown` (confirm `EMERGENCY`) opens web minus distraction lists; Arm keeps game kills.

**Focus FE:** Home stats / schedules / SoftLand lists read enforcer mirrors +
gateway only — no live Study `:8000`. Demo clock hidden in Focus Settings.

Spec: [2026-09-11-focus-day-loop-design.md](superpowers/specs/2026-09-11-focus-day-loop-design.md).

> **P5a done (2026-09-11).** See the
> [P5 design](superpowers/specs/2026-09-08-calt-productivity-p5-native-unlock-accounting-design.md)
> and the [P5a plan](superpowers/plans/2026-09-08-calt-productivity-p5a-native-unlock-accounting.md).
> Study UI still calls thin Python helpers that forward to the gateway.

### What unlocks the day

**Product rule** (same formula whether Study or enforcer evaluates it):

```text
day_unlimited = reward_day OR day_pass OR (productive >= goal AND chapter_met)
```

**Owner (2026-09-12):** SoftLand / Focus unlock qualification belongs in
**C++** (finish P5c). Study `distraction_gate.py` still implements this for
Study UI chips — that is **legacy**, not SoftLand truth. SoftLand free/reward
already honour enforcer `runtime` / gateway. Focus day loop also grants
`free_until` via `day.evaluate_close` (separate 1h free door).

Three independent doors, any one of which opens the day:

| Door | Requirement | Enforced today |
|------|-------------|----------------|
| **Earn it** | productive ≥ daily goal **and** ≥ 1 Bible chapter | Productive → `day_rollup`; chapter + full native qualify = P5c WIP |
| **Spend a reward day** | credit from 4-day streak | Enforcer gateway (**P5a**) |
| **Spend a day pass** | 2 per Mon–Sun week | Enforcer gateway (**P5a**) |

- **Daily goal** default **240 min** (`goals.daily_focus_minutes` / policy), editable.
- **Productive minutes** = scored sessions (enforcer rollup when fresh).
- **Chapter** = 1 chapter ticked in Focus/Bible path — dwell / PDF page turns do not count.

### Reward days — the 4-day streak

- A day **qualifies** when you hit both halves: productive ≥ goal *and* the
  chapter. Recorded once per day (target: enforcer **P5c**; until then Study may
  still call `reward.mark_qualified` via thin helpers). Enforcer stores the
  credit via `reward.mark_qualified`.
- **A day spent on a reward day never qualifies**, so you cannot farm streaks
  out of your days off.
- **4 qualifying days = 1 reward day**. `available = earned + granted − spent`
  lives in SQLite `productivity_reward_*` tables.
- **Claiming** takes the typed phrase **`REWARD`** (enforced natively on
  `reward.claim`), opens `free_until` until local midnight, and sets
  `reward_day_active`.
- **It ends at local midnight**, by SoftLand tick clearing expired
  `free_until` / `reward_day_active`. There is no "end reward day" button.

### Day pass — the deliberate skip

Two per Mon–Sun week, confirmed by typing **`PASS`**. `day.grant_pass` records
the pass in `productivity_day_passes`, writes `runtime.day_pass` as audit, and
**opens `free_until` to local 23:59:59** — the same free-window SoftLand decide
already honours. Unlike a reward day it does **not** excuse you from the morning
Bible and plan redirects. That asymmetry is intentional: a pass buys the day,
not the morning.

### Earned minutes — the small change

Credited natively by `day.mark_event` (rates copied from
`backend/behavior/break_reward.py`):

| Action | Earns | How often |
|--------|-------|-----------|
| Bible done (`chapter_done`) | **15 min** | once a day |
| Plan confirmed | **10 min** | once a day |
| Daily goal hit | **30 min** | once a day |

Capped at **60 min earned per day**. Spending (default 15 min at a time) debits
the ledger via `softland.spend_free` and opens/extends a free window; it is
**refused while incubating**. On the native side, spend always **extends** the
current free window — spending 15 minutes during a reward day can never shorten it.

### Incubation — the cooldown

- Starts either when a **study block ends** or after a **productive streak** of
  `work_minutes` (**45 min**).
- Lasts `break_minutes` (**8 min** default on `softland.set_incubation`).
- **At most 1 per rolling hour** — enforced natively (`incubation_rate_limited`).
- While it runs: mode is forced to `study`, and spending earned minutes is
  refused.
- Clear with `softland.clear_incubation` (gateway); there is still no casual UI
  cancel.
### Evening free and the study-loop gate

- **Evening free:** after `BROWSER_FREE_AFTER` (default **21:00**) the Python
  browser gate reports mode `free`. Native reads the same idea from
  `runtime.free_after_hm`.
- **Study-loop gate** is **off by default**. When on, and the plan is confirmed
  and the daily bite is unfinished, the morning step becomes `study` — only
  `/bible`, `/productivity`, `/profile` and `/review` stay reachable, redirecting
  to `/review?tab=loop`. It never writes the SoftLand policy itself.

---

## Where the state lives, and who may change it

```text
SoT (the truth)      → SQLite productivity_* tables in data/vocab_app.db
Only mutator         → calt_enforcer gateway, named pipe \\.\pipe\calt_enforcer_cmd
SoftLand hot read    → data/productivity/behavior/softland_policy.json   (mirror, published by enforcer)
Kill hot read        → data/productivity/behavior/enforcer_policy.json   (mirror, published by enforcer)
Health               → data/productivity/behavior/enforcer_status.json   (written by enforcer)
Kill history         → data/productivity/behavior/enforcer_kills.log
```

The UI never writes policy files directly. `calt_focus` posts a command into the
pipe, the enforcer applies it to SQLite and republishes the mirrors. Python may
still write `softland_policy.json`; the enforcer imports it whenever the file's
`updated_at` is newer than its own row, so nothing is lost in either direction.

The enforcer also runs a **clock tick**: expired incubation and free windows
clear themselves, and delayed edits (`productivity_pending_changes`) apply when
their `apply_after` passes — with no window open and no Python running.

---

## Settings, control by control

| Control | What it really does |
|---------|---------------------|
| SoftLand / Site block on/off | Master switch for **site** blocking only. Off = every site allowed (`softland_off`) |
| Allow extra | Rule 1 — wins over SoftLand host ladder, including SoftLand porn heuristic (not hosts) |
| Watch extra | Rule 5 — study mode only (opens in free unless incubating) |
| Block extra | Rule 3 — every SoftLand mode, including reward days / free |
| Gate schedules | Supplies the mode by day + time; first matching window wins |
| Mode flags | Only `block_porn` and `block_watch_sites` change behaviour today |
| Arm / Disarm + kill list | OS killer + `exes` list; kills only if armed×(locked\|incubation) and not free/study-free paused |
| Lock mode / anti-tamper / protect uninstall | How hard it is to undo an Arm |
| Daily goal (min) and Plan's "daily focus h" | The **same** unlock target under two names — default 240 min |
| Category scores / productive threshold / app overrides | Feed the productive-time maths. **P5b** classifies in enforcer; **P5c** Study reads `day_rollup.json` (legacy recompute = fallback) |
| Reward days / day pass / earned minutes / incubation limits | Unlock currencies — enforcer-owned (P5a). Thin Python callers only |
| Study-loop gate | Off by default; when on it forces the morning into the daily bite |
| Device porn block (hosts) | Separate OS-level filter, all apps, needs admin, unrelated to SoftLand Allow/Block |
| Demo mode (fake clock) | Testing aid; moves the clock the rules read |

Pass/reward/earn/incubation keep working when `:8000` is down (enforcer gateway).
Productive minutes for Study gate/goals prefer `day_rollup.json` (P5c); Bible +
streak recording still touch Python until full native qualification.

---

## Sharp edges

Real behaviours that a reasonable person would guess wrong. None of these are
speculation; each was read out of the code.

1. **`allow_extra` disables the SoftLand porn heuristic for that host** — not
   the hosts-file device block. The allow list is checked first so it can rescue
   a false positive (the filter is a substring heuristic), but it also means
   the SoftLand allow list is a self-sabotage hatch for that heuristic. If you
   want SoftLand porn blocking to be unconditional, rule 2 has to move above
   rule 1 — an intentional decision, not a bug fix, so it is left to you.
2. **`watch_extra` does nothing on a reward day.** Use `block_extra` for
   "always blocked".
3. **`strict_allowlist`, `block_other`, `block_social`, `block_keywords` are
   inert.** They are stored and shown but no rule consults them (social is
   handled by the built-in list). Do not tune them expecting an effect.
4. **The built-in watch list cannot be edited**, only overridden per host via
   `allow_extra`.
5. **Two names, one number:** Plan's "daily focus h" and Settings' "Daily goal
   (min)" are the same unlock target.
6. **Arm has a fail-open window:** if the enforcer process is not running,
   nothing kills anything. That is why it holds an ownership lock, gets
   relaunched, and should be installed as a service for stay-alive.
7. **"Goal met" and "day unlocked" can still disagree on Bible.** Unlock
   (`distraction_gate`) still requires a Bible chapter on top of productive
   minutes. The `goal_met` chip (`goals_alerts`) only checks productive time
   (now from `day_rollup` when fresh) and **ignores the Bible**. So the chip can
   read "goal met" while the day is still locked.
8. **Claiming a reward day is refused on a day you already unlocked by working.**
   That is deliberate — it stops you burning a hard-won credit on a day you had
   already earned — but the message ("Today is already unlocked") reads like an
   error rather than a save.
9. **Incubation cannot be cancelled, by anyone.** No endpoint, no UI, and
   `allow_snooze` does nothing. Once it starts you wait the 8 minutes.
10. **The legacy Bible "game bank" is dead.** 30-minute chunks are still tracked
    and stored, but `has_bank` is hardcoded `False`, so banked time unlocks
    nothing. Chapter + study minutes is the only earn path.
11. **`softland_policy.goals.goal_met` is never written by Python.** It exists in
    the schema and normalises to `False` on read. Do not build UI on it.
12. **P5c reader path landed (2026-09-11).** `distraction_gate` and
    `goals_alerts` prefer `data/productivity/behavior/day_rollup.json` for productive minutes
    when the mirror is present, for today, and fresh (~120s). Missing/stale →
    legacy Python recompute. Bible chapter + streak *recording* still run in
    Study until native qualification finishes the P5c exit.

### Fixed on 2026-09-08 while writing this

Two rules did not match any reasonable description of them, and both are now
corrected in `softland_decide.cpp`:

- **Only the first schedule window was ever evaluated.** The window scan started
  on the `schedules` object itself, so window 1's fields were read and the loop
  then ran off the end. A "weekday focus + evening free" pair silently never
  entered evening free. Now the `windows` array is iterated properly, and `days`
  is parsed as numbers instead of searching the raw text for a digit.
- **`until` stamps were read as UTC.** Both free windows and incubation ran for
  the whole UTC offset longer than the UI promised — 5h30m here, so a reward day
  labelled "until 23:59" actually kept the web open until 05:29. Bare stamps are
  now read as local time and `+05:30` / `Z` suffixes are honoured. (The enforcer
  tick, which compares local time correctly, had been masking this whenever it
  was running.)

---

## Verify any of this yourself

No browser and no `:8000` needed:

```bat
:: what SoftLand thinks about one URL, through the real Gate path
powershell -File scripts\desktop_tracker\run\msg_host_cmd.ps1 -Json "{\"type\":\"get_mode\",\"url\":\"https://youtube.com\"}"

:: current SoftLand state straight from the SoT
powershell -File scripts\desktop_tracker\run\gateway_cmd.ps1 -Op status.snapshot

:: earned-minute ledger
powershell -File scripts\desktop_tracker\run\gateway_cmd.ps1 -Op ledger.snapshot -Payload "{\"limit\":10}"
```

To try rule changes without touching your live day, point the host at a fixture:

```powershell
$env:CALT_DATA_DIR = "$env:TEMP\calt_try\"   # needs behavior\softland_policy.json inside
powershell -File scripts\desktop_tracker\run\msg_host_cmd.ps1 -Json '{"type":"get_mode","url":"https://youtube.com"}'
Remove-Item Env:CALT_DATA_DIR
```

The reply's `reason` tells you which ladder rung fired, and `mode` tells you
which mode the clock and schedule put you in.

---

## Files that decide things

**Hot path (must work with Study `:8000` stopped):** C++ + Gate only.

| Question | Owner today | Target (locked) |
|----------|-------------|-----------------|
| Is this URL blocked? | `calt-focus/…/softland_decide.cpp` | Same — already C++ |
| Does the browser obey? | Gate extension | Same |
| Is this app killed? | `calt-focus/…/kill.cpp` | Same |
| Who may change SoftLand/Arm policy? | Enforcer gateway (`cmd_gateway.cpp`) | Same. Focus UI → pipe only |
| When do timers expire? | `softland_tick.cpp` | Same |
| Day pass / reward / earn / incubation | Enforcer gateway (**P5a**) | Same |
| Productive minutes rollup | Enforcer `day_rollup.json` (**P5b/P5c reader**) | Same — expand scoring in C++ |
| Hosts-file porn | `calt_enforcer` device_block (Admin CLI) | Native SoT — **not** SoftLand |

**Study Python leftovers (not the Gate brain — remove from SoftLand/unlock story):**

| Leftover | What it actually is | What to do |
|----------|---------------------|------------|
| `softland_policy.py` | Compat shim: load/patch/migrate mirrors for Study HTTP APIs. **Not** live `get_mode`. | Stop Study SoftLand mutators; Focus already uses gateway. Delete or shrink to migrate-only when Study interstitial is clean. |
| `distraction_gate.py` “day unlocked?” | Study UI still combines Bible + productive time for **Study** unlock chips / morning. SoftLand free/reward already honour enforcer runtime. | **Move qualification to C++ (finish P5c).** Study must not own “day unlocked.” Focus reads enforcer status / day loop. |
| `reward_days.py` / `break_reward.py` | Legacy accounting; rates copied into enforcer | Thin callers only → delete once nothing imports them for Focus |
| `bible.store` in unlock paths | Study still consulted in some gate paths | Bible ticks → Focus/enforcer (`goals.bible_done`); drop Study from SoftLand unlock |
| `productivity_policy.py` / `category_scores.py` | Study scoring / fallback recompute | Prefer enforcer rollup; legacy fallback only until P5b scoring complete |

**Product rules:** [AGENTS.md](../AGENTS.md), [Phase 2 gateway](superpowers/specs/2026-09-08-calt-productivity-phase2-gateway-design.md), [Focus standalone](superpowers/specs/2026-09-11-calt-focus-standalone-productivity-design.md), [P5 unlock](superpowers/specs/2026-09-08-calt-productivity-p5-native-unlock-accounting-design.md).

**Owner intent (2026-09-12):** Unlock qualification, SoftLand policy mutation, and productive scoring for Productivity belong in C++. Study keeps content (GRE/Notes/Math/…). Keeping `distraction_gate` as SoftLand truth is wrong; keeping `softland_policy.py` as if it were the decide brain is wrong — it is migrate/compat only.
