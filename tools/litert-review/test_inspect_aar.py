import io
import struct
import unittest
import zipfile
from inspect_aar import inspect_aar, elf64_arm64, candidate_report


def elf(align=16384, machine=183, offset=0, address=0):
    ident = b'\x7fELF\x02\x01\x01' + b'\0'*9
    header = struct.pack('<16sHHIQQQIHHHHHH', ident, 3, machine, 1, 0, 64, 0, 0, 64, 56, 1, 0, 0, 0)
    ph = struct.pack('<IIQQQQQQ', 1, 5, offset, address, 0, 120, 120, align)
    return header + ph


def aar(entries):
    out = io.BytesIO()
    with zipfile.ZipFile(out, 'w') as archive:
        for name, data in entries:
            archive.writestr(name, data)
    return out.getvalue()


class InspectionTest(unittest.TestCase):
    def test_alignment(self):
        self.assertTrue(elf64_arm64(elf())['load_segments_16k_aligned'])
        self.assertFalse(elf64_arm64(elf(4096))['load_segments_16k_aligned'])
        self.assertFalse(elf64_arm64(elf(address=4096))['load_segments_16k_aligned'])

    def test_relro_alignment_and_writable_tail(self):
        def library(end, load_end):
            ident = b'\x7fELF\x02\x01\x01' + b'\0'*9
            header = struct.pack('<16sHHIQQQIHHHHHH', ident, 3, 183, 1, 0, 64, 0, 0, 64, 56, 2, 0, 0, 0)
            load = struct.pack('<IIQQQQQQ', 1, 6, 0, 0, 0, 176, load_end, 16384)
            relro = struct.pack('<IIQQQQQQ', 0x6474e552, 4, 0, 0, 0, 176, end, 1)
            return header + load + relro
        self.assertEqual(elf64_arm64(elf())['relro_status'], 'ABSENT')
        self.assertEqual(elf64_arm64(library(16384, 20000))['relro_status'], 'ALIGNED')
        self.assertEqual(elf64_arm64(library(4096, 4096))['relro_status'], 'NO_WRITABLE_TAIL')
        self.assertEqual(elf64_arm64(library(4096, 8192))['relro_status'], 'WRITABLE_TAIL')
        self.assertEqual(elf64_arm64(library(8192, 4096))['relro_status'], 'UNRESOLVED')

    def test_candidate_identity_policy(self):
        data = aar([('AndroidManifest.xml', b'<manifest/>')])
        result = candidate_report(data, '2.4.2')
        self.assertEqual(result['candidate_version'], '2.4.2')
        self.assertEqual(result['identity_status'], 'OBSERVED_ONLY')
        self.assertFalse(result['runtime_authorized'])
        with self.assertRaises(ValueError):
            candidate_report(data, '1.4.2')
        with self.assertRaises(ValueError):
            candidate_report(data, 'latest')

    def test_invalid_elf(self):
        for data in [elf()[:64], elf(machine=62), elf(offset=1), elf(align=17000), b'bad']:
            with self.subTest(data=len(data)), self.assertRaises(ValueError):
                elf64_arm64(data)

    def test_review_only_archive(self):
        report = inspect_aar(aar([('AndroidManifest.xml', b'<manifest/>'), ('classes.jar', b'not loaded'),
                                  ('jni/arm64-v8a/libexample.so', elf()), ('jni/x86_64/libexample.so', b'not loaded'),
                                  ('META-INF/LICENSE', b'example')]))
        self.assertEqual(report['native_abis'], ['arm64-v8a', 'x86_64'])
        self.assertTrue(report['arm64_all_load_segments_16k_aligned'])
        self.assertEqual(report['notice_entries'], ['META-INF/LICENSE'])
        self.assertFalse(report['runtime_authorized'])
        self.assertFalse(inspect_aar(aar([('AndroidManifest.xml', b'<manifest/>')]))['arm64_all_load_segments_16k_aligned'])

    def test_reject_unsafe_archive(self):
        for entries in [[('../outside', b'x')], [('jni/arm64-v8a/bad.so', b'bad')], [('x', b'x')]]:
            with self.subTest(entries=entries), self.assertRaises(ValueError):
                inspect_aar(aar(entries))


if __name__ == '__main__':
    unittest.main()
