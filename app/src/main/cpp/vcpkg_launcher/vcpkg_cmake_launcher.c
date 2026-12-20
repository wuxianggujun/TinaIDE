#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

/*
 * vcpkg invokes cmake directly from PATH. Android blocks execve() of files in the
 * app-writable data directory, so this packaged ELF forwards the real CMake binary
 * through the system linker in the same way as TinaIDE's normal native runner.
 */
int main(int argc, char **argv) {
    const char *linker = getenv("TINA_VCPKG_LINKER64");
    const char *real_cmake = getenv("TINA_VCPKG_CMAKE_REAL");
    if (linker == NULL || linker[0] != '/' || real_cmake == NULL || real_cmake[0] != '/') {
        dprintf(STDERR_FILENO,
                "tina-vcpkg-cmake-launcher: missing absolute linker or CMake path\n");
        return 127;
    }

    if (setenv("TINA_EXEC__PROC_SELF_EXE", real_cmake, 1) != 0 ||
        setenv("TINA_EXEC__SYSTEM_LINKER_EXEC__MODE", "enable", 0) != 0) {
        dprintf(STDERR_FILENO, "tina-vcpkg-cmake-launcher: setenv failed: %s\n", strerror(errno));
        return 127;
    }

    char **forwarded = calloc((size_t) argc + 2, sizeof(char *));
    if (forwarded == NULL) {
        dprintf(STDERR_FILENO, "tina-vcpkg-cmake-launcher: out of memory\n");
        return 127;
    }
    forwarded[0] = (char *) linker;
    forwarded[1] = (char *) real_cmake;
    for (int i = 1; i < argc; ++i) {
        forwarded[i + 1] = argv[i];
    }

    execv(linker, forwarded);
    dprintf(STDERR_FILENO, "tina-vcpkg-cmake-launcher: execv(%s) failed: %s\n",
            linker, strerror(errno));
    free(forwarded);
    return 127;
}
