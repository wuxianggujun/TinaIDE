#!/bin/sh
# Run only against a disposable Ubuntu rootfs, with this directory bound at /tina-probe.
# The caller must enforce a timeout and kill the runner's children on exit.
set -eu
PATH=/usr/bin:/bin
export PATH

fail() {
    printf 'FAIL %s\n' "$1" >&2
    exit 1
}

[ "$PWD" = '/tina-probe/work dir' ] || fail cwd
[ "$(cat marker.txt)" = 'TINA_BIND_MARKER' ] || fail bind_read
printf 'TINA_BIND_WRITE\n' > written.txt
[ "$(cat written.txt)" = 'TINA_BIND_WRITE' ] || fail bind_write
printf 'PASS bind_cwd_read_write\n'

[ "${TINA_SMOKE_VALUE:-}" = 'environment with spaces' ] || fail environment
[ "$#" = 1 ] && [ "$1" = 'argument with spaces' ] || fail arguments
printf 'PASS environment_arguments\n'

/bin/true || fail guest_true
/usr/bin/getconf GNU_LIBC_VERSION
printf 'GUEST_PAGE_SIZE=%s\n' "$(/usr/bin/getconf PAGE_SIZE)"
printf 'GUEST_ARCH=%s\n' "$(/usr/bin/uname -m)"
printf 'PASS guest_libc\n'

i=0
while [ "$i" -lt 16 ]; do
    /bin/true || fail child_chain
    i=$((i + 1))
done
printf 'PASS child_chain_16\n'

children=''
i=0
while [ "$i" -lt 4 ]; do
    /bin/sh -c '/bin/true' &
    children="$children $!"
    i=$((i + 1))
done
for child in $children; do
    wait "$child" || fail parallel_children
done
printf 'PASS parallel_children_4\n'

if [ -x /usr/bin/script ]; then
    /usr/bin/script -qec 'test -t 0 && test -t 1 && printf "TINA_PTY_OK\n"' /dev/null > pty.txt
    grep -q '^TINA_PTY_OK' pty.txt || fail pty
    printf 'PASS guest_pty\n'
else
    printf 'SKIP guest_pty script_not_installed\n'
fi

# No package installation, repository refresh, or user profile changes.
/usr/bin/apt-get --version > apt-version.txt
/usr/bin/dpkg-query -W -f='${Package} ${Version}\n' libc6 dash > packages.txt
printf 'PASS package_tools_read_only\n'
printf 'PASS TINA_GUEST_SMOKE_OK\n'
