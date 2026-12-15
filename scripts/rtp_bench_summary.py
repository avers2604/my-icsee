#!/usr/bin/env python3
"""Validate host benchmark output and summarize batch-average latency, not packet p95."""
import argparse
import json
from pathlib import Path
import statistics

SIZES = (320, 1400, 16384)
MODES = ('kotlin-copy', 'kotlin-borrow', 'rust-copy', 'rust-borrow')
OPERATIONS = 2048
ACCEPTED = 1792
SAMPLES = 21


def expected_checksum(size):
    return 32 * sum(i + i * 9000 + 123 + int(i % 2 == 0) + size +
                    (i * 17) % 256 + (i * 17 + (size - 1) * 31) % 256
                    for i in range(64) if i % 8 != 0)


def summarize(kotlin, rust):
    rows = {}
    for text, modes in ((kotlin, MODES[:2]), (rust, MODES[2:])):
        if len(text) > 16384:
            raise ValueError('Oversized timing report')
        for line in text.splitlines():
            mode, size, ops, accepted, checksum, samples = line.split('\t')
            size, ops, accepted, checksum = map(int, (size, ops, accepted, checksum))
            key = (mode, size)
            if mode not in modes or size not in SIZES or key in rows:
                raise ValueError('Unexpected or duplicate row')
            if (ops, accepted, checksum) != (OPERATIONS, ACCEPTED, expected_checksum(size)):
                raise ValueError('Workload mismatch')
            durations = [int(x) for x in samples.split(',')]
            if len(durations) != SAMPLES or any(not 0 < n <= 120_000_000_000 for n in durations):
                raise ValueError('Invalid timing samples')
            ordered = sorted(durations)
            rows[key] = {'mode': mode, 'payload_bytes': size, 'operations_per_batch': ops,
                         'accepted_per_batch': accepted, 'checksum': checksum,
                         'batch_median_ns_per_operation': round(statistics.median(durations) / ops, 2),
                         'batch_p95_ns_per_operation': round(ordered[19] / ops, 2),
                         'batch_durations_ns': durations}
    if set(rows) != {(mode, size) for mode in MODES for size in SIZES}:
        raise ValueError('Incomplete benchmark')
    return {'scope': 'host microbenchmark; p95 of batch averages, not per-packet latency or JNI',
            'results': [rows[mode, size] for size in SIZES for mode in MODES]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('kotlin', type=Path)
    parser.add_argument('rust', type=Path)
    args = parser.parse_args()
    def read(path):
        with path.open(encoding='ascii') as handle:
            return handle.read(16385)
    print(json.dumps(summarize(read(args.kotlin), read(args.rust)), indent=2))


if __name__ == '__main__':
    main()
