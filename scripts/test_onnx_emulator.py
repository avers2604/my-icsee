import unittest
from onnx_emulator import wait_for_boot, verify_report, REQUIRED


class BootTest(unittest.TestCase):
    def run_boot(self, statuses, readings, deadline=9):
        now = [0]
        process = iter(statuses)
        values = iter(readings)
        return wait_for_boot(lambda: next(process, None), lambda: next(values, False),
                             deadline, lambda: now[0], lambda seconds: now.__setitem__(0, now[0] + seconds))

    def test_ready_after_offline(self):
        self.run_boot([None] * 4, [False, False, True])

    def test_process_exit(self):
        with self.assertRaisesRegex(RuntimeError, 'exited.*17'):
            self.run_boot([None, 17], [False])
        with self.assertRaisesRegex(RuntimeError, 'exited.*0'):
            self.run_boot([None, 0], [True])

    def test_deadline(self):
        with self.assertRaisesRegex(TimeoutError, 'boot'):
            self.run_boot([None] * 10, [False] * 10, 4)

    def test_exact_report(self):
        good = '\n'.join(REQUIRED)
        verify_report(good)
        for bad in [good.replace('cases=6', 'cases=5'), good + '\nINSTRUMENTATION_CODE: 0',
                    good + '\nINSTRUMENTATION_RESULT: smoke=FAIL', good + '\n' + REQUIRED[0],
                    good.replace('permissions=NONE', 'permissions=NONE extra')]:
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                verify_report(bad)

    def test_detector_report(self):
        good = '\n'.join(REQUIRED + (
            'INSTRUMENTATION_RESULT: detector=PASS',
            'INSTRUMENTATION_RESULT: blank=100,0,0',
            'INSTRUMENTATION_RESULT: gradient=100,0,0',
            'INSTRUMENTATION_RESULT: positive=100,2,0,1,950',
        ))
        verify_report(good, detector=True)
        for bad in (good.replace('blank=100,0,0', 'blank=0,0,0'),
                    good.replace('gradient=100,0,0', 'gradient=100,1,0'),
                    good.replace('positive=100,2,0,1,950', 'positive=100,0,0,0,0'),
                    good.replace('positive=100,2,0,1,950', 'positive=100,65,0,1,950'),
                    good.replace('positive=100,2,0,1,950', 'positive=100,2,1,1,950'),
                    good.replace('positive=100,2,0,1,950', 'positive=100,2,0,3,950'),
                    good.replace('positive=100,2,0,1,950', 'positive=100,2,0,1,749'),
                    good.replace('positive=100,2,0,1,950', 'positive=100,2,0,1,1001'),
                    good.replace('positive=100,2,0,1,950', 'positive=100,2,0,1,NaN'),
                    good.replace('positive=100,2,0,1,950', 'positive=101,2,0,1,950'),
                    good.replace('INSTRUMENTATION_RESULT: positive=100,2,0,1,950', ''),
                    good + '\nINSTRUMENTATION_RESULT: positive=100,2,0,1,950',
                    good.replace('detector=PASS', 'detector=FAIL')):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                verify_report(bad, detector=True)
        with self.assertRaises(ValueError):
            verify_report(good)
        with self.assertRaises(ValueError):
            verify_report('\n'.join(REQUIRED), detector=True)


if __name__ == '__main__':
    unittest.main()
