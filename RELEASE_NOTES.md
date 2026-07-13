# Hatzilu 3.0.5 release notes

Release date: 2026-07-12

## Artifact

- File: `dist/hatzilu-3.0.5-release.apk`
- Package: `com.matzuka.app`
- Version code/name: `305` / `3.0.5`
- Minimum/target SDK: `26` / `35`
- SHA-256: `f190da5cb638e902f28553910bda2cefa89dfdaef5a6875ab292b0cfaef444a7`
- Certificate SHA-256: `cb6b92478046873e4e28e91faa3b049c2bbf52d51c37a08a63025dd2ddc93078`

## Background reliability changes

- Moved `MainActivity` into a dedicated `:ui` process. The selected `VoiceInteractionService`, microphone foreground service, detector and emergency coordinator remain in the default protection process.
- Replaced single-process settings and incident stores with `MultiProcessDataStoreFactory`, preserving the existing files while coordinating UI, protection and assistant processes.
- Added a private status provider so the UI reads the real protection PID, service state, stable listening-state code, audio-frame freshness, detector heartbeat and setup-test progress without owning a second listener.
- Routed setup tests and incident cancel/escalate actions into the protection process, preventing duplicate countdown, SMS or call paths.
- Added a synchronous task-removal recovery alarm and a periodic best-effort watchdog. A live listener with audio older than 60 seconds is restarted; a healthy or newly starting recorder is left untouched.
- Added a boot health probe. It does not start the microphone from `BOOT_COMPLETED`; if Android fails to restore the selected assistant, it records the failure and shows a silent “protection inactive” notification.
- Made diagnostics process-safe with one file per process and merged chronological sharing. Process-exit records now include process name and Android's exit description.
- New setup completion requires Android to report that battery optimization is actually disabled, in addition to Xiaomi background-autostart confirmation.

## Audio and privacy invariants

- Listening still uses local `AudioRecord` PCM and the bundled LiteRT model.
- No Internet permission, cloud service, audio archive, speech recognizer, audio focus or volume mutation is present.
- Listening and watchdog notifications are silent. Only a real emergency escalation plays the three configured alarm pulses.

## Automated verification

- 22 unit tests pass with zero failures or skips.
- Android lint, production-policy scanning, debug assembly and R8 release assembly pass.
- The packaged release manifest confirms `MainActivity` runs in `:ui`, protection components remain in the default process, `allowBackup=false`, and internal bridge/recovery components are not exported.
- The APK contains no Internet or network-state permission.
- APK Signature Scheme v2 verification passes with the RSA-4096 production certificate listed above.

## Field verification still required

Version 3.0.4 logs proved local detection, VoiceInteractionSession display, cancellation and fresh microphone frames on Xiaomi 23124RA7EO. They also proved the old shared process was killed after Recents removal and only returned when the UI was reopened. Version 3.0.5 directly addresses that process design, but has not yet been installed and exercised on the Xiaomi.

The recovery alarm uses Android's inexact `setAndAllowWhileIdle`; Xiaomi/Doze may delay it and it has no 15-second service-level guarantee. Force Stop still requires a manual app open. Recents survival, reboot/unlock recovery, screen-off listening, music coexistence, a real SMS/call escalation, eight-hour runtime, Samsung behavior and target-audience voice accuracy remain device tests. The synthetic model is not clinically validated, so this build must not yet be represented as a field-validated emergency product.
