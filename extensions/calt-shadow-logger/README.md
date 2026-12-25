# CALT Shadow Logger

Separate Edge extension that **only logs** how an embedding gate would classify pages. Never blocks, never writes `tracked_sessions`, never runs inside Gate.

Authority: [`docs/shadow-mode-logger-spec-v0.2.1.md`](../../docs/shadow-mode-logger-spec-v0.2.1.md).

Pinned ID (from manifest `key`): `pdpgbknloldligdokmojmfhankcbdiio`

## Setup

```bat
cd extensions\calt-shadow-logger
npm install
npm run prepare-ext
```

1. Rebuild / reinstall native host so ACL + `shadow_log` / `get_shadow_context` are live:
   - `scripts\build\build_calt_msg_host.bat`
   - `powershell -File scripts\install\install_calt_msg_host.ps1 -ExtensionIds @('<gate>','<selftracker>','pdpgbknloldligdokmojmfhankcbdiio')`
2. Edge → `edge://extensions` → Load unpacked → this folder.
3. DevTools → Application → Extension storage → set `shadow_mode` = `true` (default is off; no listeners until then).
4. Write context (Study :8000 or smoke demo):

```bat
python scripts\shadow\write_shadow_context.py --demo
```

Logs land in Focus behavior dir next to SoftLand policy:

`data/productivity/behavior/shadow_classifications-YYYY-MM-DD.jsonl`

Context file (Study/Focus writer only; host is read-only):

`data/productivity/behavior/shadow_context.json`

## Labeling

Open `tools/label.html` in a browser. Load the JSONL files. Scores are hidden. Export `shadow_labels.json` sidecar.

## Offline evaluation

```bat
python scripts\shadow\shadow_eval.py --logs "data\productivity\behavior\shadow_classifications-*.jsonl" --labels shadow_labels.json
python scripts\shadow\test_shadow_eval.py
```

Prints the embedding gate vs the domain-rules baseline on the labeled rows, the threshold sweep, and the score quantiles. `--write-alignment out.jsonl` writes a derived `alignment` per row. That file is offline only: the logger never writes a verdict (spec section 11).

## Step 0

Node spike in `../calt-shadow-spike` already passed (paraphrase ≫ unrelated/distraction). Keep that folder for reference; this extension is the real logger.
