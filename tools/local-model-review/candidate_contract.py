"""Conservative shape triage; semantic labels and output meanings are never inferred."""
import argparse
import hashlib
import json
from math import prod
from pathlib import Path

from inspect_model import inspect_model, MAX_BYTES


def static_tensor(t):
    shape = t['shape']
    return (bool(shape) and all(type(d) is int and d > 0 for d in shape)
            and t['shape_signature'] in ([], shape) and not t['is_variable'])


def classify(report):
    inputs, outputs = report['inputs'], report['outputs']
    result = dict(shape_status='INCOMPATIBLE', tensor_contract_verified=False,
                  license_verified=False, runtime_authorized=False)
    if len(inputs) != 1 or len(outputs) not in (2,4):
        return result
    tensors = inputs + outputs
    if len({t['index'] for t in tensors}) != len(tensors) or not all(static_tensor(t) for t in tensors):
        return result
    if inputs[0]['shape'] != [1,320,320,3] or inputs[0]['type_code'] != 3:
        return result
    if any(t['type_code'] != 0 for t in outputs):
        return result
    shapes = sorted(t['shape'] for t in outputs)
    result['output_bytes'] = sum(prod(t['shape'])*4 for t in outputs)
    if shapes == [[1,19206,4],[1,19206,90]]:
        result['shape_status'] = 'RAW_OUTPUTS_UNSUPPORTED'
        return result
    if len(outputs) != 4:
        return result
    boxes = [t for t in outputs if len(t['shape']) == 3 and t['shape'][0] == 1 and t['shape'][2] == 4]
    if len(boxes) != 1:
        return result
    n = boxes[0]['shape'][1]
    if not 1 <= n <= 64 or shapes != sorted([[1,n,4],[1,n],[1,n],[1]]):
        return result
    result.update(shape_status='POSTPROCESSED_SHAPE_CANDIDATE', capacity=n,
                  box_shape_tensor_index=boxes[0]['index'],
                  vector_tensor_indices=sorted(t['index'] for t in outputs if t['shape']==[1,n]),
                  count_shape_tensor_index=next(t['index'] for t in outputs if t['shape']==[1]))
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('model', type=Path)
    parser.add_argument('output', type=Path)
    parser.add_argument('--source', required=True)
    args = parser.parse_args()
    with args.model.open('rb') as stream:
        data = stream.read(MAX_BYTES+1)
    report = inspect_model(data)
    report.update(classify(report))
    report.update(source=args.source, bytes=len(data), sha256=hashlib.sha256(data).hexdigest())
    output = json.dumps(report, indent=2, allow_nan=False)+'\n'
    args.output.write_text(output)
    print(output)


if __name__ == '__main__':
    main()
