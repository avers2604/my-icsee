import unittest
from inspect_onnx import inspect_model, candidate_report


def varint(n):
    out = bytearray()
    while n > 127:
        out.append((n & 127) | 128)
        n >>= 7
    return bytes(out + bytes([n]))


def v(tag, n):
    return varint(tag << 3) + varint(n)


def b(tag, data):
    if isinstance(data, str):
        data = data.encode()
    return varint(tag << 3 | 2) + varint(len(data)) + data


def value(name, dtype, dims):
    shape = b''.join(b(1, v(1, d) if isinstance(d, int) else b(2, d)) for d in dims)
    return b(1, name) + b(2, b(1, v(1, dtype) + b(2, shape)))


def model(graph):
    return v(1, 7) + b(8, v(2, 12)) + b(7, graph)


class InspectionTest(unittest.TestCase):
    def test_inventory(self):
        nested = b(1, b(4, 'Conv'))
        node = b(4, 'If') + b(5, b(6, nested))
        graph = b(1, node) + b(11, value('image_tensor:0', 2, [1, 'height', 'width', 3]))
        graph += b(12, value('boxes', 1, [1, 10, 4]))
        report = inspect_model(model(graph))
        self.assertEqual(report['inputs'][0]['shape'], [1, 'height', 'width', 3])
        self.assertEqual(report['outputs'][0]['shape'], [1, 10, 4])
        self.assertEqual(report['opsets'], {'ai.onnx': 12})
        self.assertEqual(report['operators'], {'ai.onnx': {'Conv': 1, 'If': 1}})
        self.assertFalse(report['runtime_authorized'])

    def test_external_tensors_rejected(self):
        for graph in [b(5, b(13, b(1, 'location') + b(2, 'file'))),
                      b(1, b(4, 'Constant') + b(5, b(5, v(14, 1)))),
                      b(1, b(4, 'If') + b(5, b(6, b(5, v(14, 1))))),
                      b(15, b(1, v(14, 1)))]:
            with self.subTest(graph=graph), self.assertRaises(ValueError):
                inspect_model(model(graph))

    def test_malformed_and_unsupported(self):
        good = model(b(1, b(4, 'Identity')))
        for data in [good[:-1], b'\x00', b'\x0b', b'\x80'*11, good+b(7,b''),
                     good+b(25,b''), good+b(20,b''), model(b(1,b(4,'Custom')+b(7,'vendor'))),
                     model(b(11, b(1,'bad')+b(2,b(4,b''))))]:
            with self.subTest(data=data), self.assertRaises(ValueError):
                inspect_model(data)
        with self.assertRaises(ValueError):
            candidate_report(good)

    def test_graph_depth_bound(self):
        graph = b(1,b(4,'Conv'))
        for _ in range(10):
            graph = b(1,b(4,'If')+b(5,b(6,graph)))
        with self.assertRaises(ValueError):
            inspect_model(model(graph))


if __name__ == '__main__':
    unittest.main()
