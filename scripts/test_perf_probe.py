import unittest
from perf_probe import parse_start, parse_memory, parse_cpu, parse_frames, summarize, collect_snapshot, collect_startup, ProbeError


class PerfProbeTest(unittest.TestCase):
    def test_startup(self):
        self.assertEqual(parse_start('Status: ok\nLaunchState: COLD\nTotalTime: 123\nWaitTime: 150\n'), 123)
        for bad in ('Status: timeout\nTotalTime: 123', 'Status: ok\nLaunchState: HOT\nTotalTime: 3', 'Status: ok\nTotalTime: -1', 'Status: ok\nTotalTime: 1\nTotalTime: 2'):
            with self.assertRaises(ProbeError):
                parse_start(bad)

    def test_memory(self):
        self.assertEqual(parse_memory('TOTAL PSS: 12345 TOTAL RSS: 45678\n'), 12345)
        self.assertEqual(parse_memory('   TOTAL  12345  22  33  44\n'), 12345)
        self.assertIsNone(parse_memory('TOTAL PSS: 123\nTOTAL PSS: 456'))
        self.assertIsNone(parse_memory('no process'))

    def test_cpu_and_frames(self):
        self.assertEqual(parse_cpu('  12.5% 123/myicsee.app: 8% user + 4.5% kernel\n  99% 999/myicsee.app: 99% user', 123), 12.5)
        self.assertIsNone(parse_cpu('  9% 123/myicsee.app:other: 9% user', 123))
        self.assertIsNone(parse_cpu('  9% 123/myicsee.app: 9% user\n  8% 123/myicsee.app: 8% user', 123))
        self.assertEqual(parse_frames('Total frames rendered: 80\nJanky frames: 10 (12.50%)\n50th percentile: 12ms\n95th percentile: 33ms\n'), {'ui_frames': 80, 'ui_janky_frames': 10, 'ui_p50_ms': 12, 'ui_p95_ms': 33})
        self.assertIsNone(parse_frames('Total frames rendered: 1\nJanky frames: 2 (200%)'))

    def test_summary(self):
        self.assertEqual(summarize([10, 20, 30, 40]), {'count': 4, 'median_ms': 25.0, 'p95_ms': 40})
        self.assertIsNone(summarize([]))

    def test_snapshot_identity_and_no_mutation(self):
        calls = []
        def run(*args):
            calls.append(args)
            return {('pidof', 'myicsee.app'): '123', ('dumpsys', 'meminfo', '123'): 'TOTAL PSS: 12345', ('dumpsys', 'cpuinfo'): '  12% 123/myicsee.app: 12% user', ('dumpsys', 'gfxinfo', 'myicsee.app'): 'Total frames rendered: 3\nJanky frames: 1 (33%)'}[args]
        self.assertEqual(collect_snapshot(run)['pss_kib'], 12345)
        self.assertTrue(all(c[0] in ('pidof', 'dumpsys') for c in calls))
        ids = iter(['123', '456'])
        def changed(*args):
            return next(ids) if args[0] == 'pidof' else run(*args)
        with self.assertRaises(ProbeError):
            collect_snapshot(changed)

    def test_startup_calls(self):
        calls = []
        def run(*args):
            calls.append(args)
            return 'Status: ok\nLaunchState: COLD\nTotalTime: 20'
        self.assertEqual(collect_startup(run, 2, lambda _: None)['summary']['count'], 2)
        self.assertEqual(calls, [('am', 'force-stop', 'myicsee.app'), ('am', 'start', '-W', '-n', 'myicsee.app/.MainActivity')]*2)

if __name__ == '__main__':
    unittest.main()
