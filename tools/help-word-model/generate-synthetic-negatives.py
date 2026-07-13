import argparse
import math
import random
import struct
import wave
from pathlib import Path


SAMPLE_RATE = 16000
CLIP_SAMPLES = SAMPLE_RATE


def write_wav(path, samples):
    path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(path), "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(2)
        handle.setframerate(SAMPLE_RATE)
        frames = bytearray()
        for value in samples:
            value = max(-1.0, min(1.0, value))
            frames.extend(struct.pack("<h", int(value * 32767)))
        handle.writeframes(bytes(frames))


def noise(rng, level):
    return [rng.uniform(-level, level) for _ in range(CLIP_SAMPLES)]


def silence(rng):
    return [rng.uniform(-0.0015, 0.0015) for _ in range(CLIP_SAMPLES)]


def music_like(rng):
    base = rng.choice([196.0, 220.0, 247.0, 261.63, 293.66, 329.63])
    freqs = [base, base * 1.25, base * 1.5]
    samples = []
    for index in range(CLIP_SAMPLES):
        t = index / SAMPLE_RATE
        beat = 0.45 + 0.45 * math.sin(2 * math.pi * rng.choice([2.0, 3.0, 4.0]) * t)
        value = sum(math.sin(2 * math.pi * freq * t) for freq in freqs) / len(freqs)
        value += 0.15 * math.sin(2 * math.pi * base * 2.0 * t)
        samples.append(value * beat * rng.uniform(0.08, 0.18))
    return samples


def shout_like(rng):
    samples = []
    freq = rng.uniform(140.0, 380.0)
    for index in range(CLIP_SAMPLES):
        t = index / SAMPLE_RATE
        envelope = min(1.0, index / 1600.0, (CLIP_SAMPLES - index) / 1600.0)
        value = math.sin(2 * math.pi * freq * t)
        value += 0.35 * math.sin(2 * math.pi * freq * 2.0 * t)
        value += rng.uniform(-0.08, 0.08)
        samples.append(value * envelope * rng.uniform(0.12, 0.28))
    return samples


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out-dir", default="build/help-word-data/negative")
    parser.add_argument("--count", type=int, default=80)
    args = parser.parse_args()

    out_dir = Path(args.out_dir)
    rng = random.Random(42)
    for i in range(args.count):
        write_wav(out_dir / "noise" / f"noise_{i:04d}.wav", noise(rng, rng.uniform(0.01, 0.12)))
        write_wav(out_dir / "silence" / f"silence_{i:04d}.wav", silence(rng))
        write_wav(out_dir / "music" / f"music_{i:04d}.wav", music_like(rng))
        write_wav(out_dir / "normal_speech" / f"shout_{i:04d}.wav", shout_like(rng))
    print(f"Generated synthetic negatives under {out_dir}")


if __name__ == "__main__":
    main()
