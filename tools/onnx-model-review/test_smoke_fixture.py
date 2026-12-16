import hashlib
import unittest
from smoke_fixture import build_model, EXPECTED_SHA
from inspect_onnx import inspect_model, fields, many, one, text


class SmokeFixtureTest(unittest.TestCase):
    def test_graph(self):
        data = build_model()
        report = inspect_model(data)
        self.assertEqual(report['opsets'], {'ai.onnx': 12})
        self.assertEqual(report['operators'], {'ai.onnx': {'Add': 1, 'Relu': 1}})
        self.assertEqual(report['inputs'], [
            {'name': name, 'type_code': 1, 'shape': [1, 4]} for name in ('x', 'y')])
        self.assertEqual(report['outputs'], [{'name': 'z', 'type_code': 1, 'shape': [1, 4]}])
        graph = fields(one(fields(data), 7))
        nodes = [fields(raw) for raw in many(graph, 1)]
        self.assertEqual([[text(v) for v in many(n, 1)] for n in nodes], [['x', 'y'], ['sum']])
        self.assertEqual([[text(v) for v in many(n, 2)] for n in nodes], [['sum'], ['z']])
        self.assertEqual(hashlib.sha256(data).hexdigest(), EXPECTED_SHA)
        self.assertEqual(build_model(), data)


if __name__ == '__main__':
    unittest.main()
