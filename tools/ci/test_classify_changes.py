from pathlib import Path
import subprocess
import tempfile
import unittest
from classify_changes import documentation_only, select_scope, main
from unittest.mock import patch
import contextlib
import io
import json
import os


class ChangeScopeTest(unittest.TestCase):
    def test_documentation_allowlist(self):
        self.assertTrue(documentation_only(["docs/testing/result.md", "CHANGELOG.md"]))
        self.assertTrue(documentation_only([".agents/skills/tina-build-release/SKILL.md"]))

    def test_unknown_and_runtime_inputs_require_full_checks(self):
        for path in ("app/src/main/assets/help.md", "docs/licensing/review.md", "docs/example.py",
                     "editor-kit", ".github/workflows/dev-static-check.yml", ".gitattributes",
                     "version.properties", "docs/../app/build.gradle.kts"):
            with self.subTest(path=path):
                self.assertFalse(documentation_only(["README.md", path]))
        self.assertFalse(documentation_only([]))

    def test_manual_reusable_tags_and_missing_base_run_full(self):
        for name in ("workflow_dispatch", "workflow_call", "release", ""):
            self.assertTrue(select_scope(name, {}, "a" * 40, Path.cwd())[0])
        self.assertTrue(select_scope("push", {"before": "0" * 40}, "a" * 40, Path.cwd())[0])
        self.assertTrue(select_scope("push", {"ref": "refs/tags/v1", "before": "a" * 40},
                                     "b" * 40, Path.cwd())[0])

    def test_cli_writes_a_real_output_line_and_honors_forced_regression(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            event = root / "event.json"
            event.write_text(json.dumps({}), encoding="utf-8")
            output = root / "output.txt"
            arguments = ["classify_changes.py", "--force-full", "--event-path", str(event)]
            with patch.dict(os.environ, {"GITHUB_OUTPUT": str(output)}), patch("sys.argv", arguments):
                with contextlib.redirect_stdout(io.StringIO()):
                    main()
            self.assertEqual(output.read_bytes(), b"run_regression=true\n")

    def test_actual_git_diff_handles_deletions_renames_and_unavailable_objects(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            def git(*args):
                return subprocess.run(["git", *args], cwd=root, check=True, capture_output=True,
                                      text=True, encoding="utf-8").stdout.strip()
            git("init")
            git("config", "user.name", "Scope Test")
            git("config", "user.email", "scope@example.invalid")
            (root / "README.md").write_text("first", encoding="utf-8")
            (root / "runtime.kt").write_text("source", encoding="utf-8")
            git("add", ".")
            git("commit", "-m", "base")
            base = git("rev-parse", "HEAD")
            (root / "README.md").write_text("second", encoding="utf-8")
            git("commit", "-am", "docs")
            head = git("rev-parse", "HEAD")
            event = {"before": base, "ref": "refs/heads/dev"}
            self.assertFalse(select_scope("push", event, head, root)[0])
            self.assertFalse(select_scope("pull_request", {"pull_request": {"base": {"sha": base}}}, head, root)[0])
            # Moving source into a .md file must still expose the deleted source path.
            git("mv", "runtime.kt", "runtime.md")
            git("commit", "-m", "rename")
            self.assertTrue(select_scope("push", event, git("rev-parse", "HEAD"), root)[0])
            self.assertTrue(select_scope("push", {"before": "f" * 40}, head, root)[0])


if __name__ == "__main__":
    unittest.main()
