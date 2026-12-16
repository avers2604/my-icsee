"""Read-only AAR/ARM64 ELF inventory; never extracts or executes libraries."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import struct
import zipfile

MAX_BYTES = 128 * 1024 * 1024
PAGE = 16384


def elf64_arm64(data):
    if len(data) < 64 or data[:7] != b'\x7fELF\x02\x01\x01':
        raise ValueError('Expected little-endian ELF64')
    h = struct.unpack_from('<16sHHIQQQIHHHHHH', data)
    if h[1:4] != (3, 183, 1) or h[8:10] != (64, 56):
        raise ValueError('Expected AArch64 shared object')
    offset, count = h[5], h[10]
    if not 1 <= count <= 1024 or offset < 64 or offset+56*count > len(data):
        raise ValueError('Invalid program header table')
    segments = []
    for i in range(count):
        kind, _, pos, addr, _, size, mem, alignment = struct.unpack_from('<IIQQQQQQ', data, offset+56*i)
        if kind != 1:
            continue
        if pos+size > len(data) or size > mem or (alignment > 1 and alignment & (alignment-1)):
            raise ValueError('Invalid LOAD segment')
        segments.append({'alignment': alignment, 'offset': pos, 'virtual_address': addr,
                         'aligned_16k': alignment >= PAGE and pos % PAGE == addr % PAGE})
    if not segments:
        raise ValueError('No LOAD segments')
    return {'load_segments': segments, 'load_segments_16k_aligned': all(s['aligned_16k'] for s in segments)}


def inspect_aar(data):
    if not 1 <= len(data) <= MAX_BYTES:
        raise ValueError('AAR size outside limit')
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        entries = archive.infolist()
        names = [e.filename for e in entries]
        if len(entries) > 4096 or len(set(names)) != len(names) or sum(e.file_size for e in entries) > 2*MAX_BYTES:
            raise ValueError('Invalid archive inventory')
        if any(n.startswith('/') or '\\' in n or '..' in n.split('/') for n in names):
            raise ValueError('Unsafe archive entry')
        if 'AndroidManifest.xml' not in names:
            raise ValueError('Missing AAR manifest')
        libs = {}
        abis = set()
        for entry in entries:
            match = re.fullmatch(r'jni/([A-Za-z0-9_-]+)/([A-Za-z0-9_.+-]+\.so)', entry.filename)
            if not match:
                continue
            abis.add(match[1])
            if match[1] == 'arm64-v8a':
                raw = archive.read(entry)
                libs[entry.filename] = dict(bytes=len(raw), sha256=hashlib.sha256(raw).hexdigest(), **elf64_arm64(raw))
        return {'bytes': len(data), 'sha256': hashlib.sha256(data).hexdigest(), 'native_abis': sorted(abis),
                'arm64_libraries': libs, 'arm64_all_load_segments_16k_aligned': bool(libs) and all(v['load_segments_16k_aligned'] for v in libs.values()),
                'manifest_present': True, 'classes_jar_present': 'classes.jar' in names,
                'notice_entries': sorted(n for n in names if re.search(r'(^|/)(license|notice|copying)([._-]|$)', n, re.I)),
                'status': 'REVIEW_REQUIRED', 'runtime_authorized': False}


def main():
    p = argparse.ArgumentParser()
    p.add_argument('aar', type=Path)
    p.add_argument('report', type=Path)
    args = p.parse_args()
    with args.aar.open('rb') as stream:
        data = stream.read(MAX_BYTES+1)
    report = inspect_aar(data)
    output = json.dumps(report, indent=2)+'\n'
    args.report.write_text(output)
    print(output)


if __name__ == '__main__':
    main()
