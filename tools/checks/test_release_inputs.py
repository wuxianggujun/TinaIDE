import hashlib
from pathlib import Path
import subprocess
import tempfile
import unittest
from verify_release_inputs import CommittedInputs


class CommittedInputsTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.git("init")
        self.git("config", "user.name", "Snapshot Test")
        self.git("config", "user.email", "snapshot@example.invalid")
        self.git("config", "core.autocrlf", "false")

    def git(self, *arguments):
        return subprocess.run(["git", *arguments], cwd=self.root, check=True, capture_output=True).stdout

    def commit(self):
        self.git("add", ".")
        self.git("commit", "-m", "fixture")
        return CommittedInputs(self.root, "HEAD")

    def test_reads_committed_bytes_despite_crlf_and_dirty_checkout(self):
        path = self.root / "notice.json"
        path.write_bytes(b'{"reviewed": true}\n')
        source = self.commit()
        path.write_bytes(b'{"reviewed": false}\r\n')
        self.assertEqual(source.read("notice.json"), b'{"reviewed": true}\n')
        with tempfile.TemporaryDirectory() as destination:
            source.stage(Path(destination), "notice.json")
            self.assertEqual((Path(destination) / "notice.json").read_bytes(), b'{"reviewed": true}\n')

    def test_lfs_payload_must_match_committed_size_and_hash(self):
        payload = b"binary-payload"
        digest = hashlib.sha256(payload).hexdigest()
        path = self.root / "runtime.bin"
        path.write_text(f"version https://git-lfs.github.com/spec/v1\noid sha256:{digest}\nsize {len(payload)}\n",
                        encoding="utf-8", newline="\n")
        source = self.commit()
        path.write_bytes(payload)
        self.assertEqual(source.read("runtime.bin"), payload)
        path.write_bytes(b"modified")
        with self.assertRaises(ValueError):
            source.read("runtime.bin")

    def test_submodule_uses_pinned_commit_not_current_head(self):
        module = self.root / "module"
        module.mkdir()
        def module_git(*arguments):
            return subprocess.run(["git", "-C", str(module), *arguments], check=True, capture_output=True).stdout
        module_git("init")
        module_git("config", "user.name", "Snapshot Test")
        module_git("config", "user.email", "snapshot@example.invalid")
        license_file = module / "LICENSE"
        license_file.write_bytes(b"pinned license\n")
        module_git("add", ".")
        module_git("commit", "-m", "pinned")
        oid = module_git("rev-parse", "HEAD").decode().strip()
        self.git("update-index", "--add", "--cacheinfo", f"160000,{oid},module")
        self.git("commit", "-m", "submodule")
        source = CommittedInputs(self.root, "HEAD")
        license_file.write_bytes(b"changed license\n")
        module_git("commit", "-am", "new license")
        self.assertEqual(source.read("module/LICENSE"), b"pinned license\n")

    def test_rejects_committed_symlink_entries(self):
        (self.root / "safe").write_bytes(b"safe")
        blob = subprocess.run(["git", "hash-object", "-w", "--stdin"], input=b"../outside",
                              cwd=self.root, check=True, capture_output=True).stdout.decode().strip()
        self.git("add", "safe")
        self.git("update-index", "--add", "--cacheinfo", f"120000,{blob},link")
        self.git("commit", "-m", "symlink")
        with self.assertRaises(ValueError):
            CommittedInputs(self.root, "HEAD").read("link")

    def test_rejects_unsafe_missing_and_symlink_inputs(self):
        (self.root / "safe").write_bytes(b"safe")
        source = self.commit()
        for path in ("../safe", "/safe", "C:/safe", "safe\\child", "missing"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                source.read(path)


if __name__ == "__main__":
    unittest.main()
