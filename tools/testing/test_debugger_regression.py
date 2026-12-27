import unittest

from run_debugger_regression import BASE, NATIVE, PACKAGE, PROOT, RUNNER, cases_for, completed, instrument


class DebuggerRegressionTest(unittest.TestCase):
    native = f"/data/user/0/{PACKAGE}/files/native-debugger-smoke-" + "a" * 32

    def test_full_suite_checks_both_backends(self):
        for device in (("x86_64", 4096), ("arm64-v8a", 16384)):
            cases = list(cases_for(*device, self.native, True))
            self.assertEqual(len(set(case[1] for case in cases)), 8)
            self.assertEqual(cases[0][1:], (NATIVE, ["-e", "nativeDebugDirectory", self.native]))
            self.assertEqual(cases[-1][2], ["-e", "ubuntuTools", "true"])

    def test_incompatible_guest_still_tests_android_shell_and_native(self):
        cases = list(cases_for("x86_64", 16384, self.native, True))
        self.assertEqual([case[0] for case in cases], ["native", "proot-shell", "ubuntu-incompatible-image-rejected"])
        self.assertEqual(cases[1][1], f"{PROOT}#nativeBinaryLaunchesSystemShellAndChildWithoutRootfs")
        self.assertEqual(cases[2][1], f"{PROOT}#{BASE}")

    def test_pristine_base_checks_missing_tools_and_process_cleanup(self):
        cases = list(cases_for("arm64-v8a", 4096, self.native, False, ubuntu_base=True))
        self.assertEqual([case[0] for case in cases],
                         ["native", "proot-shell", BASE, "guestCancellationAndTimeoutReapShellAndChild"])
        self.assertTrue(all(not case[2] for case in cases[1:]))
        rejected = list(cases_for("x86_64", 16384, None, False, ubuntu_base=True))
        self.assertEqual([case[0] for case in rejected], ["proot-shell", "ubuntu-incompatible-image-rejected"])

    def test_startup_mode_is_explicit_and_does_not_change_the_fixture_or_runner(self):
        for _, selector, extras in cases_for("x86_64", 4096, self.native, True):
            full = instrument(selector, extras, full_startup=True)
            self.assertEqual(full, ["am", "instrument", "-w", "-r", "-e", "class", selector, *extras, RUNNER])
            self.assertEqual(instrument(selector, extras, full_startup=False),
                             [*full[:-1], "-e", "tina.lightweightApplication", "true", RUNNER])

    def test_rejects_foreign_or_malformed_fixture(self):
        for path in (self.native.replace(".nativedebugtest", ""), self.native + "/..", self.native + " test"):
            with self.assertRaises(ValueError):
                list(cases_for("x86_64", 4096, path, True))

    def test_requires_single_start_and_pass_no_assumptions_or_errors(self):
        def report(*codes):
            return "".join(f"INSTRUMENTATION_STATUS_CODE: {code}\r\n" for code in codes) + "OK (1 test)\r\n"

        self.assertTrue(completed(report(1, 0), 0))
        self.assertFalse(completed(report(1, 0), 1))
        for codes in [(), (1,), (0,), (1, -4), (1, -3), (1, -2), (1, 0, 1, 0), (1, -4, 0)]:
            self.assertFalse(completed(report(*codes), 0), codes)
        self.assertFalse(completed(report(1, 0).replace("OK (1 test)", "Process crashed"), 0))
