import sys
from pathlib import Path
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'scripts'))
from detection_metrics import Box, precision_recall
from benchmark_detection import percentile


class DetectionMetricsTest(unittest.TestCase):
    def box(self, cls=0, score=1.0):
        return Box(cls, (0.1, 0.1, 0.5, 0.5), score)

    def test_duplicate_detection_cannot_match_truth_twice(self):
        r = precision_recall([([self.box()], [self.box(score=.8), self.box(score=.9)])], 1, .25, .5)[0]
        self.assertEqual((r['tp'], r['fp'], r['fn']), (1, 1, 0))
        self.assertEqual(r['precision'], .5)
        self.assertEqual(r['recall'], 1)

    def test_wrong_class_cannot_match_identical_geometry(self):
        r = precision_recall([([self.box()], [self.box(1)])], 2, .25, .5)
        self.assertEqual(r[0]['fn'], 1)
        self.assertEqual(r[1]['fp'], 1)

    def test_empty_frames_and_classes_have_explicit_undefined_denominators(self):
        r = precision_recall([([], []), ([self.box()], [])], 2, .25, .5)
        self.assertIsNone(r[0]['precision'])
        self.assertEqual(r[0]['recall'], 0)
        self.assertIsNone(r[1]['recall'])

    def test_matching_never_crosses_frame_boundary(self):
        r = precision_recall([([self.box()], []), ([], [self.box()])], 1, .25, .5)[0]
        self.assertEqual((r['tp'], r['fp'], r['fn']), (0, 1, 1))

    def test_score_and_iou_equality_are_inclusive(self):
        r = precision_recall([([self.box()], [self.box(score=.25)])], 1, .25, 1)[0]
        self.assertEqual(r['tp'], 1)
        r = precision_recall([([self.box()], [self.box(score=.24)])], 1, .25, 1)[0]
        self.assertEqual(r['fn'], 1)

    def test_bad_annotations_fail_closed(self):
        for coords in [(0, 0, float('nan'), 1), (0, 0, 2, 1), (.5, 0, .1, 1)]:
            with self.assertRaises(ValueError):
                Box(0, coords)
        with self.assertRaises(ValueError):
            precision_recall([([self.box(2)], [])], 1, .25, .5)
        with self.assertRaises(ValueError):
            precision_recall([], 1, float('nan'), .5)

    def test_percentile_nearest_rank_and_invalid_samples(self):
        self.assertEqual(percentile(list(range(1, 101)), .95), 95)
        for values in [[], [float('nan')], [-1]]:
            with self.assertRaises(ValueError):
                percentile(values, .95)
