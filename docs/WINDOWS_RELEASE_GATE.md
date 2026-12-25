# CALT Focus: Windows release gate

A usable Focus release lets someone start the intended day, see exactly why an action is blocked, and trust that progress survives a restart. Work backward from that outcome. Ship the core loop before treating wearable sync, phone companions, or AI features as release requirements.

## What must pass

| Order | Check | Evidence to keep |
| --- | --- | --- |
| 0 | No personal runtime history, logs, private keys, or build leftovers in source or the release archive. | Path guard on the exact source ref; separate inspection of release contents and secret scan. |
| 1 | Using a clean Windows profile or VM with synthetic data, build the pinned Focus UI from the Study sibling and the native components. Launch the actual `calt_focus.exe` with the intended WebView2 dependencies. | Both source revisions, build log, and a fresh launch screenshot. |
| 2 | From a fresh day: complete Bible, apply a routine or edit a plan block, then confirm. Restart and verify the plan, progress, and current gate are unchanged. | Before/after values from the app; no edits to real user data. |
| 3 | Verify the browser explains the current SoftLand decision. Check an allowed site, a restricted site, and recovery after native messaging becomes available. Test Arm independently, using only a harmless fixture process. | Expected versus observed states, with neither gate altering the other. |
| 4 | Exercise focus progress, earned time and incubation with synthetic state; repeat after restart. Verify the app neither grants time twice nor loses credit. | Time and state before/after each transition, including close of day. |
| 5 | Run one full day in the test profile. Note any manual recovery step, wrong explanation, or missed credit; fix those before expanding scope. | Checklist with pass/fail per step, plus known deferred features. |

## Check what would ship

From the Focus repository root, with Python and Git available:

```powershell
python -B scripts/release/check_release_paths.py
python -B scripts/release/check_release_paths.py --tree HEAD
python -B -m unittest discover -s scripts/release -v
```

The first command checks staged additions, changes and type changes, not unstaged files; staged deletions are allowed. The second checks every path in the specified committed tree. Exit codes: 0 pass, 1 blocked paths, 2 unable to check or invalid invocation. Add `--show-paths` only for local review. The check never edits the staging area. It does not scan file contents, prior history, or packaged archives; inspect those separately.

Generated packages belong in a separately inspected release artifact, not the source tree. Put real runtime state outside the source checkout used for release. If a denylisted folder contains required starter data, move a verified, synthetic seed into a dedicated release resource path and test the clean install from it. If earlier commits contain personal files, a passing tree check is not sufficient to share that history. Assess exposure and key rotation separately; do not rewrite history or remove live data as part of this check.
