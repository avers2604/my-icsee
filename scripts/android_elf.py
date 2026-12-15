#!/usr/bin/env python3
"""Review-only structural gate for the isolated Android ARM64 JNI probe."""
import argparse
import hashlib
import json
from pathlib import Path
import struct
import subprocess

LIMIT = 16 * 1024 * 1024
PAGE = 16384
ALLOWED_NEEDED = {'libc.so', 'libdl.so', 'libm.so', 'liblog.so', 'libandroid.so'}
EXPORT = 'Java_myicsee_probe_BatchProbe_parseBatch'


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def inspect(raw):
    require(64 <= len(raw) <= LIMIT, 'Invalid ELF size')
    require(raw[:7] == b'\x7fELF\x02\x01\x01', 'Expected little-endian ELF64')
    _, kind, machine, version, _, phoff, _, _, ehsize, phsize, phcount, _, _, _ = struct.unpack_from('<16sHHIQQQIHHHHHH', raw)
    require((kind, machine, version, ehsize, phsize) == (3, 183, 1, 64, 56), 'Expected AArch64 shared ELF')
    require(1 <= phcount <= 128 and phoff >= 64 and phoff + phcount * phsize <= len(raw), 'Invalid program headers')
    loads, dynamic, stacks, relros = [], [], [], []
    for i in range(phcount):
        tag, flags, offset, addr, _, filesz, memsz, align = struct.unpack_from('<IIQQQQQQ', raw, phoff + i * phsize)
        require(offset <= len(raw) and filesz <= len(raw) - offset, 'Segment outside file')
        if tag == 1:
            require(filesz <= memsz and addr + memsz <= 2**64, 'Invalid load extent')
            require(align >= PAGE and align & (align - 1) == 0 and offset % align == addr % align, 'Incompatible load alignment')
            require(flags & 3 != 3, 'Writable executable segment')
            loads.append((offset, addr, filesz, flags, align))
        elif tag == 2:
            dynamic.append((offset, filesz))
        elif tag == 3:
            raise ValueError('Unexpected interpreter')
        elif tag == 0x6474e551:
            stacks.append(flags)
        elif tag == 0x6474e552:
            relros.append(memsz)
    require(loads and any(x[3] & 1 for x in loads) and any(x[3] & 2 for x in loads), 'Missing code or data load')
    require(len(stacks) == 1 and not stacks[0] & 1 and len(relros) == 1 and relros[0] > 0, 'Missing NX stack or RELRO')
    require(len(dynamic) == 1, 'Expected one dynamic table')
    offset, size = dynamic[0]
    require(16 <= size <= 16384 and size % 16 == 0, 'Invalid dynamic table size')
    tags = {}
    for pos in range(offset, offset + size, 16):
        tag, value = struct.unpack_from('<qQ', raw, pos)
        if tag == 0:
            break
        tags.setdefault(tag, []).append(value)
    else:
        raise ValueError('Unterminated dynamic table')
    require(not any(tag in tags for tag in (15, 22, 29)) and not any(v & 4 for v in tags.get(30, [])), 'RPATH, RUNPATH or text relocation')
    require(all(len(tags.get(tag, [])) == 1 for tag in (5, 10, 14)), 'Missing or duplicate string metadata')
    straddr, strsize = tags[5][0], tags[10][0]
    require(1 <= strsize <= LIMIT, 'Invalid dynamic string size')
    candidates = [off + straddr - addr for off, addr, filesz, _, _ in loads if addr <= straddr and straddr + strsize <= addr + filesz]
    require(len(candidates) == 1, 'Invalid dynamic string mapping')
    table = raw[candidates[0]:candidates[0] + strsize]

    def name(index):
        require(index < len(table), 'Invalid string offset')
        end = table.find(b'\0', index, min(len(table), index + 256))
        require(end > index, 'Invalid dynamic string')
        return table[index:end].decode('ascii')

    soname = name(tags[14][0])
    needed = [name(x) for x in tags.get(1, [])]
    require(soname == 'libprobe.so', 'Unexpected SONAME')
    require(len(needed) == len(set(needed)) and set(needed) <= ALLOWED_NEEDED, 'Unexpected dependency')
    return {'abi': 'arm64-v8a', 'soname': soname, 'needed': sorted(needed), 'load_alignments': [x[4] for x in loads],
            'bytes': len(raw), 'sha256': hashlib.sha256(raw).hexdigest()}


def inspect_exports(text):
    rows = [line.split() for line in text.splitlines() if line.strip()]
    require(len(rows) == 1 and len(rows[0]) >= 2 and rows[0][:2] == [EXPORT, 'T'], 'Unexpected dynamic exports')
    return [EXPORT]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('library', type=Path)
    parser.add_argument('--nm', required=True)
    args = parser.parse_args()
    with args.library.open('rb') as handle:
        result = inspect(handle.read(LIMIT + 1))
    output = subprocess.run([args.nm, '--dynamic', '--defined-only', '--extern-only', '--format=posix', str(args.library)],
                            check=True, capture_output=True, text=True, timeout=15)
    result['exports'] = inspect_exports(output.stdout)
    print(json.dumps(result, indent=2, sort_keys=True))


if __name__ == '__main__':
    main()
