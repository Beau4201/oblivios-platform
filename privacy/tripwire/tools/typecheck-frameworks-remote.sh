#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
# Read-only type-check of the Tripwire frameworks/base patches against the exact module javac
# classpaths (ninja -t commands) on the build server. Validates patched core/res XML with aapt2,
# compiles the new Tripwire AIDL files with the build-tree aidl binary, checks base vs head per
# module (services.core, services.accessibility, services), and verifies an injected symbol error
# is caught in every single checked Java file. Never runs remote rm -rf.
# Usage:
#   TRIPWIRE_BUILD_SSH=<ssh-host> TRIPWIRE_SCRATCH=<remote-scratch-root> AOSP_TREE=<remote-tree> \
#     typecheck-frameworks-remote.sh <disposable-fwb-repo> <base-commit>
set -euo pipefail
WT=${1:?disposable frameworks/base git repo}
BASE=${2:?base commit}
H=${TRIPWIRE_BUILD_SSH:?set TRIPWIRE_BUILD_SSH}
SCRATCH=${TRIPWIRE_SCRATCH:?set TRIPWIRE_SCRATCH}
TREE=${AOSP_TREE:?set AOSP_TREE}
OUT_REL=${AOSP_OUT_REL:-out-lynx}
PRODUCT=${AOSP_PRODUCT:-lynx}

JAVA_FILES=$(git -C "$WT" diff --name-only "$BASE" HEAD | grep -E '\.java$' || true)
AIDL_FILES=$(git -C "$WT" diff --name-only "$BASE" HEAD | grep -E '\.aidl$' || true)
XML_FILES=$(git -C "$WT" diff --name-only "$BASE" HEAD | grep -E '^core/res/.*\.xml$' || true)
[ -n "$JAVA_FILES" ] || { echo "typecheck: FAILED (no changed Java files)"; exit 1; }

T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
for set in base head; do
  ref=HEAD; [ "$set" = base ] && ref=$BASE
  for f in $JAVA_FILES $AIDL_FILES $XML_FILES; do
    mkdir -p "$T/$set/$(dirname "$f")"
    git -C "$WT" show "$ref:$f" > "$T/$set/$f" 2>/dev/null || rm -f "$T/$set/$f"
  done
done

W=$(ssh "$H" "mktemp -d $SCRATCH/tripwire-tc.XXXXXX")
tar -C "$T" -cf - base head | ssh "$H" "tar -C $W -xf -"
set +e
ssh "$H" "bash -s $W $TREE $OUT_REL $PRODUCT" <<'REMOTE'
set -u
W=$1
TREE=$2
OUT_REL=$3
PRODUCT=$4
cd "$TREE" || exit 1
I=$OUT_REL/soong/.intermediates
J=prebuilts/jdk/jdk21/linux-x86/bin/javac
N=prebuilts/build-tools/linux-x86/bin/ninja
AIDL=$OUT_REL/host/linux-x86/bin/aidl
AAPT2=$OUT_REL/host/linux-x86/bin/aapt2

# 0. Validate patched core/res XML and compile strings.xml with aapt2.
if [ -d "$W/head/core/res" ]; then
  python3 - "$W/head/core/res" <<'PY' || { echo "typecheck: FAILED (core/res XML validation)"; exit 1; }
import os, re, sys, xml.etree.ElementTree as ET
root = sys.argv[1]
strings_path = os.path.join(root, "res", "values", "strings.xml")
manifest_path = os.path.join(root, "AndroidManifest.xml")
defined = set()
if os.path.isfile(strings_path):
    stree = ET.parse(strings_path).getroot()
    defined = {el.get("name") for el in stree.iter("string") if el.get("name")}
if os.path.isfile(manifest_path):
    mtree = ET.parse(manifest_path).getroot()
    text = open(manifest_path, encoding="utf-8").read()
    for ref in sorted(set(re.findall(r"@string/(perm(?:lab|desc)_oblivios[A-Za-z0-9_]+)", text))):
        if ref not in defined:
            print(f"missing core/res string referenced by AndroidManifest.xml: {ref}")
            sys.exit(1)
print(f"core/res XML parsed cleanly ({len(defined)} strings)")
PY
  if [ -f "$W/head/core/res/res/values/strings.xml" ]; then
    mkdir -p "$W/aapt2-out"
    "$AAPT2" compile "$W/head/core/res/res/values/strings.xml" -o "$W/aapt2-out" >"$W/aapt2.log" 2>&1 || {
      echo "typecheck: FAILED (aapt2 compile core/res strings.xml):"
      head -n 30 "$W/aapt2.log"
      exit 1
    }
    echo "core/res aapt2 compile: OK"
  fi
fi

# 1. Generate Java stubs from the new Tripwire AIDL files and compile them against framework.
mkdir -p "$W/aidl-gen" "$W/aidl-out" "$W/overlay"
# A changed or new AIDL file must replace its tree copy, because aidl refuses two definitions of one type: the AIDL files of the
# tree are copied to an overlay that the changed ones overwrite, and the overlay is the only include root then.
if [ -d "$W/head/core/java" ]; then
  (cd frameworks/base/core/java && find . -name '*.aidl' -exec cp --parents {} "$W/overlay" \;)
  cp -r "$W/head/core/java/." "$W/overlay/"
fi
for af in $(find "$W/head/core" -name '*.aidl' 2>/dev/null | sort); do
  # a tree that already holds an identical copy must see one definition only, or aidl refuses the duplicate
  own=(-I"$W/overlay")
  intree="frameworks/base/${af#"$W/head/"}"
  if cmp -s "$af" "$intree"; then own=(-I"frameworks/base/core/java"); af=$intree; else af="$W/overlay/${af#"$W/head/core/java/"}"; fi
  "$AIDL" --lang=java "${own[@]}" -o "$W/aidl-gen" "$af" || {
    echo "typecheck: FAILED (aidl on $af)"
    exit 1
  }
done
FW_JAR="$I/frameworks/base/framework-minus-apex/android_common/combined/framework.jar"
CORE_SYS="$I/libcore/core-current-stubs-system-modules/android_common/system"
if [ ! -d "$CORE_SYS" ]; then
  CORE_SYS=$(find "$I/libcore" -maxdepth 4 -type d -name system 2>/dev/null | head -1)
fi
AIDL_SRCS=$(find "$W/aidl-gen" -name '*.java' | sort)
if [ -n "$AIDL_SRCS" ] && ! "$J" -proc:none -nowarn -encoding UTF-8 -source 21 -target 21 --system "$CORE_SYS" \
  -classpath "$FW_JAR" -d "$W/aidl-out" $AIDL_SRCS >"$W/aidl-javac.log" 2>&1; then
  echo "typecheck: FAILED (compiling generated AIDL stubs):"
  head -n 30 "$W/aidl-javac.log"
  exit 1
fi
echo "AIDL stubs compiled: $(echo "$AIDL_SRCS" | wc -l) files (0 errors)"

check_module() {
  local NAME=$1
  local JARREL=$2
  local FILTER=$3
  local EXTRA_CP=$4
  local JAR="$I/$JARREL"
  local MD="$W/mod-$NAME"
  mkdir -p "$MD/base" "$MD/head" "$MD/probe"
  for set in base head; do
    for f in $(cd "$W/$set" && find . -name '*.java' | sed 's|^\./||' | grep -E "$FILTER" | sort); do
      mkdir -p "$MD/$set/$(dirname "$f")"
      cp "$W/$set/$f" "$MD/$set/$f"
    done
  done
  local NF=$(find "$MD/head" -name '*.java' | wc -l)
  if [ "$NF" -eq 0 ]; then
    echo "[$NAME] skipped (0 files)"
    return 0
  fi
  for f in $(cd "$MD/head" && find . -name '*.java' | sed 's|^\./||' | sort); do
    mkdir -p "$MD/probe/$(dirname "$f")"
    cp "$MD/head/$f" "$MD/probe/$f"
    sed -i '0,/^package .*;/s//&\nclass TripwireTcProbe { int p = tripwire_no_such_symbol; }/' "$MD/probe/$f"
  done
  $N -f "$OUT_REL/combined-$PRODUCT.ninja" -t commands "$JAR" 2>/dev/null | grep -E 'jdk21/linux-x86/bin/javac' | tail -1 > "$MD/cmd.txt"
  local CP=$(python3 -c 'import re,sys; l=open(sys.argv[1]).read(); m=re.search(r"-classpath (\S+)", l); print(m.group(1) if m else "")' "$MD/cmd.txt")
  local SYS=$(python3 -c 'import re,sys; l=open(sys.argv[1]).read(); m=re.search(r"--system (\S+)", l); print(m.group(1) if m else "")' "$MD/cmd.txt")
  [ -n "$CP" ] || { echo "[$NAME] typecheck: FAILED (no classpath from ninja for $JARREL)"; return 1; }
  local SYSOPT=""
  [ -n "$SYS" ] && SYSOPT="--system $SYS"
  local FULLCP="$W/aidl-out${EXTRA_CP:+:$EXTRA_CP}:$CP:$JAR"

  comp() {
    local D=$1
    find "$D" -name '*.java' | sort > "$D/files.txt"
    if [ ! -s "$D/files.txt" ]; then
      : > "$D/errors.txt"
      return 0
    fi
    mkdir -p "$D/out"
    "$J" -proc:none -nowarn -encoding UTF-8 -source 21 -target 21 -Xmaxerrs 3000 -XDshould-stop.ifError=FLOW $SYSOPT \
      -classpath "$FULLCP" -d "$D/out" "@$D/files.txt" > "$D/javac.log" 2>&1
    grep -E '(^|: )error:' "$D/javac.log" | sed -E "s#^[^ ]*/(base|head|probe)/#/#; s/(:[0-9]+)+: error:/: error:/" | sort > "$D/errors.txt" || true
  }

  comp "$MD/base"
  comp "$MD/head"
  comp "$MD/probe"

  local NB=$(wc -l < "$MD/base/errors.txt")
  local NH=$(wc -l < "$MD/head/errors.txt")
  local NEW=$(comm -13 "$MD/base/errors.txt" "$MD/head/errors.txt")
  local PNEW=$(comm -13 "$MD/head/errors.txt" "$MD/probe/errors.txt" | sed -E 's/: error:.*//' | sort -u)
  local PF=$(echo "$PNEW" | grep -c . || true)
  echo "[$NAME] files: $NF; errors base=$NB head=$NH; probe caught in $PF/$NF files"
  if [ -n "$NEW" ]; then
    echo "[$NAME] NEW ERRORS:"
    echo "$NEW" | head -n 40
    return 1
  fi
  if [ "$PF" != "$NF" ]; then
    echo "[$NAME] PROBE MISSED A FILE (caught $PF of $NF)"
    head -n 30 "$MD/probe/javac.log"
    return 1
  fi
  return 0
}

FAIL=0
check_module "services.core" "frameworks/base/services/core/services.core.unboosted/android_common/combined/services.core.unboosted.jar" "^services/core/" "" || FAIL=1

# Emit .class files for the new Tripwire classes (plus updated CompartmentsInternal if patched)
# with 0 errors guaranteed so downstream modules (services.accessibility, services) resolve cleanly.
mkdir -p "$W/tripwire-core-out"
CORE_CP=$(python3 -c 'import re,sys; l=open(sys.argv[1]).read(); m=re.search(r"-classpath (\S+)", l); print(m.group(1) if m else "")' "$W/mod-services.core/cmd.txt")
CORE_SY=$(python3 -c 'import re,sys; l=open(sys.argv[1]).read(); m=re.search(r"--system (\S+)", l); print(m.group(1) if m else "")' "$W/mod-services.core/cmd.txt")
TW_SRCS=$(find "$W/head/services/core/java/com/android/server/tripwire" -name '*.java' | sort)
if [ -f "$W/head/services/core/java/com/android/server/compartments/CompartmentsInternal.java" ]; then
  TW_SRCS="$TW_SRCS $W/head/services/core/java/com/android/server/compartments/CompartmentsInternal.java"
fi
"$J" -proc:none -nowarn -encoding UTF-8 -source 21 -target 21 ${CORE_SY:+--system "$CORE_SY"} \
  -classpath "$W/aidl-out:$CORE_CP:$I/frameworks/base/services/core/services.core.unboosted/android_common/combined/services.core.unboosted.jar" \
  -d "$W/tripwire-core-out" $TW_SRCS >"$W/tw-core.log" 2>&1 || {
  echo "[tripwire.core] compile failed:"
  head -n 30 "$W/tw-core.log"
  FAIL=1
}
echo "[tripwire.core] emitted classes: $(find "$W/tripwire-core-out" -name '*.class' | wc -l)"

check_module "services.accessibility" "frameworks/base/services/accessibility/services.accessibility/android_common/javac/services.accessibility.jar" "^services/accessibility/" "$W/tripwire-core-out" || FAIL=1
check_module "services" "frameworks/base/services/services/android_common/combined/services.jar" "^services/java/" "$W/tripwire-core-out" || FAIL=1

if [ "$FAIL" -ne 0 ]; then
  echo "typecheck: FAILED"
  exit 1
fi
echo "typecheck: OK (core/res aapt2 + AIDL + all 3 modules compiled, probe caught in every file)"
REMOTE
rc=$?
echo "Remote scratch directory kept for manual cleanup: $H:$W"
exit $rc
