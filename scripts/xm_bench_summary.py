#!/usr/bin/env python3
"""Validate complete synthetic archive demux workloads and summarize host timings."""
import argparse
import json
from pathlib import Path
import statistics

FRAMES = 64
SIZE = 65536
SAMPLES = 21
CHUNKS = (1024, 16384, 65536)
DATE = (28 << 26) | (2 << 22) | (29 << 17)


def expected(chunk):
    length = FRAMES * SIZE + 16 + (FRAMES - 1) * 8
    checksum = DATE + sum(SIZE + 640 + 360 + 25 + 3 + (i * 17) % 256 +
                          (i * 17 + (SIZE - 1) * 31) % 256 for i in range(FRAMES))
    return FRAMES, (length + chunk - 1) // chunk, FRAMES * SIZE, checksum


def summarize(kotlin, rust):
    rows = {}
    for text, language in ((kotlin, 'kotlin'), (rust, 'rust')):
        if len(text) > 16384:
            raise ValueError('Oversized report')
        for line in text.splitlines():
            mode, chunk, frames, chunks, output, checksum, samples = line.split('\t')
            chunk, frames, chunks, output, checksum = map(int, (chunk, frames, chunks, output, checksum))
            key = (language, chunk)
            if mode != language or chunk not in CHUNKS or key in rows:
                raise ValueError('Unexpected or duplicate row')
            if (frames, chunks, output, checksum) != expected(chunk):
                raise ValueError('Workload mismatch')
            times = list(map(int, samples.split(',')))
            if len(times) != SAMPLES or any(not 0 < n <= 120_000_000_000 for n in times):
                raise ValueError('Invalid timing samples')
            median = statistics.median(times)
            rows[key] = {'language': language, 'chunk_bytes': chunk, 'frames_per_batch': frames,
                         'chunks_per_batch': chunks, 'output_bytes_per_batch': output, 'checksum': checksum,
                         'median_ns_per_frame': round(median / frames, 2),
                         'p95_batch_average_ns_per_frame': round(sorted(times)[19] / frames, 2),
                         'median_output_mib_per_second': round(output * 1e9 / median / (1024 ** 2), 2),
                         'batch_durations_ns': times}
    if set(rows) != {(language, chunk) for language in ('kotlin', 'rust') for chunk in CHUNKS}:
        raise ValueError('Incomplete benchmark')
    return {'scope': 'host synthetic XM demux, p95 of batch averages, no JNI or decoder',
            'results': [rows[language, chunk] for chunk in CHUNKS for language in ('kotlin', 'rust')]}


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
