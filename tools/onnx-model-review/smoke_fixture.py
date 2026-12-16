"""Deterministic self-authored ONNX Add/Relu smoke graph; no external weights."""
import argparse
import hashlib
from pathlib import Path

EXPECTED_SHA = '1aa1ac6facf7d1cdc06bb9ebf4469b623f20c7913d394de71a38eb18f7042ccc'


def varint(value):
    out = bytearray()
    while value > 127:
        out.append((value & 127) | 128)
        value >>= 7
    return bytes(out + bytes([value]))


def integer(tag, value):
    return varint(tag << 3) + varint(value)


def blob(tag, value):
    if isinstance(value, str):
        value = value.encode('ascii')
    return varint(tag << 3 | 2) + varint(len(value)) + value


def value_info(name):
    shape = blob(1, integer(1, 1)) + blob(1, integer(1, 4))
    return blob(1, name) + blob(2, blob(1, integer(1, 1) + blob(2, shape)))


def node(op, inputs, output):
    return b''.join(blob(1, name) for name in inputs) + blob(2, output) + blob(4, op)


def build_model():
    graph = (blob(1, node('Add', ['x', 'y'], 'sum')) + blob(1, node('Relu', ['sum'], 'z')) +
             blob(2, 'myicsee_smoke') + blob(11, value_info('x')) + blob(11, value_info('y')) +
             blob(12, value_info('z')))
    return integer(1, 7) + blob(2, 'myicsee') + blob(7, graph) + blob(8, integer(2, 12))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    data = build_model()
    if hashlib.sha256(data).hexdigest() != EXPECTED_SHA:
        raise ValueError('Synthetic fixture identity changed')
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_bytes(data)


if __name__ == '__main__':
    main()
