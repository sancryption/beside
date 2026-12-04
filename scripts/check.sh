#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")/.."
python3 scripts/check_repository.py
python3 -m unittest discover -s tests/unit -p 'test_*.py'
python3 scripts/repository_tree.py --check
