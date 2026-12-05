"""Summarize TaskEngineTest.deterministicReplay CSVs without changing the raw samples."""

from __future__ import annotations

import argparse
from collections import Counter
import csv
from hashlib import sha256
import json
from math import ceil
from pathlib import Path
from statistics import median


def distribution(samples: list[int]) -> dict[str, float]:
    ordered = sorted(samples)
    return {
        "n": len(ordered),
        "p50_ns": median(ordered),
        "p95_ns": ordered[ceil(.95 * len(ordered)) - 1],
        "max_ns": ordered[-1],
    }


def read_rows(path: Path) -> list[dict[str, str]]:
    with path.open(encoding="utf-8", newline="") as source:
        return list(csv.DictReader(source))


def summarize(raw: Path, revision: str, platform: str) -> dict:
    transitions_path = raw / "transitions.csv"
    construction_path = raw / "construction.csv"
    transitions = read_rows(transitions_path)
    construction = read_rows(construction_path)
    reports: dict = {}
    for family in ("PACK-A", "SORT-B"):
        rows = [row for row in transitions if row["family"] == family]
        by_scenario: dict = {}
        for name in sorted({row["scenario"] for row in rows}):
            traces: dict[str, list] = {}
            for row in rows:
                if row["scenario"] == name:
                    traces.setdefault(row["repetition"], []).append(
                        tuple(row[column] for column in ("ordinal", "event", "accepted", "state", "failure", "verified"))
                    )
            exemplar = next(iter(traces.values()))
            assert all(trace == exemplar for trace in traces.values()), (family, name)
            legal = sum(event[2] == "true" for event in exemplar)
            by_scenario[name] = {
                "repetitions": len(traces),
                "legal_events_per_repetition": legal,
                "rejected_events_per_repetition": len(exemplar) - legal,
                "final_state": exemplar[-1][3],
                "final_failure": exemplar[-1][4],
                "committed_placements_at_end": int(exemplar[-1][5]),
            }
        samples = [int(row["elapsed_ns"]) for row in rows]
        event_results = Counter(row["accepted"] for row in rows)
        reports[family] = {
            "traces": sum(report["repetitions"] for report in by_scenario.values()),
            "legal_events": event_results["true"],
            "rejected_events": event_results["false"],
            "state_changing_events": sum(
                previous[0] != current[0] and current[1]
                for name in by_scenario
                for repetition in range(by_scenario[name]["repetitions"])
                for previous, current in _state_edges(rows, name, repetition)
            ),
            "all_event_calls": distribution(samples),
            "legal_event_calls": distribution([int(row["elapsed_ns"]) for row in rows if row["accepted"] == "true"]),
            "evaluate_event_calls": distribution([int(row["elapsed_ns"]) for row in rows if row["event"] == "Evaluate"]),
            "graph_compilation": distribution([int(row["construction_ns"]) for row in construction if row["family"] == family]),
            "scenarios": by_scenario,
        }
    return {
        "workstream": "TSK-001",
        "implementation_revision": revision,
        "platform": platform,
        "command": "Set BESIDE_TASK_REPLAY to an output directory; gradlew :core:test --tests com.beside.core.TaskEngineTest.deterministicReplay --rerun-tasks",
        "policy": {"physical": 12, "per_placement": 2, "acquisition_requests": 24, "verification": 12,
                   "recovery": 6, "delivery_query": 3, "audit": 3, "session_ticks": 10000, "phase_ticks": 120,
                   "exhaustion_scenario_physical": 0},
        "denominators": {
            "legal": "accepted event calls, including typed failure and recovery transitions",
            "rejected": "rejected event calls, including illegal order, delayed and duplicate inputs",
            "state_changing": "accepted call with distinct pre/post FSM state; excludes the out-of-band cancellation fence",
            "evaluate": "TaskEvent.Evaluate calls including precondition analysis and decision bookkeeping",
            "compile": "TaskCompiler.compile once per success replay, after validated goal setup",
            "replay": "deterministic state/failure/placement traces excluding host timing",
        },
        "raw_sha256": {path.name: sha256(path.read_bytes()).hexdigest() for path in (transitions_path, construction_path)},
        "families": reports,
        "limitations": "Prescribed world snapshots and authorized test fixtures. Host JVM elapsed times only, with startup and warmup mixed. No physical outcome, calibration, handset performance, or memory measurements.",
    }


def _state_edges(rows: list[dict], scenario: str, repetition: int):
    trace = [("EVIDENCE_ACQUISITION", True)] + [
        (row["state"], row["accepted"] == "true")
        for row in rows if row["scenario"] == scenario and int(row["repetition"]) == repetition
    ]
    return zip(trace, trace[1:])


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("raw", type=Path)
    parser.add_argument("--revision", required=True)
    parser.add_argument("--platform", required=True)
    args = parser.parse_args()
    print(json.dumps(summarize(args.raw, args.revision, args.platform), indent=2))


if __name__ == "__main__":
    main()
