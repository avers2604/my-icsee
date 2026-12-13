import unittest
from audit_runtime_deps import findings, read_inventory


class AuditTest(unittest.TestCase):
    def test_inventory(self):
        self.assertEqual(read_inventory("a:b:1\na:b:1\na:b:2\n"), ["a:b:1", "a:b:2"])
        for text in ("", "a:b", "a:b:1\nhttps://invalid"):
            with self.assertRaises(ValueError):
                read_inventory(text)

    def test_no_hits(self):
        self.assertEqual(findings(["a:b:1"], lambda _: {"results": [{}]}), [])

    def test_hits(self):
        self.assertEqual(findings(["a:b:1"], lambda _: {"results": [{"vulns": [{"id": "GHSA-test"}]}]}), [("a:b:1", "GHSA-test")])

    def test_incomplete(self):
        for data in ({"results": []}, {"results": [{"next_page_token": "next"}]}, {"results": [{"error": "failed"}]}, {"results": [{"vulns": "invalid"}]}):
            with self.assertRaises(ValueError):
                findings(["a:b:1"], lambda _: data)

    def test_batches(self):
        sizes = []
        def fetch(rows):
            sizes.append(len(rows))
            return {"results": [{} for _ in rows]}
        self.assertEqual(findings([f"a:b:{i}" for i in range(201)], fetch), [])
        self.assertEqual(sizes, [100, 100, 1])


if __name__ == "__main__":
    unittest.main()
