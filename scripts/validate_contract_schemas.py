"""Validate ARC-001 specification shapes only; does not implement domain contracts."""
from __future__ import annotations

from collections import defaultdict
import hashlib
from importlib.metadata import version
import json
from pathlib import Path
import sys

from jsonschema import Draft202012Validator, FormatChecker

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / "docs" / "architecture" / "schemas"


def load(path: Path) -> dict:
    def reject_constant(value: str) -> None:
        raise ValueError(f"Non-JSON constant: {value}")
    return json.loads(path.read_text(encoding="utf-8"), parse_constant=reject_constant)


def main() -> None:
    pins = ROOT / "scripts" / "schema-validation-requirements.txt"
    installed = {}
    for line in pins.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        name, expected = line.split("==")
        actual = version(name)
        if actual != expected:
            raise ValueError(f"Pinned dependency mismatch: {name} {actual} != {expected}")
        installed[name] = actual
    checker = FormatChecker(formats=["date-time"])
    if "date-time" not in checker.checkers or checker.conforms("yesterday", "date-time"):
        raise ValueError("RFC3339 format checker is unavailable")
    schemas = {}
    for path in sorted(BASE.glob("*.schema.json")):
        schema = load(path)
        Draft202012Validator.check_schema(schema)
        schemas[path.name] = schema
    legacy = load(BASE / "contract-examples.json")
    legacy_validator = Draft202012Validator(schemas["contracts-0.1.0.schema.json"], format_checker=checker)
    for record in legacy["records"]:
        legacy_validator.validate(record)
    current = schemas["contracts-0.2.0.schema.json"]
    cases = load(BASE / "validation-cases-0.2.0.json")
    seen = set()
    counts = {}
    root_validator = Draft202012Validator(current, format_checker=checker)
    for group, should_accept in [("positive", True), ("negative", False), ("semantic_boundary_cases", True)]:
        counts[group] = 0
        for case in cases[group]:
            if case["id"] in seen:
                raise ValueError(f"Duplicate case ID: {case['id']}")
            seen.add(case["id"])
            target = {"$schema": current["$schema"], "$defs": current["$defs"],
                      "$ref": "#/$defs/" + case["definition"]}
            validator = Draft202012Validator(target, format_checker=checker)
            accepted = validator.is_valid(case["instance"])
            root_accepted = root_validator.is_valid(case["instance"])
            if accepted != should_accept or root_accepted != should_accept:
                errors = list(validator.iter_errors(case["instance"]))
                detail = errors[0].message if errors else "Unexpected root union result"
                raise ValueError(f"{group}/{case['id']}: {detail}")
            counts[group] += 1
    transitions = load(ROOT / "docs" / "architecture" / "session-transitions.json")
    states, triggers = set(transitions["states"]), set(transitions["triggers"])
    pairs = defaultdict(list)
    table = (ROOT / "docs" / "architecture" / "session-lifecycle.md").read_text(encoding="utf-8")
    for row in transitions["transitions"]:
        if row["from"] not in states or row["to"] not in states or row["trigger"] not in triggers:
            raise ValueError("Transition has undefined state/trigger")
        pairs[row["from"], row["trigger"]].append(row)
        text = "| " + " | ".join(row[k] for k in ["from", "trigger", "to", "guard", "effect"]) + " |"
        if text not in table:
            raise ValueError("Markdown transition table differs from JSON")
    duplicates = {key: rows for key, rows in pairs.items() if len(rows) > 1}
    if set(duplicates) != {("CameraCoaching", "COACHING_OBSERVED")}:
        raise ValueError("Unexpected duplicate transition guard")
    for state in states - {"Inactive", "Terminating"}:
        if (state, "STOP") not in pairs:
            raise ValueError("Missing STOP transition")
    reachable = {"Inactive"}
    while True:
        expanded = reachable | {r["to"] for r in transitions["transitions"] if r["from"] in reachable}
        if expanded == reachable:
            break
        reachable = expanded
    if reachable != states:
        raise ValueError("Unreachable specification state")
    table_counts = {"states": len(states), "triggers": len(triggers),
                    "rows": len(transitions["transitions"]), "listed_pairs": len(pairs),
                    "default_reject_pairs": len(states) * len(triggers) - len(pairs)}
    for filename in [*schemas, "contract-examples.json", "validation-cases-0.2.0.json"]:
        digest = hashlib.sha256((BASE / filename).read_bytes()).hexdigest()
        print(f"SHA256 {filename}: {digest}")
    print(json.dumps({"result": "PASS", "python": sys.version.split()[0], "dependencies": installed,
                      "metaschemas": len(schemas), "legacy_positive_shapes": len(legacy["records"]),
                      **counts, "transition_structure": table_counts, "domain_semantics": "NOT_RUN"}, sort_keys=True))


if __name__ == "__main__":
    main()
