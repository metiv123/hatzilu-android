import argparse
import asyncio
import csv
import random
import struct
import tempfile
import wave
from pathlib import Path

import edge_tts
import miniaudio
import numpy as np


SAMPLE_RATE = 16000
CLIP_SAMPLES = SAMPLE_RATE
HEBREW_VOICES = ["he-IL-HilaNeural", "he-IL-AvriNeural"]
ENGLISH_VOICES = ["en-US-EmmaNeural", "en-US-GuyNeural", "en-US-AriaNeural"]


def write_wav(path, samples):
    path.parent.mkdir(parents=True, exist_ok=True)
    samples = np.asarray(samples, dtype=np.float32)
    if samples.size < CLIP_SAMPLES:
        samples = np.pad(samples, (0, CLIP_SAMPLES - samples.size))
    samples = samples[:CLIP_SAMPLES]
    samples = np.clip(samples, -1.0, 1.0)
    with wave.open(str(path), "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(2)
        handle.setframerate(SAMPLE_RATE)
        frames = bytearray()
        for value in samples:
            frames.extend(struct.pack("<h", int(float(value) * 32767)))
        handle.writeframes(bytes(frames))


def center_or_random_crop(samples, rng, label):
    samples = np.asarray(samples, dtype=np.float32)
    if samples.size <= CLIP_SAMPLES:
        pad_left = rng.randint(0, max(0, CLIP_SAMPLES - samples.size))
        pad_right = CLIP_SAMPLES - samples.size - pad_left
        return np.pad(samples, (pad_left, pad_right))
    if label == "help_he":
        start = rng.randint(0, min(samples.size - CLIP_SAMPLES, SAMPLE_RATE // 3))
    else:
        start = rng.randint(0, samples.size - CLIP_SAMPLES)
    return samples[start:start + CLIP_SAMPLES]


def augment(samples, rng, np_rng):
    samples = np.asarray(samples, dtype=np.float32)
    gain = rng.uniform(0.75, 1.25)
    noise = np_rng.normal(0.0, rng.uniform(0.0, 0.006), size=samples.shape).astype(np.float32)
    return np.clip(samples * gain + noise, -1.0, 1.0)


def decode_mp3(path):
    decoded = miniaudio.decode_file(
        str(path),
        output_format=miniaudio.SampleFormat.SIGNED16,
        nchannels=1,
        sample_rate=SAMPLE_RATE,
    )
    audio = np.frombuffer(decoded.samples, dtype=np.int16).astype(np.float32) / 32768.0
    return audio


async def synthesize(text, voice, rate, pitch, volume, out_file):
    communicate = edge_tts.Communicate(text, voice, rate=rate, pitch=pitch, volume=volume)
    await communicate.save(str(out_file))


def he(text):
    return text


def phrase_rows():
    return [
        ("help_he", he("\u05d4\u05e6\u05d9\u05dc\u05d5")),
        ("help_he", he("\u05d4\u05e6\u05d9\u05dc\u05d5\u05d5")),
        ("help_he", he("\u05d4\u05e6\u05d9\u05dc\u05d5\u05d5\u05d5")),
        ("help_he", he("\u05d4\u05b7\u05e6\u05b4\u05bc\u05d9\u05dc\u05d5\u05bc")),
        ("help_he", he("\u05d4\u05e6\u05d9\u05dc\u05d5 \u05d0\u05d5\u05ea\u05d9")),
        ("help_he", he("\u05d1\u05d1\u05e7\u05e9\u05d4 \u05d4\u05e6\u05d9\u05dc\u05d5")),
        ("help_he", he("\u05e9\u05de\u05d9\u05e9\u05d4\u05d5 \u05d9\u05e6\u05d9\u05dc \u05d0\u05d5\u05ea\u05d9")),
        ("help_en", "help"),
        ("help_en", "help me"),
        ("help_en", "please help"),
    ]
    return [
        ("help_he", he("הצילו")),
        ("help_he", he("הצילוו")),
        ("help_he", he("הצילווו")),
        ("help_he", he("הַצִּילוּ")),
        ("help_he", he("הצילו אותי")),
        ("help_he", he("בבקשה הצילו")),
        ("help_he", he("שמישהו יציל אותי")),
        ("help_en", "help"),
        ("help_en", "help me"),
        ("help_en", "please help"),
    ]


def prosody_grid(repeats):
    rates = ["-18%", "-10%", "-4%", "+0%", "+6%", "+12%", "+18%"]
    pitches = ["-8Hz", "-4Hz", "+0Hz", "+4Hz", "+8Hz", "+14Hz"]
    volumes = ["-8%", "+0%", "+6%", "+12%"]
    for index in range(repeats):
        yield rates[index % len(rates)], pitches[(index * 2) % len(pitches)], volumes[(index * 3) % len(volumes)]


async def main_async(args):
    rng = random.Random(args.seed)
    np_rng = np.random.default_rng(args.seed)
    out_dir = Path(args.out_dir)
    positive_dir = out_dir / "positive"
    manifest = out_dir / "positive_manifest.csv"
    positive_dir.mkdir(parents=True, exist_ok=True)
    out_dir.mkdir(parents=True, exist_ok=True)

    rows = []
    tmp_root = Path(tempfile.mkdtemp(prefix="matzuka-edge-tts-"))
    index = 0
    try:
        for label, text in phrase_rows():
            voices = HEBREW_VOICES if label == "help_he" else ENGLISH_VOICES
            for voice in voices:
                for rate, pitch, volume in prosody_grid(args.repeats):
                    index += 1
                    mp3_path = tmp_root / f"sample_{index:04d}.mp3"
                    wav_path = positive_dir / f"{label}_edge_he_{index:04d}.wav"
                    await synthesize(text, voice, rate, pitch, volume, mp3_path)
                    decoded = decode_mp3(mp3_path)
                    cropped = center_or_random_crop(decoded, rng, label)
                    write_wav(wav_path, augment(cropped, rng, np_rng))
                    rows.append({
                        "path": str(wav_path),
                        "label": label,
                        "text": text,
                        "speech_text": text,
                        "voice": voice,
                        "language": voice.split("-")[0] + "-" + voice.split("-")[1],
                        "rate": rate,
                        "volume": volume,
                        "pitch": pitch,
                    })
    finally:
        for path in tmp_root.glob("*"):
            try:
                path.unlink()
            except OSError:
                pass
        try:
            tmp_root.rmdir()
        except OSError:
            pass

    with manifest.open("w", encoding="utf-8-sig", newline="") as handle:
        writer = csv.DictWriter(
            handle,
            fieldnames=["path", "label", "text", "speech_text", "voice", "language", "rate", "volume", "pitch"],
        )
        writer.writeheader()
        writer.writerows(rows)
    print(f"Generated {len(rows)} Edge neural TTS samples under {positive_dir}")
    print(f"Manifest: {manifest}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out-dir", default="build/help-word-data")
    parser.add_argument("--repeats", type=int, default=5)
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()
    asyncio.run(main_async(args))


if __name__ == "__main__":
    main()
