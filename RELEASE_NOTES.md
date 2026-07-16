# Hatzilu 3.0.7 release notes

Release date: 2026-07-13

## Cloud Guardian

- The pilot backend runs on Cloudflare Workers Free, D1 Free and no-cost Firebase Cloud Messaging without a billing account or payment card.
- Cloudflare Cron checks missed deadlines once per minute; a D1 atomic claim and ten-minute cooldown prevent duplicate recovery pushes.
- Added an opt-in technical heartbeat, normally every 60 seconds, without audio, transcripts, contacts, phone numbers, location or incident content.
- Added high-priority Firebase Cloud Messaging recovery delivery using Firebase Installation IDs.
- A recovery push immediately creates a silent, public one-tap notification. When Android permits it, the selected `VoiceInteractionService` also attempts an automatic listener resume and verifies a fresh audio frame.
- Registration and heartbeat automatically retry after connectivity returns. Server-side claiming and a ten-minute cooldown prevent duplicate push storms.
- Device secrets are AES-GCM protected by Android Keystore; the server stores only a SHA-256 hash.
- Disabling Cloud Guardian or resetting the app unregisters the device before clearing its local identity.

## Local protection remains primary

- Audio acquisition, LiteRT inference and emergency decisions remain entirely on-device.
- Cloud failure never stops the local listener and never changes music volume or audio focus.
- Manual Android Force Stop still blocks process and FCM delivery until the user opens the app again; this platform rule cannot be bypassed.
- The bundled synthetic voice model is unchanged in 3.0.7. Voice-model accuracy work is intentionally deferred to the next milestone.

## Verification

- Android unit, lint, debug and minified release builds are required before delivery.
- Cloud Worker policy and HTTP integration tests cover healthy/unhealthy deadlines, secret verification, registration takeover prevention, authenticated heartbeat, scheduled sweep and cooldown.
- Static production policy rejects cloud code that references microphone sample or contact/location payload types.
- Real Xiaomi/Samsung recovery, Firebase delivery latency, eight-hour background listening and real target-audience voice accuracy remain field tests; this build is not clinically validated.

## Artifact

The signed artifact details and hashes are recorded in `DELIVERY_REPORT_3.0.7.md` after the final build.
