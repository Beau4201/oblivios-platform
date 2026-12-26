#!/bin/bash
# The rule of which file is the decoy photo, without Android (javac --release 17, java -ea). The classes that use the rule
# run in real.py, which needs the build output of an emulator tree.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=${1:-$T/../src/com/android/providers/media}
OUT=$(mktemp -d)
trap 'chmod -R u+rwx "$OUT"; rm -rf "$OUT"' EXIT
mkdir "$OUT/file" "$OUT/tmp"
javac --release 17 -Xlint:all -Werror -d "$OUT/file" "$SRC/DecoyFile.java" "$T/DecoyFileTest.java"
java -ea -Djava.io.tmpdir="$OUT/tmp" -cp "$OUT/file" com.android.providers.media.DecoyFileTest
