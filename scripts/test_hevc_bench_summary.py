import unittest
from hevc_bench_summary import summarize, expected, WORKLOADS


def fixture(language):
    return '\n'.join('\t'.join(map(str, (language, name, *expected(name), ','.join(str(128*i) for i in range(1, 22)))))
                     for name in WORKLOADS)


class SummaryTest(unittest.TestCase):
    def test_statistics_and_workload(self):
        self.assertEqual(expected('fragmented'), (128, 6144, 67058, 32973440))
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
        for bad in (rust.replace('32973440', '1'), rust.replace('128,256', '0,256'), rust.replace(',2688', '')):
            with self.assertRaises(ValueError):
                summarize(fixture('kotlin'), bad)


if __name__ == '__main__':
    unittest.main()
