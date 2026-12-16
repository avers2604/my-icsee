"""Generate a review-only operator seed from the exact unoptimized candidate."""
import argparse
from pathlib import Path
import re

from inspect_onnx import EXPECTED_BYTES, EXPECTED_SHA, candidate_report


def render_config(report):
    if report['bytes'] != EXPECTED_BYTES or report['sha256'] != EXPECTED_SHA:
        raise ValueError('Unexpected candidate identity')
    if report['opsets'] != {'ai.onnx': 12} or set(report['operators']) != {'ai.onnx'}:
        raise ValueError('Unexpected operator domains or opset')
    ops = report['operators']['ai.onnx']
    if not 1 <= len(ops) <= 256 or any(
            not re.fullmatch(r'[A-Za-z][A-Za-z0-9_]{0,127}', name) or
            type(count) is not int or count < 1 for name, count in ops.items()):
        raise ValueError('Invalid operator inventory')
    if type(report['node_count']) is not int or sum(ops.values()) != report['node_count']:
        raise ValueError('Incomplete operator inventory')
    return 'ai.onnx;12;' + ','.join(sorted(ops)) + '\n'


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('model', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    with args.model.open('rb') as stream:
        data = stream.read(EXPECTED_BYTES + 1)
    result = render_config(candidate_report(data))
    args.output.write_text(result, encoding='ascii')
    print(result, end='')


if __name__ == '__main__':
    main()
