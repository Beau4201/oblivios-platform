#!/bin/bash
# Host tests of the decoy photo, no framework. DecoyFileTest: where the photo is (javac --release 17, java -ea).
# TripwireBaitTest: the class of MediaProvider itself on the disk of the host, with the Android classes of stubs.txt.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=$T/../src/com/android/providers/media
OUT=$(mktemp -d)
trap 'chmod -R u+rwx "$OUT"; rm -rf "$OUT"' EXIT
mkdir "$OUT/file" "$OUT/bait" "$OUT/stubs" "$OUT/tmp"

javac --release 17 -Xlint:all -Werror -d "$OUT/file" "$SRC/DecoyFile.java" "$T/DecoyFileTest.java"
java -ea -Djava.io.tmpdir="$OUT/tmp" -cp "$OUT/file" com.android.providers.media.DecoyFileTest

awk -v out="$OUT/stubs" '/^\/\/\/\/ / {
    file = out "/" $2; dir = file; sub(/\/[^\/]*$/, "", dir); system("mkdir -p \"" dir "\""); next
} file { print > file }' "$T/stubs.txt"
javac --release 17 -nowarn -d "$OUT/bait" -sourcepath "$OUT/stubs" \
  "$SRC/DecoyFile.java" "$SRC/TripwireBait.java" "$T/TripwireBaitTest.java"
java -ea -Djava.io.tmpdir="$OUT/tmp" -cp "$OUT/bait" com.android.providers.media.TripwireBaitTest
