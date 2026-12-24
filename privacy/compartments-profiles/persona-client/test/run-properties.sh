#!/bin/bash
# Host test of the typed property reads under a persona (CMP-AUD-09): SystemProperties and PersonaProcess of the tree that
# holds the patch, stand-ins for the annotations. Usage: run-properties.sh <SystemProperties.java> <PersonaProcess.java>
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
javac -d "$OUT" "${1:?SystemProperties.java}" "${2:?PersonaProcess.java}" "$T"/SystemPropertiesPersonaTest.java \
    $(find "$T"/stubs -name '*.java')
java -cp "$OUT" android.os.SystemPropertiesPersonaTest
