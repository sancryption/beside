"""Summarize matched synthetic PRO-001 traces and identify exact local source bytes."""

import argparse
import csv
import hashlib
import json
import math
import platform
import subprocess
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LIMIT_NS = 300_000_000
CANDIDATE = {"ASK", "SPEAK", "EARCON"}
TIMINGS = ("evaluation_ns", "dependency_ns", "repetition_ns", "model_event_ns", "wall_event_ns")


def rows(path):
    with path.open(encoding="utf-8-sig", newline="") as handle:
        return list(csv.DictReader(handle))


def summary(samples):
    samples = sorted(samples)
    return {
        "n": len(samples),
        "p50_ns": samples[math.ceil(len(samples) * 0.5) - 1],
        "p95_ns": samples[math.ceil(len(samples) * 0.95) - 1],
        "max_ns": max(samples),
        "exceeding_300_ms": sum(sample > LIMIT_NS for sample in samples),
    }


def ratio(numerator, denominator):
    return numerator / denominator if denominator else None


def metrics(trace, truth, variant):
    outcomes = Counter()
    modalities = Counter()
    for item in trace:
        oracle = truth[item["fixture"], item["input"]]
        modality = item[variant] if variant != "reactive" else "SILENT"
        sent = modality in CANDIDATE
        opportunity = oracle["expected"] in CANDIDATE
        appropriate = opportunity and modality == oracle["expected"]
        outcomes["opportunities"] += opportunity
        outcomes["candidates"] += sent
        outcomes["appropriate"] += appropriate
        outcomes["missed"] += opportunity and not appropriate
        outcomes["unnecessary"] += sent and not appropriate
        outcomes["appropriate_silence"] += oracle["expected"] == modality == "SILENT"
        outcomes["appropriate_abstentions"] += oracle["expected"] == modality == "ABSTAIN"
        outcomes["incorrect_physical_assertions"] += modality == "SPEAK" and oracle["positive_assertion_valid"] != "true"
        outcomes["duplicate_interventions"] += sent and oracle["duplicate"] == "true"
        modalities[modality] += 1
    return {
        **outcomes,
        "precision": ratio(outcomes["appropriate"], outcomes["candidates"]),
        "recall": ratio(outcomes["appropriate"], outcomes["opportunities"]),
        "modalities": dict(modalities),
    }


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def source_hashes():
    source = [
        "core", "apps/android/src/main/kotlin/com/beside/android/camera",
        "gradle/libs.versions.toml", "settings.gradle.kts", "gradle.properties",
        "gradle/wrapper/gradle-wrapper.properties",
    ]
    listing = subprocess.check_output(
        ["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard", "--", *source], cwd=ROOT,
    ).decode().split("\0")
    return {name: digest(ROOT / name) for name in sorted(set(filter(None, listing)))}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("run", type=Path)
    parser.add_argument("--frozen-source", type=Path)
    args = parser.parse_args()
    run = args.run.resolve()
    expected = rows(Path(__file__).with_name("expected.csv"))
    files = ("events.csv", "bursts.csv", "session.csv", "rates.csv", "state.csv")
    trace, bursts, session, rates, state = (rows(run / name) for name in files)
    truth = {(item["fixture"], item["input"]): item for item in expected}
    seen = Counter((item["fixture"], item["input"]) for item in trace)
    assert set(seen) == set(truth) and set(seen.values()) == {60}
    fingerprints = {
        tuple((item["fixture"], item["input"], item["policy_modality"], item["reason"], item["authorization"])
              for item in trace if item["repetition"] == str(n))
        for n in range(60)
    }
    rates_by_target = {hz: [sample for sample in rates if sample["offered_hz"] == hz]
                       for hz in ("25", "100", "400")}
    states = ("0", "8", "24", "48", "64")
    report = {
        "base_commit": subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
        "platform": platform.platform(),
        "source_sha256": (json.loads(args.frozen_source.read_text(encoding="utf-8"))
                          if args.frozen_source else source_hashes()),
        "oracle_sha256": digest(Path(__file__).with_name("expected.csv")),
        "collector_sha256": digest(Path(__file__)),
        "raw_sha256": {name: digest(run / name) for name in files},
        "policy_configuration": {
            "reference": "pro-fixture-rules-v1", "clock": "fixture-camera",
            "freshness": "synthetic-current-v1", "cooldown_model_ns": 10,
            "candidate_lifetime_model_ns": 45, "candidate_budget": 30, "cause_capacity": 30,
            "max_batch": 8, "dependency_nodes": 256, "dependency_depth": 32,
            "state_stress_candidate_budget": 70, "state_stress_cause_capacity": 64,
        },
        "scenario_count": len({item["fixture"] for item in expected}),
        "annotated_fixture_inputs": len(expected),
        "candidate_level_evaluations": len(trace),
        "policy_calls": sum(bool(item["evaluation_ns"]) for item in trace),
        "repetitions": 60,
        "deterministic_traces": len(fingerprints) == 1,
        "variants": {variant: metrics(trace, truth, variant)
                     for variant in ("reactive", "naive", "policy_modality")},
        "suppression_by_reason": Counter(item["reason"] for item in trace),
        "matched_trace_authorization": Counter(item["authorization"] for item in trace),
        "session_gate_dispositions": Counter(item["disposition"] for item in session),
        "matching_policy_mismatches": [
            {"fixture": item["fixture"], "input": item["input"], "first_observed": item["policy_modality"]}
            for item in trace if item["repetition"] == "0" and
            item["policy_modality"] != truth[item["fixture"], item["input"]]["expected"]
        ],
        "policy_timing": {key: summary(int(item[key]) for item in trace if item[key]) for key in TIMINGS},
        "batch_profile": {
            offered: {key: summary(int(item[key]) for item in bursts if item["offered"] == offered)
                      for key in ("policy_evaluation_ns", "dependency_ns", "repetition_ns", "wall_event_ns")}
            for offered in ("1", "4", "8", "16")
        },
        "burst_reasons": Counter((item["offered"] + "/" + item["reason"]) for item in bursts),
        "session_boundary_timing": {key: summary(int(item[key]) for item in session)
                                    for key in ("wall_event_ns", "policy_evaluation_ns", "dependency_ns", "repetition_ns")},
        "rate_profile": {
            hz: {
                "actual_hz": (len(group) - 1) * 1e9 /
                (int(group[-1]["arrival_wall_ns"]) - int(group[0]["arrival_wall_ns"])),
                "timing": {key: summary(int(item[key]) for item in group)
                           for key in ("wall_event_ns", "evaluation_ns")},
                "decisions": Counter(item["reason"] for item in group),
            }
            for hz, group in rates_by_target.items()
        },
        "state_profile": {
            retained: {
                "timing": {key: summary(int(item[key]) for item in state if item["stored_episodes"] == retained)
                           for key in ("wall_event_ns", "evaluation_ns", "repetition_ns")},
                "decisions": Counter(item["reason"] for item in state if item["stored_episodes"] == retained),
            }
            for retained in states
        },
        "boundary_exceedances": {
            filename: [item for item in values if item["wall_event_ns"] and int(item["wall_event_ns"]) > LIMIT_NS]
            for filename, values in zip(files, (trace, bursts, session, rates, state), strict=True)
        },
    }
    (run / "manifest.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(f"{report['candidate_level_evaluations']} input evaluations, {report['policy_calls']} policy calls")
    print(f"Deterministic traces: {report['deterministic_traces']}")
    print(json.dumps(report["variants"], indent=2))


if __name__ == "__main__":
    main()
