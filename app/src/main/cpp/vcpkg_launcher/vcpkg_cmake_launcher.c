#include <errno.h>
#include <dlfcn.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

/*
 * vcpkg invokes its tools directly from PATH. Android blocks execve() of files
 * in the app-writable data directory, so the wrapper directory links "cmake",
 * "ninja" and the runtime helpers (git, curl, zip, unzip, pkg-config) to this
 * packaged ELF. The tool is selected from argv[0].
 *
 * - cmake/ninja are toolchain binaries; their absolute paths come from
 *   TINA_VCPKG_CMAKE_REAL / TINA_VCPKG_NINJA_REAL and are forwarded through
 *   linker64.
 * - runtime helpers are executed from $TINA_VCPKG_RUNTIME_DIR/bin by the shell
 *   wrapper at $TINA_VCPKG_RUNTIME_DIR/wrappers.d/<tool>. The launcher only
 *   starts /system/bin/sh with that script, so neither the helper script nor the
 *   binary has to be execve()'d from app-private storage.
 *
 * TinaIDE starts native commands through a toybox setsid process-group wrapper.
 * tina-exec drops LD_PRELOAD/LD_LIBRARY_PATH when handing control to system
 * binaries other than sh/linker64, so vcpkg and its children no longer inherit
 * them. The launcher restores both from its own APK native library directory;
 * without them later app-data shims (toolchain-shim scripts, llvm-ar, ...) and
 * vcpkg's own shell wrappers fail with EACCES.
 */
static const char *file_name(const char *path) {
    const char *slash = strrchr(path, '/');
    return slash == NULL ? path : slash + 1;
}

static void prepend_path_list(const char *variable, const char *entry, char separator) {
    const char *current = getenv(variable);
    if (current == NULL || current[0] == '\0') {
        setenv(variable, entry, 1);
        return;
    }
    if (strstr(current, entry) != NULL) {
        return;
    }
    const size_t length = strlen(entry) + 1 + strlen(current) + 1;
    char *merged = malloc(length);
    if (merged == NULL) {
        return;
    }
    snprintf(merged, length, "%s%c%s", entry, separator, current);
    setenv(variable, merged, 1);
    free(merged);
}

static int restore_from_library_dir(const char *library_dir) {
    if (library_dir == NULL || library_dir[0] != '/') {
        return 0;
    }
    char preload[PATH_MAX];
    const int written = snprintf(preload, sizeof(preload), "%s/%s", library_dir,
                                 "libtina_exec_linker_ld_preload.so");
    if (written <= 0 || (size_t) written >= sizeof(preload) || access(preload, R_OK) != 0) {
        return 0;
    }
    prepend_path_list("LD_PRELOAD", preload, ' ');
    prepend_path_list("LD_LIBRARY_PATH", library_dir, ':');
    return 1;
}

static void restore_tina_exec_environment(void) {
    // The launcher may already be running under linker64, so /proc/self/exe can name
    // the linker instead of this image. Prefer the explicit library directory and
    // fall back to dladdr() for the path of the loaded launcher itself.
    if (restore_from_library_dir(getenv("TINA_VCPKG_NATIVE_LIB_DIR"))) {
        return;
    }
    Dl_info info;
    if (dladdr((void *) &restore_tina_exec_environment, &info) == 0 ||
        info.dli_fname == NULL || info.dli_fname[0] != '/') {
        return;
    }
    // Wrappers are symlinks into the APK native library directory. dli_fname may keep the
    // symlink path (wrappers/git), so resolve it before looking for the preload library.
    char resolved[PATH_MAX];
    const char *library_path = info.dli_fname;
    if (realpath(info.dli_fname, resolved) != NULL) {
        library_path = resolved;
    }
    const size_t length = strlen(library_path);
    if (length == 0 || length >= PATH_MAX) {
        return;
    }
    char directory[PATH_MAX];
    memcpy(directory, library_path, length + 1);
    char *slash = strrchr(directory, '/');
    if (slash == NULL) {
        return;
    }
    *slash = '\0';
    restore_from_library_dir(directory);
}

static const char *resolve_toolchain_tool(const char *tool) {
    if (strcmp(tool, "ninja") == 0) {
        return getenv("TINA_VCPKG_NINJA_REAL");
    }
    return getenv("TINA_VCPKG_CMAKE_REAL");
}

static int launch_toolchain_tool(const char *linker, const char *real_tool, int argc, char **argv) {
    if (setenv("TINA_EXEC__PROC_SELF_EXE", real_tool, 1) != 0 ||
        setenv("TINA_EXEC__SYSTEM_LINKER_EXEC__MODE", "enable", 0) != 0) {
        dprintf(STDERR_FILENO, "tina-vcpkg-launcher: setenv failed: %s\n", strerror(errno));
        return 127;
    }

    char **forwarded = calloc((size_t) argc + 2, sizeof(char *));
    if (forwarded == NULL) {
        dprintf(STDERR_FILENO, "tina-vcpkg-launcher: out of memory\n");
        return 127;
    }
    forwarded[0] = (char *) linker;
    forwarded[1] = (char *) real_tool;
    for (int i = 1; i < argc; ++i) {
        forwarded[i + 1] = argv[i];
    }

    execv(linker, forwarded);
    dprintf(STDERR_FILENO, "tina-vcpkg-launcher: execv(%s) failed: %s\n",
            linker, strerror(errno));
    free(forwarded);
    return 127;
}

static int launch_runtime_tool(const char *tool, int argc, char **argv) {
    const char *runtime = getenv("TINA_VCPKG_RUNTIME_DIR");
    if (runtime == NULL || runtime[0] != '/') {
        dprintf(STDERR_FILENO,
                "tina-vcpkg-launcher: missing absolute runtime directory for %s\n", tool);
        return 127;
    }
    char script[PATH_MAX];
    const int written = snprintf(script, sizeof(script), "%s/wrappers.d/%s", runtime, tool);
    if (written <= 0 || (size_t) written >= sizeof(script)) {
        dprintf(STDERR_FILENO, "tina-vcpkg-launcher: runtime path too long for %s\n", tool);
        return 127;
    }
    if (access(script, R_OK) != 0) {
        dprintf(STDERR_FILENO, "tina-vcpkg-launcher: %s is not readable: %s\n",
                script, strerror(errno));
        return 127;
    }

    char **forwarded = calloc((size_t) argc + 2, sizeof(char *));
    if (forwarded == NULL) {
        dprintf(STDERR_FILENO, "tina-vcpkg-launcher: out of memory\n");
        return 127;
    }
    forwarded[0] = (char *) "/system/bin/sh";
    forwarded[1] = script;
    for (int i = 1; i < argc; ++i) {
        forwarded[i + 1] = argv[i];
    }

    execv("/system/bin/sh", forwarded);
    dprintf(STDERR_FILENO, "tina-vcpkg-launcher: execv(/system/bin/sh) failed: %s\n",
            strerror(errno));
    free(forwarded);
    return 127;
}

int main(int argc, char **argv) {
    const char *tool = file_name(argv[0]);
    if (tool[0] == '\0' || strcmp(tool, ".") == 0 || strcmp(tool, "..") == 0) {
        dprintf(STDERR_FILENO, "tina-vcpkg-launcher: invalid tool name\n");
        return 127;
    }

    restore_tina_exec_environment();

    if (strcmp(tool, "cmake") == 0 || strcmp(tool, "ninja") == 0) {
        const char *linker = getenv("TINA_VCPKG_LINKER64");
        const char *real_tool = resolve_toolchain_tool(tool);
        if (linker == NULL || linker[0] != '/' || real_tool == NULL || real_tool[0] != '/') {
            dprintf(STDERR_FILENO,
                    "tina-vcpkg-launcher: missing absolute linker or %s path\n", tool);
            return 127;
        }
        return launch_toolchain_tool(linker, real_tool, argc, argv);
    }
    return launch_runtime_tool(tool, argc, argv);
}
