# Debugging Guide

TinaIDE debugging uses LLDB. Native builds debug Android executables **without installing PRoot or Ubuntu**. The first debug session verifies and extracts the independent LLDB components bundled in the APK, keeping the selected compiler, Android sysroot, and build environment. Only PRoot builds use LLDB in their selected Linux environment.

## Requirements

- The project builds successfully.
- The native toolchain and Android sysroot are ready, with enough private storage to extract the debugger, or the selected PRoot debugging environment is ready.
- The device allows debugging the target process; vendor restrictions can affect `ptrace`.

Use a debug build to retain symbols. In custom CMake or Make configurations, include `-g` and avoid stripping the executable; prefer `-O0` when inspecting variables and stepping. Optimized code may skip source lines or optimize away local variables. The bundled debugger excludes Python, so Python-based LLDB extensions and formatters are unavailable.

## Tablet layout and controls

At 600 dp or wider, choose **Settings → Appearance → Tablet sidebar position** to dock the sidebar on the left or right. The menu button toggles it. Opening a file leaves it docked. Below 600 dp, swipe in from the left. **Debug** appears next to **Run** whenever the toolbar has room.

## Current capabilities

- Start and stop an LLDB session
- Continue and pause
- Run to cursor from the active source editor with a temporary one-shot breakpoint
- Step over, into, and out
- Refresh variables, call stacks, watches, and breakpoint hit counts while paused
- Show LLDB output in the debugging console
- Display and toggle breakpoints

If **Step out** cannot set a breakpoint at the return address, TinaIDE tells you and tries to continue execution. If LLDB rejects the continue command, the program stays paused and your watch results remain visible.

A command timeout or unexpected stdout closure ends the session. Start debugging again to create a fresh session. Stop interrupts pending commands. Native pause sends SIGINT to the current target; manual pause is unavailable for PRoot targets.

## Breakpoints, frames and watches

In normal editing mode, open **Breakpoints** from the bottom panel's overflow menu. Debug mode also has a dedicated Breakpoints page. Tap a row to open its source, use the checkbox to enable or disable it, and use the pencil to set a condition such as `i == 5` or skip the first three hits by setting the ignore count to 3. Editing that breakpoint resets its count.

Breakpoints follow inserted and deleted source lines; breakpoints on deleted middle lines are removed. **Remember breakpoints between project sessions** is enabled by default and saves locations, enabled states, conditions, and ignore counts per project. Turning it off clears persisted breakpoints for that project and keeps them only in the current workspace. Watches are not persisted. Changes made while running show a pending-sync message and apply when the target pauses. Native debugging offers **Pause and apply**; with PRoot, wait for the program to pause or hit a breakpoint. A pending breakpoint may have no matching executable line yet.

Before you continue, run to the cursor, or step, TinaIDE syncs your breakpoints. If LLDB rejects an edit, the program stays paused and your watch results remain visible. Fix or disable the affected breakpoint under **Breakpoints**, then tap **Continue**. If a thread switch previously failed, **Retry** still targets the thread you selected.

If LLDB disconnects or times out while syncing breakpoints or refreshing hit counts, the session ends and TinaIDE clears the old variables and watch results. Restart debugging in the same project to sync your existing breakpoints automatically. TinaIDE evaluates your watches again when the program pauses.

If LLDB rejects a change to a C++ exception breakpoint or a write watchpoint, the program stays paused and you can try again. A disconnect or command timeout ends the session. Restart debugging to set these breakpoints again as needed.

**Run to cursor** waits for LLDB to confirm a one-shot breakpoint. TinaIDE removes the temporary breakpoint at the next stop or if LLDB rejects the continue command.

- If the line has no executable code or LLDB rejects the continue command, the program stays paused and your watch results remain visible. Move the cursor to an executable statement and try again. Tap **Retry** to repeat a failed thread or frame selection.
- If LLDB disconnects or times out while setting the temporary breakpoint, continuing execution, or removing the breakpoint, the session ends. TinaIDE keeps your watch expressions. Restart debugging in the same project and pause to see fresh results.

While paused, select a frame under **Call stack** to inspect its source and variables. Tap the pause location to return to the current execution line.

Add a single-line expression such as `items[index]` under **Watch**. It is evaluated when you pause or switch frames. Prefer expressions without side effects. Check **Console** for evaluation errors. Swipe across the tabs in narrow windows.

## Logs and output

**Build Log** and **Console** use a read-only editor. Search, toggle wrapping, select and copy text, or scroll to the end. Scrolling up or selecting text pauses automatic following. Recognized Clang and GCC diagnostics can open a file and line inside the current project. After a session ends, its console remains available until you clear it, start another session or switch projects.

## Recommended workflow

1. Select the native toolchain and Android sysroot, then build the project successfully. PRoot is not required.
2. For CMake, select the **Debug** build type. Custom Make/CMake settings should include `-g -O0` and avoid `strip`.
3. Open the `.c` / `.cpp` file and tap a line number to add or remove a breakpoint.
4. Tap **Debug** on the toolbar. If the button is hidden, long-press **Run** and choose **Debug**. TinaIDE saves and builds the project before starting LLDB. The first session extracts the bundled debugger.
5. Execution first stops at `main`. Choose **Continue** to reach your breakpoint, then inspect **Variables / Call stack / Console** in the debug panel.
6. Or place the caret on a source line and choose **Run to cursor** to stop there temporarily. Use **Step over / Step into / Step out** to follow execution, and choose **Stop** when finished.

Debugging is most useful for unclear crashes, unexpected branches, incorrect state, and call-order problems.

## Try a breakpoint on line 5

Create a **CMake Executable**, select **Debug** and replace `src/main.cpp` with this example. It only uses the standard library.

```cpp
#include <cstdio>

double average(int a, int b) {
    double result = (a + b) / 2;
    return result;
}

int main() {
    int a = 7;
    int b = 8;
    double value = average(a, b);
    std::printf("Average: %.1f\n", value);
    return 0;
}
```

1. Run the program. It prints `Average: 7.0`. Tap line 5, `return result;`, to stop after the assignment.
2. Start debugging and continue from `main`. Inspect `a = 7`, `b = 8` and `result = 7`. Select **Call stack** to find the caller of `average`.
3. Stop debugging. On line 4 replace `2` with `2.0`. Run again and inspect the same breakpoint. Both the output and `result` now show `7.5`. The original division discarded the fraction before storing the value in a `double`.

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
