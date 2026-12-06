"""Summarize AUD-001 host replay, keeping PCM and playback measurements distinct."""

import argparse
import csv
import json
import math
import re
from pathlib import Path


def describe(values):
    data = sorted(values)
    if not data:
        return {"n": 0}
    return {
        "n": len(data),
        "p50": data[math.ceil(len(data) * 0.50) - 1],
        "p95": data[math.ceil(len(data) * 0.95) - 1],
        "max": data[-1],
    }


def words(value):
    return re.findall(r"[a-z0-9']+", value.lower())


def errors(reference, transcript):
    previous = list(range(len(transcript) + 1))
    for i, expected in enumerate(reference, 1):
        current = [i]
        for j, observed in enumerate(transcript, 1):
            current.append(min(current[-1] + 1, previous[j] + 1, previous[j - 1] + (expected != observed)))
        previous = current
    return previous[-1]


def read_results(path):
    lines = path.read_text(encoding="utf-8-sig").splitlines()
    name, value = lines[0].split("\t")
    return {name: int(value)}, list(csv.DictReader(lines[1:], delimiter="\t"))


def summarize_asr(path, labels):
    head, rows = read_results(path)
    references = 0
    word_errors = 0
    commands = 0
    correct_commands = 0
    mismatches = []
    false_control = []
    controls = {"STOP", "PAUSE", "RESUME", "CANCEL", "PACK", "SORT", "HELP", "REPEAT"}
    for row in rows:
        label = labels[Path(row["fixture"]).stem]
        reference = words(label["reference"])
        if reference:
            references += len(reference)
            word_errors += errors(reference, words(row["transcript"]))
        expected = label["expected"]
        actual = row["command"]
        if expected in controls:
            commands += 1
            correct_commands += expected == actual
        if actual != expected:
            mismatches.append({"fixture": row["fixture"], "expected": expected, "actual": actual,
                               "transcript": row["transcript"]})
            if actual in controls:
                false_control.append(row["fixture"])
    columns = ["decode_ms", "first_partial_ms", "first_partial_audio_ms", "endpoint_audio_ms"]
    measurements = {key: describe([int(row[key]) for row in rows if int(row[key]) >= 0]) for key in columns}
    rtf = [round(int(row["decode_ms"]) / int(row["processed_audio_ms"]), 5) for row in rows]
    return dict(head, fixtures=len(rows), references=references, word_errors=word_errors,
                word_error_rate=word_errors / references, exact_commands=correct_commands,
                command_opportunities=commands, misses=commands - correct_commands, false_controls=false_control,
                mismatches=mismatches, elapsed_and_fixture_clock_ms=measurements, decode_rtf=describe(rtf))


def summarize_tts(path):
    head, all_rows = read_results(path)
    rows = [row for row in all_rows if row["message"] != "callback_abort"]
    metrics = {key: describe([float(row[key]) for row in rows]) for key in
               ["first_pcm_ms", "total_ms", "pcm_ms", "rtf"]}
    cancel = next((row for row in all_rows if row["message"] == "callback_abort"), None)
    cancellation = None if cancel is None else {
        "callback_count": int(cancel["repeat"]),
        "wall_ms_including_synthesis": int(cancel["first_pcm_ms"]),
        "native_result_frames": int(cancel["total_ms"]),
    }
    return dict(head, utterances=len(rows), synthesis_metrics=metrics,
                first_pcm_above_7000_ms=sum(int(row["first_pcm_ms"]) >= 7000 for row in rows),
                callback_frame_count_mismatches=[row["message"] for row in rows
                                                if row.get("returned_frames") != row.get("callback_frames")],
                callback_abort=cancellation)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("kind", choices=["asr", "tts"])
    parser.add_argument("raw", type=Path)
    args = parser.parse_args()
    if args.kind == "asr":
        with (Path(__file__).parent / "fixtures-labels.csv").open(encoding="utf-8-sig", newline="") as file:
            labels = {row["id"]: row for row in csv.DictReader(file)}
        result = summarize_asr(args.raw, labels)
    else:
        result = summarize_tts(args.raw)
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
