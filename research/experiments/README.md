# Experiment records

Use experiment-template.md. Preserve negative findings, configuration hashes, splits and limitations. The [SPA-001 synthetic experiment](spa-001-synthetic-2026-12-05.json) measures fixed geometry fixtures and JVM processing latency.

AUD-001: [host replay](aud-001-host-2026-12-06/manifest.json) preserves original Part 1 source hashes, model pins, bounded synthetic speech labels, raw text/timing outputs, collector code and negative results. Generated WAVs, weights and APKs remain outside Git. The results are desktop observations, not handset acceptance.

The [EVI-001 synthetic experiment](evi-001-synthetic-2026-12-05.json) measures normalization, ledger admission, indexed lookup and retained heap at three fixed record volumes.

WM-001: `WorldModelExperiment` measures synthetic world updates, lookups, relations, invalidation, heap growth and replay equality. See `wm-001-synthetic-2026-12-05.json`.
