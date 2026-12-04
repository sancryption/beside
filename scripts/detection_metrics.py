"""DET-001 fixed-threshold per-class precision/recall for reviewed, normalized IMAGE boxes.

Offline measurement only, not evidence sufficiency or task identity. This is not COCO AP.
"""
from dataclasses import dataclass
import math


@dataclass(frozen=True)
class Box:
    class_index: int
    xyxy: tuple[float, float, float, float]
    score_raw: float = 1.0

    def __post_init__(self):
        if type(self.class_index) is not int or self.class_index < 0:
            raise ValueError('Invalid class index')
        if len(self.xyxy) != 4 or not all(math.isfinite(v) and 0 <= v <= 1 for v in self.xyxy):
            raise ValueError('Invalid normalized box')
        if self.xyxy[0] >= self.xyxy[2] or self.xyxy[1] >= self.xyxy[3]:
            raise ValueError('Empty box')
        if not math.isfinite(self.score_raw) or not 0 <= self.score_raw <= 1:
            raise ValueError('Invalid raw score scale')


def overlap(a: Box, b: Box) -> float:
    x = max(0, min(a.xyxy[2], b.xyxy[2])-max(a.xyxy[0], b.xyxy[0]))
    y = max(0, min(a.xyxy[3], b.xyxy[3])-max(a.xyxy[1], b.xyxy[1]))
    area = lambda c: (c.xyxy[2]-c.xyxy[0])*(c.xyxy[3]-c.xyxy[1])
    return x*y/(area(a)+area(b)-x*y)


def precision_recall(frames: list[tuple[list[Box], list[Box]]], class_count: int,
                     score_threshold: float, match_iou: float) -> list[dict]:
    """Per-frame, class-aware, score-ordered greedy one-to-one IoU matching.

    Caller supplies fixed reviewed labels/predictions, including empty frames, and
    freezes the score/IoU protocol before evaluation. No crowd/ignore semantics.
    Unsupported/crowd annotations need a separate reviewed protocol, never silent removal.
    """
    if type(class_count) is not int or not 1 <= class_count <= 1000:
        raise ValueError('Invalid class count')
    if not 0 < score_threshold <= 1 or not 0 < match_iou <= 1:
        raise ValueError('Invalid matching thresholds')
    counts = [[0, 0, 0] for _ in range(class_count)]
    for truth, predictions in frames:
        if any(b.class_index >= class_count for b in truth + predictions):
            raise ValueError('Class outside manifest')
        used = set()
        for _, pred in sorted(enumerate(predictions), key=lambda pair: (-pair[1].score_raw, pair[0])):
            if pred.score_raw < score_threshold:
                continue
            matches = [(overlap(pred, gt), index) for index, gt in enumerate(truth)
                       if index not in used and gt.class_index == pred.class_index]
            best = max(matches, key=lambda pair: (pair[0], -pair[1]), default=(0, -1))
            if best[0] >= match_iou:
                used.add(best[1]); counts[pred.class_index][0] += 1
            else:
                counts[pred.class_index][1] += 1
        for index, gt in enumerate(truth):
            if index not in used:
                counts[gt.class_index][2] += 1
    return [{'class_index': cls, 'tp': tp, 'fp': fp, 'fn': fn,
             'precision': tp/(tp+fp) if tp+fp else None,
             'recall': tp/(tp+fn) if tp+fn else None}
            for cls, (tp, fp, fn) in enumerate(counts)]
