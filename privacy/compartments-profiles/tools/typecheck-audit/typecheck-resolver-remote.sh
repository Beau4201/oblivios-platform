#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
# Runs on the build server: syntax-only compile of the patched DnsResolver files with the module build's clang command, plus a planted-error control per file.
# Use: put the patched res_cache.cpp, res_send.cpp and ExitMaskList.cpp in <scratch>/patched/, copy this file to <scratch>/tc.sh, run `bash tc.sh <scratch>`.
# Runs on the build server. $1 = scratch dir holding patched/{res_cache.cpp,res_send.cpp,ExitMaskList.cpp}.
# Syntax-only compile of each file with the module build's own clang command (ninja -t commands prints, builds nothing).
set -uo pipefail
S=$1
T=/srv/oblivios/platform-primary
O=out-lynx
V=libnetd_resolv/android_arm64_armv8-2a-dotprod_cortex-a76_static_cfi_apex31
OB=$O/soong/.intermediates/packages/modules/DnsResolver/$V/obj/packages/modules/DnsResolver
cd $T
NINJA=prebuilts/build-tools/linux-x86/bin/ninja
fail=0
for f in res_cache res_send ExitMaskList; do
  $NINJA -f $O/combined-lynx.ninja -t commands "$OB/$f.o" 2>/dev/null | grep -F "$f.cpp" | head -1 > $S/$f.cmd
  [ -s $S/$f.cmd ] || { echo "no compile command for $f.o"; exit 2; }
done
# $1 label, $2 cmd file, $3 source
check() {
  python3 - "$2" "$3" <<'EOF' > $S/run.sh
import re, sys
cmd = open(sys.argv[1]).read().strip()
cmd = cmd.replace("PWD=/proc/self/cwd /usr/bin/ccache ", "", 1)
cmd = re.sub(r" -MD -MF \S+ -o \S+ \S+$", "", cmd)
assert cmd.count(" -c ") == 1, "cmd shape"
print(cmd.replace(" -c ", " -fsyntax-only ", 1) + " " + sys.argv[2])
EOF
  bash $S/run.sh 2>&1
}
# the tree's own (head) files, to show that the command works at all
for f in res_cache res_send ExitMaskList; do
  echo "== tree $f.cpp (the agent's landed version)"; o=$(check x $S/$f.cmd packages/modules/DnsResolver/$f.cpp); [ -z "$o" ] && echo "no diagnostic" || { echo "$o" | grep -E 'error' | head -5; echo "($(echo "$o" | grep -c 'error:') errors)"; }
done
for f in res_cache res_send ExitMaskList; do
  echo "== patched $f.cpp"; o=$(check x $S/$f.cmd $S/patched/$f.cpp); if [ -z "$o" ]; then echo "no diagnostic"; else echo "$o" | head -20; fail=1; fi
done
for f in res_cache res_send ExitMaskList; do
  # control: an identifier that does not exist, planted after the first #include line
  mkdir -p $S/control; sed '0,/^#include .*/s//&\nint audit_probe = audit_no_such_symbol;/' $S/patched/$f.cpp > $S/control/$f.cpp
  grep -q audit_no_such_symbol $S/control/$f.cpp || { echo "control for $f not planted"; exit 2; }
  echo "== control $f.cpp"; o=$(check x $S/$f.cmd $S/control/$f.cpp); n=$(echo "$o" | grep -c 'error:')
  echo "$o" | grep 'error:' | head -3 | sed -E 's#^[^ ]*:[0-9]+:[0-9]+: ##'
  [ "$n" -ge 1 ] && echo "control: $n error(s), as expected" || { echo "control: no error, the check cannot fail"; fail=1; }
done
[ $fail = 0 ] && echo "resolver type-check passed" || echo "resolver type-check FAILED"
exit $fail
