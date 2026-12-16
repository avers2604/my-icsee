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


if __name__ == '__main__':
    unittest.main()
