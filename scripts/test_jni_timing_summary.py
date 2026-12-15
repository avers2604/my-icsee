import unittest
from jni_timing_summary import summarize, GROUPS, SIZES
from rtp_bench_summary import expected_checksum


def fixture():
    return '\n'.join(f'jni-packed-{g}\t{s}\t2048\t1792\t{expected_checksum(s)}\t' +
                     ','.join(str(2048 * i) for i in range(1, 22)) for s in SIZES for g in GROUPS)


class JniSummaryTest(unittest.TestCase):
    def test_statistics_and_calls(self):
        rows = summarize(fixture())['results']
        self.assertEqual(len(rows), 9)
        self.assertEqual([x['jni_calls_per_batch'] for x in rows[:3]], [2048, 256, 64])
        self.assertEqual(rows[0]['batch_median_ns_per_operation'], 11)
        self.assertEqual(rows[0]['batch_p95_ns_per_operation'], 20)

    def test_incomplete_duplicate_and_wrong_mode(self):
        text = fixture()
        for bad in (text.split('\n', 1)[1], text + '\n' + text, text.replace('jni-packed-32', 'jni-packed-64')):
            with self.assertRaises(ValueError):
                summarize(bad)

    def test_bad_checksum_and_duration(self):
        text = fixture()
        for bad in (text.replace(str(expected_checksum(320)), '1'), text.replace('2048,4096', '0,4096')):
            with self.assertRaises(ValueError):
                summarize(bad)


if __name__ == '__main__':
    unittest.main()
