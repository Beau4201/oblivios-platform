#!/usr/bin/env bash
# The door lists of the classes that hold more than one gate of the Private Space (ADR-524, list tests).
# Usage: run-doors.sh <frameworks/base>
set -u
here="$(cd "$(dirname "$0")" && pwd)"
tree="${1:?usage: run-doors.sh <frameworks/base>}"
failed=0
doors() { echo "== $2"; python3 "$here/wms_doors.py" "$tree" "$@" || failed=1; }
services=services/core/java/com/android/server
doors $services/wm/WindowManagerService.java wms-doors.tsv
doors $services/am/UserController.java uc-doors.tsv
doors $services/pm/PackageMetrics.java pm-doors.tsv \
    'FrameworkStatsLog\.write\(|SecurityLog\.writeEvent\(|isPrivateProfileUser\('
doors $services/pm/DeletePackageHelper.java dph-doors.tsv 'onUninstallFailed\(|DELETE_KEEP_DATA'
doors services/accessibility/java/com/android/server/accessibility/AbstractAccessibilityServiceConnection.java \
    a11y-doors.tsv 'mClient\b|getClientSafely\(\)'
doors $services/inputmethod/InputMethodManagerService.java imms-doors.tsv \
    '\.startInput\(|bindInput\(|createImeSession\(|equestClientSession|setEnabledSession|tartStylusHandwriting\('
echo "== statistics-doors.tsv"; python3 "$here/statistics_doors.py" "$tree" || failed=1
exit $failed
