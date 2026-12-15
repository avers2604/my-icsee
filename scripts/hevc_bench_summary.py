#!/usr/bin/env python3
"""Validate complete synthetic HEVC assembly workloads and summarize host timings."""
import argparse
import json
from pathlib import Path
import statistics

FRAMES = 128
SAMPLES = 21
WORKLOADS = {'single': (1, (1400,), (38,)),
             'aggregate': (1, (640, 640), (38, 40)),
             'fragmented': (48, (67058,), (38,))}


def expected(name):
    packets, sizes, headers = WORKLOADS[name]
    checksum = sum(frame * 3000 + 1 + len(sizes) + sum(n + h + 7 for n, h in zip(sizes, headers))
                   for frame in range(FRAMES))
    return FRAMES, FRAMES * packets, sum(sizes), checksum


def summarize(kotlin, rust):
    rows = {}
    for text, language in ((kotlin, 'kotlin'), (rust, 'rust')):
        if len(text) > 16384:
            raise ValueError('Oversized report')
        for line in text.splitlines():
            mode, workload, frames, packets, size, checksum, samples = line.split('\t')
            key = (language, workload)
            if mode != language or workload not in WORKLOADS or key in rows:
                raise ValueError('Unexpected or duplicate row')
            if tuple(map(int, (frames, packets, size, checksum))) != expected(workload):
                raise ValueError('Workload mismatch')
            durations = list(map(int, samples.split(',')))
            if len(durations) != SAMPLES or any(not 0 < n <= 120_000_000_000 for n in durations):
                raise ValueError('Invalid timing samples')
            rows[key] = {'language': language, 'workload': workload, 'frames_per_batch': int(frames),
                         'packets_per_batch': int(packets), 'output_bytes_per_frame': int(size),
                         'checksum': int(checksum), 'median_ns_per_frame': round(statistics.median(durations) / FRAMES, 2),
                         'p95_batch_average_ns_per_frame': round(sorted(durations)[19] / FRAMES, 2),
                         'batch_durations_ns': durations}
    if set(rows) != {(language, name) for language in ('kotlin', 'rust') for name in WORKLOADS}:
        raise ValueError('Incomplete benchmark')
    return {'scope': 'host synthetic HEVC assembly only; p95 of batch averages, no JNI or decoder',
            'results': [rows[language, name] for name in WORKLOADS for language in ('kotlin', 'rust')]}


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
