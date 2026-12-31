#!/bin/bash
# Runs methods of statsd's StatsService, cut out of the source, against stubs: a user build keeps, serves and writes
# nothing (ADR-573), a userdebug build does all of it (StatsdUserBuildTest.cpp).
# Usage: run-statsd-user-build.sh <packages/modules/StatsD> [finding]
#   finding: REB-229, REB-230 or REB-231; without it all of them
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
F=$1/statsd/src/StatsService.cpp
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# method <name>: from the line that defines StatsService::<name> up to the brace that closes it
method() {
    awk -v start="^[A-Za-z].*StatsService::$1[(]" '$0 ~ start { on = 1 } on { print } on && /^}/ { exit }' "$F"
}

{
    echo '#include "StatsdStubs.h"'
    for name in readLogs informOnePackageRemoved informDeviceShutdown statsCompanionServiceDiedImpl Startup \
            Terminate getDataChecked querySql getRegisteredExperimentIds; do
        method "$name"
    done
    echo '#include "StatsdUserBuildTest.cpp"'
} > "$OUT/statsd.cpp"
[ "$(grep -cE '^[A-Za-z].*StatsService::' "$OUT/statsd.cpp")" = 9 ]

g++ -std=c++20 -pthread -I "$T" -o "$OUT/statsd" "$OUT/statsd.cpp"
"$OUT/statsd" "${2:-}"
