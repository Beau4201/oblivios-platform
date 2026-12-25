#!/bin/bash
# Test of StateWalk, the random walk that host tests of a package use (ADR-524).
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
javac --release 17 -Xlint:all -Werror -d "$OUT" "$T/StateWalk.java" "$T/StateWalkTest.java"
java -ea -cp "$OUT" org.oblivios.test.StateWalkTest
