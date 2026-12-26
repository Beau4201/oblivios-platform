#!/bin/bash
# Runs the real uninstall screen of PackageInstaller on the host, on a phone that the test makes up (Robolectric).
# Usage: run.sh <frameworks/base with the patches> [name of the tests, a regular expression]
# It needs the build output of an emulator tree: AOSP_TREE, by default ~/aosp/platform-primary.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=$(cd "$1" && pwd)
TREE=${AOSP_TREE:-$HOME/aosp/platform-primary}
I=$TREE/out-emulator/soong/.intermediates
M=$I/frameworks/base/packages/PackageInstaller/PackageInstaller/android_common
ANDROID=$I/external/robolectric/robolectric-host-android_all/linux_glibc_common/combined/robolectric-host-android_all.jar
ROBOLECTRIC=$I/external/robolectric/Robolectric_all/linux_glibc_common/combined/Robolectric_all.jar
for f in "$M/withres/PackageInstaller.jar" "$M/R.txt" "$ANDROID" "$ROBOLECTRIC"; do
    [ -e "$f" ] || { echo "no build output at $f"; exit 2; }
done
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/r" "$OUT/sdk" "$OUT/config/com/android/tools"

# The resource ids of the build, and ids of our own for the texts that a patch adds.
STRINGS=$SRC/packages/PackageInstaller/res/values/strings_app_profiles.xml
python3 - "$M/R.txt" "$STRINGS" > "$OUT/r/R.java" <<'EOF'
import collections, pathlib, re, sys
ids = collections.defaultdict(dict)
for line in pathlib.Path(sys.argv[1]).read_text().splitlines():
    kind, group, name, value = line.split(" ", 3)
    if kind == "int" and group != "styleable":
        ids[group][name] = value
strings = pathlib.Path(sys.argv[2])
for i, name in enumerate(re.findall(r'<string name="(\w+)"', strings.read_text()) if strings.exists() else []):
    ids["string"].setdefault(name, hex(0x7e000001 + i))
print("package com.android.packageinstaller; public final class R {")
for group, names in ids.items():
    print(f"public static final class {group} {{", *(f"public static int {n}={v};" for n, v in names.items()), "}")
print("}")
EOF
javac -nowarn -d "$OUT/r" "$OUT/r/R.java"

cat > "$OUT/config/com/android/tools/test_config.properties" <<EOF
android_resource_apk=$M/package-res.apk
android_merged_manifest=$M/manifest_fixer/AndroidManifest.xml
android_custom_package=com.android.packageinstaller
EOF
ln -s "$ANDROID" "$OUT/sdk/android-all-current-robolectric-r0.jar"

MODEL=$SRC/packages/PackageInstaller/src/com/android/packageinstaller/v2/model
SOURCES=("$T/UninstallScreenTwinTest.kt")
for f in UninstallRepository UninstallStages; do [ -e "$MODEL/$f.kt" ] && SOURCES+=("$MODEL/$f.kt"); done
CP=$OUT/r:$ROBOLECTRIC:$M/withres/PackageInstaller.jar:$ANDROID
"$TREE/external/kotlinc/bin/kotlinc" -J-Xmx2g -nowarn -jvm-target 21 -no-stdlib -no-reflect \
    -Xfriend-paths="$M/withres/PackageInstaller.jar" -classpath "$CP" -d "$OUT/classes" "${SOURCES[@]}" > "$OUT/kotlinc.log" 2>&1 \
    || { grep -A2 'error:' "$OUT/kotlinc.log" | head -40; echo "UninstallScreenTwinTest: does not compile"; exit 1; }

opens=()
for p in java.lang java.util java.io java.net java.security java.text jdk.internal.access java.nio sun.nio.ch; do
    opens+=("--add-opens=java.base/$p=ALL-UNNAMED")
done
cd "$OUT"
code=0
java -Xmx2g "${opens[@]}" -Djava.io.tmpdir="$OUT" -Dstrings="$STRINGS" -Drobolectric.offline=true \
    -Drobolectric.dependency.dir="$OUT/sdk" -cp "$OUT/config:$OUT/classes:$CP" \
    com.android.packageinstaller.v2.model.UninstallScreenTwinTestKt "${2:-.*}" > "$OUT/out.txt" 2> "$OUT/err.txt" || code=$?
grep -E '^(FAILED|    at |UninstallScreenTwinTest)' "$OUT/out.txt" || tail -15 "$OUT/err.txt"
exit $code
