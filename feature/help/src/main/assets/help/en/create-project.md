# Create a Project

TinaIDE can create projects from built-in templates or import an existing directory or Git repository.

## Entry points

From the Projects page:

- tap the **+** button to create a project;
- choose **Import local directory**;
- choose **Import from Git**.

## New-project wizard

The wizard has two steps:

1. Select a template.
2. Enter the project configuration.

Common options include project name, C++ standard, and the Native API level for NDK templates.

CMake templates also offer **Use built-in vcpkg**, off by default. Enabling it creates an empty `vcpkg.json` and enables managed integration; an existing template manifest is preserved. Creation does not download libraries. Add dependencies through **Market → vcpkg** and declare their CMake linkage afterwards. Existing projects can also enable integration when adding a dependency in the market. A fresh project with only the wizard’s empty dependency list, no extra configuration and no installed content builds directly with native CMake. See [vcpkg](vcpkg-guide.md) for details on local extraction and downloads.

## Source location and file access

The wizard offers two source locations:

- **Public directory** stores source code under `Documents/TinaIDE`. Files remain after TinaIDE is uninstalled and are directly accessible to file managers and other tools.
- **Private directory** stores source code in TinaIDE's app data. It needs no file permission, but Android removes it when the app is uninstalled.

If you only create private projects, you can dismiss the public-folder prompt on the Projects page. If you choose the public folder and tap **Create project**, Android 9/10 requests storage read/write access; Android 11 and later opens the **All files access** settings. Return to the open wizard after granting access and creation continues without a second tap.

If you decline, the wizard does not change the destination automatically. Choose **Use private folder**, review the new location, then tap **Create project**. Choose **Cancel** to keep the original location without creating anything.

If the same template can be created in the private folder but not in the public one, check that external storage is mounted, has enough free space, and that the system has not revoked public-folder access. Creating a project does not by itself test the compiler.

## Templates

### C++ single file

Best for syntax practice, algorithms, and small console programs. It has the smallest structure and does not require CMake.

### CMake executable

Recommended for normal multi-file C/C++ projects. A successful first build normally produces compile_commands.json for clangd.

### CMake library

Useful for reusable modules and projects that separate public headers from implementations.

### Make executable

Use this when you already maintain a Makefile or need direct control over build rules.

### NDK shared library

Designed for Android native libraries and JNI/NDK experiments. The template normally creates both a shared library and a test executable. The default terminal run may execute the test target. Select the shared-library target or SDL mode when you need to validate the library itself.

## Import an existing project

Use local import for projects copied to the device or stored externally. Use Git import to clone a repository. Configure HTTPS credentials or SSH keys under **Settings → Git** before cloning a private repository.

For a local import, choose the **destination** first, then select the **source** folder or archive in the system picker. The picker grants access to that source. Importing into the private folder does not require all-files access. If public-folder access is denied, you can explicitly switch to the private folder or cancel the import.

Normally you edit an imported copy, leaving the source untouched. If access expires during import, reopen the picker and select the source again. For a cloud file, make sure the provider can read it; enabling all-files access is not a substitute for selecting it again.

Archive import accepts ZIP, TAR, TAR.GZ, TAR.XZ, and TAR.ZST. Limits are 50,000 entries,
1 GiB expanded data, 256 MiB for the source archive or one file, and 64 path levels.
Duplicate or escaping paths, symbolic links, hard links, and special files are rejected.
Files remain in a staging directory until all checks pass, so an existing project is not overwritten.

## Recommended first actions

1. Open the main source file and confirm encoding and paths.
2. Run one build.
3. Check that compile_commands.json was generated or refreshed.
4. Review **Settings → Language Server**.
5. Open the terminal at the project root for custom commands.

## Keep and restore an experiment

Before a risky edit, save all files and use the project menu on the Projects page to choose **Export project** and create a ZIP backup. To restore it, use **Import local directory** and select the archive. The archive is validated in a staging directory before it is written, so an existing project is not overwritten.

- **Create / resume chapter project** resumes an existing project; it is not a reset action. It preserves your source, manifest, and run configuration instead of replacing them with the baseline.
- Editor recovery drafts are not included in project exports, and uninstalling or clearing app data removes them. Save important edits manually before exporting.
- Private-directory projects are removed when TinaIDE is uninstalled. Use a public directory or export a ZIP for long-term retention. Keep the original until the imported copy builds and runs successfully.

## Next steps

- [Project settings](project-settings.md)
- [Editor basics](editor-basics.md)
- [Build a project](build-project.md)
- [Code completion](code-completion.md)
- [CMake guide](cmake-guide.md)
- [Using vcpkg with CMake](vcpkg-guide.md)
