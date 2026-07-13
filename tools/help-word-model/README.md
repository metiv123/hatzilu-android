# Help Word Model

This folder contains the training scaffold for the local wake-word style model.

Targets:

- Hebrew: `הצילו`, `הצילו אותי`, and shouted/elongated variants.
- English: `help`, `help me`, `please help`.
- Negative classes: silence, music, noise, normal speech, TV/radio-like speech, and non-emergency shouting.

The model is still a bootstrap model. It must be tested on a real phone and with real voices before being trusted for real emergency activation.

## Recommended Workflow

1. Generate Hebrew/English positive samples with Edge neural voices:

   ```powershell
   python .\tools\help-word-model\generate-edge-hebrew-tts-samples.py --out-dir build\help-word-data --repeats 4
   ```

   This uses he-IL voices for Hebrew. The legacy Windows SAPI generator is still available, but it should not be the primary Hebrew source because English voices pronounce `hatzilu` poorly.

2. Generate negative samples:

   ```powershell
   .\tools\help-word-model\generate-negative-tts-samples.ps1
   python .\tools\help-word-model\generate-synthetic-negatives.py
   ```

3. Install training dependencies in the local Python environment:

   ```powershell
   python -m pip install tensorflow numpy edge-tts miniaudio
   ```

4. Train and export a TFLite model:

   ```powershell
   python .\tools\help-word-model\train_help_word_model.py --data-dir build\help-word-data --out-dir build\help-word-model --epochs 25 --augmentations 18 --patience 5
   ```

5. Evaluate:

   ```powershell
   python .\tools\help-word-model\evaluate_help_word_model.py --data-dir build\help-word-data --model build\help-word-model\help_word_model.tflite --labels build\help-word-model\help_word_labels.txt --out-dir diagnostics\help-word-eval-edge-hebrew
   ```

6. Build the APK. `tools/build-patch-apk.ps1` copies the exported model assets automatically when they exist:

   ```powershell
   .\tools\build-patch-apk.ps1
   ```

## Current Local Evaluation

- Samples: 484
- Accuracy: 0.992
- Trigger precision: 1.000
- Trigger recall: 0.967
- Trigger TP/FP/TN/FN: 89/0/392/3

These numbers are for synthetic data only. They are useful for pipeline sanity, not final real-world accuracy.

## Real-World Data Still Needed

Add real clips, when available, under:

- `build\help-word-data\positive_real\help_he`
- `build\help-word-data\positive_real\help_en`
- `build\help-word-data\negative\normal_speech`
- `build\help-word-data\negative\music`
- `build\help-word-data\negative\noise`
- `build\help-word-data\negative\silence`

The app logs model candidates through `MatzukaVoiceGate` and `MatzukaDiag`; use those logs to decide whether failures are model failures or Android microphone policy failures.
