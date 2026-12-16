"""Bounded review of exact ONNX candidate. No protobuf dependency or model execution."""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
from pathlib import Path

MAX_BYTES = 16 * 1024 * 1024
EXPECTED_BYTES = 9540809
EXPECTED_SHA = '2b79e6a7fb1ec6a33f332b9b10d82d9de4b7b49dcd26b5946921bb356895c954'


def varint(data, pos):
    value = 0
    for shift in range(0, 70, 7):
        if pos >= len(data):
            raise ValueError('Truncated varint')
        byte = data[pos]
        pos += 1
        if shift == 63 and byte > 1:
            raise ValueError('Varint overflow')
        value |= (byte & 127) << shift
        if byte < 128:
            return value, pos
    raise ValueError('Varint overflow')


def fields(data):
    data = memoryview(data)
    pos = 0
    result = defaultdict(list)
    count = 0
    while pos < len(data):
        key, pos = varint(data, pos)
        tag, wire = key >> 3, key & 7
        count += 1
        if not 1 <= tag < (1 << 29) or count > 100000:
            raise ValueError('Field limit or invalid tag')
        if wire == 0:
            value, pos = varint(data, pos)
        elif wire in (1, 2, 5):
            if wire == 2:
                size, pos = varint(data, pos)
            else:
                size = 8 if wire == 1 else 4
            if size > len(data) - pos:
                raise ValueError('Truncated field')
            value = data[pos:pos+size]
            pos += size
        else:
            raise ValueError('Unsupported protobuf wire type')
        result[tag].append((wire, value))
    return result


def many(message, tag, wire=2):
    values = message.get(tag, [])
    if any(w != wire for w, _ in values):
        raise ValueError('Unexpected field type')
    return [value for _, value in values]


def one(message, tag, wire=2, default=None):
    values = many(message, tag, wire)
    if len(values) > 1:
        raise ValueError('Repeated singular field')
    return values[0] if values else default


def text(value):
    if value is None:
        return ''
    if len(value) > 1024:
        raise ValueError('String limit exceeded')
    return bytes(value).decode('utf-8')


def domain(value):
    return text(value) or 'ai.onnx'


def tensor(data):
    message = fields(data)
    if message.get(13) or one(message, 14, 0, 0) != 0:
        raise ValueError('External tensor data is unsupported')
    return text(one(message, 8))


def value_info(data):
    message = fields(data)
    name = text(one(message, 1))
    type_message = fields(one(message, 2, default=b''))
    if any(type_message.get(k) for k in (4, 5, 7, 8, 9)):
        raise ValueError('Non-tensor I/O unsupported')
    t = fields(one(type_message, 1, default=b''))
    dtype = one(t, 1, 0)
    if not name or not dtype:
        raise ValueError('Missing I/O name or tensor type')
    shape = one(t, 2)
    dims = None
    if shape is not None:
        dims = []
        for raw in many(fields(shape), 1):
            d = fields(raw)
            size = one(d, 1, 0)
            symbol = one(d, 2)
            if size is not None and (size >= (1 << 63) or symbol is not None):
                raise ValueError('Invalid dimension')
            dims.append(size if size is not None else text(symbol) or None)
        if len(dims) > 16:
            raise ValueError('Tensor rank exceeds review limit')
    return {'name': name, 'type_code': dtype, 'shape': dims}


def inspect_model(data):
    if not 1 <= len(data) <= MAX_BYTES:
        raise ValueError('Model size outside review limit')
    model = fields(data)
    if any(model.get(k) for k in (20, 25, 26)):
        raise ValueError('Training, local functions or device configurations unsupported')
    version = one(model, 1, 0)
    if not version or version > 13:
        raise ValueError('Unsupported IR version')
    opsets = {}
    for raw in many(model, 8):
        entry = fields(raw)
        name = domain(one(entry, 1))
        number = one(entry, 2, 0)
        if name in opsets or not number or number > 100:
            raise ValueError('Invalid opset import')
        opsets[name] = number
    operators = defaultdict(Counter)
    graph_count = 0
    node_count = 0

    def graph(raw, depth):
        nonlocal graph_count, node_count
        graph_count += 1
        if depth > 8 or graph_count > 64:
            raise ValueError('Graph nesting limit')
        g = fields(raw)
        if g.get(15):
            raise ValueError('Sparse initializers unsupported')
        initializers = {tensor(t) for t in many(g, 5)}
        for raw_node in many(g, 1):
            node_count += 1
            if node_count > 20000:
                raise ValueError('Node limit')
            node = fields(raw_node)
            name = text(one(node, 4))
            ns = domain(one(node, 7))
            if not name or ns not in opsets or node.get(10):
                raise ValueError('Unknown operator domain or device configuration')
            operators[ns][name] += 1
            for raw_attr in many(node, 5):
                attr = fields(raw_attr)
                if attr.get(22) or attr.get(23):
                    raise ValueError('Sparse attributes unsupported')
                for t in many(attr, 5) + many(attr, 10):
                    tensor(t)
                for child in many(attr, 6) + many(attr, 11):
                    graph(child, depth + 1)
        return g, initializers

    raw = one(model, 7)
    if raw is None:
        raise ValueError('Missing graph')
    main, initializer_names = graph(raw, 0)
    inputs = [value_info(v) for v in many(main, 11)]
    outputs = [value_info(v) for v in many(main, 12)]
    return {'ir_version': version, 'producer': text(one(model, 2)),
            'opsets': opsets, 'graph_count': graph_count, 'node_count': node_count,
            'inputs': [v for v in inputs if v['name'] not in initializer_names],
            'initializer_inputs': [v['name'] for v in inputs if v['name'] in initializer_names],
            'outputs': outputs, 'operators': {d: dict(sorted(c.items())) for d, c in sorted(operators.items())},
            'status': 'REVIEW_REQUIRED', 'runtime_authorized': False,
            'tensor_contract_verified': False, 'license_verified': False}


def candidate_report(data):
    if len(data) != EXPECTED_BYTES or hashlib.sha256(data).hexdigest() != EXPECTED_SHA:
        raise ValueError('Candidate differs from pinned Git LFS identity')
    result = inspect_model(data)
    result.update(bytes=len(data), sha256=EXPECTED_SHA)
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('model', type=Path)
    parser.add_argument('report', type=Path)
    args = parser.parse_args()
    with args.model.open('rb') as stream:
        data = stream.read(EXPECTED_BYTES + 1)
    output = json.dumps(candidate_report(data), indent=2, allow_nan=False) + '\n'
    args.report.write_text(output)
    print(output)


if __name__ == '__main__':
    main()
