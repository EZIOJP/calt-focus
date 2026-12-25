# CALT Focus — Backend Settings Revamp Export

**Date:** 2026-11-17  
**Capture host:** design `http://127.0.0.1:5180/` (no WebView bridge — writes gated; screenshots still show full IA)  
**Screenshots:** [`./screenshots/`](./screenshots/)  
**Canonical Settings reference:** [`../../SETTINGS.md`](../../SETTINGS.md)

---

## 1. Screenshot index

| # | File | Settings page | Deep link |
|---|------|---------------|-----------|
| 01 | `screenshots/01-settings-overview.png` | **Overview** | `?tab=settings&section=overview` |
| 02 | `screenshots/02-settings-blocks-sites.png` | **Blocks → Sites** | `?tab=settings&section=sites` |
| 03 | `screenshots/03-settings-blocks-apps.png` | **Blocks → Apps** | `?tab=settings&section=apps` |
| 04 | `screenshots/04-settings-blocks-filters.png` | **Blocks → Filters** | `?tab=settings&section=filters` |
| 05 | `screenshots/05-settings-unlock.png` | **Unlock** | `?tab=settings&section=unlock` |
| 06 | `screenshots/06-settings-day.png` | **Day** | `?tab=settings&section=day` |
| 07 | `screenshots/07-settings-data.png` | **Data** | `?tab=settings&section=data` |
| 08 | `screenshots/08-settings-advanced.png` | **Advanced** | `?tab=settings&section=advanced` |

Shell FE: Study `src/components/productivity/settings/make/MakeSettingsApp.tsx`.

---

## 2. Backend architecture (writes + reads)

```
React Settings (MakeSettingsApp)
  │  enforcerNativeCmd(op, payload)     Study src/lib/enforcerNativeCmd.ts
  ▼
calt_focus WebView2                     backend/calt_focus/src/webview_host.cpp
  │  EnforcerCmdQueue → named pipe
  ▼
\\.\pipe\calt_enforcer_cmd
  ▼
calt_enforcer                           backend/calt_enforcer/src/cmd_gateway.cpp
  │  HandleOp / GatewayApplyOp
  ├─► SQLite SoT                        data/productivity/productivity.db
  │     productivity_softland / bible_* / planner…
  └─► behavior mirrors                  data/productivity/behavior/*.json
        softland_policy.json
        enforcer_policy.json
        enforcer_status.json
        plan_blocks.json
        bible_devotion.json
        app_limits.json
        device_block.json
        day_loop.json / day_rollup.json
  ▲
Focus FE reads via calt-data / focusDataUrl (no pipe on load)
```

**Locks:** SoftLand ON ≠ Arm. SoftLand = browser sites. Arm = OS kills. Device lock = hosts (independent).

---

## 3. What already lives in Settings (by page)

### Overview — `01-settings-overview.png`

| Control | FE | Backend |
|---------|----|---------|
| Live status strip | `LiveStatusStrip` | mirrors / status bus |
| SoftLand ≠ Arm callout | `WeaponCallout` | copy |
| Jump cards | Overview | nav only |

### Blocks → Sites — `02-settings-blocks-sites.png`

| Control | FE | Op / persist |
|---------|----|--------------|
| SoftLand master | `ProductivityPolicyPanel` softland | `softland.set_enabled` |
| Site rules Allow/Focus/Always | `SoftLandSiteRulesPanel` `mode="blocker"` | `softland.patch_site_rules` |
| Mode flags | `SoftLandModeFlagsPanel` | `softland.patch_mode_flags` |
| Schedule windows | `GateSchedulesPanel` | `softland.patch_schedules` |

### Blocks → Apps — `03-settings-blocks-apps.png`

| Control | FE | Op / persist |
|---------|----|--------------|
| Time limits | `AppTimeLimitsPanel` | `app_limits.set` → `app_limits.json` |
| Kill list | `AppKillRulesPanel` | `arm.set` / `enforcer_policy.json` |

### Blocks → Filters — `04-settings-blocks-filters.png`

| Control | FE | Op / persist |
|---------|----|--------------|
| Device hosts lock | `DeviceBlockPanel` | `device_block.*` + `DEVICE LOCK` phrase |

### Unlock — `05-settings-unlock.png`

| Control | FE | Op / persist |
|---------|----|--------------|
| Daily goal minutes | `ProductivityPolicyPanel` unlock | `softland.patch_goals` |
| Reward / pass | same | `reward.claim` / `day.grant_pass` |
| Arm / Disarm + lock | `FocusControlPanel` | `arm.set` |

### Day — `06-settings-day.png`

| Control | FE | Persist |
|---------|----|---------|
| Body care sit/stand / eyes | Day body panel | `localStorage` |
| Wearables hub / Zepp | `WearablesSyncPanel` | hub + mirrors |
| Plan reminders | `PlannerRemindersPanel` | `localStorage` |
| Planning: Confirm forced on, auto-apply, Apply once / Force | `PlanningSettingsPanel` | `routine.apply` / prefs |

### Data — `07-settings-data.png`

| Control | FE | Op / persist |
|---------|----|--------------|
| Export JSON/CSV | Data tools | `productivity.export` |
| Import SoftLand lists | Data tools | `softland.patch_site_rules` |
| Update UI / stack / apply | Data tools | `focus_shell` tray actions |

### Advanced — `08-settings-advanced.png`

| Control | FE | Persist |
|---------|----|---------|
| Title sticker | `SidebarTitleStickerPanel` | `localStorage` |
| Perf review | `FocusPerfReviewPanel` | `localStorage` |
| LLM / Jarvis / Telegram / email / OpenJarvis | various | local + native bridges |
| Activity / classify | Advanced | mirrors + OpenJarvis |

---

## 4. Still *outside* Settings (gaps that motivated this export)

| Gap | Where today | FE | Backend |
|-----|-------------|----|---------|
| **Today’s Bible book/chapter** | Bible / Devotion | `BibleReaderPage` ReadingPicker | `bible.devotion.assign` / `.step` → `life_content.cpp` → `productivity_bible_day` + `bible_devotion.json` |
| **Mark chapter done** | Bible | same | `bible.devotion.done` |
| **Apply range** Today / Week / Month | Plan gate sheet / Plan | `PlanningSettingsPanel` + Plan UI | FE loops `routine.apply` (≤31 days) → `plan_blocks.json` |
| **Clear range** | Plan | same | `plan.clear_day` per day |
| **Confirm plan** | Morning Plan overlay | `ConfirmPlanButton` | `day.confirm` + SoftLand surgery unlock |
| Plan site/app **cue only** | Goals | `PlanRulesSettingsCue` | links → Settings Blocks (editors removed from Plan) |

---

## 5. Proposed backend settings revamp

### 5.1 Principle

| Class | Belongs in Settings | Belongs on day path |
|-------|---------------------|---------------------|
| Durable policy | SoftLand, Arm, schedules, goals default, device lock | — |
| Ritual / today | Prefs / defaults only | Bible assign for *today*, Confirm, one-shot Apply |
| Multi-day materialization | Default apply range prefs | Explicit Apply range CTA on Plan |

### 5.2 Concrete moves (recommended)

1. **Settings → Day → Planning**  
   - Add **Default apply range** prefs: `today | week | month` → `localStorage` or SoftLand plan prefs document.  
   - Keep **Apply once / Force apply** (already on Day).  
   - Keep **range execute** button on Plan (uses the default, or override).

2. **Settings → Day → Bible defaults** (new card)  
   - Preferred morning/afternoon/evening books (reader doc seeds).  
   - **Do not** move today’s assign/mark-done here — those stay on Bible for SoftLand gate.

3. **Optional gateway ops** (if defaults need SoT, not just localStorage)  
   - `bible.reader.patch` — seed `productivity_bible_reader` without changing today’s assigned chapter.  
   - `plan.prefs.set` — `{ default_apply_range, auto_apply_on_login }` — single SoftLand/plan prefs blob + mirror.

4. **Do not duplicate** Site rules editors (Plan cue → Settings only). Already done 2026-11-17.

### 5.3 Ops inventory (existing — do not invent SoftLand on Python)

| Op | Owner | Notes |
|----|-------|-------|
| `softland.set_enabled` | SoftLand | Phrase `UNLOCK` |
| `softland.patch_site_rules` | SoftLand | Allow / watch / block |
| `softland.patch_mode_flags` | SoftLand | Live flags |
| `softland.patch_schedules` | SoftLand | Windows |
| `softland.patch_goals` | SoftLand | Daily minutes |
| `arm.set` | Arm | Kill list + armed |
| `app_limits.set` | Time limits | Independent of Arm |
| `device_block.*` | Hosts | Phrase `DEVICE LOCK` |
| `routine.apply` / `plan.clear_day` | Plan | Day/range materialization |
| `day.confirm` | Day loop | Unlocks SoftLand surgery |
| `bible.devotion.assign` / `.step` / `.done` | Bible | Today’s reading + gate |
| `productivity.export` | Data | Analytics dump |
| `reward.claim` / `day.grant_pass` | Unlock | Phrases `REWARD` / `PASS` |

---

## 6. FE / native code map

| Layer | Path |
|-------|------|
| Settings shell | `Cognitive-Aware Learning Tutor/src/components/productivity/settings/make/MakeSettingsApp.tsx` |
| Settings tab wrap | `…/ProductivitySettingsTab.tsx` |
| Plan cue (no editor) | `…/PlanRulesSettingsCue.tsx` |
| Site rules | `…/SoftLandSiteRulesPanel.tsx` |
| Pipe client | `…/lib/enforcerNativeCmd.ts` |
| Host queue | `calt-focus/backend/calt_focus/src/webview_host.cpp` |
| Gateway | `calt-focus/backend/calt_enforcer/src/cmd_gateway.cpp` |
| Bible SoT | `calt-focus/backend/calt_enforcer/src/life_content.cpp` |
| Product Settings doc | `calt-focus/docs/SETTINGS.md` |

---

## 7. Capture notes

- Screenshots taken on the **design host** (`:5180`). Banner “Enforcer bridge unavailable” is expected there; production Focus WebView2 can write.
- Full-page PNGs; Advanced page is tall — first viewport shows Title sticker; scroll for Jarvis / Telegram / activity.
- Reload Focus UI (`dist-focus` sync) after Settings FE changes to match Plan cue + blocker-mode site rules.
