import struct
import unittest
from android_elf import inspect, inspect_exports, EXPORT


def fixture(align=16384, machine=183, load_flags=5, stack_flags=6, needed='libc.so'):
    data = bytearray(512)
    ident = b'\x7fELF\x02\x01\x01' + bytes(9)
    struct.pack_into('<16sHHIQQQIHHHHHH', data, 0, ident, 3, machine, 1, 0, 64, 0, 0, 64, 56, 5, 0, 0, 0)
    segments = [
        (1, load_flags, 0, 0, 0, 384, 384, align),
        (1, 6, 384, 16768, 0, 128, 128, align),
        (2, 6, 384, 16768, 0, 80, 80, 8),
        (0x6474e551, stack_flags, 0, 0, 0, 0, 0, 0),
        (0x6474e552, 4, 384, 16768, 0, 128, 128, 1),
    ]
    for i, segment in enumerate(segments):
        struct.pack_into('<IIQQQQQQ', data, 64 + i * 56, *segment)
    names = b'\0' + needed.encode('ascii') + b'\0libprobe.so\0'
    data[464:464 + len(names)] = names
    for i, tag in enumerate([(5, 16848), (10, len(names)), (1, 1), (14, len(needed) + 2), (0, 0)]):
        struct.pack_into('<qQ', data, 384 + 16 * i, *tag)
    return bytes(data)


class ElfTest(unittest.TestCase):
    def test_valid(self):
        info = inspect(fixture())
        self.assertEqual(info['needed'], ['libc.so'])
        self.assertEqual(info['soname'], 'libprobe.so')
        self.assertEqual(info['load_alignments'], [16384, 16384])

    def test_wrong_abi_or_page(self):
        for raw in (fixture(machine=62), fixture(align=4096), fixture(align=16383)):
            with self.assertRaises(ValueError):
                inspect(raw)

    def test_executable_writable_or_stack(self):
        for raw in (fixture(load_flags=7), fixture(stack_flags=7)):
            with self.assertRaises(ValueError):
                inspect(raw)

    def test_exports(self):
        self.assertEqual(inspect_exports(EXPORT + " T 1234 8\n"), [EXPORT])
        for text in ("", EXPORT + " U", EXPORT + " T 1 1\nextra T 2 2"):
            with self.assertRaises(ValueError):
                inspect_exports(text)

    def test_dependency_allowlist(self):
        with self.assertRaises(ValueError):
            inspect(fixture(needed='libunknown.so'))

    def test_dynamic_policy(self):
        for tag in (15, 22, 29):
            raw = bytearray(fixture())
            struct.pack_into('<qQ', raw, 432, tag, 1)
            with self.assertRaises(ValueError):
                inspect(raw)

    def test_truncation_and_invalid_tables(self):
        raw = bytearray(fixture())
        for malformed in (b'', bytes(raw[:63]), bytes(raw[:450])):
            with self.assertRaises(ValueError):
                inspect(malformed)
        struct.pack_into('<Q', raw, 32, 2**64 - 1)
        with self.assertRaises(ValueError):
            inspect(raw)


if __name__ == '__main__':
    unittest.main()
