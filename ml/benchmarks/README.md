# Device benchmarks

DET-001 includes a real host ONNX candidate harness; see [protocol/results and limits](../../docs/det-001.md) and [artifact manifest](../../data/manifests/det-001-candidates.json). Procedural input timing does not establish photographic precision/recall or phone performance. Host-only dependencies are pinned in `det-host-requirements.txt`; no model binary enters Git or Android.

Handset manifests must identify phone/OS, artifact hashes, warm/cold runs, timing boundaries, energy, memory, thermal state and distributions. Device measurements remain NOT_RUN.
