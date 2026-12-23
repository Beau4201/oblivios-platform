#!/bin/bash
# Host tests of the sub-page routing for app slots (PRF-030) and of the profile page's list of slot neighbours
# (ADR-507): javac and java, no framework.
# Usage: run.sh [directory of the source, default ../src]
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=${1:-$T/../src}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
javac -Xlint:all -d "$OUT" "$SRC"/com/android/settings/core/*.java "$SRC"/com/android/settings/appprofiles/*.java "$T"/*.java
java -ea -cp "$OUT" com.android.settings.core.AppSlotPageRoutingTest
java -ea -cp "$OUT" com.android.settings.appprofiles.ProfilePageModelTest
