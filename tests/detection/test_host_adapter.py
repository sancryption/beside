"""Host-only adapter regressions: run with ml/benchmarks/det-host-requirements.txt."""
import math
from pathlib import Path
import sys
import unittest

import cv2
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'scripts'))
from benchmark_detection import decode, preprocess


class HostAdapterTest(unittest.TestCase):
    yolo = {'encoding': 'YOLOX_GRID', 'input_side': 32}
    nano = {'encoding': 'NANODET_PLUS_DFL', 'input_side': 32}

    def test_yolo_analytic_grid_and_raw_product(self):
        tensor = np.zeros((1, 21, 85), dtype=np.float32)
        tensor[0, 5, :7] = [1, 1, math.log(2), math.log(2), .5, .8, .8]
        found, _, _ = decode(tensor, self.yolo, (32, 32), .25, .5)
        self.assertEqual([d[2] for d in found], [0, 1])
        np.testing.assert_allclose(found[0][3], [.25, .25, .75, .75], atol=1e-7)
        self.assertAlmostEqual(found[0][0], .4, places=6)

    def test_nano_stable_dfl_and_no_double_sigmoid(self):
        tensor = np.zeros((1, 22, 112), dtype=np.float32)
        tensor[0, 5, 0] = .8
        tensor[0, 5, 80:] = -1000
        for edge in range(4):
            tensor[0, 5, 80 + edge*8 + 1] = 1000
        found, _, _ = decode(tensor, self.nano, (32, 32), .25, .5)
        self.assertEqual(len(found), 1)
        self.assertAlmostEqual(found[0][0], .8, places=6)
        np.testing.assert_allclose(found[0][3], [0, 0, .5, .5])

    def test_yolo_preprocessing_keeps_bgr_and_top_left_padding(self):
        image = np.full((16, 32, 3), [10, 20, 30], dtype=np.uint8)
        tensor = preprocess(image, self.yolo)
        np.testing.assert_array_equal(tensor[0, :, 0, 0], [10, 20, 30])
        np.testing.assert_array_equal(tensor[0, :, 16, 0], [114, 114, 114])
        self.assertTrue(tensor.flags.c_contiguous)
        self.assertEqual(tensor.dtype, np.float32)

    def test_nano_preprocessing_matches_zero_offset_warp_not_half_pixel_resize(self):
        image = np.arange(16*24*3, dtype=np.uint8).reshape(16, 24, 3)
        target = cv2.warpPerspective(image, np.diag([32/24, 32/16, 1.0]), (32, 32)).astype(np.float32)
        expected = ((target - np.array([103.53, 116.28, 123.675], dtype=np.float32)) /
                    np.array([57.375, 57.12, 58.395], dtype=np.float32)).transpose(2, 0, 1)[None]
        np.testing.assert_allclose(preprocess(image, self.nano), expected, rtol=0, atol=0)
        self.assertFalse(np.array_equal(target, cv2.resize(image, (32, 32))))

    def test_nonfinite_wrong_shape_and_invalid_scale_reject(self):
        for tensor in [np.zeros((21, 85)), np.full((1, 21, 85), np.nan), np.ones((1, 21, 85))*2]:
            with self.assertRaises(ValueError):
                decode(tensor, self.yolo, (32, 32), .25, .5)

    def test_limits_and_score_ties_are_reported(self):
        tensor = np.zeros((1, 21, 85), dtype=np.float32)
        tensor[0, 5, :7] = [1, 1, 0, 0, .5, .8, .8]
        found, discarded, capped = decode(tensor, self.yolo, (32, 32), .25, .5, pre_nms=1, limit=1)
        self.assertEqual((found[0][2], discarded, capped), (0, 1, 0))

    def test_pinned_real_export_rows(self):
        path = Path(__file__).resolve().parents[2] / 'evaluation/fixtures/detection-export-v0.1.tsv'
        for line in path.read_text().splitlines():
            if line.startswith('#'):
                continue
            cells = line.split('\t')
            nano = cells[0] != 'yolox-nano'
            side = int(cells[1]); row = int(cells[2])
            rows = sum(math.ceil(side/s)**2 for s in ([8,16,32,64] if nano else [8,16,32]))
            tensor = np.zeros((1, rows, 112 if nano else 85), dtype=np.float32)
            tensor[0, row] = np.asarray([float(v) for v in cells[9].split(',')])
            found, _, _ = decode(tensor, {'encoding': 'NANODET_PLUS_DFL' if nano else 'YOLOX_GRID', 'input_side': side},
                                 (400,240), .0001, .5)
            self.assertEqual(found[0][2], int(cells[3]))
            self.assertAlmostEqual(found[0][0], float(cells[4]), places=7)
            np.testing.assert_allclose(found[0][3], [float(v) for v in cells[5:9]], atol=1e-7)


if __name__ == '__main__':
    unittest.main()
