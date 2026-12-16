"""Fail-closed gate for the isolated ARM64 CPU configuration, not a binary audit."""
import argparse
import json
from pathlib import Path

REQUIRED = {
    'ANDROID_ABI': 'arm64-v8a',
    'ANDROID_PLATFORM': 'android-30',
    'CMAKE_BUILD_TYPE': 'Release',
    'onnxruntime_USE_TELEMETRY': 'OFF',
    'onnxruntime_USE_NNAPI_BUILTIN': 'OFF',
    'onnxruntime_USE_XNNPACK': 'OFF',
    'onnxruntime_USE_WEBGPU': 'OFF',
    'onnxruntime_BUILD_JAVA': 'ON',
    'onnxruntime_BUILD_SHARED_LIB': 'ON',
    'onnxruntime_USE_VCPKG': 'ON',
}


def verify_cache(text):
    found = {}
    for line in text.splitlines():
        if not line or line.startswith(('#', '//')):
            continue
        key_type, separator, value = line.partition('=')
        key, colon, kind = key_type.partition(':')
        if key not in REQUIRED:
            continue
        if not separator or not colon or not kind or key in found or value != REQUIRED[key]:
            raise ValueError('Unexpected or duplicate cache entry: ' + key)
        found[key] = value
    if found != REQUIRED:
        raise ValueError('Missing required cache entries: ' + ', '.join(sorted(REQUIRED.keys() - found.keys())))
    return found


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('cache', type=Path)
    parser.add_argument('report', type=Path)
    args = parser.parse_args()
    with args.cache.open('rb') as stream:
        raw = stream.read(2 * 1024 * 1024 + 1)
    if len(raw) > 2 * 1024 * 1024:
        raise ValueError('Cache exceeds review limit')
    values = verify_cache(raw.decode('utf-8'))
    args.report.write_text(json.dumps({'status': 'CONFIGURATION_ONLY', 'values': values}, indent=2) + '\n')


if __name__ == '__main__':
    main()
