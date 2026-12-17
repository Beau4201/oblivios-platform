#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
# Type-check the hooked files of a data provider on the build server, against the framework, the built jar of that
# provider and the decoy library sources, with a planted error as the failing control. Writes only a scratch directory
# there and reads the tree.
# Usage:
#   TRIPWIRE_BUILD_SSH=<ssh-host> AOSP_TREE=<remote-tree> DECOY_JAR=<decoy-content-core jar> \
#     [TC_EXTRA_JARS='<jar under soong/.intermediates> ...'] \
#     typecheck-provider-remote.sh <patched checkout> <module dir under soong/.intermediates> <java file>...
# Example module dir: packages/providers/ContactsProvider/ContactsProvider
set -euo pipefail
H=${TRIPWIRE_BUILD_SSH:?set TRIPWIRE_BUILD_SSH}
TREE=${AOSP_TREE:?set AOSP_TREE}
JAR=${DECOY_JAR:?set DECOY_JAR}
OUT_REL=${AOSP_OUT_REL:-out-lynx}
CHECKOUT=$(cd "$1" && pwd)
MODULE=$2
shift 2
ROOT=$(cd "$(dirname "$0")/.." && pwd)
W=$(ssh "$H" 'mktemp -d /tmp/tripwire-pc.XXXXXX')
ssh "$H" "mkdir -p $W/provider"
tar -cf - -C "$CHECKOUT" "$@" | ssh "$H" "tar -C $W/provider -xf -"
tar -cf - -C "$ROOT/decoy-provider" src -C "$ROOT/../exit/app" src/com/android/internal/tripwire | ssh "$H" "tar -C $W -xf -"
ssh "$H" "cat > $W/decoy.jar" < "$JAR"
set +e
ssh "$H" "bash -s $W $TREE $OUT_REL $MODULE '${TC_EXTRA_JARS:-}'" <<'REMOTE'
set -u
W=$1
TREE=$2
OUT_REL=$3
MODULE=$4
EXTRA=${5:-}
cd "$TREE" || exit 1
JAVAC=$TREE/prebuilts/jdk/jdk21/linux-x86/bin/javac
I=$TREE/$OUT_REL/soong/.intermediates
CP=$W/decoy.jar
for jar in frameworks/base/framework-minus-apex/android_common/combined/framework.jar \
        frameworks/base/ext/android_common/combined/ext.jar "$MODULE/android_common/combined/${MODULE##*/}.jar" \
        packages/modules/Telephony/telecom/framework/framework-telecom.impl/android_common/combined/framework-telecom.jar; do
    [ -f "$I/$jar" ] || { echo "typecheck: FAILED (no $jar)"; exit 1; }
    CP=$CP:$I/$jar
done
# libraries of the provider that its combined jar leaves out (TC_EXTRA_JARS: jars under soong/.intermediates, space separated)
for jar in $EXTRA; do
    [ -f "$I/$jar" ] || { echo "typecheck: FAILED (no $jar)"; exit 1; }
    CP=$CP:$I/$jar
done

mkdir -p "$W/gen"
for f in "$W"/src/com/android/internal/tripwire/*.aidl; do
    own=(-I"$W/src")
    intree="frameworks/base/core/java/com/android/internal/tripwire/${f##*/}"
    if cmp -s "$f" "$intree"; then own=(); f=$intree; fi
    "$TREE/$OUT_REL/host/linux-x86/bin/aidl" --lang=java "${own[@]}" -Iframeworks/base/core/java -o "$W/gen" "$f" \
        || { echo "typecheck: FAILED (aidl on ${f##*/})"; exit 1; }
done
# framework.jar leaves out the mainline modules: their API stubs come last, so that the real classes win
CP=$CP:$TREE/prebuilts/sdk/current/public/android.jar
# the core system modules own the package android.annotation and have no SuppressLint, so it is patched into them
unzip -q -o "$TREE/prebuilts/sdk/current/public/android.jar" 'android/annotation/SuppressLint.class' -d "$W/annotations"
compile() {  # $1 = provider sources, $2 = output directory
    "$JAVAC" -proc:none -nowarn -encoding UTF-8 -source 21 -target 21 -XDstringConcat=inline -implicit:none \
        --system "$I/libcore/core-all-system-modules/android_common/system" \
        --patch-module "java.base=$W/annotations" \
        -cp "$CP" -d "$2" $(find "$1" "$W/src/org" "$W/gen" -name '*.java')
}
compile "$W/provider" "$W/out" >"$W/tc.log" 2>&1 || { echo "typecheck: FAILED"; head -30 "$W/tc.log"; exit 1; }
cp -r "$W/provider" "$W/probe"
first=$(find "$W/probe" -name '*.java' | sort | head -1)
sed -i '0,/{[[:space:]]*$/s//&\n    int probe = tripwire_no_such_symbol;/' "$first"
if compile "$W/probe" "$W/probe-out" >"$W/probe.log" 2>&1; then
    echo "typecheck: FAILED (the planted error was not caught)"
    exit 1
fi
grep -q tripwire_no_such_symbol "$W/probe.log" || { echo "typecheck: FAILED (the control failed for another reason)"; head -5 "$W/probe.log"; exit 1; }
echo "typecheck: OK ($(find "$W/provider" -name '*.java' | wc -l) provider files, planted error caught)"
REMOTE
status=$?
echo "Remote scratch directory kept for manual cleanup: $H:$W"
exit $status
