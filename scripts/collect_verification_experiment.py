"""Collect local VER-001 synthetic replay measurements; never run a live ablation."""

import argparse
import csv
import hashlib
import json
import math
from pathlib import Path
import subprocess


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def quantiles(values):
    values = sorted(values)
    return {key: values[max(0, math.ceil(len(values) * q) - 1)]
            for key, q in [('p50', .5), ('p95', .95), ('max', 1)]}


def source_hashes(root):
    names = subprocess.check_output(['git', 'ls-files', '--cached', '--others', '--exclude-standard', '-z'], cwd=root).decode().split('\0')
    hashes = {name: digest(root / name) for name in sorted(set(names)) if name and (root / name).is_file()}
    return hashes


def collect(root, directory):
    rows = list(csv.DictReader((directory / 'verification.csv').open(encoding='utf-8')))
    variants = {}
    for variant in ['bbox', 'single-view', 'full']:
        sample = [r for r in rows if r['variant'] == variant]
        variants[variant] = {
            'evaluations': len(sample),
            'outcomes': {v: sum(r['outcome'] == v for r in sample)
                         for v in ['VERIFIED', 'CONTRADICTED', 'UNKNOWN']},
            'correct_verification': sum(r['outcome'] == r['truth'] == 'VERIFIED' for r in sample),
            'known_false_success': sum(r['outcome'] == 'VERIFIED' and r['truth'] == 'CONTRADICTED' for r in sample),
            'unsupported_success': sum(r['outcome'] == 'VERIFIED' and r['truth'] == 'UNKNOWN' for r in sample),
            'incorrect_contradiction': sum(r['outcome'] == 'CONTRADICTED' and r['truth'] != 'CONTRADICTED' for r in sample),
            'appropriate_unknown': sum(r['outcome'] == r['truth'] == 'UNKNOWN' for r in sample),
            'unnecessary_unknown': sum(r['outcome'] == 'UNKNOWN' and r['truth'] != 'UNKNOWN' for r in sample),
            'evaluation_ns': quantiles([int(r['evaluation_ns']) for r in sample]),
            'dependency_ns': quantiles([int(r['dependency_ns']) for r in sample]),
            'missing_requirements_total': sum(int(r['missing']) for r in sample),
            'invalidation_cases': sum(r['invalidated'] == 'true' for r in sample),
            'observations_total': sum(int(r['observations']) for r in sample),
            'replay_consistent': all(len({r['outcome'] for r in sample if r['fixture'] == case}) == 1
                                     for case in {r['fixture'] for r in sample}),
        }
    hashes = source_hashes(root)
    frozen = json.loads((directory / 'source-before.json').read_text(encoding='utf-8'))
    if hashes != frozen:
        raise ValueError('Source changed during experiment; retain run and execute a fresh frozen-source run')
    report = {
        'base_revision': subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=root).decode().strip(),
        'source_is_uncommitted': True,
        'source_sha256': hashes,
        'source_set_sha256': hashlib.sha256(json.dumps(hashes, sort_keys=True).encode()).hexdigest(),
        'raw_sha256': digest(directory / 'verification.csv'),
        'unique_fixtures': len({r['fixture'] for r in rows}),
        'expected_dispositions': {v: len({r['fixture'] for r in rows if r['truth'] == v})
                                  for v in ['VERIFIED', 'CONTRADICTED', 'UNKNOWN']},
        'variants': variants,
        'policy': {'source': 'individual-annotations-v1', 'verification': 'test-verification-v1',
                   'freshness': 'synthetic-current-v1', 'clock': 'fixture-camera',
                   'expiry_ns': 10000, 'max_cues': 256, 'historical_capture': True},
        'limits': [
            'Expected dispositions are independently specified in tests; UNKNOWN is an epistemic label, not physical ground truth.',
            'All fixtures share the same projected boxes. Single-view uses only the latest annotated view; full has up to two views.',
            'Dependency latency is measured only for the full verifier; zero ablation dependency timings mean not applicable.',
            'Annotations are supplied by fixtures, not extracted from imagery. No handset or real-world safety inference.',
            'Final audits and lifecycle/budget tests are recorded in the separate TaskEngine replay and JUnit results.',
        ],
    }
    (directory / 'manifest.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    return report


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('directory', type=Path)
    parser.add_argument('--capture-source', action='store_true')
    args = parser.parse_args()
    if args.capture_source:
        args.directory.mkdir(parents=True, exist_ok=True)
        (args.directory / 'source-before.json').write_text(json.dumps(source_hashes(
            Path(__file__).resolve().parents[1]), indent=2), encoding='utf-8')
        raise SystemExit(0)
    result = collect(Path(__file__).resolve().parents[1], args.directory)
    print(json.dumps(result['variants'], indent=2))
