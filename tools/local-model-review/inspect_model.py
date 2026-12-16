"""Limited read-only TFLite v3 I/O inventory. Not a FlatBuffer verifier or interpreter."""
import argparse
import hashlib
import json
from pathlib import Path
import struct

MAX_BYTES = 16 * 1024 * 1024
EXPECTED_BYTES = 4602795
EXPECTED_SHA = '0720bf247bd76e6594ea28fa9c6f7c5242be774818997dbbeffc4da460c723bb'


class Reader:
    def __init__(self, data):
        if not 8 <= len(data) <= MAX_BYTES or data[4:8] != b'TFL3':
            raise ValueError('Invalid model header or size')
        self.data = data

    def bounds(self, pos, size):
        if pos < 0 or size < 0 or pos + size > len(self.data):
            raise ValueError('Model offset out of bounds')

    def scalar(self, pos, fmt):
        self.bounds(pos, struct.calcsize('<'+fmt))
        return struct.unpack_from('<'+fmt, self.data, pos)[0]

    def target(self, pos):
        delta = self.scalar(pos, 'I')
        if delta < 4:
            raise ValueError('Invalid forward offset')
        self.bounds(pos+delta, 4)
        return pos+delta

    def field(self, table, index, size):
        delta = self.scalar(table, 'i')
        if not delta:
            raise ValueError('Invalid vtable offset')
        vt = table-delta
        length = self.scalar(vt, 'H')
        obj_size = self.scalar(vt+2, 'H')
        if length < 4 or length % 2 or obj_size < 4:
            raise ValueError('Invalid table size')
        self.bounds(vt, length)
        self.bounds(table, obj_size)
        entry = 4+2*index
        if entry+2 > length:
            return None
        offset = self.scalar(vt+entry, 'H')
        if not offset:
            return None
        if offset < 4 or offset+size > obj_size:
            raise ValueError('Invalid field offset')
        return table+offset

    def value(self, table, index, fmt, default):
        pos = self.field(table, index, struct.calcsize('<'+fmt))
        return default if pos is None else self.scalar(pos, fmt)

    def indirect(self, table, index):
        pos = self.field(table, index, 4)
        return None if pos is None else self.target(pos)

    def vector(self, table, index, fmt, limit):
        pos = self.indirect(table, index)
        if pos is None:
            return []
        count = self.scalar(pos, 'I')
        stride = struct.calcsize('<'+fmt)
        if count > limit:
            raise ValueError('Vector exceeds inspection limit')
        self.bounds(pos+4, count*stride)
        return [self.scalar(pos+4+i*stride, fmt) if fmt != 'I' else self.target(pos+4+i*stride) for i in range(count)]

    def text(self, table, index):
        pos = self.indirect(table, index)
        if pos is None:
            return ''
        count = self.scalar(pos, 'I')
        if count > 1024:
            raise ValueError('Tensor name exceeds inspection limit')
        self.bounds(pos+4, count+1)
        if self.data[pos+4+count] != 0:
            raise ValueError('Unterminated tensor name')
        return self.data[pos+4:pos+4+count].decode('utf-8')


def inspect_model(data):
    r = Reader(data)
    root = r.target(0)
    version = r.value(root, 0, 'I', 0)
    graphs = r.vector(root, 2, 'I', 16)
    if version != 3 or len(graphs) != 1:
        raise ValueError('Unsupported schema or subgraph count')
    graph = graphs[0]
    tensors = r.vector(graph, 0, 'I', 8192)

    def tensor(index):
        if not 0 <= index < len(tensors):
            raise ValueError('Invalid tensor index')
        table = tensors[index]
        quant = r.indirect(table, 4)
        return {
            'index': index, 'name': r.text(table, 3),
            'shape': r.vector(table, 0, 'i', 8),
            'shape_signature': r.vector(table, 7, 'i', 8),
            'type_code': r.value(table, 1, 'b', 0),
            'is_variable': bool(r.value(table, 5, 'B', 0)),
            'quantization': None if quant is None else {
                'scales': r.vector(quant, 2, 'f', 4096),
                'zero_points': r.vector(quant, 3, 'q', 4096),
                'dimension': r.value(quant, 6, 'i', 0),
            },
        }

    return {'schema_version': version, 'tensor_count': len(tensors),
            'inputs': [tensor(i) for i in r.vector(graph, 1, 'i', 16)],
            'outputs': [tensor(i) for i in r.vector(graph, 2, 'i', 16)],
            'tensor_contract_verified': False, 'license_verified': False,
            'runtime_authorized': False, 'status': 'REVIEW_REQUIRED'}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('model', type=Path)
    parser.add_argument('report', type=Path)
    args = parser.parse_args()
    with args.model.open('rb') as stream:
        data = stream.read(EXPECTED_BYTES+1)
    if len(data) != EXPECTED_BYTES or hashlib.sha256(data).hexdigest() != EXPECTED_SHA:
        raise SystemExit('Candidate differs from recorded identity')
    report = inspect_model(data)
    report['bytes'] = len(data)
    report['sha256'] = EXPECTED_SHA
    output = json.dumps(report, indent=2, allow_nan=False)+'\n'
    args.report.write_text(output)
    print(output)


if __name__ == '__main__':
    main()
