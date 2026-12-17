#!/bin/bash
# Host test of the notification-menu routing for app slots (PRF-030): javac and java, no framework.
# Usage: run.sh [directory of the source, default ../src]
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=${1:-$T/../src}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
javac -Xlint:all -d "$OUT" "$SRC"/com/android/systemui/statusbar/phone/*.java "$T"/*.java
java -ea -cp "$OUT" com.android.systemui.statusbar.phone.AppSlotGutsRoutingTest
