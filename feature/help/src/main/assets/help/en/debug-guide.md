# Debugging Guide

TinaIDE debugging uses LLDB. Native builds debug Android executables **without installing PRoot or Ubuntu**. The first debug session verifies and extracts the independent LLDB components bundled in the APK, keeping the selected compiler, Android sysroot, and build environment. Only PRoot builds use LLDB in their selected Linux environment.

## Requirements

- The project builds successfully.
- The native toolchain and Android sysroot are ready, with enough private storage to extract the debugger, or the selected PRoot debugging environment is ready.
- The device allows debugging the target process; vendor restrictions can affect `ptrace`.

Use a debug build to retain symbols. In custom CMake or Make configurations, include `-g` and avoid stripping the executable; prefer `-O0` when inspecting variables and stepping. Optimized code may skip source lines or optimize away local variables. The bundled debugger excludes Python, so Python-based LLDB extensions and formatters are unavailable.

## Current capabilities

- Start and stop an LLDB session
- Continue and pause
- Step over, into, and out
- Refresh variables and call stacks while paused
- Show LLDB output in the debugging console
- Display and toggle breakpoints

A command timeout or unexpected stdout closure ends the session. Start debugging again to create a fresh session. Stop interrupts pending commands. Native pause sends SIGINT to the current target; pausing a running PRoot target remains limited by signal routing and is unverified.

## Recommended workflow

1. Select the native toolchain and Android sysroot, then build the project successfully. PRoot is not required.
2. For CMake, select the **Debug** build type. Custom Make/CMake settings should include `-g -O0` and avoid `strip`.
3. Open the `.c` / `.cpp` file and tap a line number to add or remove a breakpoint.
4. Tap the toolbar's debug icon. In a compact window, long-press Run and choose **Debug**. The action saves and builds the project before starting LLDB; the first session extracts the bundled debugger.
5. Execution first stops at `main`. Choose **Continue** to reach your breakpoint, then inspect **Variables / Call stack / Console** in the debug panel.
6. Use **Step over / Step into / Step out** to follow execution, and choose **Stop** when finished.

Debugging is most useful for unclear crashes, unexpected branches, incorrect state, and call-order problems.

## Troubleshooting

### The debugger does not start

Check that the normal build succeeds and that the first debugger extraction completed with enough free storage. For PRoot builds, check the selected Linux environment.

Native debugging starts app-private executables through the system linker to handle Android's execution restrictions. Check the specific error in the debug output if launch or `ptrace` fails. Consult the version's verification record for tested devices; a passing result does not cover every vendor's system.

### A breakpoint was hit

Inspect input arguments, key intermediate values, the current stack frame, and the next control-flow decision.

### Should every problem use the debugger?

No. Build, path, toolchain, and permission failures are usually easier to diagnose from Build Log and terminal output.

## Next steps

- [Build a project](build-project.md)
- [Editor basics](editor-basics.md)
- [Known issues](known-issues.md)
