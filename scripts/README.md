# Development scripts

Run `check_repository.py` for working-tree candidates or `--staged` for actual index contents. It rejects common confidential/secret artifact forms, verifies the Gradle wrapper hash, parses JSON/TOML/XML, checks local Markdown links and module boundaries. It does not detect all secrets or complete textual reproductions; inspect files/history manually too.

Run `repository_tree.py` after adding/removing repository files, then `--check` in CI. `check.ps1` and `check.sh` run the dependency-free foundation checks. These scripts never upload files, install ML dependencies, run intelligence algorithms or modify Git remotes. Java/Android builds are separate commands in `docs/development.md`.
