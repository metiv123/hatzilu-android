# Hatzilu Cloud Guardian — free pilot backend

Cloud Guardian receives privacy-minimized health heartbeats and sends one high-priority Firebase Cloud Messaging recovery message when real audio and detector heartbeats disappear.

It never receives audio, transcriptions, contacts, phone numbers, incidents, or location. Device secrets are hashed before storage. Firebase Installation IDs are used instead of deprecated FCM registration tokens.

## Free runtime

- Cloudflare Workers Free handles HTTPS requests and a once-per-minute Cron Trigger.
- Cloudflare D1 Free stores device health state.
- Firebase Cloud Messaging delivers the recovery push at no charge.
- No billing account, credit card, Cloud Run, Firestore, or Cloud Scheduler is required for the pilot.

The Android client immediately shows a visible recovery notification. It attempts one automatic `VoiceInteractionService` restart and keeps a one-tap recovery action when Android blocks the automatic attempt. The local listener remains independent of every cloud outage.

The free tier is intended for development and a small beta. A one-minute heartbeat consumes about 1,440 Worker requests per active device each day. When a free Cloudflare quota is exhausted, requests fail instead of silently enabling a paid plan; local protection continues, but cloud recovery is unavailable until the quota resets.

## Pilot deployment

- Worker: `https://hatzilu-cloud-guardian.hatzilu-guardian-metiv.workers.dev`
- Health check: `/healthz`
- D1 database: `hatzilu-cloud-guardian` (WEUR)
- Cron Trigger: once per minute
- Firebase project: `hatzilu-guardian` on the no-cost Spark plan

The service-account private key is not stored in this repository. The deployed Worker reads it only from the encrypted `FIREBASE_PRIVATE_KEY` secret.

## One-time free setup

Requirements: Node.js 22+, a free Cloudflare account, and a free Firebase Spark project.

```powershell
npm ci
npx wrangler login
npx wrangler d1 create hatzilu-cloud-guardian
```

Copy the returned D1 `database_id` into `wrangler.jsonc`, then apply the schema:

```powershell
npx wrangler d1 migrations apply hatzilu-cloud-guardian --remote
```

Create a Firebase service account limited to Firebase Cloud Messaging, then set the non-secret values in `wrangler.jsonc`:

- `FIREBASE_PROJECT_ID`
- `FIREBASE_CLIENT_EMAIL`

Store the PKCS#8 private key only as an encrypted Worker secret:

```powershell
npx wrangler secret put FIREBASE_PRIVATE_KEY
```

Never commit the private key or a service-account JSON file. Deploy and copy the resulting `workers.dev` URL:

```powershell
npx wrangler deploy
```

The Android release receives that endpoint and Firebase client identifiers through `HATZILU_GUARDIAN_BASE_URL` and `HATZILU_FIREBASE_*` environment variables at build time.

## Local verification

```powershell
npm test
npm audit
```

`npm test` compiles the Worker, checks the privacy deny-list, runs the policy/API tests, and performs a Wrangler deployment dry run without publishing anything.

## Production-scale hardening

Before a large Google Play rollout, measure real request/storage usage and add abuse protection, App Check/Play Integrity, alerting, regional recovery, and a deliberate capacity plan. These are scale requirements, not blockers for the free one-device pilot. The cloud path must never be represented as a 100% guarantee or as a replacement for Android's foreground-service restrictions.
