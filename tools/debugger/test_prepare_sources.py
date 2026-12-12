"""Keep the app-seccomp credential fix reproducible and fail on upstream drift."""
from pathlib import Path
import tempfile
import unittest

from prepare_sources import patch_android_credentials


class AndroidCredentialsTest(unittest.TestCase):
    def setUp(self) -> None:
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.source = self.root / "lldb/source/Host/posix/ProcessLauncherPosixFork.cpp"
        self.source.parent.mkdir(parents=True)

    def test_avoids_android_setgid_and_preserves_other_hosts(self) -> None:
        self.source.write_text('''    // Do not inherit setgid powers.
    if (setgid(getgid()) != 0)
      ExitWithError(error_fd, "setgid");
''', encoding="utf-8")

        patch_android_credentials(self.root)
        patched = self.source.read_text(encoding="utf-8")
        android, other_hosts = patched.split("#else")
        self.assertIn("if (getgid() != getegid())", android)
        self.assertIn("errno = EPERM", android)
        self.assertNotIn("if (setgid(", android)
        self.assertIn("if (setgid(getgid()) != 0)", other_hosts)
        patch_android_credentials(self.root)
        self.assertEqual(self.source.read_text(encoding="utf-8"), patched)

    def test_rejects_unrecognized_upstream_source(self) -> None:
        self.source.write_text("changed upstream launcher", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "credential reset"):
            patch_android_credentials(self.root)


if __name__ == "__main__":
    unittest.main()
