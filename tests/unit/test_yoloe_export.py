"""Export input admission must fail before loading third-party model code."""

from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


class YoloeExportTest(unittest.TestCase):
    def test_unrecognized_inputs_are_rejected_without_export(self):
        script = Path(__file__).resolve().parents[2] / "scripts/export_yoloe.py"
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            weights = root / "yoloe-26n-seg.pt"
            weights.write_bytes(b"untrusted checkpoint")
            (root / "mobileclip2_b.ts").write_bytes(b"untrusted encoder")
            output = root / "output.onnx"
            result = subprocess.run(
                [sys.executable, str(script), str(weights), str(output)],
                capture_output=True, text=True, check=False,
            )
            self.assertEqual(result.returncode, 2)
            self.assertIn("unrecognized export input", result.stderr)
            self.assertFalse(output.exists())
