# Third-party notices

The Gradle Wrapper scripts and JAR in this repository originate from Gradle v8.11.1, licensed under Apache-2.0. Their upstream notices are preserved; the upstream license is stored at `data/licenses/gradle-LICENSE.txt`. Wrapper checksums and origin are recorded in `data/manifests/tooling.json`.

Other build and optional backend dependencies are declared, not vendored. Their exact resolved dependency trees, licenses and SDK/provider terms must be reviewed before distribution. DET-001 experimental candidates were downloaded only into ignored local directories for host feasibility; no models are selected for production or vendored. Exact artifacts and source references are in `data/manifests/det-001-candidates.json`; host-only requirements are in `ml/benchmarks/det-host-requirements.txt`. Candidate weights and dataset rights remain under separate review. See `data/licenses/dependencies.csv` and `data/manifests/models.json`.
