"""Run existing APK gates against raw committed inputs, independent of checkout line endings."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys
import tempfile


def git(root: Path, *arguments: str) -> bytes:
    return subprocess.run(["git", *arguments], cwd=root, check=True, capture_output=True, timeout=30).stdout


class CommittedInputs:
    def __init__(self, root: Path, ref: str):
        self.root = root.resolve()
        self.commit = git(root, "rev-parse", "--verify", "--end-of-options", ref + "^{commit}").decode("ascii").strip()
        self.entries = {}
        self.modules = {}
        for record in git(root, "ls-tree", "-r", "-z", self.commit).split(b"\0"):
            if record:
                metadata, name = record.split(b"\t", 1)
                mode, kind, oid = metadata.decode("ascii").split()
                self.entries[name.decode("utf-8")] = (mode, kind, oid)

    def read(self, relative: str) -> bytes:
        path = PurePosixPath(relative)
        if path.is_absolute() or ".." in path.parts or "\\" in relative or ":" in relative or not relative:
            raise ValueError("Expected a safe repository-relative path")
        entry = self.entries.get(relative)
        if entry is None:
            for name, (mode, kind, oid) in self.entries.items():
                if mode == "160000" and relative.startswith(name + "/"):
                    if name not in self.modules:
                        self.modules[name] = CommittedInputs(self.root / name, oid)
                    return self.modules[name].read(relative[len(name) + 1:])
            raise ValueError("Required committed input is missing: " + relative)
        mode, kind, oid = entry
        if kind != "blob" or mode not in ("100644", "100755"):
            raise ValueError("Expected a regular committed file: " + relative)
        blob = git(self.root, "cat-file", "blob", oid)
        if blob.startswith(b"version https://git-lfs.github.com/spec/v1\n"):
            pointer = re.fullmatch(rb"version https://git-lfs.github.com/spec/v1\noid sha256:([a-f0-9]{64})\nsize ([0-9]+)\n?", blob)
            if pointer is None:
                raise ValueError("Unsupported LFS pointer: " + relative)
            blob = (self.root / relative).read_bytes()
            if len(blob) != int(pointer[2]) or hashlib.sha256(blob).hexdigest().encode("ascii") != pointer[1]:
                raise ValueError("Restore the exact committed LFS input with git lfs before verification: " + relative)
        return blob

    def stage(self, destination: Path, relative: str) -> None:
        blob = self.read(relative)
        path = destination / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(blob)


def stage_inputs(source: CommittedInputs, destination: Path, flavor: str) -> None:
    required = {
        "tools/checks/check_distribution.py", "tools/checks/distribution-policy.json",
        "tools/checks/check_apk_native_libs.py", "tools/vcpkg/verify_runtime.py", "app/build.gradle.kts",
        "core/packages/src/main/assets/vcpkg/catalog.json",
        "core/packages/src/main/assets/vcpkg/ports-LICENSE.txt",
    }
    policy = json.loads(source.read("tools/checks/distribution-policy.json"))
    for component in policy["components"]:
        if component["status"] == "reviewed":
            required.update((component["evidence"], component["license"]["path"], component["notice"]["path"]))
    prefix = f"app/src/{flavor}/assets/vcpkg/"
    required.update(prefix + name for name in ("runtime.json", "vcpkg", "vcpkg-build.json", "LICENSE.txt", "NOTICE.txt"))
    manifest = json.loads(source.read(prefix + "runtime.json"))
    if manifest.get("helpersArchiveSha256"):
        required.add(prefix + "helpers.tar")
    for relative in sorted(required):
        source.stage(destination, relative)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ref", required=True, help="Tag or commit owning the APK's exact inputs")
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--flavor", required=True, choices=("arm64", "x86_64"))
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[2]
    apk = args.apk.resolve(strict=True)
    source = CommittedInputs(root, args.ref)
    # Stage only gate inputs; never alter the checkout, tag, or published APK.
    with tempfile.TemporaryDirectory(prefix="tina-release-inputs-") as directory:
        destination = Path(directory)
        stage_inputs(source, destination, args.flavor)
        abi = "arm64-v8a" if args.flavor == "arm64" else "x86_64"
        commands = [
            ["tools/checks/check_distribution.py", "--apk", str(apk)],
            ["tools/checks/check_apk_native_libs.py", "--apk", str(apk), "--abi", abi],
            ["tools/vcpkg/verify_runtime.py", "--manifest", f"app/src/{args.flavor}/assets/vcpkg/runtime.json",
             "--bundled-only", "--apk", str(apk)],
        ]
        for command in commands:
            subprocess.run([sys.executable, *command], cwd=destination, check=True, timeout=60)
    print(json.dumps({"passed": True, "sourceCommit": source.commit, "flavor": args.flavor,
                      "apk": str(apk)}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
