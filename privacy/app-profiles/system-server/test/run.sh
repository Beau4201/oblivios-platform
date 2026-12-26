#!/bin/bash
# Host test of the App Profiles pure core: javac and java, no framework. Usage: run.sh
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
javac -Xlint:all -d "$OUT" "$T"/../src/com/android/server/appprofiles/*.java "$T"/*.java "$T"/../../../../test-support/StateWalk.java
java -ea -cp "$OUT" com.android.server.appprofiles.AppProfilesStoreTest
java -ea -cp "$OUT" com.android.server.appprofiles.AppProfilesControllerTest
java -ea -cp "$OUT" com.android.server.appprofiles.AppProfilesControllerWalk
