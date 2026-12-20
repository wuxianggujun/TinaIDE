#include <errno.h>
#include <dlfcn.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

/*
 * vcpkg invokes cmake and ninja directly from PATH. Android blocks execve() of
 * files in the app-writable data directory, so this packaged ELF forwards the
 * real tool binary through the system linker in the same way as TinaIDE's normal
 * native runner. The wrapper directory links both "cmake" and "ninja" to this
 * binary and the tool is selected from argv[0].
 *
 * vcpkg also strips LD_PRELOAD and LD_LIBRARY_PATH from the environment of its
 * child processes. Without the preload library tina-exec cannot intercept later
 * app-data shims (llvm-ar, llvm-ranlib, ...) and they fail with EACCES, so the
 * launcher restores both from its own APK native library directory.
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
    const size_t length = strlen(info.dli_fname);
    if (length == 0 || length >= PATH_MAX) {
        return;
    }
    char directory[PATH_MAX];
    memcpy(directory, info.dli_fname, length + 1);
    char *slash = strrchr(directory, '/');
    if (slash == NULL) {
        return;
    }
    *slash = '\0';
    restore_from_library_dir(directory);
}

static const char *resolve_tool(const char *argv0) {
    const char *tool = file_name(argv0);
    if (strcmp(tool, "ninja") == 0) {
        return getenv("TINA_VCPKG_NINJA_REAL");
    }
    return getenv("TINA_VCPKG_CMAKE_REAL");
}

int main(int argc, char **argv) {
    const char *linker = getenv("TINA_VCPKG_LINKER64");
    const char *real_tool = resolve_tool(argv[0]);
    if (linker == NULL || linker[0] != '/' || real_tool == NULL || real_tool[0] != '/') {
        dprintf(STDERR_FILENO,
                "tina-vcpkg-launcher: missing absolute linker or %s path\n", file_name(argv[0]));
        return 127;
    }

    restore_tina_exec_environment();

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
