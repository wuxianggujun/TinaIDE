import io
import struct
import unittest

from package_android import verify_executable


def executable(*, machine=62, align=16384, address=16384, kind=1):
    header = bytearray(64)
    header[:6] = b"\x7fELF\x02\x01"
    struct.pack_into("<H", header, 18, machine)
    struct.pack_into("<Q", header, 32, 64)
    struct.pack_into("<HH", header, 54, 56, 2)
    first = struct.pack("<II6Q", kind, 5, 0, 0, 0, 4096, 4096, 16384)
    second = struct.pack("<II6Q", kind, 6, 0, address, 0, 4096, 4096, align)
    return io.BytesIO(header + first + second)


class AndroidBuildToolsTest(unittest.TestCase):
    def test_both_android_abis(self):
        verify_executable(executable(), "ninja", "x86_64")
        verify_executable(executable(machine=183), "make", "arm64")

    def test_checks_every_load_segment(self):
        for binary in (executable(align=4096), executable(address=4096)):
            with self.assertRaisesRegex(ValueError, "16KB"):
                verify_executable(binary, "make", "x86_64")

    def test_rejects_wrong_architecture_and_missing_segments(self):
        for binary in (executable(machine=183), executable(kind=4), io.BytesIO(executable().read(80))):
            with self.assertRaises(ValueError):
                verify_executable(binary, "ninja", "x86_64")
