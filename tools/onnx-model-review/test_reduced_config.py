import unittest
from inspect_onnx import EXPECTED_BYTES, EXPECTED_SHA
from reduced_config import render_config


def report():
    return {'bytes': EXPECTED_BYTES, 'sha256': EXPECTED_SHA,
            'opsets': {'ai.onnx': 12}, 'operators': {'ai.onnx': {'Loop': 2, 'Add': 5}},
            'node_count': 7, 'runtime_authorized': False}


class ConfigTest(unittest.TestCase):
    def test_sorted_and_review_only(self):
        data = report()
        self.assertEqual(render_config(data), 'ai.onnx;12;Add,Loop\n')
        self.assertFalse(data['runtime_authorized'])

    def test_reject_changed_identity(self):
        for key, value in [('bytes', 0), ('sha256', '0'*64)]:
            data = report(); data[key] = value
            with self.assertRaises(ValueError): render_config(data)

    def test_reject_unsupported_or_malformed_inventory(self):
        for key, value in [('opsets', {'ai.onnx': 13}), ('operators', {'vendor': {'Add': 7}}),
                           ('operators', {'ai.onnx': {'Add;Injected': 7}}),
                           ('operators', {'ai.onnx': {'Add': True}}),
                           ('operators', {'ai.onnx': {'Add': -1}}),
                           ('operators', {'ai.onnx': {}}), ('node_count', 6)]:
            data = report(); data[key] = value
            with self.subTest(key=key, value=value), self.assertRaises(ValueError): render_config(data)


if __name__ == '__main__': unittest.main()
