import hashlib
import io
import struct
import unittest
import zipfile
from package_policy import inspect_package


def archive(entries):
    out = io.BytesIO()
    with zipfile.ZipFile(out, 'w') as z:
        for name, value in entries:
            z.writestr(name, value)
    return out.getvalue()


def elf(align=16384):
    ident = b'\x7fELF\x02\x01\x01' + b'\0' * 9
    head = struct.pack('<16sHHIQQQIHHHHHH', ident, 3, 183, 1, 0, 64, 0, 0, 64, 56, 2, 0, 0, 0)
    load = struct.pack('<IIQQQQQQ', 1, 6, 0, 0, 0, 176, 4096, align)
    relro = struct.pack('<IIQQQQQQ', 0x6474e552, 4, 0, 0, 0, 176, 4096, 1)
    return head + load + relro


MANIFEST = b'<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="ai.onnxruntime"><uses-sdk android:minSdkVersion="24"/><application/></manifest>'
NAMES = ['libonnxruntime.so', 'libonnxruntime4j_jni.so']


def fixture(manifest=MANIFEST, classes=None, extra=(), lib=None):
    if classes is None:
        classes = [('ai/onnxruntime/OrtEnvironment.class', b'fixture')]
    if lib is None:
        lib = elf()
    entries = [('AndroidManifest.xml', manifest), ('classes.jar', archive(classes))]
    entries += [('jni/arm64-v8a/' + name, lib) for name in NAMES]
    return archive(entries + list(extra)), {name: hashlib.sha256(lib).hexdigest() for name in NAMES}


class PackageTest(unittest.TestCase):
    def test_candidate(self):
        data, hashes = fixture()
        report = inspect_package(data, hashes)
        self.assertEqual(report['status'], 'REVIEW_REQUIRED')
        self.assertFalse(report['runtime_authorized'])
        self.assertFalse(report['license_verified'])
        self.assertEqual(report['native_abis'], ['arm64-v8a'])

    def test_reject(self):
        cases = [fixture(manifest=MANIFEST.replace(b'<application/>', b'<uses-permission android:name="android.permission.INTERNET"/><application/>')),
                 fixture(manifest=MANIFEST.replace(b'<application/>', b'<application><provider android:name="ai.onnxruntime.TelemetryInitializer"/></application>')),
                 fixture(manifest=MANIFEST.replace(b'<application/>', b'<application android:name="SomeApplication"/>')),
                 fixture(classes=[('ai/onnxruntime/OrtEnvironment.class', b'x'), ('ai/onnxruntime/telemetry/HttpClient.class', b'x')]),
                 fixture(classes=[('ai/onnxruntime/OrtEnvironment.class', b'x'), ('ai/onnxruntime/TelemetryInitializer.class', b'x')]),
                 fixture(extra=[('jni/x86_64/libonnxruntime.so', b'x')]),
                 fixture(extra=[('libs/extra.jar', b'x')]),
                 fixture(extra=[('../outside', b'x')]),
                 fixture(lib=elf(4096))]
        data, hashes = fixture()
        cases.append((data, {**hashes, NAMES[0]: '0' * 64}))
        for data, hashes in cases:
            with self.subTest(data=len(data)), self.assertRaises(ValueError):
                inspect_package(data, hashes)
