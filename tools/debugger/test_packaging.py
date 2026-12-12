"""Reject debug runtimes that cannot run as app-private, 16KB Android PIEs."""
from pathlib import Path
import struct
import tempfile
import unittest

from package_android import validate_elf


class DebuggerElfTest(unittest.TestCase):
    def setUp(self) -> None:
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.elf = Path(self.directory.name) / "lldb-server"

    def write_elf(self, machine: int = 62, elf_type: int = 3, alignment: int = 16384) -> None:
        data = bytearray(120)
        data[:6] = b"\x7fELF\x02\x01"
        struct.pack_into("<HH", data, 16, elf_type, machine)
        struct.pack_into("<Q", data, 32, 64)
        struct.pack_into("<HH", data, 54, 56, 1)
        struct.pack_into("<I", data, 64, 1)
        struct.pack_into("<Q", data, 112, alignment)
        self.elf.write_bytes(data)

    def test_accepts_pie_for_both_abis(self) -> None:
        for machine in (62, 183):
            with self.subTest(machine=machine):
                self.write_elf(machine=machine)
                validate_elf(self.elf, machine)

    def test_rejects_static_et_exec_server(self) -> None:
        self.write_elf(elf_type=2)
        with self.assertRaisesRegex(ValueError, "PIE/shared"):
            validate_elf(self.elf, 62)

    def test_rejects_wrong_abi(self) -> None:
        self.write_elf(machine=183)
        with self.assertRaisesRegex(ValueError, "selected ABI"):
            validate_elf(self.elf, 62)

    def test_rejects_4kb_segments(self) -> None:
        self.write_elf(alignment=4096)
        with self.assertRaisesRegex(ValueError, "below 16KB"):
            validate_elf(self.elf, 62)

    def test_rejects_truncated_program_headers(self) -> None:
        self.write_elf()
        self.elf.write_bytes(self.elf.read_bytes()[:80])
        with self.assertRaisesRegex(ValueError, "program header"):
            validate_elf(self.elf, 62)


if __name__ == "__main__":
    unittest.main()
