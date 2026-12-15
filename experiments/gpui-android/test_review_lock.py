import os
import unittest
from review_lock import registry_queries, findings, validate_archive
from pathlib import Path


class ReviewTests(unittest.TestCase):
    def test_exact_artifact(self):
        data = Path(os.environ['GPUI_REVIEW_ARCHIVE']).read_bytes()
        report, queries = validate_archive(data)
        self.assertEqual(report['android_graph_packages'], 514)
        self.assertEqual(report['lock_packages'], 870)
        self.assertEqual(len(queries), 507)
        with self.assertRaises(ValueError):
            validate_archive(data + b'altered')

    def test_registry_checksums_and_deduplication(self):
        p = dict(name='a', version='1.0.0', source='registry+https://github.com/rust-lang/crates.io-index', checksum='a'*64)
        self.assertEqual(len(registry_queries([p, p])), 1)
        with self.assertRaises(ValueError):
            registry_queries([dict(p, checksum='invalid')])
        with self.assertRaises(ValueError):
            registry_queries([dict(p, source='registry+https://other.invalid')])

    def test_osv_missing_or_paginated_result_rejected(self):
        query = {'package': {'ecosystem': 'crates.io', 'name': 'a'}, 'version': '1.0.0'}
        with self.assertRaises(ValueError):
            findings([query], {'results': []})
        with self.assertRaises(ValueError):
            findings([query], {'results': [{'next_page_token': 'more'}]})
        self.assertEqual(findings([query], {'results': [{}]}), [])
        self.assertEqual(findings([query], {'results': [{'vulns': [{'id': 'RUSTSEC-test'}]}]})[0]['ids'], ['RUSTSEC-test'])

if __name__ == '__main__':
    unittest.main()
