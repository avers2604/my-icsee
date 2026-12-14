#!/usr/bin/env python3
"""Summarize root-level JaCoCo counters, not nested duplicate totals."""
import argparse
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

MAX_BYTES = 32 * 1024 * 1024
DOCTYPE = '<!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd">'
COUNTERS = ('INSTRUCTION', 'BRANCH', 'LINE', 'COMPLEXITY', 'METHOD', 'CLASS')


def summarize(raw):
    if not 0 < len(raw) <= MAX_BYTES:
        raise ValueError('Invalid report size')
    try:
        text = raw.decode('utf-8-sig').replace(DOCTYPE, '', 1)
        if '\x00' in text or '<!DOCTYPE' in text.upper() or '<!ENTITY' in text.upper():
            raise ValueError('Unexpected XML declaration')
        root = ET.fromstring(text)
    except (UnicodeError, ET.ParseError) as error:
        raise ValueError('Malformed JaCoCo XML') from error
    if root.tag != 'report':
        raise ValueError('Expected JaCoCo report')
    result = {}
    for node in root.findall('counter'):
        kind = node.get('type')
        if kind not in COUNTERS or kind in result:
            raise ValueError('Unexpected or duplicate counter')
        values = [node.get(k, '') for k in ('covered', 'missed')]
        if not all(re.fullmatch(r'[0-9]{1,12}', v) for v in values):
            raise ValueError('Invalid counter')
        covered, missed = map(int, values)
        total = covered + missed
        if total <= 0:
            raise ValueError('Empty counter')
        result[kind] = {'covered': covered, 'missed': missed, 'percent': round(100 * covered / total, 2)}
    if not {'INSTRUCTION', 'BRANCH', 'LINE'} <= result.keys():
        raise ValueError('Missing required counters')
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('report', type=Path)
    args = parser.parse_args()
    try:
        with args.report.open('rb') as source:
            result = summarize(source.read(MAX_BYTES + 1))
    except (OSError, ValueError) as error:
        print('Coverage summary failed: ' + type(error).__name__, file=sys.stderr)
        return 1
    print(json.dumps(result, indent=2, sort_keys=True))
    return 0


if __name__ == '__main__':
    sys.exit(main())
