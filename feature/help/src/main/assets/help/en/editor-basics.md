# Editor Basics

## Unsaved draft recovery

Dirty documents are checkpointed about every two seconds in private app storage, independently of saving the source file. Reopening the same file after an unexpected exit restores its draft as unsaved content. Review it and save manually. If the disk file changed, resolve the conflict by overwriting with the draft or reloading the disk file. Saving successfully or confirming discard clears the draft.

Drafts are excluded from system backups and project exports. Uninstalling or clearing app data deletes them. Recent edits may fall within the checkpoint window. A storage failure or a document over 10Mi characters produces a warning; save manually. Missing source files are not recreated automatically. Keep separate project backups.

TinaIDE uses a mobile workspace rather than a traditional desktop menu layout.

## Workspace layout

The workspace normally contains:

- top actions for save, run, build, and debug;
- a project tree docked on the left or right in windows at least 600 dp wide, or a left drawer in narrower windows;
- an editor with multiple tabs;
- default bottom tabs for Diagnostics and Build Log; Outline, Symbols, Bookmarks, and Git are available on demand from the overflow menu or commands.

Choose **Settings → Appearance → Tablet sidebar position** to move the tree. The menu button toggles it. The toolbar groups **Undo**, **Redo**, and **Save** together. Tap **Debug** next to **Run**. If the toolbar has too little space for **Debug** or the configuration picker, long-press **Run** to reach them. Tap a line number to toggle a breakpoint and see [Debugging](debug-guide.md) for inspecting variables. Interactive terminal programs open a separate screen.

## Back and temporary panels

Back first closes temporary UI: an open dropdown is dismissed, an expanded bottom panel is collapsed, and an open file-tree drawer is closed. Only after these layers are closed does Back continue to unsaved-change confirmation or workspace exit.

## Files and tabs

- Open files from the project tree.
- Switch between open files from the tab bar.
- Close the current tab or all tabs.
- Configure tab actions under **Settings → Keyboard** when using a hardware keyboard.

## Core editing actions

- Save or Save All
- Undo and redo
- Project search and replace
- Toggle and navigate bookmarks
- Format the current document
- Edit multiple files in tabs

Open **project search** in the workspace and enter a term in the top bar. The options button on the right opens search history, case sensitivity, regex, and whole-word matching. Turn on replace mode to show the second field. To find a project by name instead, use the magnifying glass on the home screen’s Projects tab.

## Language intelligence

Outline displays method signatures and containing scopes supplied by the language server, with signature search. Place the cursor on a method and use the command palette or More menu to show incoming or outgoing calls. Results navigate to call sites or callee definitions. Failed queries are distinct from empty results and can be repeated after reconnection.

Current function flowchart opens a full-screen diagram for the function at the cursor, including unsaved edits. Drag to pan, pinch or double-tap to zoom, hold a node to move it, or tap it to return to the source. Fit diagram restores the original layout and fits all nodes on screen. Use the toolbar to refresh or copy Mermaid.

The diagram supports if/else, for/while/do, switch, and break/continue/return. It omits macro expansion, exceptions, goto, range loops, lambdas and call side effects. Refresh after source changes.

After closing all files, tap the recent projects link to choose a project from the bottom sheet. Selecting the current project opens its file tree.

Verify current course stage saves the project, rebuilds the native CMake terminal target, and checks lesson inputs against exit codes and output. Each execution is limited to 5 seconds. Closing or cancelling stops the current verification. Graphics interactions and the final quiz remain in the tutorial, which owns the exercises and reference code.

When the language server is ready, the editor can provide completion, diagnostics, definition and reference navigation, symbols, outline, rename, and selected quick fixes.

If these features are missing, verify that:

1. the project has built successfully;
2. compile_commands.json exists and is current;
3. local clangd or Remote LSP is configured correctly.

## Bottom panel

The bottom panel shows **Diagnostics** and **Build Log** by default. **Outline**, **Symbols**, **Bookmarks**, and **Git** can be opened from the panel overflow menu or their commands; an opened secondary tab is temporarily added to the tab row.

- **Build Log** contains compiler and linker output. The workspace remains on this tab after a build failure.
- **Diagnostics** contains LSP reports. They can be empty or briefly older than the latest build, so use Build Log as the source of truth for build failures.
- **Outline** describes the current document, while **Symbols** searches project-wide symbols.
- Bottom-panel **Git** shows commit history. Drawer **Git** shows working-tree changes and staging controls.
- Runtime output goes to the separate **Terminal**, or to **SDL** for graphical programs. An empty Run Output tab is hidden while no component writes to it.

## Viewer types

JSON and Markdown open in the code editor by default. Large text, images, and binary files use the dedicated large-text, image, and Hex viewers.

## When to use the terminal

Use the separate terminal for custom CMake or Make commands, advanced Git operations, scripts, SSH, rsync, and remote-development tasks.

## Continue learning

- [Build a project](build-project.md)
- [Editor settings](editor-settings.md)
- [Code completion](code-completion.md)
- [Keyboard shortcuts](keyboard-shortcuts.md)
- [Git basics](git-basics.md)
