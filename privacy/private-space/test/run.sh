#!/bin/bash
# Host contract tests for Private Space Slice 1 (Area A: PS-01, PS-02, PS-12).
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
OUT=$(mktemp -d /tmp/ps-area-a-test.XXXXXX)
trap 'rm -rf "$OUT"' EXIT
javac --release 17 -Xlint:all -Werror -d "$OUT" "$T/PrivateSpaceAreaATest.java"
java -ea -cp "$OUT" PrivateSpaceAreaATest
