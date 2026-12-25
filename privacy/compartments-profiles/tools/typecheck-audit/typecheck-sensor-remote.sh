#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
# Runs on the build server: syntax-only compile of SensorEventConnection, SensorDirectConnection and SensorService against a copy of the tree's sensorservice directory with the
# patched headers laid over it, plus a planted-error control per header.
# Use: put the four patched headers in <scratch>/patched/, copy this file to <scratch>/tc.sh, run `bash tc.sh <scratch>`.
# Runs on the build server. $1 = scratch dir with patched/{SensorModes.h,SensorModeSource.h,SubstituteStream.h,SensorBiasFold.h}.
# Syntax-only compile (module build's own clang command, from ninja -t commands) of the cpp files that include them,
# against a copy of the tree's sensorservice directory with the patched headers laid over it.
set -uo pipefail
S=$1
T=/srv/oblivios/platform-primary
D=frameworks/native/services/sensorservice
cd $T
NINJA=prebuilts/build-tools/linux-x86/bin/ninja
mkdir -p $S/tree; cp -r $D $S/tree/
mkdir -p $S/ov; cp -r $D $S/ov
cp $S/patched/* $S/ov/sensorservice/  # the four headers, and each patched .cpp
CPPS="SensorEventConnection SensorDirectConnection SensorService"
for c in $CPPS; do
  obj=$(find out-lynx/soong/.intermediates/$D -name "$c.o" -path '*libsensorservice*' | head -1)
  [ -n "$obj" ] || { echo "no object for $c"; exit 2; }
  $NINJA -f out-lynx/combined-lynx.ninja -t commands "$obj" 2>/dev/null | grep -F "$c.cpp" | head -1 > $S/$c.cmd
  [ -s $S/$c.cmd ] || { echo "no compile command for $c"; exit 2; }
done
# $1 cmd file, $2 source file to compile, $3 dir that replaces the tree's sensorservice dir in the -I flags
check() {
  python3 - "$1" "$2" "$3" "$D" <<'EOF' > $S/run.sh
import re, sys
cmd = open(sys.argv[1]).read().strip()
cmd = cmd.replace("PWD=/proc/self/cwd /usr/bin/ccache ", "", 1)
cmd = re.sub(r" -MD -MF \S+ -o \S+ \S+$", "", cmd)
assert cmd.count(" -c ") == 1, "cmd shape"
d, rep = sys.argv[4], sys.argv[3]
cmd = re.sub(r"(-I\s*)" + re.escape(d) + r"(?=\s|$)", lambda m: m.group(1) + rep, cmd)
print(cmd.replace(" -c ", " -fsyntax-only ", 1) + " " + sys.argv[2])
EOF
  bash $S/run.sh 2>&1
}
fail=0
for c in $CPPS; do
  echo "== unpatched tree copy: $c.cpp"; o=$(check $S/$c.cmd $S/tree/sensorservice/$c.cpp $S/tree/sensorservice 2>&1) ; [ -z "$o" ] && echo "no diagnostic" || { echo "$o" | grep 'error' | head -5; echo "($(echo "$o" | grep -c 'error:') errors)"; }
done
for c in $CPPS; do
  echo "== patched headers: $c.cpp"; o=$(check $S/$c.cmd $S/ov/sensorservice/$c.cpp $S/ov/sensorservice); if ! echo "$o" | grep -q "error"; then echo "no error ($(echo "$o" | grep -c "warning:") pre-existing warnings)"; else echo "$o" | grep -A3 "error" | head -20; fail=1; fi
done
for h in SensorModes.h SensorModeSource.h SubstituteStream.h SensorBiasFold.h; do
  rm -rf $S/ctl; mkdir -p $S/ctl; cp -r $S/ov/sensorservice $S/ctl/
  printf '\nstatic int audit_probe = audit_no_such_symbol;\n' >> $S/ctl/sensorservice/$h
  hit=0
  for c in $CPPS; do
    o=$(check $S/$c.cmd $S/ctl/sensorservice/$c.cpp $S/ctl/sensorservice); echo "$o" | grep -q "audit_no_such_symbol" && hit=1
  done
  [ $hit = 1 ] && echo "control $h: error caught" || { echo "control $h: NOT caught (header not compiled by any checked cpp)"; fail=1; }
done
for c in $CPPS; do
  [ -f $S/patched/$c.cpp ] || continue
  rm -rf $S/ctl; mkdir -p $S/ctl; cp -r $S/ov/sensorservice $S/ctl/
  printf '\nstatic int audit_probe = audit_no_such_symbol;\n' >> $S/ctl/sensorservice/$c.cpp
  o=$(check $S/$c.cmd $S/ctl/sensorservice/$c.cpp $S/ctl/sensorservice)
  echo "$o" | grep -q "audit_no_such_symbol" && echo "control $c.cpp: error caught" || { echo "control $c.cpp: NOT caught"; fail=1; }
done
[ $fail = 0 ] && echo "sensorservice type-check passed" || echo "sensorservice type-check FAILED"
exit $fail
