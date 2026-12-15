import unittest
from xm_bench_summary import summarize, expected, CHUNKS


def fixture(language):
    return '\n'.join('\t'.join(map(str, (language, chunk, *expected(chunk), ','.join(str(64*i) for i in range(1, 22)))))
                     for chunk in CHUNKS)


class SummaryTest(unittest.TestCase):
    def test_statistics_and_workload(self):
        self.assertEqual(expected(1024), (64, 4097, 4194304, 1895514112))
        rows = summarize(fixture('kotlin'), fixture('rust'))['results']
        self.assertEqual(len(rows), 6)
        self.assertEqual(rows[0]['median_ns_per_frame'], 11)
        self.assertEqual(rows[0]['p95_batch_average_ns_per_frame'], 20)

    def test_missing_duplicate_and_wrong_mode(self):
        rust = fixture('rust')
        for bad in (rust.split('\n', 1)[1], rust + '\n' + rust, rust.replace('rust', 'kotlin')):
            with self.assertRaises(ValueError):
                summarize(fixture('kotlin'), bad)

    def test_bad_workload_and_samples(self):
        rust = fixture('rust')
        for bad in (rust.replace('1895514112', '1'), rust.replace('64,128', '0,128'), rust.replace(',1344', '')):
            with self.assertRaises(ValueError):
                summarize(fixture('kotlin'), bad)


if __name__ == '__main__':
    unittest.main()
