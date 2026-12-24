#!/bin/bash
# Host test of where the decoy photo is: javac (--release 17) and java -ea, no framework.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
javac --release 17 -Xlint:all -Werror -d "$OUT" \
  "$T"/../src/com/android/providers/media/*.java \
  "$T"/*.java
java -ea -cp "$OUT" com.android.providers.media.DecoyFileTest
