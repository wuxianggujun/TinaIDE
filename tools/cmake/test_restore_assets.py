"""Regression checks for restoring a cached base and a versioned tools layer."""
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
        self.bin = self.root / "bin"
        self.bin.mkdir()
        fake_git = self.bin / "git"
        fake_git.write_text(
            '#!/usr/bin/env bash\nset -eu\n'
            'test "$1 $2" = "lfs pull"\n'
            'echo "LFS_PULL_CALLED"\n'
            'cp fixture-tools app/src/arm64/assets/tina-toolchain/tools.tar.xz\n',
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
        self.assertIn("sha256 mismatch for LFS tools layer", result.stderr)

    def test_full_archive_keeps_ignoring_tools(self) -> None:
        spec = self.assets / "current.properties"
        spec.write_text(spec.read_text(encoding="utf-8").replace("base=", "full="), encoding="utf-8")
        result = self.restore()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertNotIn("LFS_PULL_CALLED", result.stdout)


if __name__ == "__main__":
    unittest.main()
