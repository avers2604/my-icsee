#!/usr/bin/env python3
"""Validate JNI timing rows against the shared synthetic RTP workload."""
import argparse
import json
from pathlib import Path
import statistics
from rtp_bench_summary import expected_checksum, SIZES, OPERATIONS, ACCEPTED, SAMPLES

GROUPS = (1, 8, 32)


def summarize(text):
    if len(text) > 16384:
        raise ValueError('Oversized JNI timing report')
    rows = {}
    for line in text.splitlines():
        mode, size, ops, accepted, checksum, samples = line.split('\t')
        size, ops, accepted, checksum = map(int, (size, ops, accepted, checksum))
        if mode not in tuple(f'jni-packed-{g}' for g in GROUPS) or size not in SIZES:
            raise ValueError('Unexpected mode or payload size')
        group = int(mode.rsplit('-', 1)[1])
        key = (size, group)
        if key in rows or (ops, accepted, checksum) != (OPERATIONS, ACCEPTED, expected_checksum(size)):
            raise ValueError('Duplicate row or workload mismatch')
        durations = [int(x) for x in samples.split(',')]
        if len(durations) != SAMPLES or any(not 0 < n <= 120_000_000_000 for n in durations):
            raise ValueError('Invalid timing samples')
        rows[key] = {'mode': mode, 'payload_bytes': size, 'group_packets': group,
                     'jni_calls_per_batch': ops // group, 'operations_per_batch': ops,
                     'accepted_per_batch': accepted, 'checksum': checksum,
                     'batch_median_ns_per_operation': round(statistics.median(durations) / ops, 2),
                     'batch_p95_ns_per_operation': round(sorted(durations)[19] / ops, 2),
                     'batch_durations_ns': durations}
    if set(rows) != {(size, group) for size in SIZES for group in GROUPS}:
        raise ValueError('Incomplete JNI timings')
    return {'scope': 'host packed JNI including copies and metadata validation; not Android or packet p95',
            'results': [rows[size, group] for size in SIZES for group in GROUPS]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('report', type=Path)
    args = parser.parse_args()
    with args.report.open(encoding='ascii') as handle:
        result = summarize(handle.read(16385))
    print(json.dumps(result, indent=2))


if __name__ == '__main__':
    main()
