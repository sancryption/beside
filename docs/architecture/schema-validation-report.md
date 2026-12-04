# Actual JSON Schema validation report

Executed 2026-12-04. Result: PASS for the structural scope below. This does not freeze schemas or validate domain semantics, containment reliability, safety, accessibility or platform behavior.

## Environment and reproducible workflow

Python 3.13.15, Windows; isolated ignored environment `.tools/schema-validation/.venv`. Owner authorized development-only validator installation. No runtime/backend dependency changed; no ML libraries installed. Initial sandbox download failed DNS resolution; the authorized network retry succeeded. All eight dependencies are pinned in [requirements](../../scripts/schema-validation-requirements.txt); `pip check` reported no broken requirements and installed versions matched pins. Installation uses binary wheels only. Pins are exact versions, not a claim of a hash-locked artifact supply chain.

Run [validation script](../../scripts/validate_contract_schemas.py) using [documented commands](../../scripts/README.md). It checks pinned versions, rejects non-JSON numeric constants on file load, enables RFC3339 date-time checking, validates both schema metaschemas, and validates cases against their named definition and the complete root union. It performs no network calls at validation time; schemas use local references and the validator's built-in metaschema registry. The [jsonschema API](https://python-jsonschema.readthedocs.io/en/v4.25.1/validate/) documents metaschema and instance validation; format checks are enabled explicitly here.

## Actual structural results

| Check | Executed result |
| --- | --- |
| Draft 2020-12 metaschema, 0.1 and 0.2 bundles | 2/2 passed |
| Superseded 0.1 example shapes | 6/6 accepted against 0.1; not endorsements of old semantics |
| Current 0.2 positive shapes | 37/37 accepted, including all 20 canonical event variants and UNKNOWN-null examples |
| Current 0.2 structural negatives | 25/25 rejected as expected |
| Semantic-boundary instances | 4/4 structurally accepted as expected; domain semantics NOT_RUN |
| Version pins / dependency consistency | All eight versions match; pip check passes |
| Transition table structure | 17 states, 47 logical triggers, 160 guarded rows, 159 listed state/trigger pairs, 640 default-reject pairs; state/trigger references, Markdown correspondence, graph reachability and STOP coverage checked |

Negatives include required/unknown fields, unsupported version, numeric/negative monotonic values, malformed UTC, UNKNOWN with guessed value, observed null, predicate/value mismatch, ID/revision pairing, invalid privacy/score types, empty goals, changed-view waiver, matrix size, zero attempts, mutable lease, wrong event producer and acknowledgment claiming user success. Passing positive shapes contain arbitrary test values/policy IDs, not calibrated constants or evidence from Beside.

The four semantic-boundary cases demonstrate that foreign session IDs, restarted clock domains, unrelated revisions and capture/expiry ordering can pass JSON structure. Registry/clock/authorization/dependency checks must decide actual admission. No semantic result was fabricated or counted as passed. LC/CT planned checks remain NOT_IMPLEMENTED/NOT_RUN. Structural graph reachability does not prove guards can be satisfied or runtime progress/deadlock freedom.

## Validated artifact fingerprints

| Artifact | SHA-256 |
| --- | --- |
| contracts-0.1.0.schema.json | d60d948bd8e24f8679e70efec36665791bcb2322e2e49fd6808aece4a8c36c10 |
| contracts-0.2.0.schema.json | bce7ab80713ca14a258e282bbb16aa8ba24d555b90c1626eb6ecf619f9cc6d5e |
| contract-examples.json | 79178754c01bbbb9f996808469f6562cc72d21e20a4c29e1d0e09624020d68b2 |
| validation-cases-0.2.0.json | 29e332730f6529df7271f4b4c716a885bbe66033347426325a8ec4a6e3de47f0 |

Schema files may evolve after review; rerun validation and update fingerprints/results after changes. Historical 0.1 remains a superseded review draft; 0.2 is current proposed contract, not a production schema. Full structural validation prerequisite is now met for these exact artifacts; field review, operational policies, independent review and owner freeze remain pending.
