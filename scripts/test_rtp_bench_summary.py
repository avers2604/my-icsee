import unittest
from rtp_bench_summary import summarize, expected_checksum, SIZES


def fixture(mode):
    return '\n'.join(f'{mode}\t{size}\t2048\t1792\t{expected_checksum(size)}\t' +
                     ','.join(str(2048 * i) for i in range(1, 22)) for size in SIZES)


class BenchmarkSummaryTest(unittest.TestCase):
    def test_exact_workload_and_statistics(self):
        result = summarize(fixture('kotlin-copy') + '\n' + fixture('kotlin-borrow'), fixture('rust-copy') + '\n' + fixture('rust-borrow'))
        self.assertEqual(len(result['results']), 12)
        self.assertEqual(result['results'][0]['batch_median_ns_per_operation'], 11)
        self.assertEqual(result['results'][0]['batch_p95_ns_per_operation'], 20)
        self.assertEqual(expected_checksum(320), 517416704)
    def test_reject_incomplete_and_duplicate(self):
        with self.assertRaises(ValueError):
            summarize(fixture('kotlin-copy'), fixture('rust-copy') + '\n' + fixture('rust-borrow'))
        for bad in (fixture('rust-copy'), fixture('rust-copy') + '\n' + fixture('rust-copy')):
            with self.assertRaises(ValueError):
                summarize(fixture('kotlin-copy') + '\n' + fixture('kotlin-borrow'), bad)
    def test_reject_checksum_and_invalid_time(self):
        rust = fixture('rust-copy') + '\n' + fixture('rust-borrow')
        for bad in (rust.replace('517416704', '1'), rust.replace('2048,4096', '0,4096')):
            with self.assertRaises(ValueError):
                summarize(fixture('kotlin-copy') + '\n' + fixture('kotlin-borrow'), bad)


if __name__ == '__main__':
    unittest.main()
