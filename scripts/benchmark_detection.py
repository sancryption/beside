"""DET-001 host feasibility only. No camera, network, media files or production runtime selection.

Runs pinned local ONNX candidates on deterministic procedural BGR inputs. Timing and
adapter smoke checks cannot establish real-image accuracy, task coverage or handset gates.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import platform
import subprocess
import time


def percentile(values: list[float], fraction: float) -> float:
    """Nearest-rank percentile, including p95; explicit rather than library-default interpolation."""
    if not values or not 0 < fraction <= 1 or any(not math.isfinite(v) or v < 0 for v in values):
        raise ValueError('Invalid duration sample')
    return sorted(values)[math.ceil(len(values) * fraction) - 1]


def iou(a, b) -> float:
    overlap = max(0, min(a[2], b[2]) - max(a[0], b[0])) * max(0, min(a[3], b[3]) - max(a[1], b[1]))
    return overlap / ((a[2]-a[0])*(a[3]-a[1]) + (b[2]-b[0])*(b[3]-b[1]) - overlap)


def decode(output, spec: dict, source_size: tuple[int, int], threshold: float, nms_iou: float,
           pre_nms: int = 300, limit: int = 100):
    """Independent host implementation of the native adapter's two explicit export profiles."""
    import numpy as np
    side = spec['input_side']
    nano = spec['encoding'] == 'NANODET_PLUS_DFL'
    grids = [(x * stride, y * stride, stride) for stride in ([8, 16, 32, 64] if nano else [8, 16, 32])
             for y in range(math.ceil(side / stride)) for x in range(math.ceil(side / stride))]
    rows = len(grids)
    columns = 112 if nano else 85
    if output.shape != (1, rows, columns) or not np.isfinite(output).all():
        raise ValueError('Invalid tensor shape or nonfinite output')
    values = output[0].astype(np.float64)
    grid = np.asarray(grids, dtype=np.float64)
    if nano:
        scores = values[:, :80]
        logits = values[:, 80:].reshape(rows, 4, 8)
        weights = np.exp(logits - logits.max(axis=2, keepdims=True))
        distance = (weights * np.arange(8)).sum(axis=2) / weights.sum(axis=2) * grid[:, 2:3]
        boxes = np.concatenate((grid[:, :2] - distance[:, :2], grid[:, :2] + distance[:, 2:]), axis=1)
    else:
        if np.any((values[:, 4:] < 0) | (values[:, 4:] > 1)):
            raise ValueError('Scores outside export scale')
        scores = values[:, 4:5] * values[:, 5:]
        with np.errstate(over='ignore', under='ignore'):
            size = np.exp(values[:, 2:4]) * grid[:, 2:3]
        if not np.isfinite(size).all() or np.any(size <= 0):
            raise ValueError('Invalid box extent')
        center = values[:, :2] * grid[:, 2:3] + grid[:, :2]
        boxes = np.concatenate((center - size/2, center + size/2), axis=1)
    if np.any((scores < 0) | (scores > 1)):
        raise ValueError('Scores outside export scale')
    width, height = source_size
    if nano:
        boxes /= side
    else:
        ratio = min(side / width, side / height)
        boxes /= np.asarray([width, height, width, height]) * ratio
    boxes = boxes.clip(0, 1)
    candidates = [(float(scores[row, cls]), int(row), int(cls), tuple(boxes[row]))
                  for row, cls in np.argwhere(scores >= threshold)
                  if boxes[row, 0] < boxes[row, 2] and boxes[row, 1] < boxes[row, 3]]
    candidates.sort(key=lambda d: (-d[0], d[1], d[2]))
    selected = []
    for candidate in candidates[:pre_nms]:
        if all(candidate[2] != old[2] or iou(candidate[3], old[3]) <= nms_iou for old in selected):
            selected.append(candidate)
    return selected[:limit], max(0, len(candidates)-pre_nms), max(0, len(selected)-limit)


def preprocess(image, spec):
    import cv2
    import numpy as np
    side = spec['input_side']
    if spec['encoding'] == 'YOLOX_GRID':
        ratio = min(side / image.shape[1], side / image.shape[0])
        resized = cv2.resize(image, (int(image.shape[1]*ratio), int(image.shape[0]*ratio)), interpolation=cv2.INTER_LINEAR)
        target = np.full((side, side, 3), 114, dtype=np.uint8)
        target[:resized.shape[0], :resized.shape[1]] = resized
        target = target.astype(np.float32)
    else:
        # NanoDet's validation pipeline uses a zero-offset homography, not resize's half-pixel convention.
        transform = np.diag([side/image.shape[1], side/image.shape[0], 1.0])
        target = cv2.warpPerspective(image, transform, (side, side), flags=cv2.INTER_LINEAR).astype(np.float32)
        target = (target - np.array([103.53, 116.28, 123.675], dtype=np.float32)) / np.array([57.375, 57.12, 58.395], dtype=np.float32)
    return np.ascontiguousarray(target.transpose(2, 0, 1)[None])


def run(args):
    import cv2
    import numpy as np
    import onnxruntime as ort
    manifest = json.loads(Path(args.manifest).read_text(encoding='utf-8'))
    spec = next(m for m in manifest['candidates'] if m['id'] == args.candidate)
    model = Path(args.model)
    digest = hashlib.sha256(model.read_bytes()).hexdigest()
    if digest != spec['sha256']:
        raise ValueError('Model checksum mismatch')
    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    options.inter_op_num_threads = 1
    options.execution_mode = ort.ExecutionMode.ORT_SEQUENTIAL
    # Old NanoDet export includes initializers as graph inputs; its optimization warning is documented.
    options.log_severity_level = 3
    start = time.perf_counter_ns()
    session = ort.InferenceSession(str(model), sess_options=options, providers=['CPUExecutionProvider'])
    load_ms = (time.perf_counter_ns()-start)/1e6
    side = spec['input_side']
    info = session.get_inputs()
    if len(info) != 1 or info[0].shape != [1, 3, side, side] or info[0].type != 'tensor(float)':
        raise ValueError('Unsupported model input contract')
    # Generated scalars only. No real surroundings, imported image or retained media.
    y, x = np.indices((240, 400))
    patterns = [np.full((240, 400, 3), 128, dtype=np.uint8),
                np.repeat((((x//12+y//12) % 2)*96+80).astype(np.uint8)[..., None], 3, axis=2),
                np.random.default_rng(0).integers(0, 256, (240, 400, 3), dtype=np.uint8)]
    inference, pipeline, counts = [], [], []
    first_ms = None
    for iteration in range(args.warmup + args.iterations):
        begin = time.perf_counter_ns()
        image = patterns[iteration % len(patterns)]
        tensor = preprocess(image, spec)
        infer_begin = time.perf_counter_ns()
        outputs = session.run(None, {info[0].name: tensor})
        infer_end = time.perf_counter_ns()
        if len(outputs) != 1:
            raise ValueError('Unsupported model outputs')
        found, pre_discarded, cap_discarded = decode(outputs[0], spec, (400, 240), args.score, args.iou)
        end = time.perf_counter_ns()
        if first_ms is None:
            first_ms = (infer_end-infer_begin)/1e6
        if iteration >= args.warmup:
            inference.append((infer_end-infer_begin)/1e6)
            pipeline.append((end-begin)/1e6)
            counts.append(len(found))
    def stats(samples):
        return {'p50_ms': percentile(samples, .5), 'p95_ms': percentile(samples, .95),
                'max_ms': max(samples), 'samples_ms': samples}
    revision = subprocess.run(['git', 'rev-parse', 'HEAD'], capture_output=True, text=True, check=True).stdout.strip()
    dirty = bool(subprocess.run(['git', 'status', '--porcelain'], capture_output=True, text=True, check=True).stdout)
    return {'schema_version': 'det-host-0.1.0', 'candidate': spec['id'], 'weights_sha256': digest,
            'code_revision': revision, 'working_tree_dirty': dirty,
            'host': {'os': platform.system(), 'release': platform.release(), 'machine': platform.machine(), 'processor': platform.processor(),
                     'python': platform.python_version(), 'numpy': np.__version__, 'opencv': cv2.__version__, 'onnxruntime': ort.__version__},
            'provider': session.get_providers(), 'threads': 1, 'warmup': args.warmup, 'iterations': args.iterations,
            'fixture': 'procedural-flat-checker-noise-v1-seed0-400x240', 'source_shape': [240, 400, 3],
            'input_shape': info[0].shape, 'output_shape': list(outputs[0].shape),
            'policy': {'score_threshold': args.score, 'nms_iou': args.iou, 'pre_nms_limit': 300, 'result_limit': 100},
            'model_bytes': model.stat().st_size, 'load_ms': load_ms, 'first_inference_ms': first_ms,
            'inference': stats(inference), 'preprocess_infer_decode': stats(pipeline),
            'detection_counts': counts, 'last_pre_nms_discarded': pre_discarded, 'last_result_limit_discarded': cap_discarded,
            'accuracy': None, 'handset_memory': None, 'handset_thermal': None,
            'limitations': 'Procedural host smoke only. No real-image accuracy, phone performance, camera integration, or task acceptance.'}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--manifest', default='data/manifests/det-001-candidates.json')
    parser.add_argument('--candidate', required=True, choices=['yolox-nano', 'nanodet-plus-m-320'])
    parser.add_argument('--model', required=True)
    parser.add_argument('--warmup', type=int, default=10)
    parser.add_argument('--iterations', type=int, default=100)
    parser.add_argument('--score', type=float, default=0.25)
    parser.add_argument('--iou', type=float, default=0.5)
    args = parser.parse_args()
    if not 1 <= args.iterations <= 10000 or not 1 <= args.warmup <= 1000 or not 0 < args.score <= 1 or not 0 <= args.iou <= 1:
        parser.error('Invalid bounded benchmark configuration')
    print(json.dumps(run(args), allow_nan=False, indent=2))


if __name__ == '__main__':
    main()
