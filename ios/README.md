# CALT for iPhone and iPad

Native iOS app. Swift owns the app shell. The screens are the same CALT React frontend used by the iPad companion.

```text
CALT.app (Swift + WKWebView)
  bundled React: Today, Plan, Notes, Pencil, Sync, Block
  API proxy over Tailscale -> PC companion :18769
  notes save to Study data/notes/
  plan rules come from the PC calendar
  CALT tracks its own iPad time
```

SoftLand, Arm, and Windows process control stay on the PC.

iPad cannot draw a custom overlay over other apps. The native app uses Apple Screen Time shields. The shield shows the last CALT note and an **Open notes** button. On iPadOS 26.5 that button opens CALT. On older iPadOS it closes the blocked app and sends a notification.

## Build the React bundle on Windows

```powershell
powershell -ExecutionPolicy Bypass -File scripts\build\build_ios.ps1
```

This writes `ios/CALT/www/` and a local `Host.default.json` from `%LOCALAPPDATA%\CALT\ipad.json`.

## Install without a Mac

1. Run the **iOS IPA** GitHub Action and download the `CALT-ipa` artifact.
2. On Windows, install [Sideloadly](https://sideloadly.io/) or [iPASide](https://github.com/pwnapplehat/iPASide). Keep the ShieldConfig and ShieldAction extensions when signing.
3. Sideload `CALT.ipa` with your Apple ID, then trust the developer profile on the iPad.
4. Keep Tailscale on. If the app asks for a host, enter `w3qpny.tail09c478.ts.net:8443`.

A free Apple ID install expires after 7 days and can open the CALT screens. Screen Time shields need Apple Family Controls, which requires a paid Apple Developer Program membership.

## Install from a Mac

1. Open `ios/CALT.xcodeproj`.
2. Select your Apple ID team under Signing.
3. Keep Family Controls and App Groups on for CALT, ShieldConfig, and ShieldAction.
4. Plug in the iPhone or iPad and press Run.
5. On Block, allow Screen Time and pick the apps to shield.
