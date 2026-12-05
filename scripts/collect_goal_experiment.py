"""Collect actual JVM test output; do not generate timings or rerun workloads in Python."""
import argparse
import hashlib
import json
import math
import platform
from pathlib import Path
from xml.etree import ElementTree

parser = argparse.ArgumentParser()
parser.add_argument('--source-revision', required=True)
args = parser.parse_args()
root = Path(__file__).resolve().parents[1]
source = root / 'core/build/test-results/test/TEST-com.beside.core.GoalManagerTest.xml'
suite = ElementTree.parse(source).getroot()
assert suite.attrib['failures'] == '0' and suite.attrib['errors'] == '0'
output = suite.findtext('system-out', '')
samples = {}
for line in output.splitlines():
    if line.startswith('GOAL_') and '_NS=' in line:
        key, values = line.split('=', 1)
        raw = [int(x) for x in values.split(',')]
        ordered = sorted(raw)
        samples[key] = {'unit': 'ns', 'count': len(raw), 'raw': raw,
                        'p50': ordered[math.ceil(len(raw)*.5)-1],
                        'p95': ordered[math.ceil(len(raw)*.95)-1], 'max': max(raw)}
assert len(samples) == 9, samples.keys()
result = {
    'task': 'GOAL-001', 'date': '2026-12-05', 'source_revision': args.source_revision,
    'source_sha256': {p: hashlib.sha256((root/p).read_bytes()).hexdigest() for p in [
        'core/goals/src/main/kotlin/com/beside/core/goals/Goals.kt',
        'core/src/test/kotlin/com/beside/core/GoalManagerTest.kt']},
    'environment': {'platform': platform.platform(), 'processor': platform.processor(),
                    'java': 'local pinned JDK 17.0.21.1+2', 'gradle': '8.11.1', 'kotlin': '2.2.20'},
    'boundary': {'compilation': 'System.nanoTime around alternating PACK-A/SORT-B compile; 50 paired warmup iterations, 300 samples',
                 'resolution': 'resolve three PACK-A roles against 3,35,131,515 synthetic world objects; 100 samples each',
                 'validation': 'validate including resolution, consent/policy/binding/dependency checks; manager construction and receive excluded; 100 samples each',
                 'scaling_warmup': 'no separate per-size warmup; ordered sizes, includes JVM/GC effects',
                 'excluded': 'Android, camera, OCR, inference, scheduling, physical action, completion verification'},
    'junit': dict(suite.attrib), 'samples': samples,
    'replay': [line for line in output.splitlines() if line.startswith('GOAL_REPLAY=')],
    'limitations': ['Synthetic authorization only; production activation blocked',
                    'No real-world accuracy or handset performance claim',
                    'Timing is observational; no calibrated performance acceptance gate',
                    'Preserve OCR 1922.70 ms and UI 83.478 ms emulator p95 target misses'],
}
target = root/'research/experiments/goal-001-synthetic-2026-12-05.json'
target.write_text(json.dumps(result, indent=2)+'\n', encoding='utf-8')
print(target)
for key, value in samples.items():
    print(key, 'p50', value['p50'], 'p95', value['p95'], 'ns')
