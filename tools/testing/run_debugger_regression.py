"""Check the installed TinaIDE isolated test package. Never install or change the main app."""
from __future__ import annotations

import argparse
import re
import subprocess
import uuid

from run_editor_runtime_regression import ROOT, instrumentation_passed

PACKAGE = "com.wuxianggujun.tinaide.nativedebugtest"
RUNNER = f"{PACKAGE}.test/com.wuxianggujun.tinaide.testing.TinaAndroidJUnitRunner"
NATIVE = "com.wuxianggujun.tinaide.core.debug.NativeDebugSessionSmokeTest"
PROOT = "com.wuxianggujun.tinaide.core.proot.PRootRuntimeSmokeTest"
BASE = "ubuntuBaseChecksRunInApplicationProcess"
GUEST = (
    "guestDup2PreservesDescriptorSemantics",
    "guestCancellationAndTimeoutReapShellAndChild",
    "guestClangAndLldbCompileBreakInspectAndExit",
    "guestLldbRetainsSignalStackAfterExit",
    "guestToolchainChecksCompileRunAndBreakWithoutChangingInstallation",
)


def cases_for(abi: str, page_size: int, native: str | None, ubuntu: bool, *, ubuntu_base: bool = False):
    if abi not in ("arm64-v8a", "x86_64") or page_size not in (4096, 16384):
        raise ValueError(f"Unsupported test device: {abi}, {page_size} byte pages")
    if native:
        if not re.fullmatch(rf"/data/user/0/{re.escape(PACKAGE)}/files/native-debugger-smoke-[0-9a-f]{{32}}", native):
            raise ValueError("Expected remoteDirectory from device_smoke.py for the isolated package")
        yield "native", NATIVE, ["-e", "nativeDebugDirectory", native]
    if ubuntu or ubuntu_base:
        # This case runs Android's /system/bin/sh and requires no Ubuntu image.
        yield "proot-shell", f"{PROOT}#nativeBinaryLaunchesSystemShellAndChildWithoutRootfs", []
        if abi == "x86_64" and page_size == 16384:
            # The amd64 Ubuntu Base fixture has incompatible PT_LOAD alignment.
            yield "ubuntu-incompatible-image-rejected", f"{PROOT}#{BASE}", []
            return
        if ubuntu_base:
            # A pristine base image has no LLDB, compiler or CMake. Both cases exercise only /bin/sh and base utilities.
            for method in (BASE, "guestCancellationAndTimeoutReapShellAndChild"):
                yield method, f"{PROOT}#{method}", []
        else:
            for method in (BASE, *GUEST):
                yield method, f"{PROOT}#{method}", ["-e", "ubuntuTools", "true"]


def completed(output: str, returncode: int) -> bool:
    statuses = re.findall(r"(?m)^INSTRUMENTATION_STATUS_CODE:[ \t]*(-?\d+)[ \t\r]*$", output)
    return statuses == ["1", "0"] and instrumentation_passed(output, returncode, False)


def instrument(selector: str, extras: list[str], *, full_startup: bool) -> list[str]:
    args = ["am", "instrument", "-w", "-r", "-e", "class", selector, *extras]
    if not full_startup:
        args.extend(["-e", "tina.lightweightApplication", "true"])
    return [*args, RUNNER]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--native-directory", help="C sample remoteDirectory from device_smoke.py")
    guest = parser.add_mutually_exclusive_group()
    guest.add_argument("--ubuntu", action="store_true", help="Use the prepared Ubuntu Base toolchain fixture")
    guest.add_argument("--ubuntu-base", action="store_true", help="Check pristine Ubuntu Base with no compiler or LLDB installed")
    parser.add_argument("--full-startup", action="store_true", help="Also run the host Application.onCreate before each test")
    args = parser.parse_args()
    if not (args.native_directory or args.ubuntu or args.ubuntu_base):
        parser.error("Supply --native-directory, --ubuntu or --ubuntu-base")
    adb = [args.adb, "-s", args.serial, "shell"]

    def read(*command: str) -> str:
        return subprocess.check_output(adb + list(command), timeout=15, encoding="utf-8").strip()

    abi, page_size = read("getprop", "ro.product.cpu.abi"), int(read("getconf", "PAGESIZE"))
    try:
        cases = list(cases_for(abi, page_size, args.native_directory, args.ubuntu, ubuntu_base=args.ubuntu_base))
    except ValueError as error:
        parser.error(str(error))
    directory = ROOT / "app/build/reports/debugger" / uuid.uuid4().hex
    directory.mkdir(parents=True)
    mode = "full startup" if args.full_startup else "lightweight startup"
    print(f"{args.serial} {abi} {page_size} byte pages, {mode}, {directory}", flush=True)
    failures = 0
    for name, selector, extras in cases:
        command = adb + instrument(selector, extras, full_startup=args.full_startup)
        log = directory / f"{name}.log"
        try:
            result = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=60)
        except subprocess.TimeoutExpired as error:
            log.write_bytes((error.stdout or b"") + b"\nHOST_TIMEOUT_60_SECONDS\n")
            print(f"TIMEOUT {name}. Stopping before starting another instrumentation process.")
            return 1
        log.write_bytes(result.stdout)
        passed = completed(result.stdout.decode("utf-8", errors="replace"), result.returncode)
        print("PASS" if passed else "FAIL", name, flush=True)
        failures += int(not passed)
    print(f"{len(cases) - failures}/{len(cases)} passed")
    return int(failures > 0)


if __name__ == "__main__":
    raise SystemExit(main())
