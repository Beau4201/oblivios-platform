#!/bin/bash
# Host test of the Tripwire pure core: javac (--release 17) and java -ea, no framework.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
javac --release 17 -Xlint:all -Werror -d "$OUT" \
  "$T"/../src/com/android/server/tripwire/*.java \
  "$T"/*.java
java -ea -cp "$OUT" com.android.server.tripwire.TripwireCoreTest
