"""Check pruning against file loss, dangling links and incomplete output replacement."""
from __future__ import annotations

import io
import tarfile
import tempfile
import unittest
from pathlib import Path

from common import sha256
from prune_llvm_base import repack, snapshot


class PruneLlvmBaseTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.source = self.root / "original.tar.xz"
        self.output = self.root / "llvm.tar.xz"
        self.archive_root = "toolchain"

    def write_source(self, *, bad_link: bool = False, bad_path: bool = False) -> None:
        with tarfile.open(self.source, "w:xz", format=tarfile.GNU_FORMAT) as archive:
            directory = tarfile.TarInfo(self.archive_root)
            directory.type, directory.mode = tarfile.DIRTYPE, 0o755
            archive.addfile(directory)
            for name in ("VERSION", "bin/clang", "bin/clang++", "bin/clangd", "bin/lld", "bin/ld.lld",
                         "bin/cmake", "bin/ctest", "bin/cpack", "share/cmake-3.28/Modules/CMake.cmake",
                         "doc/cmake-3.28/Copyright.txt", "share/aclocal/cmake.m4",
                         "share/bash-completion/completions/ctest", "lib/clang/22/include/stddef.h",
                         "share/llvm/cmake/LLVMConfig.cmake", "bin/ninja", "LICENSE",
                         "lib/clang/22/include/" + "long-path-" * 12 + "header.h"):
                entry = tarfile.TarInfo(f"{self.archive_root}/{name}")
                content = ("unchanged: " + name + "\n").encode("utf-8")
                entry.size, entry.mode, entry.mtime = len(content), 0o755 if name.startswith("bin/") else 0o644, 1770000000
                entry.uid, entry.gid, entry.uname, entry.gname = 1000, 1001, "builder", "tools"
                archive.addfile(entry, io.BytesIO(content))
            for name, kind, target in (("bin/cc", tarfile.SYMTYPE, "cmake" if bad_link else "clang"),
                                       ("bin/clang-copy", tarfile.LNKTYPE, "toolchain/bin/clang")):
                entry = tarfile.TarInfo(f"{self.archive_root}/{name}")
                entry.type, entry.linkname, entry.mode = kind, target, 0o755
                archive.addfile(entry)
            if bad_path:
                archive.addfile(tarfile.TarInfo("toolchain/../outside"))

    def test_removes_only_cmake_and_preserves_llvm_metadata_and_links(self) -> None:
        self.write_source()
        report = repack(self.source, self.output, sha256(self.source), self.archive_root)
        expected, _, _ = snapshot(self.source, self.archive_root, prune=True)
        actual, _, _ = snapshot(self.output, self.archive_root, prune=False)
        self.assertEqual(actual, expected)
        self.assertEqual(report["removed_entries"], 7)
        self.assertIn("toolchain/share/llvm/cmake/LLVMConfig.cmake", actual)
        self.assertIn("toolchain/bin/ninja", actual)
        self.assertIn("toolchain/LICENSE", actual)

    def test_repack_is_reproducible(self) -> None:
        self.write_source()
        repack(self.source, self.output, sha256(self.source), self.archive_root)
        second = self.root / "second.tar.xz"
        repack(self.source, second, sha256(self.source), self.archive_root)
        self.assertEqual(sha256(self.output), sha256(second))

    def test_wrong_input_hash_preserves_existing_output(self) -> None:
        self.write_source()
        self.output.write_bytes(b"previous valid output")
        with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
            repack(self.source, self.output, "0" * 64, self.archive_root)
        self.assertEqual(self.output.read_bytes(), b"previous valid output")

    def test_retained_link_to_removed_cmake_is_rejected(self) -> None:
        self.write_source(bad_link=True)
        with self.assertRaisesRegex(ValueError, "dangling"):
            repack(self.source, self.output, sha256(self.source), self.archive_root)
        self.assertFalse(self.output.exists())

    def test_traversal_is_rejected(self) -> None:
        self.write_source(bad_path=True)
        with self.assertRaisesRegex(ValueError, "Unexpected archive path"):
            repack(self.source, self.output, sha256(self.source), self.archive_root)
        self.assertFalse(self.output.exists())

    def test_cannot_overwrite_source(self) -> None:
        self.write_source()
        original_hash = sha256(self.source)
        with self.assertRaisesRegex(ValueError, "different files"):
            repack(self.source, self.source, original_hash, self.archive_root)
        self.assertEqual(sha256(self.source), original_hash)


if __name__ == "__main__":
    unittest.main()
