# Android companion — architecture reference

The Focus Android app talks to the PC phone hub. Durable Plan, Bible, and SoftLand state still live on the PC. The phone keeps its own capture of usage, spend, and reminders, then syncs summaries to the hub.

## Secret keys

The phone hub does not accept anonymous writes.

| Secret | Where it lives | How it is used |
|--------|----------------|----------------|
| Hub ingest key | PC env `WEARABLES_INGEST_KEY`. The phone stores the matching key in hub settings. | Every hub request sends `X-CALT-Wearable-Key` or `Authorization: Bearer …`. `wearables_hub.py` compares it with `secrets.compare_digest`. |
| Hub TLS key | `data/productivity/behavior/hub_tls/hub.key` and `hub.crt`, created on this PC. | Phone hub HTTPS on `:8768`. The private key stays on the PC and is never committed. |
| Voice token | Generated on the PC for a journal session. | Android journal upload sends `X-Calt-Voice`. |
| Camera session token | Generated on the PC for a short-lived camera session. | Android camera frames send `X-Calt-Session`. |
| Gmail access token | Stays on the phone after Google sign-in. | Read-only receipt sync. The token is not written into the PC mirrors. |
| ZeppBridge token | `data/productivity/behavior/zeppbridge.json` on the PC. | Watch pull only. Gitignored. |

Do not commit `hub_tls/`, ingest keys, Gmail tokens, or `zeppbridge.json`.

## Message reading

The Android app reads messages on the phone. Parsed events can sync to the PC. Raw inbox dumps are not the architecture store.

| Source | Permission / service | What is kept |
|--------|----------------------|--------------|
| Bank and UPI SMS | `READ_SMS`, `RECEIVE_SMS`, `BankSmsReceiver` | Debit amount, merchant, bank, and reference from business sender IDs. Personal numbers are skipped. OTP and promo texts are skipped. |
| Payment and order notifications | `NotificationListenerService` | Spend and delivery events from the allowlisted apps. |
| Messaging notifications and SMS | Same listener plus SMS reader | On-device reminder suggestions such as meetings, bills, and travel. OTP and promo texts are skipped. |
| Gmail receipts | Google sign-in, read-only | Order, delivery, and invoice mail from the configured senders. |

Those parsed rows land in the live PC mirrors:

- `phone_today.json` and `phone_days/YYYY-MM-DD.json` — screen time, unlocks, top apps, Bible slots
- `phone_snapshot.json` — latest spend rows, todos, and journal from the phone
- `phone_drive_summary.json` — older Drive backup summary with the same spend-event shape
- `phone_blocker_profiles.json` — Focus / Bible / bedtime package lists

Live `phone_snapshot.json` and `phone_drive_summary.json` can contain real merchant names and message-derived todo text, so they stay local. The committed examples below keep the field shape only.

## Phone hub

```text
Android app
  -- ingest key -->  wearables_hub.py  (:8767 HTTP, :8768 HTTPS)
                         |
                         +--> focus_phone_bridge.py
                         |      reads PC mirrors: plan_blocks.json, softland_policy.json, bible_devotion.json
                         |      writes phone_*.json
                         +--> calt_enforcer pipe for Bible done
```

Start with `scripts\run\start_phone_hub.bat`.

Relevant endpoints, all ingest-key protected:

- `POST /api/phone/day` — daily usage plus recent spend events, todos, and journal
- `GET/POST /api/blocker/profiles` — phone block lists
- `POST /api/focus/bible/done` — mark a Bible slot done on the PC

## Example files

- [`phone_blocker_profiles.json`](../data/productivity/behavior/phone_blocker_profiles.json)
- [`phone_today.json`](../data/productivity/behavior/phone_today.json)
- [`phone_days/`](../data/productivity/behavior/phone_days/)
- [`phone_snapshot.example.json`](../data/productivity/behavior/phone_snapshot.example.json)
- [`phone_drive_summary.example.json`](../data/productivity/behavior/phone_drive_summary.example.json)
