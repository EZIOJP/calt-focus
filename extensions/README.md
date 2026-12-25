# Focus browser extensions

| Extension | Path | Role |
|-----------|------|------|
| CALT Gate | `calt-focus/extensions/calt-gate-extension/` | SoftLand decide + DNR + locked page |
| SelfTracker | `calt-focus/extensions/selftracker-extension/` | Tab track via native `track_tab` |

Load unpacked from Edge `edge://extensions`.

Gate generated files are not stored in Git: `service_worker.js`, `offscreen.js`, root `content_v2.js`, and `v2_bundle.js`. A fresh checkout, and any merge, pull, or branch switch that includes this change, can remove those files from disk. Before loading or reloading Gate, run:

```bat
cd extensions\calt-gate-extension
npm ci
npm run build
```

Then reload the unpacked extension. Edit `background.js` / `gate_policy.js` / `src/`, not the generated files.

## Native host (required)

```powershell
powershell -File scripts\desktop_tracker\install\install_calt_msg_host.ps1 -ExtensionIds @('<GATE_ID>','<SELFTRACKER_ID>')
```

| Message | Who | Purpose |
|---------|-----|---------|
| `get_mode` | Gate | SoftLand allow/block per URL |
| `get_softland_doc` | Gate + SelfTracker | Mode / DNR snapshot |
| `track_tab` | SelfTracker | Browser session rows in `productivity.db` |
| `ping` | Gate (health) | Host alive check |

Study `:8000` is **not** required. Optional debug: `caltGateHttpFallback=true` in extension storage.

## Rebuild after JS edits

```bat
cd extensions\calt-gate-extension
npm run build
```

`scripts\build_extension_workers.ps1` is not in this repo. Gate rebuilds with `npm run build` or `node scripts/build.mjs` from `calt-gate-extension`. After a merge, pull, or branch switch, run `npm ci` and `npm run build` again before reloading the extension, because Git may delete the generated files.

Edit `background.js` / `gate_policy.js` / `telemetry.js` — **not** `service_worker.js` (generated).

## Local content checks and Gate availability

Gate 1.1.29 uses browser language detection on a bounded sample of page text. Inspect mode shows the detected language. The multilingual rules in multilingual.js run even if a page mixes languages. They look for repeated explicit terms with nearby viewing or download terms. These are heuristics, not a trained adult-content model. Existing allow, appeal and scoring rules still apply. Rebuild with node scripts/build.mjs from calt-gate-extension. Test with npm test.

SelfTracker 1.5.32 uses the management permission to check CALT Gate. A confirmed disabled installation starts a 60-second warning. Re-enabling Gate cancels it. If still disabled, normal windows in that profile close. Unsaved changes may be lost. Absent Gate, an unavailable management API, or disabling SelfTracker itself cannot trigger that protection. The extension does not manage other browser profiles. Rebuild with node build.cjs and run node --test gate_guard.test.cjs in selftracker-extension. Reload both unpacked extensions after changes and approve the management permission when prompted.
