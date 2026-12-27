import io
import sys
import unittest
from unittest.mock import patch

import device_smoke


class DebuggerFixtureTest(unittest.TestCase):
    def test_rejects_incompatible_options_before_contacting_device(self):
        isolated = ["--package", "com.wuxianggujun.tinaide.nativedebugtest"]
        for options in ([], ["--fixture-only"], ["--fixture-only", *isolated, "--cxx"],
                        ["--fixture-only", *isolated, "--native-library-dir", "/example"]):
            argv = ["device_smoke.py", "--ndk", "ndk", "--serial", "test", *options]
            with self.subTest(options=options), patch.object(sys, "argv", argv), patch.object(sys, "stderr", io.StringIO()), \
                    patch.object(device_smoke.subprocess, "run") as run:
                with self.assertRaises(SystemExit) as error:
                    device_smoke.main()
                self.assertEqual(error.exception.code, 2)
                run.assert_not_called()
