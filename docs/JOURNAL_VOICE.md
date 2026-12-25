# Android Journal dictation

Phone uses Android on-device recognition on Android 12+ with the device language and an installed speech model. Some devices lack this service. The app does not fall back to online recognition.

PC uses a private pairing QR and the HTTPS hub on port 8768. Run scripts/run/setup_voice.ps1 after the PC hub has its certificate. Open .cache/voice/pair.png locally. Keep this code private. In Journal choose Pair PC voice, scan it, and select PC to record up to 30 seconds. Stop & send submits audio to this PC. Reaching 30 seconds sends automatically. Cancel before sending discards the recording. After sending, cancelling can discard the result while PC processing finishes. Both options show a draft before adding text to the journal. PC inference uses the local multilingual Whisper Base model. Audio travels in memory without a saved audio file.

Unpair removes the phone's local credential. Run setup_voice.ps1 -RePair to invalidate all copies of the previous QR, or after the LAN address or hub certificate changes. Pairing files and the model live under .cache/voice. Clearing that folder requires setup again.
