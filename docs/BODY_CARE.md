# Body care — sit/stand, eye rest, vision sidecar

**SoftLand ≠ Arm.** Body care never arms SoftLand or the kill list.

## Pieces

| Piece | Owner |
|-------|--------|
| Sit / stand + eye-rest nudges | Focus WebView `BodyCareRuntime` (prefs in Settings → Day) |
| Human.js attention/posture fallback | Opt-in webcam in WebView (`BodyCareVisionHost`) |
| **Vision sidecar** (preferred math) | Python MediaPipe process → behavior mirrors |

## Camera and water controls

In desktop **Settings → Day**, select **Start camera**. After a live reading
appears, run **Gaze**, **Sit pose**, and **Stand pose** with the same laptop lid
angle. **Stop camera** or quitting CALT closes the camera session CALT started.

Water reminders work without a camera. Choose an interval and quiet hours, then
use **Log a glass** or **Snooze 15 min**. Quiet hours can span midnight.

## Sidecar (Windows)

```bat
scripts\run\run_bodycare_sidecar.bat
scripts\run\run_bodycare_calibrate.bat          REM ~12s neutral gaze + preview
scripts\run\run_bodycare_calibrate_sit.bat      REM ~4s sitting upper-body baseline
scripts\run\run_bodycare_calibrate_stand.bat    REM ~4s standing upper-body baseline
```

Requires Python 3.11+ (creates `.venv` under `scripts\run\bodycare_sidecar\`).

**In-app recalibrate** (Settings → Day): with sidecar running, buttons POST to  
`http://127.0.0.1:8766/calibrate` `{ "mode": "neutral" | "sit" | "stand" }`.  
Also `GET /health`. Port is mirrored in `body_care.json` → `control.port`.

Writes:

- `data/productivity/behavior/body_care.json` — latest sample + day summary + `control`  
- `data/productivity/behavior/body_care_days/YYYY-MM-DD.json` — daily rollup  
- `data/productivity/behavior/body_care_calibration.json` — neutral + sit/stand baselines  

Sample fields: `attention_pct`, `gaze_strength`, `blink_rate` (blinks/min), `blink_just_now`, `ear`, `yaw/pitch/roll`, `neck_angle`, `torso_angle`, `posture_score`, `distance_proxy`, `sit_stand_hint`, `sit_stand_score`, `nose_y`, `shoulder_y`, `ipd`, `present`, `calibrating`.

Blink uses eye-aspect-ratio rising edges vs calibrated `ear0` (from Gaze recalibrate). Shown on Settings → Day live strip and Health body-care card.

### Sit / stand (laptop webcam)

No real ToF / depth camera — monocular cues only:

1. **Primary:** calibrated nose / shoulder **Y** (standing shifts landmarks upward in frame).  
2. **Secondary:** face width + inter-pupillary distance (often shrinks when standing farther).  
3. **Optional:** hip–shoulder ratio only when hips are actually visible.  

Run **sit** then **stand** calibrate once (same desk / screen angle). Missing, ambiguous, and uncalibrated readings stay `unknown` and are excluded from posture totals. Frames stay in RAM; only landmarks + state are mirrored. `BodyCareRuntime` freezes the sit clock when `sit_stand_hint=stand`.

Algorithms inspired by eyetrax (EMA + calibration), ErgoGuard / PosturePro (neck/torso), gaze-face trackers (iris/EAR). **Not** ActivityWatch (enforcer already tracks apps).

## App surfaces

- **Settings → Day** — prefs + live sidecar strip + sit/stand calibrate hint  
- **Health / Life** — `BodyCareDayCard` (attention / posture / present / slouch / sit·stand hint mins)  
- **Export** — `health_days` columns `body_*` + `has_body_care`  

## Product locks

- Optional Python **body-care only** — still zero Python for SoftLand / arm / kill / status  
- Camera off by default; SoftLand never couples to attention scores  

### Posture mirror

Solid blue segments use visible in-frame landmarks. Amber dashes complete missing legs for display only, using shoulder scale and a seated or upright template. Unknown is a neutral illustration unless an aligned chair suggests a seated illustration. Hidden joints do not enter the classifier or day totals. Keep the lid fixed for Sit pose and Stand pose.

The local chair detector uses Google's EfficientDet Lite0 int8 v1 from https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/int8/1/efficientdet_lite0.tflite (SHA256 0720bf247bd76e6594ea28fa9c6f7c5242be774818997dbbeffc4da460c723bb), next to posture.py. It checks at most every 800 ms. Missing model disables chair context. A chair must align with the user and alone cannot produce timed sitting. Visible hip, knee and ankle geometry can supply a pose. Conflicts and unstable poses remain unknown. Run test_posture.py with the sidecar environment.

### Object and gesture preview

The mirror displays local EfficientDet Lite0 labels and MediaPipe Gesture Recognizer results. Phone and bottle labels are estimates, including close-ups of four overlapping regions while the preview is visible. Small-object labels expire after 1.3 seconds. Pinning holds the displayed observation. These labels never credit water, phone use, posture or goal progress and are omitted from the daily mirror.

Gesture model from https://storage.googleapis.com/mediapipe-models/gesture_recognizer/gesture_recognizer/float16/1/gesture_recognizer.task (SHA256 97952348cf6a6a4915c2ea1496b4b37ebabc50cbbf80571435643c455f2b0482). Place beside posture.py. Gesture detection is lazy and optional.

### Shoulder continuity and small objects

After a stable standing observation, the sidecar can estimate up to 15 seconds from both visible shoulders. It checks shoulder height, centre and depth-adjusted span against the last confirmed standing frame. A large change, lost shoulders, visible sitting legs or a tracking gap clears the reference. This is a time-limited estimate, included in standing totals. It cannot establish standing from an ambiguous shoulder position at startup.

The visible mirror also uses EfficientDet Lite2 int8 v1 from https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite2/int8/1/efficientdet_lite2.tflite (SHA256 B3F50554CB0EA559E90328845F7D9BA4D13C8BFF372914D24E06BC8BB72FA896). It alternates full-frame and wrist-centred crops for phone and bottle labels. Missing optional model leaves the original detector active.

### Android under-desk camera

In desktop Settings → Day, start the laptop camera and choose Pair phone. Connect the phone to the same Wi-Fi. Android Settings → Under-desk camera → Scan PC camera QR uses the existing Google Play services scanner. Start the rear camera and keep this card open. Place the phone securely beside the desk with a side view of the thighs, knees and feet. Avoid moving it after setup.

On the desktop, capture sitting and standing separately. Hold each pose for two seconds. The PC compares normalized image intensity and edge patterns to the two session references. This estimates similarity to those views, not exact joint angles. Similar or unstable captures are rejected. Lighting, clothes, obstructions, and changes to the camera angle can require new references. The PC uses the phone estimate only when the laptop detects a person. Conflicting labels become unknown. Loss of signal for 1.5 seconds returns control to the laptop alone. Both cameras share the existing daily timer.

Pairing requires the PC HTTPS hub on port 8768 and the local sidecar on 8766. A temporary QR contains the LAN address, the hub certificate fingerprint and a random session token. A new code expires after two minutes without streaming. A 20 second break expires an active session. No phone images are saved. The phone sends 320 by 240 grayscale samples at up to four frames per second. Keep the phone plugged in for longer sessions. Stop from either device. Re-pair after stopping. This feature requires neither Android Accessibility nor USB debugging.
