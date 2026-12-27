# Appearance Settings

Open **Profile → Settings → Appearance** to change the app theme, tablet sidebar position and debug toolbar.

## Tablet sidebar position

Select **Left** (the default) or **Right**. Return to the editor to see the project tree on that side. At widths of 600 dp or more, use the menu button to hide or reopen the docked sidebar. Below 600 dp, swipe from the left to open the drawer.

**Debug** appears next to **Run** whenever the toolbar has room. If the button is hidden, long-press **Run** and choose **Debug**. The separate toolbar preference controls actions such as Continue and Step during an active [debug session](debug-guide.md).

## Application theme

Available built-in values include:

- **DARK** — always use the dark theme.
- **LIGHT** — always use the light theme.
- **GRAY** — use the gray theme.
- **AUTO** — follow the system theme.

Theme changes are saved before the night-mode state is applied. Switching to or from GRAY may recreate the screen so every visual state is refreshed.

For a conservative default, use **AUTO**.

## Debug toolbar position

Available positions are:

- **Top**
- **Bottom**
- **Both**

The default is **Top**. This setting is easiest to notice while a debugging workflow is active.

## Troubleshooting

### The page briefly restarted after a theme change

This is expected when the Activity must be recreated, especially when entering or leaving the GRAY theme.

### Recommended default

- Theme: **AUTO**
- Tablet sidebar on the **Left**
- Debug toolbar at the **Top**

## Related documentation

- [Settings overview](settings-overview.md)
- [Editor settings](editor-settings.md)
- [Editor basics](editor-basics.md)
