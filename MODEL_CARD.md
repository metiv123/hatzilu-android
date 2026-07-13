# Help-word model card

- Purpose: local keyword spotting for the Hebrew word “הצילו”.
- Input: one second, 16 kHz mono PCM normalized to 16,000 float samples.
- Output labels: `help_he`, `help_en`, `negative`; only `help_he` may trigger in production.
- Runtime: LiteRT CPU, one thread, no network.
- Current data: synthetic Hebrew/English speech plus synthetic music, noise, speech and silence negatives.
- Decision threshold: confidence 0.94, negative margin 0.25, two adjacent positive windows.
- Known limitation: no representative recordings from elderly speakers, real rooms, television, distance, Xiaomi or Samsung microphones. Synthetic evaluation must not be interpreted as field accuracy.
- Release requirement for a validated safety claim: speaker-disjoint real holdout, false-trigger test over overnight household audio, distance/noise matrix and OEM device testing.
