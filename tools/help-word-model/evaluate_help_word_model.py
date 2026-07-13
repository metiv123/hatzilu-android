import argparse
import csv
import datetime as dt
import json
import sys
import wave
from pathlib import Path

import numpy as np


SAMPLE_RATE = 16000
CLIP_SAMPLES = 16000
HELP_LABELS = {"help_he", "help_en"}


def require_tensorflow():
    try:
        import tensorflow as tf  # noqa: import-outside-toplevel
        return tf
    except Exception as exc:
        print("TensorFlow is required for TFLite evaluation.", file=sys.stderr)
        raise SystemExit(2) from exc


def read_labels(path):
    labels = [line.strip() for line in Path(path).read_text(encoding="utf-8-sig").splitlines()]
    labels = [label for label in labels if label]
    if not labels:
        raise SystemExit(f"No labels found in {path}")
    return labels


def console_safe(value):
    return str(value).encode(sys.stdout.encoding or "utf-8", errors="backslashreplace").decode(sys.stdout.encoding or "utf-8")


def read_wav(path):
    with wave.open(str(path), "rb") as handle:
        channels = handle.getnchannels()
        sample_width = handle.getsampwidth()
        sample_rate = handle.getframerate()
        frame_count = handle.getnframes()
        raw = handle.readframes(frame_count)

    if sample_width == 1:
        audio = (np.frombuffer(raw, dtype=np.uint8).astype(np.float32) - 128.0) / 128.0
    elif sample_width == 2:
        audio = np.frombuffer(raw, dtype="<i2").astype(np.float32) / 32768.0
    elif sample_width == 4:
        audio = np.frombuffer(raw, dtype="<i4").astype(np.float32) / 2147483648.0
    else:
        raise ValueError(f"Unsupported WAV sample width: {sample_width}")

    if channels > 1:
        audio = audio.reshape((-1, channels)).mean(axis=1)

    if sample_rate != SAMPLE_RATE:
        if audio.size == 0:
            return np.zeros((CLIP_SAMPLES,), dtype=np.float32)
        target_len = max(1, int(round(audio.size * SAMPLE_RATE / sample_rate)))
        source_x = np.linspace(0.0, 1.0, num=audio.size, endpoint=False)
        target_x = np.linspace(0.0, 1.0, num=target_len, endpoint=False)
        audio = np.interp(target_x, source_x, audio).astype(np.float32)

    audio = audio[:CLIP_SAMPLES]
    if audio.shape[0] < CLIP_SAMPLES:
        audio = np.pad(audio, (0, CLIP_SAMPLES - audio.shape[0]))
    return np.clip(audio, -1.0, 1.0).astype(np.float32)


def load_rows(data_dir):
    data_dir = Path(data_dir)
    rows = []
    manifest = data_dir / "positive_manifest.csv"
    if manifest.exists():
        with manifest.open("r", encoding="utf-8-sig", newline="") as handle:
            for row in csv.DictReader(handle):
                path = Path(row["path"])
                if not path.exists():
                    path = data_dir.parent.parent / row["path"]
                if path.exists():
                    rows.append((path, row["label"]))

    real_root = data_dir / "positive_real"
    for label in ["help_he", "help_en"]:
        label_dir = real_root / label
        if not label_dir.exists():
            continue
        for path in sorted(label_dir.rglob("*.wav")):
            rows.append((path, label))

    negative_root = data_dir / "negative"
    for label in ["normal_speech", "music", "noise", "silence"]:
        label_dir = negative_root / label
        if not label_dir.exists():
            continue
        for path in sorted(label_dir.rglob("*.wav")):
            rows.append((path, label))
    return rows


def model_expected_label(source_label, labels):
    if source_label in labels:
        return source_label
    if source_label not in HELP_LABELS and "negative" in labels:
        return "negative"
    return source_label


def predict(interpreter, input_index, output_index, labels, audio):
    interpreter.set_tensor(input_index, audio.reshape((1, CLIP_SAMPLES)))
    interpreter.invoke()
    scores = interpreter.get_tensor(output_index)[0]
    best_index = int(np.argmax(scores))
    return labels[best_index], float(scores[best_index]), scores


def ensure_out_dir(out_dir):
    if out_dir:
        path = Path(out_dir)
    else:
        stamp = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
        path = Path("diagnostics") / f"help-word-eval-{stamp}"
    path.mkdir(parents=True, exist_ok=True)
    return path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data-dir", default="build/help-word-data")
    parser.add_argument("--model", default="build/help-word-model/help_word_model.tflite")
    parser.add_argument("--labels", default="build/help-word-model/help_word_labels.txt")
    parser.add_argument("--threshold", type=float, default=0.80)
    parser.add_argument("--out-dir", default="")
    args = parser.parse_args()

    tf = require_tensorflow()
    labels = read_labels(args.labels)
    rows = load_rows(args.data_dir)
    if not rows:
        raise SystemExit(f"No WAV rows found under {args.data_dir}")

    model_content = Path(args.model).read_bytes()
    interpreter = tf.lite.Interpreter(model_content=model_content)
    interpreter.allocate_tensors()
    input_details = interpreter.get_input_details()[0]
    output_details = interpreter.get_output_details()[0]
    input_shape = input_details["shape"].tolist()
    output_shape = output_details["shape"].tolist()
    if input_shape != [1, CLIP_SAMPLES] or output_shape != [1, len(labels)]:
        raise SystemExit(f"Unexpected model shape: input={input_shape} output={output_shape}")

    confusion = {label: {predicted: 0 for predicted in labels} for label in labels}
    details = []
    correct = 0
    trigger_tp = 0
    trigger_fp = 0
    trigger_tn = 0
    trigger_fn = 0

    for path, expected in rows:
        expected_model = model_expected_label(expected, labels)
        try:
            audio = read_wav(path)
            predicted, score, scores = predict(
                interpreter,
                input_details["index"],
                output_details["index"],
                labels,
                audio,
            )
        except Exception as exc:
            details.append({
                "path": str(path),
                "expected": expected,
                "expected_model": expected_model,
                "predicted": "ERROR",
                "score": 0.0,
                "trigger": False,
                "error": str(exc),
            })
            continue

        if expected_model == predicted:
            correct += 1
        if expected_model in confusion and predicted in confusion[expected_model]:
            confusion[expected_model][predicted] += 1

        actual_help = expected in HELP_LABELS
        predicted_trigger = predicted in HELP_LABELS and score >= args.threshold
        if actual_help and predicted_trigger:
            trigger_tp += 1
        elif actual_help and not predicted_trigger:
            trigger_fn += 1
        elif not actual_help and predicted_trigger:
            trigger_fp += 1
        else:
            trigger_tn += 1

        details.append({
            "path": str(path),
            "expected": expected,
            "expected_model": expected_model,
            "predicted": predicted,
            "score": round(score, 6),
            "trigger": predicted_trigger,
            "scores": json.dumps({labels[i]: round(float(scores[i]), 6) for i in range(len(labels))}, ensure_ascii=False),
            "error": "",
        })

    total = len([row for row in details if row["predicted"] != "ERROR"])
    accuracy = correct / total if total else 0.0
    precision = trigger_tp / (trigger_tp + trigger_fp) if (trigger_tp + trigger_fp) else 0.0
    recall = trigger_tp / (trigger_tp + trigger_fn) if (trigger_tp + trigger_fn) else 0.0

    out_dir = ensure_out_dir(args.out_dir)
    csv_path = out_dir / "predictions.csv"
    with csv_path.open("w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=["path", "expected", "expected_model", "predicted", "score", "trigger", "scores", "error"])
        writer.writeheader()
        writer.writerows(details)

    report_path = out_dir / "report.md"
    with report_path.open("w", encoding="utf-8") as handle:
        handle.write("# Help Word Model Evaluation\n\n")
        handle.write(f"- Samples: {len(rows)}\n")
        handle.write(f"- Evaluated: {total}\n")
        handle.write(f"- Accuracy: {accuracy:.3f}\n")
        handle.write(f"- Trigger threshold: {args.threshold:.2f}\n")
        handle.write(f"- Trigger precision: {precision:.3f}\n")
        handle.write(f"- Trigger recall: {recall:.3f}\n")
        handle.write(f"- Trigger TP/FP/TN/FN: {trigger_tp}/{trigger_fp}/{trigger_tn}/{trigger_fn}\n")
        handle.write(f"- Input shape: {input_shape}\n")
        handle.write(f"- Output shape: {output_shape}\n\n")
        handle.write("## Confusion Matrix\n\n")
        handle.write("| expected | " + " | ".join(labels) + " |\n")
        handle.write("|" + "---|" * (len(labels) + 1) + "\n")
        for expected in labels:
            handle.write("| " + expected + " | " + " | ".join(str(confusion[expected][predicted]) for predicted in labels) + " |\n")
        handle.write(f"\nPredictions CSV: `{csv_path}`\n")

    print(f"Report: {console_safe(report_path)}")
    print(f"Accuracy: {accuracy:.3f}")
    print(f"Trigger precision: {precision:.3f}")
    print(f"Trigger recall: {recall:.3f}")


if __name__ == "__main__":
    main()
