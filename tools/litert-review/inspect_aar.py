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
EXPECTED_BYTES = 8305790
EXPECTED_SHA = '9b02cdf9db0a698b341b59e75c54ab8221d6304577cc43830d01024caf1fca74'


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
    writable = []
    relro = []
    for i in range(count):
        kind, flags, pos, addr, _, size, mem, alignment = struct.unpack_from('<IIQQQQQQ', data, offset+56*i)
        if kind not in (1, 0x6474e552):
            continue
        if addr + mem > 1 << 64:
            raise ValueError('Segment address overflow')
        if kind == 0x6474e552:
            if not mem or size > mem or pos+size > len(data):
                raise ValueError('Invalid RELRO segment')
            relro.append((addr, addr+mem))
            continue
        if flags & 2:
            writable.append((addr, addr+mem))
        if pos+size > len(data) or size > mem or (alignment > 1 and alignment & (alignment-1)):
            raise ValueError('Invalid LOAD segment')
        segments.append({'alignment': alignment, 'offset': pos, 'virtual_address': addr,
                         'aligned_16k': alignment >= PAGE and pos % PAGE == addr % PAGE})
    if not segments:
        raise ValueError('No LOAD segments')
    status = relro_status(relro, writable)
    return {'load_segments': segments, 'load_segments_16k_aligned': all(s['aligned_16k'] for s in segments),
            'relro_ranges': [{'start': start, 'end': end, 'end_remainder_16k': end % PAGE} for start, end in relro],
            'relro_status': status}


def relro_status(relro, writable):
    if not relro:
        return 'ABSENT'
    if len(relro) != 1:
        return 'UNRESOLVED'
    start, end = relro[0]
    containing = [w for w in writable if w[0] <= start and end <= w[1]]
    if len(containing) != 1:
        return 'UNRESOLVED'
    if end % PAGE == 0:
        return 'ALIGNED'
    page_end = end + PAGE - end % PAGE
    if any(lo < page_end and hi > end for lo, hi in writable):
        return 'WRITABLE_TAIL'
    return 'NO_WRITABLE_TAIL'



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


def candidate_report(data, version):
    if version not in ('1.4.2', '2.4.2'):
        raise ValueError('Unlisted runtime candidate')
    if version == '1.4.2' and (len(data) != EXPECTED_BYTES or hashlib.sha256(data).hexdigest() != EXPECTED_SHA):
        raise ValueError('LiteRT AAR differs from recorded identity')
    report = inspect_aar(data)
    report.update(candidate_version=version, identity_status='PINNED_MATCH' if version == '1.4.2' else 'OBSERVED_ONLY')
    return report


def main():
    p = argparse.ArgumentParser()
    p.add_argument('aar', type=Path)
    p.add_argument('report', type=Path)
    p.add_argument('--candidate-version', choices=('1.4.2', '2.4.2'), default='1.4.2')
    args = p.parse_args()
    with args.aar.open('rb') as stream:
        data = stream.read(MAX_BYTES+1)
    report = candidate_report(data, args.candidate_version)
    output = json.dumps(report, indent=2)+'\n'
    args.report.write_text(output)
    print(output)


if __name__ == '__main__':
    main()
