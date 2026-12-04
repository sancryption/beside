# Initial repository structure proposal

Status: original layout proposal retained as planning history. The owner subsequently authorized materialization and private GitHub publication; see `../repository-tree.md` for the actual tree. Architecture C pp. 21–22 supplies the logical structure. The project root is Beside; `architecture-c/` in the source is a root placeholder.

```text
Beside/
  AGENTS.md
  README.md
  .gitignore
  apps/android/
    accessibility/ audio/ camera/ session/ ui/
  core/
    contracts/ quality/ detection/ tracking/ ocr/ spatial/ temporal/
    evidence/ world_model/ goals/ scheduler/ tasks/ verification/
    intervention/ safety/
  services/backend/
    api/ model_adapters/ policy/ telemetry/
  ml/
    benchmarks/ conversion/ model_cards/
  evaluation/
    scenarios/ fixtures/ replay/ baselines/ ablations/ metrics/
  research/
    literature/ patents/ experiments/ claim_ledger/
  data/
    manifests/ licenses/
  docs/
    architecture/    # external-source policy; no original document
    planning/        # this proposal, backlog, ARC-001 plan
    adr/             # ADR-C01–C12 and future approved changes
    safety/          # task bounds, hazards, privacy, accessible interaction
    traceability/    # requirements-to-contract/test/evidence mapping
  tests/
    unit/ contract/ integration/ accessibility/ safety/ replay/
```

The repository scaffold is now materialized with conventional source/package roots, module documentation, build configuration, scripts and CI. It contains no intelligence implementations. `docs/development.md` records source-root mappings and routine scaffold defaults.

## Boundary rules

- Android owns lifecycle, sensors, accessible interaction, ASR/TTS, permissions, and platform adapters. Python is not embedded in the production app.
- Core contracts and deterministic domain logic are independent of UI, provider SDKs, and the optional backend. This is a logical separation; it does not require one Gradle module per directory.
- Perception adapters emit candidates; normalization appends evidence; world state is derived; deterministic task/verification/safety owners control assistance. No upstream module speaks directly to users.
- The backend is optional selected-frame semantic assistance, never the owner of local state transitions, verification, consent, or safety.
- Evaluation owns replay, fixed fixtures, baselines, ablations, and metric computation. `tests/` owns automated checks; share fixture references rather than duplicating private data. Actual source-set/test placement is decided with the future build layout.
- `ml/` contains benchmark/conversion tooling and model cards, not default checked-in weights. `data/` holds manifests/licenses, not raw recordings. Record experiment configurations and results without retaining private media by default.

## Deferred setup decisions

ARC-001 will specify contracts and dependency rules. Routine toolchain/source-set defaults are now established in docs/development.md; they do not promise supported devices or select final perception components. Feasibility evidence precedes final model/runtime selection. No additional framework, service, database, or model is selected here.

Local Git uses `main`. Initial commit, private remote creation and push are now authorized; no release scheme or project license is selected. Source/weights/dataset license review remains required before adoption or distribution.
