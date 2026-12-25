# Windows QA package (not a release)

Build the x64 Focus native application and the Study Focus frontend into **new empty output folders**. Do not point packaging at an existing build, a synced dist-focus, or a checkout. The assembler uses only the two expected PE binaries, the Vite entry and hashed JS/CSS assets. It creates a synthetic reading fixture; it does not copy any live runtime files or Study public directories. Optional roadmap, model, theme and browser-extension checks are outside this package.

From the CALT Focus root:

    python -B -m unittest discover -s scripts/release -v
    python -B scripts/release/package_windows_qa.py --native <fresh-native-output> --ui <fresh-ui-output> --focus-base <40-char-focus-HEAD> --study-base <40-char-study-HEAD> --output <new-qa.zip>

Base commits in the ZIP do not prove a clean source build. The package is local QA only. Review the actual archive and linked DLL imports; do not publish it as a release or include any working tree. The loader DLL is not the WebView2 Evergreen Runtime. Check the runtime independently on the guest.

## Guest-only acceptance

The app can start an embedded enforcer and fall back to a fixed named pipe. A separate data directory on the same Windows host does not isolate it. Do not use the host restart batch (it stops Focus by image name). Use an already available disposable Windows guest with no CALT service, no mapped real data, clipboard/network disabled for the test, and only the inert test process in the fixture policy below. Extract only the audited ZIP to a writable new directory; then use the EXE directly. If an isolated guest is unavailable, leave this checklist unverified.

1. In a morning slot, verify the due Bible gate reads the synthetic chapter and that an empty plan cannot be confirmed.
2. Finish the reading, set up one study block, and confirm. Record the displayed plan and focus minutes.
3. Earn one focus increment. In that same guest quit via tray and reopen. Compare the plan and progress; neither should reset or be counted twice.
4. Verify SoftLand and Arm independently: enabling the browser gate alone must not arm the process killer. Record what was asserted, not just what appeared on screen.

## Confirm safety and regression checks

Do not use an empty process list as a safety fixture. In the local day_loop.cpp reviewed on Dec 23, Confirm saves plan confirmation and SoftLand, then arms the Windows process blocker. Arm inserts default app names when the process list is empty, including Cursor and Discord. Use only a disposable guest and an explicit nonempty list containing solely a dedicated inert test process; verify the persisted fixture policy before and after Confirm. Never use the QA ZIP on the host.

- In a fixed morning slot, assert Bible required, then plan required. Confirm one non-free block, then reload the resulting state.
- In a separate test with a stubbed Arm write failure, compare the error response to persisted plan, SoftLand, and Arm state. The current caller can return arm_write_failed after saving the first two. A fix must leave either a consistent rollback or an explicit recoverable partial state.
- In Asia/Kolkata, a local Dec 23 00:15-00:45 block is Dec 22 18:45-19:15 UTC. Assert the non-free block counts on Dec 23 locally, not Dec 22.
- Generate a focus rollup from one controlled session, restart the process that owns persisted state, and verify the plan and minutes persist without duplicate credit. A preseeded rollup tests the display, not the tracker. For goal-met free time, compare the free-window timestamp and one ledger event, not a positive seconds grant.

