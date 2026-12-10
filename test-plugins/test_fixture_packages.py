"""Offline checks for the three local import examples, not the public Registry."""

import json
import re
import unittest
from pathlib import Path
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parent
ARCHIVES = {
    "test-dark-theme": ("test-dark-theme.tinaplug",),
    "test-script-plugin": ("test-script-tools.tinaplug",),
    "test-snippets": ("test-snippets.tinaplug", "test-snippets.zip"),
}


def manifest(directory):
    return json.loads((ROOT / directory / "manifest.json").read_text(encoding="utf-8"))


def numeric_release(version):
    # These import fixtures target numbered releases, not prerelease ranges.
    return tuple(map(int, version.split(".")))


class FixturePackagesTest(unittest.TestCase):
    def test_manifests_fit_current_release(self):
        properties = (ROOT.parent / "version.properties").read_text(encoding="utf-8")
        host = next(line.removeprefix("versionName=") for line in properties.splitlines()
                    if line.startswith("versionName="))
        for directory in ARCHIVES:
            with self.subTest(directory=directory):
                plugin = manifest(directory)
                self.assertEqual(plugin.get("apiVersion", 1), 1)
                self.assertIsInstance(plugin["author"], dict)
                self.assertTrue(plugin["author"]["name"].strip())
                minimum = plugin.get("minAppVersion")
                if minimum is not None:
                    self.assertLessEqual(numeric_release(minimum), numeric_release(host))

    def test_script_tools_permissions(self):
        # Text transformations need selection, edits, messages and command registration, not clipboard access.
        plugin = manifest("test-script-plugin")
        self.assertCountEqual(plugin["permissions"], (
            "editor.read", "editor.selection", "editor.write", "ui.notification", "command.execute",
        ))
        self.assertFalse(plugin.get("optionalPermissions"))

    def test_cmake_snippets_are_declarative(self):
        plugin = manifest("test-snippets")
        self.assertEqual(plugin["type"], "config")
        self.assertFalse(plugin.get("permissions") or plugin.get("optionalPermissions"))
        name = "snippets/cmake.json"
        self.assertIn(name, plugin["contributions"]["snippets"])
        data = json.loads((ROOT / "test-snippets" / name).read_text(encoding="utf-8"))
        self.assertEqual(data["language"], "cmake")
        self.assertEqual({s["prefix"] for s in data["snippets"]}, {"cm_exe", "cm_test"})
        # The editor's plain-text fallback drops bare tabstops; never use one as a required target.
        for snippet in data["snippets"]:
            self.assertNotRegex("\n".join(snippet["body"]), re.compile(r"\$(?:[1-9]\d*\b|\{[1-9]\d*\})"))

    def test_import_archives_match_sources(self):
        for directory, archives in ARCHIVES.items():
            root = ROOT / directory
            sources = {p.relative_to(root).as_posix(): p for p in root.rglob("*") if p.is_file()}
            for archive in archives:
                with self.subTest(archive=archive), ZipFile(ROOT / archive) as package:
                    members = [entry.filename for entry in package.infolist() if not entry.is_dir()]
                    self.assertCountEqual(members, sources.keys())
                    for name, path in sources.items():
                        expected, actual = path.read_bytes(), package.read(name)
                        if path.suffix in {".json", ".lua"}:
                            # Windows checkouts can use CRLF; the packaged content must otherwise match.
                            expected, actual = (data.replace(b"\r\n", b"\n") for data in (expected, actual))
                        self.assertEqual(expected, actual, name)


if __name__ == "__main__":
    unittest.main()
