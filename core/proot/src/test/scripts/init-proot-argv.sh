#!/usr/bin/env bash
# Run with bash or Android mksh, passing the production init script as $1.
set -eu
wrapper=$(realpath "${1:?supply path to init-proot.sh}")
base=$(mktemp -d "${TMPDIR:-/tmp}/tina-proot-argv.XXXXXXXX")
trap 'rm -rf -- "$base"' EXIT
export NATIVE_LIB_DIR="$base/native libs" ROOTFS_PATH="$base/root [1]"
export WORKSPACE_HOST_DIR="$base/my work [1]" PROJECTS_HOST_DIR="$base/my projects"
export PUBLIC_PROJECTS_HOST_DIR="$base/public projects" WORK_DIR='/projects/a [b]*?'
export PROOT_BIN="$NATIVE_LIB_DIR/libproot.so" PROOT_LOG_DIR="$base/logs"
export PROOT_TMP_DIR="$base/tmp" LINKER="$base/mock linker" TZ=UTC
mkdir -p "$NATIVE_LIB_DIR" "$ROOTFS_PATH" "$WORKSPACE_HOST_DIR" "$PROJECTS_HOST_DIR" "$PUBLIC_PROJECTS_HOST_DIR"
shell=/bin/bash
[ ! -x /system/bin/sh ] || shell=/system/bin/sh
# Force both launches to use the same timestamp regardless of how long the test takes.
mkdir -p "$base/bin"
printf '#!%s\n' "$shell" > "$base/bin/date"
cat >> "$base/bin/date" <<'STUB'
case "$1" in
    '+%Y-%m-%d_%H%M%S') echo 2026-12-27_120000 ;;
    '+%Y-%m-%d') echo 2026-12-27 ;;
    '+%Y-%m-%d %H:%M:%S') echo '2026-12-27 12:00:00' ;;
    *) exit 1 ;;
esac
STUB
chmod +x "$base/bin/date"
export PATH="$base/bin:$PATH"
unset PROOT_SESSION_LOG_FILE PROOT_ERROR_LOG_FILE

printf '#!%s\n' "$shell" > "$PROOT_BIN"
cat >> "$PROOT_BIN" <<'STUB'
set -eu
[ "$1" = -w ] && [ "$2" = "$WORK_DIR" ] && [ "$3" = -r ] && [ "$4" = "$ROOTFS_PATH" ] || exit 11
shift 4
workspace=0 projects=0 public=0
while [ "$1" != /bin/test ]; do
    case "$1" in
        -b)
            case "$2" in
                "$(realpath "$WORKSPACE_HOST_DIR"):/workspace") workspace=1 ;;
                "$(realpath "$PROJECTS_HOST_DIR"):/projects") projects=1 ;;
                "$(realpath "$PUBLIC_PROJECTS_HOST_DIR"):/external-projects") public=1 ;;
            esac
            shift 2 ;;
        -k) shift 2 ;;
        -0|--link2symlink|--kill-on-exit|--sysvipc) shift ;;
        *) exit 12 ;;
    esac
done
[ "$workspace$projects$public" = 111 ] && [ "$#" -eq 4 ] &&
    [ "$2" = '' ] && [ "$3" = 'literal * [?]' ] && [ "$4" = 'two words' ]
STUB
printf '#!%s\n%s\n' "$shell" '[ "$1" = "$PROOT_BIN" ] && exec "$@"' > "$LINKER"
chmod +x "$PROOT_BIN" "$LINKER"
for mode in direct linker; do
    PROOT_LAUNCH_MODE="$mode" "$shell" "$wrapper" /bin/test '' 'literal * [?]' 'two words'
    echo "$mode: argv OK"
done

set -- "$PROOT_LOG_DIR"/session_*.log
[ "$#" -eq 2 ] || { echo 'Expected separate session logs for the two launches' >&2; exit 1; }
for session_log do
    [ "$(grep -c '\[CMD\]' "$session_log")" -eq 1 ]
done
echo 'fallback session logs: OK'
