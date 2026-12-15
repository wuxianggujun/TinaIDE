# Plugin Settings

**Settings → Plugins** manages installed plugins. Browse new plugins from the home screen's Marketplace or **Settings → Plugins → More → Plugin Marketplace**. Tap Search to use the toolbar. In the settings marketplace, open **Catalog options** to refresh, sort, or filter by a category from the current index. For example, choose **Language Server** to find the Python plugin, or **All** to clear the category filter.

Search the whole catalog by name, plugin ID, description, or tag. If one plugin cannot load its details, tap **Retry** on that row; the other plugins remain available. Install actions appear only after a compatible version is confirmed. If the entire catalog fails to load, check your network or GitHub proxy and retry the page.

## Installed-plugin list

The list can show:

- plugin name and version;
- disabled and bundled status;
- theme-plugin status;
- LSP dependency ready or not ready.
- waiting for permission, automatically quarantined, or runtime unavailable.

The overflow menu provides:

- Plugin Marketplace
- Manage plugins
- Install plugin from file
- Plugin logs

## Plugin details

Details include the enable switch, description, ID, version, type, minimum app version, author, repository, license, install directory, contributed themes or menus, required and optional permissions, and current grants.

Theme plugins expose a **Plugin theme** action. LSP plugins can expose dependency installation and readiness state.

On first install from a file or the marketplace, declarative `config` plugins are enabled automatically. Script, hybrid, LSP, and system plugins start disabled. Updates preserve your previous choice. Enabling a script plugin requires its permissions. A quarantined plugin shows a sanitized fault phase and time; re-enabling requires an explicit risk confirmation, and another attributable failure quarantines it again.

The marketplace only exposes versions supported by the current IDE. A newer release with a higher `minAppVersion` or unsupported Plugin API is not offered as an update until the IDE itself is upgraded. The downloaded manifest is checked again before install, enable, and execution.

Optional permissions are never granted by the declaration alone. Grant or revoke each one in the **Optional permission grants** card. Future related API calls are denied immediately after revocation.

When required permissions are missing, a script plugin remains **Waiting for permission**. Grant changes automatically re-evaluate its state; it becomes active only when it is enabled, not quarantined, has all required permissions, and the host plugin runtime infrastructure is available.

**Runtime unavailable** means that the host plugin runtime infrastructure cannot execute safely, for example because the isolated runtime service or execution-record storage is unavailable. It is not quarantine, does not create a plugin fault, and does not clear your enable intent. No risk confirmation is required; the plugin becomes active only after a later runtime-recovery path or state/permission synchronization successfully loads it.

## Install from file

Select a .tinaplug package with the system picker. Imports over 64 MiB are stopped while copying. Script and hybrid plugins that request user-approved permissions display a confirmation before installation; low-risk required permissions are granted automatically in the same install transaction. Rejecting the request also removes the temporary import, and a failed installation restores the previous grants. Newly installed script and hybrid plugins remain disabled until you explicitly enable them.

Marketplace installation uses the same permission confirmation. Downloads over 64 MiB are stopped, and a package whose declared ID or version differs from the marketplace request is rejected before installation.

When an enabled script or hybrid plugin contributes panels, they appear in the editor's **Plugins** bottom tab by default. A sidebar panel must set `placement: "sidebar"` and request `ui.sidebar`; after the user grants it, the project drawer shows a **Plugins** tab. Revoking the permission hides the entry and clears its content. Panels render bounded plain text only and are cleared after disable, uninstall, quarantine, or runtime failure.

## Manage and uninstall

Manage mode supports multi-selection, select all, and batch uninstall. Bundled plugins cannot be uninstalled. A non-bundled plugin can also be removed from its detail page.

Uninstalling a regular plugin revokes its grants and removes its local key-value and database data. Updating a plugin preserves that data.

## Plugin logs

The log screen supports:

- level and plugin filters;
- text search;
- auto-scroll;
- entry details and copy;
- export;
- clearing one plugin or all plugin logs.

Check logs when a plugin is enabled but its contribution does not work.

Automatic quarantine applies to attributable startup/callback failures, execution limits, runtime crashes, invalid contributions, and an LSP server that crashes after a successful start. Permission denial, normal network failures, and missing Linux/toolchain dependencies do not quarantine a plugin.

## Troubleshooting

1. Confirm that the plugin is enabled.
2. Select its theme if it contributes one.
3. Install required LSP tooling for an LSP plugin.
4. Review plugin logs.
5. If the plugin is quarantined, review its fault details before choosing **Re-enable** or install a strictly newer version.

## Related documentation

- [Plugin development quick start](plugin-quick-start.md)
- [Settings overview](settings-overview.md)
- [Editor settings](editor-settings.md)
- [Code completion](code-completion.md)
- [Known issues](known-issues.md)
