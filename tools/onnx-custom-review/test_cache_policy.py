import unittest
from cache_policy import REQUIRED, verify_cache


class CachePolicyTest(unittest.TestCase):
    def setUp(self):
        self.good = '\n'.join(f'{key}:STRING={value}' for key, value in REQUIRED.items())

    def test_exact_configuration(self):
        self.assertEqual(verify_cache('# comment\n' + self.good), REQUIRED)

    def test_missing_and_changed_values(self):
        for key, value in REQUIRED.items():
            with self.subTest(key=key):
                row = f'{key}:STRING={value}'
                with self.assertRaises(ValueError):
                    verify_cache(self.good.replace(row, ''))
                with self.assertRaises(ValueError):
                    verify_cache(self.good.replace(row, f'{key}:STRING=unexpected'))

    def test_duplicate_and_malformed(self):
        for row in ('onnxruntime_USE_TELEMETRY:BOOL=OFF',
                    'onnxruntime_USE_TELEMETRY:BOOL=ON',
                    'onnxruntime_USE_TELEMETRY=OFF'):
            with self.subTest(row=row), self.assertRaises(ValueError):
                verify_cache(self.good + '\n' + row)


if __name__ == '__main__':
    unittest.main()
