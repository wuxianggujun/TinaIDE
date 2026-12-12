"""Regression checks for restoring pinned toolchain and debugger assets from Git LFS."""
from __future__ import annotations

import hashlib
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

from common import REPO_ROOT


def find_bash() -> str | None:
    git = shutil.which("git")
    if os.name == "nt" and git:
        bundled = Path(git).resolve().parents[1] / "bin/bash.exe"
        if bundled.is_file():
            return str(bundled)
    return shutil.which("bash")


@unittest.skipUnless(find_bash(), "bash is required for CI restore regression checks")
class RestoreAssetsTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.assets = self.root / "app/src/arm64/assets/tina-toolchain"
        self.assets.mkdir(parents=True)
        self.base = b"unchanged LLVM base"
        self.tools = b"new CMake tools layer"
        (self.assets / "base.tar.xz").write_bytes(self.base)
        (self.assets / "SHA256.txt").write_text(
            f"{hashlib.sha256(self.base).hexdigest()}  base.tar.xz\n"
            f"{hashlib.sha256(self.tools).hexdigest()}  tools.tar.xz\n",
            encoding="utf-8",
        )
        (self.assets / "current.properties").write_text(
            "base=base.tar.xz\ntools=tools.tar.xz\nsha256=SHA256.txt\n", encoding="utf-8"
        )
        (self.root / "fixture-tools").write_bytes(self.tools)
        (self.root / "fixture-base").write_bytes(self.base)
        self.debugger_assets = self.assets.parent / "native-debugger"
        self.debugger_assets.mkdir()
        self.debugger = b"native Android LLDB runtime"
        (self.debugger_assets / "debugger.tar.xz").write_bytes(self.debugger)
        (self.debugger_assets / "current.properties").write_text(
            "version=21.1.8\narchive=debugger.tar.xz\n"
            f"sha256={hashlib.sha256(self.debugger).hexdigest()}\n", encoding="utf-8",
        )
        (self.root / "fixture-debugger").write_bytes(self.debugger)
        self.bin = self.root / "bin"
        self.bin.mkdir()
        fake_git = self.bin / "git"
        fake_git.write_text(
            '#!/usr/bin/env bash\nset -eu\n'
            'test "$1 $2" = "lfs pull"\n'
            'echo "LFS_PULL_CALLED $3"\n'
            'target="${3#--include=}"\n'
            'case "$target" in\n'
            '  */base.tar.xz) cp fixture-base "$target" ;;\n'
            '  */tools.tar.xz) cp fixture-tools "$target" ;;\n'
            '  */debugger.tar.xz) cp fixture-debugger "$target" ;;\n'
            '  *) exit 99 ;;\n'
            'esac\n',
            encoding="utf-8", newline="\n",
        )
        fake_git.chmod(0o755)

    def restore(self) -> subprocess.CompletedProcess[str]:
        environment = os.environ.copy()
        environment["PATH"] = str(self.bin) + os.pathsep + environment["PATH"]
        return subprocess.run(
            [find_bash(), "-c", 'export PATH="$PWD/bin:$PATH"; exec bash "$1" arm64',
             "restore-assets-test", (REPO_ROOT / "tools/ci/restore-tina-toolchain-assets.sh").as_posix()],
            cwd=self.root, env=environment, text=True, encoding="utf-8",
            capture_output=True, timeout=30,
        )

    def test_cached_base_still_restores_missing_tools(self) -> None:
        result = self.restore()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("LFS_PULL_CALLED", result.stdout)
        self.assertEqual((self.assets / "tools.tar.xz").read_bytes(), self.tools)

    def test_valid_tools_skip_network(self) -> None:
        (self.assets / "tools.tar.xz").write_bytes(self.tools)
        result = self.restore()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertNotIn("LFS_PULL_CALLED", result.stdout)

    def test_corrupt_restored_tools_fail_checksum(self) -> None:
        (self.root / "fixture-tools").write_bytes(b"corrupt download")
        result = self.restore()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("sha256 mismatch for LFS archive", result.stderr)

    def test_missing_base_restores_both_layers(self) -> None:
        (self.assets / "base.tar.xz").unlink()
        result = self.restore()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(result.stdout.count("LFS_PULL_CALLED"), 2)
        self.assertEqual((self.assets / "base.tar.xz").read_bytes(), self.base)
        self.assertEqual((self.assets / "tools.tar.xz").read_bytes(), self.tools)

    def test_corrupt_restored_base_fails_before_restoring_tools(self) -> None:
        (self.assets / "base.tar.xz").write_bytes(b"LFS pointer")
        (self.root / "fixture-base").write_bytes(b"corrupt base")
        result = self.restore()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("sha256 mismatch for LFS archive", result.stderr)
        self.assertEqual(result.stdout.count("LFS_PULL_CALLED"), 1)
        self.assertFalse((self.assets / "tools.tar.xz").exists())

    def test_missing_base_checksum_does_not_fetch_anything(self) -> None:
        (self.assets / "SHA256.txt").write_text("", encoding="utf-8")
        result = self.restore()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("no sha256 entry", result.stderr)
        self.assertNotIn("LFS_PULL_CALLED", result.stdout)

    def test_full_archive_keeps_ignoring_tools(self) -> None:
        spec = self.assets / "current.properties"
        spec.write_text(spec.read_text(encoding="utf-8").replace("base=", "full="), encoding="utf-8")
        result = self.restore()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertNotIn("LFS_PULL_CALLED", result.stdout)

    def test_missing_debugger_restores_pinned_asset(self) -> None:
        (self.assets / "tools.tar.xz").write_bytes(self.tools)
        (self.debugger_assets / "debugger.tar.xz").unlink()
        result = self.restore()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(result.stdout.count("LFS_PULL_CALLED"), 1)
        self.assertEqual((self.debugger_assets / "debugger.tar.xz").read_bytes(), self.debugger)

    def test_corrupt_restored_debugger_fails_checksum(self) -> None:
        (self.debugger_assets / "debugger.tar.xz").write_bytes(b"LFS pointer")
        (self.root / "fixture-debugger").write_bytes(b"corrupt debugger")
        result = self.restore()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("sha256 mismatch for LFS archive", result.stderr)

    def test_unsafe_debugger_archive_does_not_fetch_it(self) -> None:
        (self.assets / "tools.tar.xz").write_bytes(self.tools)
        spec = self.debugger_assets / "current.properties"
        spec.write_text(spec.read_text(encoding="utf-8").replace("archive=debugger", "archive=../debugger"), encoding="utf-8")
        result = self.restore()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("invalid archive name or sha256", result.stderr)
        self.assertNotIn("LFS_PULL_CALLED", result.stdout)


if __name__ == "__main__":
    unittest.main()
