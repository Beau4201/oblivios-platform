#!/bin/bash
# root-twin.sh PACKAGE: the storage root of a user that an app is apart from answers like the root of an unused id
# (AP-AUD-22, AP-AUD-23), and /storage/emulated tells nothing of its users (AP-AUD-28). PACKAGE has a launcher activity,
# is installed for the owner and has a profile. Runs on a started emulator (x86_64, userdebug); exits 1 on a difference.
set -euo pipefail
PKG=${1:?package}
UNUSED=149
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=$(mktemp -d)
gcc -static -O1 -Wall -Werror -o "$OUT/rootstat" "$HERE/rootstat.c"

adb root > /dev/null; adb wait-for-device
[ "$(adb shell getprop ro.fuse.bpf.is_running | tr -d '\r')" = true ] || { echo "no run: FUSE BPF is off"; exit 2; }
adb push "$OUT/rootstat" /data/local/tmp/rootstat > /dev/null
SLOT=$(adb shell cmd oblivios_app_profiles list | tr -d '\r' | sed -n "s/^.* $PKG slot=\([0-9]*\) .*/\1/p" | head -1)
[ -n "$SLOT" ] || { echo "no run: $PKG has no profile"; exit 2; }

# A system process looks first: what it leaves in the kernel cache must not answer an app.
adb shell "ls -la /mnt/user/0/emulated/ /mnt/user/$SLOT/emulated/ > /dev/null; stat /mnt/user/0/emulated/$SLOT /mnt/user/$SLOT/emulated/0 > /dev/null"

# ask USER PATH...: the answers that the app of USER gets, as its uid and in its mount namespace
ask() {
    local user=$1 pid=; shift
    adb shell "am start --user $user -n \$(cmd package resolve-activity --user $user --brief $PKG | tail -1)" > /dev/null 2>&1
    for _ in $(seq 20); do
        pid=$(adb shell "for p in \$(pidof $PKG); do u=\$(stat -c %u /proc/\$p); [ \$((u / 100000)) = $user ] && echo \$p \$u; done; true" | tr -d '\r' | head -1)
        [ -n "$pid" ] && break
        sleep 1
    done
    [ -n "$pid" ] || { echo "no run: $PKG does not start for user $user" >&2; exit 2; }
    set -- "${pid% *}" "${pid#* }" "$@"
    local p=$1 uid=$2; shift 2
    adb shell "nsenter -t $p -m -- su $uid,$uid,$((user * 100000 + 9997)) /data/local/tmp/rootstat $*" | tr -d '\r'
}

broken=0
bad() { echo "BROKEN $1"; broken=1; }
for pair in "$SLOT 0" "0 $SLOT"; do
    read -r me other <<< "$pair"
    ask "$me" "/storage/emulated/$other" "/storage/emulated/$UNUSED" "/storage/emulated/$me" /storage/emulated > "$OUT/$me"
    for how in cached stat forced opendir; do
        real=$(sed -n "s|^/storage/emulated/$other $how ||p" "$OUT/$me")
        twin=$(sed -n "s|^/storage/emulated/$UNUSED $how ||p" "$OUT/$me")
        [ -n "$real" ] && [ "$real" = "$twin" ] || bad "app of user $me, $how of root $other: '$real', of an unused id: '$twin'"
        grep -q "^/storage/emulated/$me $how given" "$OUT/$me" || bad "app of user $me, $how of its own root is refused"
        all=$(sed -n "s|^/storage/emulated $how ||p" "$OUT/$me")
        case $all in "given nlink=1 mtime=0" | "No such file or directory") ;; *) bad "app of user $me, $how of /storage/emulated: '$all'" ;; esac
    done
done
[ $broken = 0 ] && echo "root-twin: OK (slot $SLOT and owner, 4 questions each)"
exit $broken
