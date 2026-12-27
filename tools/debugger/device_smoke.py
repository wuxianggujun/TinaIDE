"""Exercise Android LLDB under an existing debuggable App UID without opening UI."""
from __future__ import annotations

import argparse
import base64
import io
import json
import os
import queue
import re
import shlex
import subprocess
import tarfile
import threading
import time
import uuid
from pathlib import Path

from package_android import validate_elf

REPO = Path(__file__).resolve().parents[2]
PACKAGE = re.compile(r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+")
SOURCE = """#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
__attribute__((noinline)) int add(int first, int second) {
  int result = first + second;
  return result;
}
#include <signal.h>
int main(int argc, char **argv) {
  int samples[259] = {17, 18};
  samples[258] = 1234;
  int first = 7;
  int second = 5;
  int total = add(first, second);
  printf("sum=%d arg=%s env=%s 中文🙂\\n", total, argv[1], getenv("TINAIDE_SMOKE_VALUE"));
  fflush(stdout);
  if (argc > 2 && __builtin_strcmp(argv[2], "--input") == 0) {
    int value = 0;
    if (scanf("%d", &value) != 1) return 8;
    printf("input=%d\\n", value);
    fflush(stdout);
    return scanf("%d", &value) == EOF ? 0 : 9;
  }
  if (argc > 2 && __builtin_strcmp(argv[2], "--signal") == 0) raise(SIGABRT);
  if (argc > 2) while (1) usleep(10000);
  return 0;
}
"""


class Dialogue:
    def __init__(self, command: list[str], log: Path):
        self.prompt = "(lldb) "
        self.inferior_pid: str | None = None
        self.output: queue.Queue[str | None] = queue.Queue()
        self.log = log.open("w", encoding="utf-8", newline="\n")
        self.process = subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                        stderr=subprocess.STDOUT, encoding="utf-8", errors="replace", bufsize=1)
        self.reader = threading.Thread(target=self._read, daemon=True)
        self.reader.start()

    def _read(self) -> None:
        assert self.process.stdout is not None
        while character := self.process.stdout.read(1):
            self.output.put(character)
        self.output.put(None)

    def wait_prompt(self, timeout: float = 30) -> str:
        response = ""
        deadline = time.monotonic() + timeout
        while not response.endswith(self.prompt):
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError(f"LLDB prompt timed out: {response[-2000:]}")
            try:
                character = self.output.get(timeout=remaining)
            except queue.Empty as error:
                raise TimeoutError(f"LLDB prompt timed out: {response[-2000:]}") from error
            if character is None:
                raise RuntimeError(f"LLDB closed unexpectedly: {response[-2000:]}")
            self.log.write(character)
            self.log.flush()
            response += character
            if len(response) > 1024 * 1024:
                raise RuntimeError("LLDB smoke response exceeds 1 MiB")
        match = re.search(r"Process (\d+) (?:launched|stopped)", response)
        if match:
            self.inferior_pid = match[1]
        if re.search(r"Process \d+ exited", response):
            self.inferior_pid = None
        return response

    def write(self, command: str) -> None:
        if any(character in command for character in "\n\r\0"):
            raise ValueError("Expected a single LLDB command")
        assert self.process.stdin is not None
        self.log.write(f"\n>>> {command}\n")
        self.process.stdin.write(command + "\n")
        self.process.stdin.flush()

    def command(self, command: str, *expected: str) -> str:
        self.write(command)
        response = self.wait_prompt()
        if re.search(r"(?m)^\s*error:", response):
            raise AssertionError(response)
        for pattern in expected:
            if not re.search(pattern, response):
                raise AssertionError(f"Expected {pattern!r}: {response}")
        return response

    def close(self) -> None:
        if self.process.poll() is None:
            try:
                self.write("quit")
                self.process.wait(timeout=5)
            except (OSError, subprocess.TimeoutExpired):
                self.process.kill()
                self.process.wait(timeout=5)
        self.reader.join(timeout=2)
        self.log.close()


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--package", default="com.wuxianggujun.tinaide")
    parser.add_argument("--ndk", type=Path, required=True)
    parser.add_argument("--install-dir", type=Path, help="LLDB installation for the direct run-as test")
    parser.add_argument("--fixture-only", action="store_true",
                        help="Stage only the C sample for the isolated instrumentation app's bundled LLDB")
    parser.add_argument("--cxx", action="store_true", help="Also exercise C++ types and an overloaded operator")
    parser.add_argument("--native-library-dir", help="Installed App nativeLibraryDir; also verify its TinaExec preload")
    args = parser.parse_args()
    if not PACKAGE.fullmatch(args.package):
        parser.error("Invalid Android package name")
    if args.fixture_only:
        if args.package != "com.wuxianggujun.tinaide.nativedebugtest" or args.cxx or args.native_library_dir:
            parser.error("--fixture-only requires the isolated test package and the C sample without preload")
    elif args.install_dir is None:
        parser.error("--install-dir is required unless staging the instrumentation fixture only")
    adb = [args.adb, "-s", args.serial]

    def shell(command: list[str], payload: bytes | None = None) -> str:
        completed = subprocess.run(adb + ["shell", "-T", shlex.join(command)], input=payload,
                                   stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                   timeout=60 if payload is not None else 30)
        if completed.returncode:
            raise RuntimeError(f"Device command failed ({completed.returncode}): {shlex.join(command)}\n"
                               + completed.stderr.decode("utf-8", errors="replace"))
        return completed.stdout.decode("utf-8")

    shell(["run-as", args.package, "id"])
    abi = shell(["getprop", "ro.product.cpu.abi"]).strip()
    triple, machine = {"arm64-v8a": ("aarch64-linux-android", 183),
                       "x86_64": ("x86_64-linux-android", 62)}[abi]
    if not args.fixture_only:
        install = args.install_dir.resolve()
        for relative in ("bin/lldb", "bin/lldb-server", "lib/liblldb.so"):
            validate_elf(install / relative, machine)
    identifier = "native-debugger-smoke-" + uuid.uuid4().hex
    local = REPO / "build/debugger" / identifier
    local.mkdir(parents=True)
    remote = f"/data/user/0/{args.package}/files/{identifier}"
    source = local / ("sample.cpp" if args.cxx else "sample.c")
    source_text = SOURCE
    if args.cxx:
        source_text = SOURCE.replace(
            "  int result = first + second;",
            "  struct Value { int raw; int operator+(int rhs) const { return raw + rhs; } }; int result = Value{first} + second;",
        )
    source.write_text(source_text, encoding="utf-8", newline="\n")
    host = "windows-x86_64" if os.name == "nt" else "linux-x86_64"
    compiler_name = "clang++" if args.cxx else "clang"
    compiler = args.ndk.resolve() / f"toolchains/llvm/prebuilt/{host}/bin/{compiler_name}{'.exe' if os.name == 'nt' else ''}"
    subprocess.run([str(compiler), f"--target={triple}28", "-g", "-O0", "-fno-omit-frame-pointer",
                    *(["-static-libstdc++"] if args.cxx else []),
                    f"-fdebug-compilation-dir={remote}/project with spaces",
                    "-Wl,-z,max-page-size=16384", source.name, "-o", str(local / "inferior")],
                   cwd=local, check=True, timeout=30)
    payload = io.BytesIO()
    with tarfile.open(fileobj=payload, mode="w:gz", compresslevel=1) as archive:
        if not args.fixture_only:
            for directory in ("bin", "lib"):
                archive.add(install / directory, arcname=directory)
        archive.add(source, arcname="project with spaces/" + source.name)
        archive.add(local / "inferior", arcname="project with spaces/inferior")
    # Some Windows adb builds read stdin in text mode and truncate at byte 0x1a.
    # An ASCII transport preserves ELF bytes without writing shared device files.
    setup = f"mkdir -p {shlex.quote(remote)} && cd {shlex.quote(remote)} && base64 -d | tar -xzf -"
    shell(["run-as", args.package, "sh", "-c", setup], base64.b64encode(payload.getvalue()))
    if args.fixture_only:
        print(json.dumps({"abi": abi, "language": "C", "remoteDirectory": remote, "verified": []}))
        return

    environment = {"LD_LIBRARY_PATH": remote + "/lib", "LLDB_DEBUGSERVER_PATH": remote + "/bin/lldb-server",
                   "TINAIDE_LLDB_LINKER64": "1", "TINAIDE_LLDB_PIPE_MODE": "1",
                   "TINAIDE_SMOKE_VALUE": "environment with spaces",
                   "TINAIDE_LLVM_WRAP_EXEC_LINKER64": "1", "TMPDIR": remote,
                   "HOME": f"/data/user/0/{args.package}/files"}
    if args.native_library_dir:
        preload = args.native_library_dir + "/libtina_exec_linker_ld_preload.so"
        shell(["run-as", args.package, "test", "-f", preload])
        environment.update({"LD_PRELOAD": preload,
                            "LD_LIBRARY_PATH": f"{remote}/lib:{args.native_library_dir}:/system/lib64:/system/lib",
                            "TINA_APP__DATA_DIR": f"/data/user/0/{args.package}",
                            "TINA_APP__LEGACY_DATA_DIR": f"/data/data/{args.package}",
                            "TINA_ROOTFS": f"/data/user/0/{args.package}/files",
                            "TINA_PREFIX": f"/data/user/0/{args.package}/files/usr"})
    program = remote + "/project with spaces/inferior"
    arguments = ["/system/bin/linker64", remote + "/bin/lldb", "--no-use-colors", "--no-lldbinit",
                 "--file", program, "--", "argument with spaces", "--wait"]
    launch = f"cd {shlex.quote(remote)} && exec " + shlex.join(["env"] + [f"{k}={v}" for k, v in environment.items()] + arguments)
    session = Dialogue(adb + ["shell", "-T", shlex.join(["run-as", args.package, "sh", "-c", launch])], local / "lldb.txt")
    try:
        session.wait_prompt()
        token = f"__tina_smoke_{uuid.uuid4().hex}__"
        session.write(f'settings set prompt "{token}"')
        session.prompt = token
        session.wait_prompt()
        session.command("settings set auto-confirm true")
        session.command("settings set target.disable-aslr false")
        session.command("settings set stop-line-count-before 0")
        session.command("settings set stop-line-count-after 0")
        frame_format = (r'frame #${frame.index}: ${frame.pc}{ ${module.file.basename}{`${function.name-with-args}'
                        r'{${frame.no-debug}${function.pc-offset}}}}{ at ${line.file.fullpath}:${line.number}{:${line.column}}}\n')
        session.command(f'settings set frame-format "{frame_format}"')
        session.command("breakpoint set --name main", r"Breakpoint 1")
        session.command(f'breakpoint set --file "{remote}/project with spaces/{source.name}" --line 6', r"Breakpoint 2")
        session.command("run", r"stop reason = breakpoint", r"main", re.escape(remote + "/project with spaces/" + source.name))
        for _ in range(4):
            session.command("next")
        session.command("frame variable -T -D 2 -- samples[257] samples[258]", r"samples\[257\] = 0", r"samples\[258\] = 1234")
        session.command("frame variable first second", r"first = 7", r"second = 5")
        session.command("step", r"add")
        session.command("thread backtrace", r"add", r"main")
        session.command("next", r"stop reason = breakpoint")
        session.command("frame variable result", r"result = 12")
        session.command("finish", r"main")
        session.command("next")
        session.command("frame variable total", r"total = 12")
        session.command("expression -- first + second", r"= 12")
        # Keep the process running so SIGINT and process cleanup are exercised too.
        session.write("continue")
        time.sleep(0.5)
        assert session.inferior_pid is not None
        shell(["run-as", args.package, "kill", "-2", session.inferior_pid])
        paused = session.wait_prompt()
        if "SIGINT" not in paused or "sum=12 arg=argument with spaces env=environment with spaces 中文🙂" not in paused:
            raise AssertionError(paused)
        session.command("process kill")
        session.command("process status", r"exited")
        session.command('settings set target.run-args "argument with spaces"')
        session.command("run", r"stop reason = breakpoint")
        session.command("breakpoint disable")
        session.command("continue", r"exited with status = 0", r"sum=12")
        result = {"abi": abi, "language": "C++" if args.cxx else "C", "api": shell(["getprop", "ro.build.version.sdk"]).strip(),
                  "pageSize": shell(["getconf", "PAGESIZE"]).strip(), "remoteDirectory": remote,
                  "nativePreload": bool(args.native_library_dir),
                  "verified": ["main breakpoint", "source breakpoint", "variables", "array slice", "backtrace", "next", "step",
                               "finish", "expression", "arguments/environment/UTF-8", "SIGINT pause", "kill", "restart", "exit"]}
        (local / "result.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(json.dumps({"result": str(local / "result.json"), **result}, ensure_ascii=False))
    finally:
        if session.inferior_pid is not None:
            try:
                shell(["run-as", args.package, "kill", "-9", session.inferior_pid])
            except RuntimeError:
                pass  # The debugger may already have reaped this specific child.
        session.close()


if __name__ == "__main__":
    main()
