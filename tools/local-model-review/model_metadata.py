"""Inventory declared model metadata, custom operators and label references; never execute weights."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import zipfile

from inspect_model import Reader

EXPECTED_BYTES = 4563519
EXPECTED_SHA = '2e04c53bfeac0ac2a30c057c7e2a777594ce39baaac35a92f74fb1e8c4fc4e0b'
MAX_METADATA = 1024 * 1024


class MetadataReader(Reader):
    def __init__(self, data):
        if not 8 <= len(data) <= MAX_METADATA or data[4:8] != b'M001':
            raise ValueError('Unexpected metadata header or size')
        self.data = data


def describe_metadata(data):
    r = MetadataReader(data)
    root = r.target(0)
    graphs = r.vector(root, 3, 'I', 16)
    if len(graphs) != 1:
        raise ValueError('Expected one metadata subgraph')

    def tensor(table):
        result = {'name': r.text(table, 0), 'associated_files': [
            {'name': r.text(f, 0), 'type_code': r.value(f, 2, 'b', 0), 'locale': r.text(f, 3)}
            for f in r.vector(table, 6, 'I', 32)]}
        content = r.indirect(table, 3)
        if content is not None:
            kind = r.value(content, 0, 'B', 0)
            result['content_type_code'] = kind
            properties = r.indirect(content, 1)
            if kind == 3 and properties is not None:
                # uint vector here contains scalar indices, not table offsets.
                result['box_properties'] = {
                    'index': r.vector(properties, 0, 'i', 4),
                    'type_code': r.value(properties, 1, 'b', 0),
                    'coordinate_type_code': r.value(properties, 2, 'b', 0)}
        return result

    return {'name': r.text(root, 0), 'version': r.text(root, 2),
            'author': r.text(root, 4), 'license_declaration': r.text(root, 5),
            'inputs': [tensor(t) for t in r.vector(graphs[0], 2, 'I', 16)],
            'outputs': [tensor(t) for t in r.vector(graphs[0], 3, 'I', 16)]}


def associated_labels(data, names):
    if not names:
        return {}
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        entries = archive.infolist()
        by_name = {e.filename: e for e in entries}
        if len(entries) > 128 or len(entries) != len(by_name):
            raise ValueError('Ambiguous associated archive')
        result = {}
        for name in sorted(set(names)):
            if not name or '/' in name or '\\' in name or name in ('.','..'):
                raise ValueError('Unexpected associated file name')
            entry = by_name.get(name)
            if entry is None or not 1 <= entry.file_size <= 65536:
                raise ValueError('Missing or oversized associated labels')
            raw = archive.read(entry)
            labels = raw.decode('utf-8-sig').splitlines()
            if not 1 <= len(labels) <= 1024 or any(len(s) > 128 for s in labels):
                raise ValueError('Unexpected label inventory')
            result[name] = {'sha256': hashlib.sha256(raw).hexdigest(), 'line_count': len(labels),
                            'person_indices': [i for i, label in enumerate(labels) if label.strip() == 'person']}
        return result


def inspect_graph(data):
    r = Reader(data)
    root = r.target(0)
    graphs = r.vector(root, 2, 'I', 16)
    if r.value(root, 0, 'I', 0) != 3 or len(graphs) != 1:
        raise ValueError('Unsupported graph')
    codes = r.vector(root, 1, 'I', 1024)
    graph = graphs[0]
    outputs = r.vector(graph, 2, 'i', 16)
    custom = []
    for op in r.vector(graph, 3, 'I', 8192):
        idx = r.value(op, 0, 'I', 0)
        if idx >= len(codes):
            raise ValueError('Invalid operator code index')
        code = codes[idx]
        if max(r.value(code, 0, 'b', 0), r.value(code, 3, 'i', 0)) == 32:
            custom.append({'name': r.text(code, 1), 'version': r.value(code, 2, 'i', 1),
                           'output_indices': r.vector(op, 2, 'i', 64)})
    metadata = None
    for entry in r.vector(root, 6, 'I', 128):
        if r.text(entry, 0) != 'TFLITE_METADATA':
            continue
        buffers = r.vector(root, 4, 'I', 8192)
        idx = r.value(entry, 1, 'I', 0)
        if metadata is not None or idx >= len(buffers):
            raise ValueError('Ambiguous or invalid metadata buffer')
        pos = r.indirect(buffers[idx], 0)
        if pos is None:
            raise ValueError('Missing inline metadata')
        size = r.scalar(pos, 'I')
        if not 8 <= size <= MAX_METADATA:
            raise ValueError('Metadata outside inspection limit')
        r.bounds(pos+4, size)
        metadata = describe_metadata(data[pos+4:pos+4+size])
    names = [f['name'] for t in metadata['outputs'] for f in t['associated_files'] if f['type_code'] == 3] if metadata else []
    return {'graph_output_indices': outputs, 'custom_operators': custom, 'metadata': metadata,
            'label_evidence': associated_labels(data, names), 'status': 'REVIEW_REQUIRED',
            'license_verified': False, 'tensor_contract_verified': False, 'runtime_authorized': False}


def main():
    p = argparse.ArgumentParser()
    p.add_argument('model', type=Path)
    p.add_argument('report', type=Path)
    args = p.parse_args()
    with args.model.open('rb') as stream:
        data = stream.read(EXPECTED_BYTES+1)
    if len(data) != EXPECTED_BYTES or hashlib.sha256(data).hexdigest() != EXPECTED_SHA:
        raise SystemExit('Alternative candidate identity changed')
    report = inspect_graph(data)
    report.update(bytes=len(data), sha256=EXPECTED_SHA)
    output = json.dumps(report, indent=2, allow_nan=False)+'\n'
    args.report.write_text(output)
    print(output)


if __name__ == '__main__':
    main()
