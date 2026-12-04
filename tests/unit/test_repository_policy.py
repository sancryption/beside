"""Test meaningful repository publication boundaries, not unimplemented intelligence."""

import hashlib
import importlib
from pathlib import Path
import sys
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'scripts'))
sys.path.insert(0, str(ROOT / 'services/backend/src'))
from check_repository import content_issues  # noqa: E402


class RepositoryPolicyTests(unittest.TestCase):
    def test_renamed_pdf_is_rejected(self):
        self.assertIn('PDF signature regardless of extension',
                      content_issues('docs/notes.txt', b'%PDF-1.7\n'))

    def test_architecture_filename_is_rejected(self):
        self.assertTrue(content_issues('docs/architecture-c.txt', b'example'))

    def test_real_environment_is_rejected_but_example_allowed(self):
        self.assertTrue(content_issues('.env.production', b'EXAMPLE=false\n'))
        self.assertEqual([], content_issues('.env.example', b'EXAMPLE=false\n'))

    def test_private_media_path_is_rejected(self):
        self.assertTrue(content_issues('data/recordings/example.txt', b'example'))

    def test_token_pattern_is_rejected_without_echoing_value(self):
        token = ('gh' + 'p_' + 'a' * 36).encode()
        result = content_issues('config.txt', token)
        self.assertIn('possible credential or private key', result)
        self.assertNotIn(token.decode(), ' '.join(result))

    def test_wrapper_requires_exact_recorded_digest(self):
        data = b'example wrapper data'
        name = 'gradle/wrapper/gradle-wrapper.jar'
        self.assertTrue(content_issues(name, data, 'wrong'))
        self.assertEqual([], content_issues(name, data, hashlib.sha256(data).hexdigest()))

    def test_invalid_structured_configuration_is_rejected(self):
        self.assertTrue(content_issues('manifest.json', b'{invalid'))
        self.assertEqual([], content_issues('manifest.json', b'{"artifacts": []}\n'))

    def test_backend_namespace_imports_without_optional_dependencies(self):
        for area in ('api', 'model_adapters', 'policy', 'telemetry'):
            module = importlib.import_module('beside_backend.' + area)
            self.assertTrue(module.__doc__)


if __name__ == '__main__':
    unittest.main()
