"""Review a source-built ARM64 AAR without executing or extracting its contents."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / 'litert-review'))
from inspect_aar import inspect_aar, MAX_BYTES

NATIVE = {'libonnxruntime.so', 'libonnxruntime4j_jni.so'}
PREFIX = 'jni/arm64-v8a/'
ANDROID = '{http://schemas.android.com/apk/res/android}'


def names_checked(archive, limit):
    entries = archive.infolist()
    names = [e.filename for e in entries]
    if len(names) > 4096 or len(names) != len(set(names)) or sum(e.file_size for e in entries) > limit:
        raise ValueError('Unexpected archive inventory')
    if any(n.startswith('/') or '\\' in n or '..' in n.split('/') for n in names):
        raise ValueError('Unsafe archive path')
    return set(names)


def bounded_read(archive, name, limit):
    if archive.getinfo(name).file_size > limit:
        raise ValueError('Entry too large: ' + name)
    return archive.read(name)


def verify_manifest(raw):
    if b'<!' in raw or len(raw) > 65536:
        raise ValueError('Unsupported manifest')
    root = ET.fromstring(raw)
    if root.tag != 'manifest' or root.get('package') != 'ai.onnxruntime':
        raise ValueError('Unexpected manifest identity')
    seen = set()
    for child in root:
        if child.tag not in ('uses-sdk', 'application') or child.tag in seen or len(child):
            raise ValueError('Unexpected permission or manifest component')
        seen.add(child.tag)
        if child.tag == 'application' and any(a not in (ANDROID + 'hasCode',) for a in child.attrib):
            raise ValueError('Unexpected application attributes')


def inspect_package(data, expected_hashes):
    if set(expected_hashes) != NATIVE or any(not re.fullmatch('[a-f0-9]{64}', v) for v in expected_hashes.values()):
        raise ValueError('Unexpected native hash list')
    report = inspect_aar(data)
    if report['native_abis'] != ['arm64-v8a'] or set(report['arm64_libraries']) != {PREFIX + n for n in NATIVE}:
        raise ValueError('Unexpected native library set')
    for name in NATIVE:
        lib = report['arm64_libraries'][PREFIX + name]
        if lib['sha256'] != expected_hashes[name] or not lib['load_segments_16k_aligned'] or lib['relro_status'] not in ('ALIGNED', 'NO_WRITABLE_TAIL'):
            raise ValueError('Native identity or ELF policy mismatch: ' + name)
    with zipfile.ZipFile(io.BytesIO(data)) as aar:
        names = names_checked(aar, 2 * MAX_BYTES)
        if {n for n in names if n.endswith('.jar')} != {'classes.jar'} or {n for n in names if n.endswith('.so')} != {PREFIX + n for n in NATIVE}:
            raise ValueError('Unexpected embedded code')
        verify_manifest(bounded_read(aar, 'AndroidManifest.xml', 65536))
        classes = bounded_read(aar, 'classes.jar', 16 * 1024 * 1024)
        with zipfile.ZipFile(io.BytesIO(classes)) as jar:
            entries = names_checked(jar, 32 * 1024 * 1024)
            if 'ai/onnxruntime/OrtEnvironment.class' not in entries:
                raise ValueError('Missing runtime API')
            if any('telemetry' in n.lower() or n.endswith(('.so', '.jar', '.dex')) for n in entries):
                raise ValueError('Unexpected telemetry or nested code entry')
        report.update(classes_sha256=hashlib.sha256(classes).hexdigest(),
                      manifest_policy='PASS', java_entry_policy='PASS', native_identity_policy='PASS',
                      license_verified=False, runtime_authorized=False)
        return report


def main():
    p = argparse.ArgumentParser()
    p.add_argument('aar', type=Path)
    p.add_argument('native_hashes', type=Path)
    p.add_argument('report', type=Path)
    args = p.parse_args()
    hashes = {}
    for line in args.native_hashes.read_text().splitlines():
        digest, path = line.split(maxsplit=1)
        name = Path(path).name
        if name in hashes:
            raise ValueError('Duplicate native hash')
        hashes[name] = digest
    with args.aar.open('rb') as stream:
        data = stream.read(MAX_BYTES + 1)
    result = inspect_package(data, hashes)
    args.report.write_text(json.dumps(result, indent=2) + '\n')


if __name__ == '__main__':
    main()
