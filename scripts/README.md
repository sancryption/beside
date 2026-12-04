# Development scripts

Run `check_repository.py` for working-tree candidates or `--staged` for actual index contents. It rejects common confidential/secret artifact forms, verifies the Gradle wrapper hash, parses JSON/TOML/XML, checks local Markdown links and module boundaries. It does not detect all secrets or complete textual reproductions; inspect files/history manually too.

Run `repository_tree.py` after adding/removing repository files, then `--check` in CI. `check.ps1` and `check.sh` run the dependency-free foundation checks. These scripts never upload files, install ML dependencies, run intelligence algorithms or modify Git remotes. Java/Android builds are separate commands in `docs/development.md`.


## Isolated ARC-001 schema validation

Owner-authorized development-only workflow (not included in default foundation checks):

```powershell
python -m venv .tools/schema-validation/.venv
.tools/schema-validation/.venv/Scripts/python.exe -m pip --isolated install --only-binary=:all: --no-cache-dir -r scripts/schema-validation-requirements.txt
.tools/schema-validation/.venv/Scripts/python.exe -m pip check
.tools/schema-validation/.venv/Scripts/python.exe scripts/validate_contract_schemas.py
```

All validator/transitive dependencies are pinned; environment is ignored under `.tools/`. Network is required only for installation from PyPI. Script then validates locally using Draft 2020-12 metaschema and explicit RFC3339 format checking; it installs nothing and performs no domain-semantic/runtime validation. See [actual validation report](../docs/architecture/schema-validation-report.md). Dependency versions follow the [jsonschema release](https://pypi.org/project/jsonschema/4.25.1/) and [validator documentation](https://python-jsonschema.readthedocs.io/en/v4.25.1/validate/).
