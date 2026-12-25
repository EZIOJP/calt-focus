# Focus wearables — ZeppBridge

## How watch data arrives — [ZeppBridge](https://github.com/lingcang728/ZeppBridge)

```text
Amazfit  -->  Zepp phone cloud  -->  ZeppBridge desktop (local zepp.db)
                                         │
                                         ▼  scripts/run/pull_zeppbridge.py
         wearable_day.json + wearable_days/ + life_days/ + sleep_windows.json
         + zeppbridge_collector/{YYYY-MM-DD}.json   (rich archive)
```

| Setting | Value |
|---------|--------|
| **App** | ZeppBridge (Local REST ON) |
| **API** | `http://127.0.0.1:43921` (`/health`, `/workouts/{id}/series`) |
| **Token** | Settings → Local REST → Bearer `zbk_…` (stored in `behavior/zeppbridge.json`, gitignored) |
| **Day health** | Read-only `…/ZeppBridge/data/zepp.db` (REST does not expose daily sleep/steps) |
| **Pull** | Settings → Watch ↔ PC → **Pull from ZeppBridge**, or `python scripts\run\pull_zeppbridge.py` |
| **Auto** | Desktop Focus pulls once on start when last ingest is &gt;4h old or not today (throttled 3h) |

Keep ZeppBridge open and synced. ZeppBridge writing `zepp.db` ≠ Focus mirrors updating — Health reads Focus JSON only after a pull.

## Bluetooth scale readings

In Android Settings, open **Scale readings** and tap **Scan Bluetooth**.
On Android 12 or later, grant Nearby devices, wake your scale, and select
your device from the results. CALT reads the standard Bluetooth Weight Scale
and Body Composition profiles. With **Prefer body composition** enabled it
records body fat and any additional measurements present on that profile.
Use weight mode if the device sends its weight through a separate profile.
Devices with their own protocols show service and characteristic IDs to help identify the
adapter they need. Direct support for Dr Trust Olympus FG263ULB-509 is unverified.

If your scale app writes weight to Health Connect, **Import weight** reads up to
100 entries from the last 30 days after you grant weight access. You can also
enter a reading manually. All readings save on the phone first. **Sync to PC**
sends saved readings to your paired PC Hub, where Health shows the latest five.
Replaying a sync updates the same entries. These controls do not use Accessibility.

### Collector format (schema 3)

`pull_zeppbridge.py` writes **payload.schema = 3** with a nested `collector` block that mirrors ZeppBridge’s daily metrics (same keys as ZeppBridge AI exports). Empty cells stay **null** (not 0).

| Path | Role |
|------|------|
| `behavior/wearable_day.json` | Today summary (FE-compat top-level + `payload.collector`) |
| `behavior/wearable_days/{day}.json` | Per-day same shape |
| `behavior/zeppbridge_collector/{day}.json` | Rich archive only (`calt.zeppbridge.collector` v1) |
| `behavior/life_today.json` / `life_days/` | Life Tracker summary (`schema_version` 2 + readiness / HRV / charges) |

`collector` fields: `coverage`, `daily` (readiness, charges, stress min/max, sleep_hrv, training_load, PAI, …), `metrics_all` (every `daily_metrics` key), `sleep`, `workouts`, `samples` (downsampled HR / HRV / HRV_RMSSD / stress / SpO₂ from `metric_samples`). Health → Watch shows these as vitals charts.

Promoted onto the wearable summary for Health UI: `readiness`, `training_load`, `hybrid_charge`, `physical_charge`, `mental_charge`, `sleep_hrv`, `stress_min`, `stress_max`, `active_minutes`.

## Focus UI

- Settings → Watch ↔ PC — **Pull from ZeppBridge**
- Sidebar **Health** — Life Tracker from the latest ZeppBridge pull
- Phone hub (`scripts\run\start_phone_hub.bat`, `:8767`) serves these read-only mirrors to the Android app.

