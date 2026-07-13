import argparse
import csv
import os
import shutil
import sys
import tempfile
from pathlib import Path

import numpy as np


SAMPLE_RATE = 16000
CLIP_SECONDS = 1
CLIP_SAMPLES = SAMPLE_RATE * CLIP_SECONDS
LABELS = ["help_he", "help_en", "negative"]


def require_tensorflow():
    try:
        import tensorflow as tf  # noqa: import-outside-toplevel
        return tf
    except Exception as exc:
        print("TensorFlow is required for training.", file=sys.stderr)
        print("Install with: python -m pip install tensorflow numpy", file=sys.stderr)
        raise SystemExit(2) from exc


def load_manifest(data_dir):
    manifest = Path(data_dir) / "positive_manifest.csv"
    rows = []
    if not manifest.exists():
        raise SystemExit(f"Missing positive manifest: {manifest}. Run generate-tts-samples.ps1 first.")
    with manifest.open("r", encoding="utf-8-sig", newline="") as handle:
        reader = csv.DictReader(handle)
        for row in reader:
            path = Path(row["path"])
            if path.exists() and row["label"] in LABELS:
                rows.append((path, row["label"]))
    real_root = Path(data_dir) / "positive_real"
    for label in ["help_he", "help_en"]:
        class_dir = real_root / label
        if class_dir.exists():
            for path in class_dir.rglob("*.wav"):
                rows.append((path, label))
    if not rows:
        raise SystemExit("No usable positive samples found.")
    return rows


def load_negative_rows(data_dir):
    negative_dir = Path(data_dir) / "negative"
    rows = []
    if not negative_dir.exists():
        return rows
    for label in ["normal_speech", "music", "noise", "silence"]:
        class_dir = negative_dir / label
        if not class_dir.exists():
            continue
        for path in class_dir.rglob("*.wav"):
            rows.append((path, "negative"))
    return rows


def decode_wav(tf, path):
    audio_binary = tf.io.read_file(str(path))
    audio, sample_rate = tf.audio.decode_wav(audio_binary, desired_channels=1)
    audio = tf.squeeze(audio, axis=-1)
    sample_rate_value = int(sample_rate.numpy())
    if sample_rate_value != SAMPLE_RATE:
        audio_np = audio.numpy().astype(np.float32)
        if audio_np.size == 0:
            return np.zeros((CLIP_SAMPLES,), dtype=np.float32)
        target_len = max(1, int(round(audio_np.size * SAMPLE_RATE / sample_rate_value)))
        source_x = np.linspace(0.0, 1.0, num=audio_np.size, endpoint=False)
        target_x = np.linspace(0.0, 1.0, num=target_len, endpoint=False)
        audio_np = np.interp(target_x, source_x, audio_np).astype(np.float32)
    else:
        audio_np = audio.numpy().astype(np.float32)
    audio_np = audio_np[:CLIP_SAMPLES]
    if audio_np.shape[0] < CLIP_SAMPLES:
        audio_np = np.pad(audio_np, (0, CLIP_SAMPLES - audio_np.shape[0]))
    return audio_np.astype(np.float32)


def augment(audio, rng):
    gain = rng.uniform(0.45, 1.15)
    shift = rng.integers(-1600, 1600)
    noise = rng.normal(0.0, rng.uniform(0.0005, 0.018), size=audio.shape).astype(np.float32)
    mixed = np.roll(audio, shift) * gain + noise
    return np.clip(mixed, -1.0, 1.0).astype(np.float32)


def make_noise(rng):
    noise = rng.normal(0.0, rng.uniform(0.01, 0.09), size=(CLIP_SAMPLES,)).astype(np.float32)
    if rng.random() < 0.5:
        tone = np.sin(np.linspace(0, rng.uniform(40, 900) * np.pi, CLIP_SAMPLES)).astype(np.float32)
        noise += tone * rng.uniform(0.01, 0.08)
    return np.clip(noise, -1.0, 1.0)


def make_silence(rng):
    return rng.normal(0.0, 0.0015, size=(CLIP_SAMPLES,)).astype(np.float32)


def build_model(tf):
    inputs = tf.keras.Input(shape=(CLIP_SAMPLES,), name="audio")
    x = tf.keras.layers.Reshape((CLIP_SAMPLES, 1), name="waveform")(inputs)
    x = tf.keras.layers.Conv1D(16, 80, strides=4, activation="relu", padding="same")(x)
    x = tf.keras.layers.MaxPool1D(pool_size=4)(x)
    x = tf.keras.layers.SeparableConv1D(24, 9, activation="relu", padding="same")(x)
    x = tf.keras.layers.MaxPool1D(pool_size=4)(x)
    x = tf.keras.layers.SeparableConv1D(32, 9, activation="relu", padding="same")(x)
    x = tf.keras.layers.GlobalAveragePooling1D()(x)
    x = tf.keras.layers.Dropout(0.2)(x)
    x = tf.keras.layers.Dense(48, activation="relu")(x)
    outputs = tf.keras.layers.Dense(len(LABELS), activation="softmax", name="classes")(x)
    model = tf.keras.Model(inputs, outputs)
    model.compile(
        optimizer=tf.keras.optimizers.Adam(learning_rate=0.001),
        loss="sparse_categorical_crossentropy",
        metrics=["accuracy"],
    )
    return model


def ascii_work_dir(name):
    root = os.environ.get("MATZUKA_TOOLS_HOME")
    if root:
        base = Path(root)
    else:
        local_app_data = os.environ.get("LOCALAPPDATA")
        base = Path(local_app_data) / "MatzukaEmergencyTools" if local_app_data else Path(tempfile.gettempdir()) / "MatzukaEmergencyTools"
    path = base / "work" / name
    path.parent.mkdir(parents=True, exist_ok=True)
    return path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data-dir", default="build/help-word-data")
    parser.add_argument("--out-dir", default="build/help-word-model")
    parser.add_argument("--epochs", type=int, default=20)
    parser.add_argument("--augmentations", type=int, default=20)
    parser.add_argument("--patience", type=int, default=3)
    parser.add_argument("--no-class-weight", action="store_true")
    args = parser.parse_args()

    tf = require_tensorflow()
    rng = np.random.default_rng(42)
    rows = load_manifest(args.data_dir)
    negative_rows = load_negative_rows(args.data_dir)

    # Split source clips before augmentation. Splitting augmented copies of the
    # same source between train and validation leaks the source recording and
    # produces misleading metrics.
    all_rows = list(rows) + list(negative_rows)
    source_order = rng.permutation(len(all_rows))
    source_split = int(len(all_rows) * 0.85)
    train_rows = [all_rows[index] for index in source_order[:source_split]]
    val_rows = [all_rows[index] for index in source_order[source_split:]]

    def expand(source_rows, augmentation_count):
        out_x = []
        out_y = []
        for path, label in source_rows:
            try:
                base = decode_wav(tf, path)
            except Exception as exc:
                print(f"Skipping {path}: {exc}", file=sys.stderr)
                continue
            for _ in range(max(1, augmentation_count)):
                out_x.append(augment(base, rng))
                out_y.append(LABELS.index(label))
        return out_x, out_y

    train_xs, train_ys = expand(train_rows, args.augmentations)
    val_xs, val_ys = expand(val_rows, 1)

    xs = list(train_xs)
    ys = list(train_ys)
    positive_count = len(xs)
    for _ in range(max(positive_count // 2, 80)):
        xs.append(make_noise(rng))
        ys.append(LABELS.index("negative"))
        xs.append(make_silence(rng))
        ys.append(LABELS.index("negative"))

    x_train = np.stack(xs).astype(np.float32)
    y_train = np.array(ys, dtype=np.int64)
    x_val = np.stack(val_xs).astype(np.float32)
    y_val = np.array(val_ys, dtype=np.int64)

    model = build_model(tf)
    class_weight = None
    if not args.no_class_weight:
        counts = np.bincount(y_train, minlength=len(LABELS)).astype(np.float32)
        total = float(np.sum(counts))
        class_weight = {
            index: total / (len(LABELS) * max(float(count), 1.0))
            for index, count in enumerate(counts)
        }
        print("Class weights:", {LABELS[index]: round(class_weight[index], 3) for index in range(len(LABELS))})
    callbacks = []
    if args.patience > 0:
        callbacks.append(tf.keras.callbacks.EarlyStopping(
            monitor="val_loss",
            patience=args.patience,
            restore_best_weights=True,
        ))
    model.fit(
        x_train,
        y_train,
        validation_data=(x_val, y_val),
        epochs=args.epochs,
        batch_size=32,
        callbacks=callbacks,
        class_weight=class_weight,
        verbose=2,
    )

    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    saved_model_dir = ascii_work_dir(f"help-word-saved-model-{os.getpid()}")
    if saved_model_dir.exists():
        shutil.rmtree(saved_model_dir)
    try:
        model.export(str(saved_model_dir))
        converter = tf.lite.TFLiteConverter.from_saved_model(str(saved_model_dir))
        converter.optimizations = [tf.lite.Optimize.DEFAULT]
        tflite_model = converter.convert()
    finally:
        if saved_model_dir.exists():
            shutil.rmtree(saved_model_dir, ignore_errors=True)
    (out_dir / "help_word_model.tflite").write_bytes(tflite_model)
    (out_dir / "help_word_labels.txt").write_text("\n".join(LABELS) + "\n", encoding="utf-8")
    print(f"Exported {out_dir / 'help_word_model.tflite'}")
    print(f"Exported {out_dir / 'help_word_labels.txt'}")


if __name__ == "__main__":
    main()
