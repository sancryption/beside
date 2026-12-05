"""Collect stable-source SCH-001 JVM replay samples; never infer real device performance."""
import argparse
import csv
import hashlib
import json
from pathlib import Path
import subprocess
import math

ROOT = Path(__file__).resolve().parents[1]


def collect(revision, output):
    paths = sorted([*ROOT.glob("core/scheduler/src/main/kotlin/**/*.kt"),
                    ROOT / "core/src/test/kotlin/com/beside/core/PerceptionSchedulerTest.kt"])
    hashes = {}
    for path in paths:
        rel = path.relative_to(ROOT).as_posix()
        committed = subprocess.check_output(["git", "show", f"{revision}:{rel}"], cwd=ROOT)
        actual = path.read_bytes().replace(b"\r\n", b"\n")
        if committed.replace(b"\r\n", b"\n") != actual:
            raise ValueError(f"Source mismatch: {rel}")
        hashes[rel] = hashlib.sha256(actual).hexdigest()
    sample_path = ROOT / "core/build/scheduler-experiment.tsv"
    rows = list(csv.DictReader(sample_path.read_text().splitlines(), delimiter="\t"))
    numeric = ["tick", "executed", "necessary", "missed", "unresolved", "success", "consumed",
               "cancelled", "expired", "evidence_records", "latency_ns", "heap_used_bytes"]
    for row in rows:
        for key in numeric:
            row[key] = int(row[key])
    summaries = {}
    for policy in ("fixed-cadence", "selective"):
        samples = [r for r in rows if r["policy"] == policy]
        latency = sorted(r["latency_ns"] for r in samples)
        tails = [r for r in samples if r["tick"] == 19]
        summaries[policy] = {
            **{key: sum(r[key] for r in samples) for key in
               ("executed", "necessary", "missed", "unresolved", "success")},
            "suppressed_sufficient": sum(r["blocker"] == "SUFFICIENT" for r in samples),
            "eligible_candidates": sum(r["blocker"] == "null" for r in samples),
            "requests": {op: sum(r["executed"] for r in samples if r["operation"] == op)
                         for op in ("DETECT", "OCR_ROI", "TRACK", "SPATIAL")},
            **{key: sum(r[key] for r in tails) for key in ("consumed", "cancelled", "expired", "evidence_records")},
            "latency_ns": {"p50": latency[math.ceil(len(latency)*.5)-1],
                           "p95": latency[math.ceil(len(latency)*.95)-1], "max": max(latency)},
            "heap_used_bytes_range": [min(r["heap_used_bytes"] for r in samples), max(r["heap_used_bytes"] for r in samples)],
        }
    base = summaries["fixed-cadence"]["executed"]
    payload = {"source_revision": revision, "source_sha256": hashes, "workload": "synthetic-scheduler-v1",
               "samples_sha256": hashlib.sha256(sample_path.read_bytes()).hexdigest(),
               "summary": summaries,
               "reduction_percent": 100*(base-summaries["selective"]["executed"])/base if base else None,
               "limitations": "Matched prescribed world inputs, synthetic adapter outputs. No physical task, native inference, energy or device claim. Heap is process-wide; no warmup exclusion.",
               "failures": ["Initial build lacked JAVA_HOME; existing toolchain loaded.",
                            "First 24-test scheduler run: four failures from fixture admission before producedElapsedNs; fixed admission time, subsequent 24 passed."],
               "raw_samples": rows}
    with output.open("x", encoding="utf-8") as stream:
        json.dump(payload, stream, indent=2)
        stream.write("\n")
    print(json.dumps({"summary": summaries, "reduction_percent": payload["reduction_percent"]}, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--source-revision", required=True)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    collect(args.source_revision, args.output)
