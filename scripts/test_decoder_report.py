import unittest
from onnx_emulator import REQUIRED, verify_report


class DecoderReportTest(unittest.TestCase):
    def test_decoded_frames(self):
        good = '\n'.join(REQUIRED + (
            'INSTRUMENTATION_RESULT: detector=PASS',
            'INSTRUMENTATION_RESULT: blank=100,0,0',
            'INSTRUMENTATION_RESULT: gradient=100,0,0',
            'INSTRUMENTATION_RESULT: positive=100,2,0,1,950',
            'INSTRUMENTATION_RESULT: decoder=3,3,120,240',
            'INSTRUMENTATION_RESULT: overlay=PASS',
        ))
        verify_report(good, detector=True, decoder=True)
        for bad in (good.replace('decoder=3,3,120,240', 'decoder=2,2,120,240'),
                    good.replace('decoder=3,3,120,240', 'decoder=3,2,120,240'),
                    good.replace('decoder=3,3,120,240', 'decoder=3,3,241,240'),
                    good.replace('decoder=3,3,120,240', 'decoder=3,3,1,60001'),
                    good.replace('decoder=3,3,120,240', 'decoder=3,3,NaN,240'),
                    good.replace('INSTRUMENTATION_RESULT: decoder=3,3,120,240', ''),
                    good + '\nINSTRUMENTATION_RESULT: decoder=3,3,120,240',
                    good.replace('INSTRUMENTATION_RESULT: overlay=PASS', ''),
                    good.replace('overlay=PASS', 'overlay=FAIL'),
                    good + '\nINSTRUMENTATION_RESULT: overlay=PASS'):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                verify_report(bad, detector=True, decoder=True)
        with self.assertRaises(ValueError):
            verify_report(good, detector=True)
        with self.assertRaises(ValueError):
            verify_report(good, decoder=True)
