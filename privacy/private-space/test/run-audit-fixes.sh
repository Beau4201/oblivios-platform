#!/bin/bash
# Wiring and mutation check for patches 0023..0037 and packages-modules-DnsResolver/0002
# (PS-REV-25..36, PS-REV-38, PS-REV-39, PS-REV-40 and PS-25).
# usage: run-audit-fixes.sh <frameworks/base dir before 0015> <DnsResolver dir at bd3f795>
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
FWB=${1:?usage: run-audit-fixes.sh <frameworks/base dir> <DnsResolver dir>}
DNS=${2:?usage: run-audit-fixes.sh <frameworks/base dir> <DnsResolver dir>}

UMI=services/core/java/com/android/server/pm/UserManagerInternal.java
UMS=services/core/java/com/android/server/pm/UserManagerService.java
PM=services/core/java/com/android/server/pm/PackageMetrics.java
UJL=services/tests/servicestests/src/com/android/server/pm/UserJourneyLoggerTest.java
RUQ=services/core/java/com/android/server/am/RealUserQuiescer.java
DPH=services/core/java/com/android/server/locksettings/DecoyProfileHelper.java
TW=services/core/java/com/android/server/tripwire/TripwireService.java
WMI=services/core/java/com/android/server/wm/WindowManagerInternal.java
WMS=services/core/java/com/android/server/wm/WindowManagerService.java
WS=services/core/java/com/android/server/wm/WindowState.java
AWM=services/accessibility/java/com/android/server/accessibility/AccessibilityWindowManager.java
AASC=services/accessibility/java/com/android/server/accessibility/AbstractAccessibilityServiceConnection.java
AMS=services/accessibility/java/com/android/server/accessibility/AccessibilityManagerService.java
NMS=services/core/java/com/android/server/notification/NotificationManagerService.java
EXT=core/java/android/ext/settings/ExtSettings.java
UC=services/core/java/com/android/server/am/UserController.java
CACHE=res_cache.cpp
DNSSVC=DnsResolverService.cpp
DNSTEST=tests/resolv_cache_unit_test.cpp

OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
for f in "$UMI" "$UMS" "$PM" "$UJL" "$RUQ" "$DPH" "$TW" "$WMI" "$WMS" "$WS" "$AWM" "$AASC" "$AMS" "$NMS" "$EXT" "$UC" \
         services/core/java/com/android/server/am/ActivityManagerService.java \
         core/java/android/provider/Settings.java \
         core/java/android/view/View.java \
         core/java/android/view/ViewGroup.java \
         core/java/android/view/AccessibilityInteractionController.java \
         packages/SystemUI/src/com/android/systemui/statusbar/StatusBarIconView.java \
         packages/SystemUI/src/com/android/systemui/statusbar/notification/collection/inflation/NotificationRowBinderImpl.java \
         packages/SystemUI/src/com/android/systemui/toast/ToastUI.java \
         core/java/android/widget/ToastPresenter.java \
         services/accessibility/java/com/android/server/accessibility/AccessibilityInputFilter.java \
         services/accessibility/java/com/android/server/accessibility/AccessibilitySecurityPolicy.java \
         services/accessibility/java/com/android/server/accessibility/AccessibilityServiceConnection.java \
         services/accessibility/java/com/android/server/accessibility/KeyEventDispatcher.java \
         services/accessibility/java/com/android/server/accessibility/MotionEventInjector.java \
         services/accessibility/java/com/android/server/accessibility/PrivateSpaceA11yGate.java \
         services/core/java/com/android/server/inputmethod/InputMethodManagerService.java \
         services/core/java/com/android/server/wm/DragState.java; do
  mkdir -p "$OUT/fwb/$(dirname "$f")"
  cp "$FWB/$f" "$OUT/fwb/$f"
done
for f in "$CACHE" "$DNSSVC" "$DNSTEST" res_send.cpp resolv_cache.h; do
  mkdir -p "$OUT/dns/$(dirname "$f")"
  cp "$DNS/$f" "$OUT/dns/$f"
done

if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/fwb" && git apply "$T"/../patches/frameworks-base/001[5-9]-*.patch "$T"/../patches/frameworks-base/002[0-9]-*.patch "$T"/../patches/frameworks-base/003[0-7]-*.patch)
  (cd "$OUT/dns" && git apply "$T"/../patches/packages-modules-DnsResolver/0001-*.patch "$T"/../patches/packages-modules-DnsResolver/0002-*.patch)
fi
cp -r "$OUT/fwb" "$OUT/fwb_patched"
cp -r "$OUT/dns" "$OUT/dns_patched"

case "${MUTANT:-}" in
  "") ;;
  1) perl -0777 -i -pe 's/(private void logQuietModeEnabled\(.*?)if \(userData\.info\.isPrivateProfile\(\)\)/$1if (false)/s' "$OUT/fwb/$UMS" ;; # logQuietModeEnabled not suppressed
  2) sed -i 's/!isPrivateProfileUser(umi, u)/true/' "$OUT/fwb/$PM" ;; # PackageMetrics private space not filtered
  3) perl -0777 -i -pe 's/(private void setQuietModeEnabled\(.*?)if \(profile\.isPrivateProfile\(\)\) \{/$1if (false) {/s' "$OUT/fwb/$UMS" ;; # writeUserLP still writes on quiet mode
  4) sed -i 's/flags |= UserInfo.FLAG_QUIET_MODE;/flags |= 0;/' "$OUT/fwb/$UMS" ;; # boot FLAG_QUIET_MODE init removed
  5) sed -i 's/|| info.isPrivateProfile()//' "$OUT/fwb/$RUQ" ;; # RealUserQuiescer misses Private Space
  6) sed -i '/umi.lockPrivateSpaceOnDuressAsync(realUserId);/d' "$OUT/fwb/$DPH" ;; # DecoyProfileHelper skips async lock
  7) sed -i 's/alwaysLockImmediately \*\/ true/alwaysLockImmediately *\/ false/' "$OUT/fwb/$UMS" ;; # Duress lock not immediate
  8) sed -i 's/return isDecoyUser(userId) || isPrivateProfileUser(userId);/return isDecoyUser(userId);/' "$OUT/fwb/$TW" ;; # Tripwire tracks Private Space
  9) sed -i 's/"org.oblivios.exit".equals(w.getOwningPackage())/false/' "$OUT/fwb/$WMS" ;; # SpaceActivity omitted from isWindowOfUsers
  10) sed -i 's/mWindowManagerInternal.isWindowOfUsers(window.token, blocked)/false/' "$OUT/fwb/$AWM" ;; # AWM does not call WM ownership helper
  11) sed -i 's/user != null ? user.getIdentifier() : UserHandle.getCallingUserId()/UserHandle.getCallingUserId()/' "$OUT/fwb/$NMS" ;; # NMS checks calling user instead of target
  12) sed -i '/flushPrivateSpaceDnsCache(userId);/d' "$OUT/fwb/$UMS" ;; # UMS does not flush DNS cache
  13) sed -i 's/resolv_flush_cache_for_user(userId)/0/' "$OUT/dns/$DNSSVC" ;; # DnsResolverService ignores user flush sentinel
  14) sed -i 's/_cache_remove_oldest_for_user(cache, userId)/_cache_remove_oldest(cache)/' "$OUT/dns/$CACHE" ;; # DNS LRU not per-user
  15) sed -i 's/shouldHideOverlayForPrivateSpaceLocked(win)/false/' "$OUT/fwb/$WMS" ;; # PS-25 SAW overlay hiding disabled
  16) sed -i 's/mIsForceHiddenA11yOverlayForPrivateSpace/false/' "$OUT/fwb/$WS" ;; # PS-25 TYPE_ACCESSIBILITY_OVERLAY hiding disabled
  17) sed -i 's/if (mSystemSupport.isClosedPrivateSpaceVisible()) {/if (false) {/' "$OUT/fwb/$AASC" ;; # PS-25 attachAccessibilityOverlayToDisplay not gated
  18) sed -i 's/t.setVisibility(layer, visible);/t.setVisibility(layer, true);/' "$OUT/fwb/$AMS" ;; # PS-25 service overlay SurfaceControl container never hidden
  19) perl -0777 -i -pe 's/(private int resolveDecoyMode\(.*?)if \(isDecoyUser\(userId\)/$1if (isExcludedUser(userId)/s' "$OUT/fwb/$TW" ;; # PS-REV-38 no decoy mode in a space
  20) perl -0777 -i -pe 's/(private long resolveDecoySeed\(.*?)if \(isDecoyUser\(userId\)/$1if (isExcludedUser(userId)/s' "$OUT/fwb/$TW" ;; # PS-REV-38 no decoy seed in a space
  21) sed -i 's/allowMode, visibleGroup, callingPid/allowMode, isSameProfileGroup, callingPid/' "$OUT/fwb/$UC" ;; # PS-REV-39 cross profile permission reaches a space
  22) sed -i 's/ALLOW_NON_FULL_IN_PROFILE \&\& visibleGroup/ALLOW_NON_FULL_IN_PROFILE \&\& isSameProfileGroup/' "$OUT/fwb/$UC" ;; # PS-REV-39 refusal names a space
  23) sed -i 's/if (visibleGroup \&\& allowMode == ALLOW_PROFILES_OR_NON_FULL)/if (isSameProfileGroup \&\& allowMode == ALLOW_PROFILES_OR_NON_FULL)/' "$OUT/fwb/$UC" ;; # PS-REV-39 second permission names a space
  24) sed -i 's/isSameProfileGroup \&\& !isHiddenProfile(targetUserId);/isSameProfileGroup;/' "$OUT/fwb/$UC" ;; # PS-REV-39 hidden profile not tested
  25) sed -i 's/UserHandle.getUserHandleForUid(uid), group,/UserHandle.of(UserHandle.getCallingUserId()), group,/' "$OUT/fwb/$NMS" ;; # PS-REV-33 group sent under the caller's user
  26) perl -0777 -i -pe 's/(from accessibility\.\n     \*\n     \* )\@hide/$1/' "$OUT/fwb/core/java/android/view/View.java" ;; # PS-REV-40 the check is public API
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && diff -rq "$OUT/fwb_patched" "$OUT/fwb" >/dev/null && diff -rq "$OUT/dns_patched" "$OUT/dns" >/dev/null; then
  echo "mutant changed nothing" >&2; exit 2
fi

fail() { echo "FAIL: $1" >&2; exit 1; }
has() {
  perl -0e 'my ($f,$h,$n,$i)=@ARGV; $i//=4; local $/; open F,$f or die; $_=<F>; $h=qr/$h/; $n=qr/$n/; my $e="\n"." " x $i."}\n"; exit(!(/$h(.*?)\Q$e\E/s && $1 =~ $n))' "$1" "$2" "$3" "${4:-4}"
}

has "$OUT/fwb/$UMS" 'private void logQuietModeEnabled\(' 'if \(userData\.info\.isPrivateProfile\(\)\) \{\s+return;\s+\}' \
  || fail "PS-REV-26: logQuietModeEnabled does not suppress Private Space"
grep -q 'withoutPrivateProfileUsers' "$OUT/fwb/$PM" && grep -q '!isPrivateProfileUser(umi, u)' "$OUT/fwb/$PM" \
  || fail "PS-REV-26: PackageMetrics does not filter Private Space"
has "$OUT/fwb/$UMS" 'private void setQuietModeEnabled\(@UserIdInt int userId, boolean enableQuietMode,\s+IntentSender target, @Nullable String callingPackage,\s+QuietModeEnabledParams quietModeEnabledParams\)' 'if \(profile\.isPrivateProfile\(\)\) \{(?s:.*?)invalidateCacheOnUserDataChanged' \
  || fail "PS-REV-27: setQuietModeEnabled still writes users/<id>.xml for Private Space"
grep -q 'flags |= UserInfo.FLAG_QUIET_MODE;' "$OUT/fwb/$UMS" \
  || fail "PS-REV-27: readUserLP does not initialize Private Space locked on boot"
grep -q 'verifyNoJourneyAtom()' "$OUT/fwb/$UJL" \
  || fail "PS-REV-28: UserJourneyLoggerTest not updated for suppressed Private Space journeys"
grep -q 'info.isPrivateProfile()' "$OUT/fwb/$RUQ" \
  || fail "PS-REV-29: RealUserQuiescer does not include Private Space"
grep -q 'umi.lockPrivateSpaceOnDuressAsync(realUserId);' "$OUT/fwb/$DPH" \
  || fail "PS-REV-29: DecoyProfileHelper does not lock Private Space asynchronously on Duress"
has "$OUT/fwb/$UMS" 'public void lockPrivateSpaceOnDuressAsync\(' 'alwaysLockImmediately \*/ true' 8 \
  || fail "PS-REV-29: lockPrivateSpaceOnDuressAsync does not pass alwaysLockImmediately=true"
grep -q 'return isDecoyUser(userId) || isPrivateProfileUser(userId);' "$OUT/fwb/$TW" \
  || fail "PS-REV-30: TripwireService does not exclude Private Space"
has "$OUT/fwb/$TW" 'private int resolveDecoyMode\(int uid, int surface\)' 'if \(isDecoyUser\(userId\) \|\|' \
  || fail "PS-REV-38: no Tripwire decoy mode for a Private Space app"
has "$OUT/fwb/$TW" 'private long resolveDecoySeed\(int uid\)' 'if \(isDecoyUser\(userId\) \|\|' \
  || fail "PS-REV-38: no Tripwire decoy seed for a Private Space app"
has "$OUT/fwb/$WMS" 'private boolean isWindowOfUsers\(WindowState w, int\[\] userIds\)' '"org\.oblivios\.exit"\.equals\(w\.getOwningPackage\(\)\)' 8 \
  || fail "PS-REV-25: WindowManagerService.isWindowOfUsers misses SpaceActivity"
grep -q 'mWindowManagerInternal.isWindowOfUsers(window.token, blocked)' "$OUT/fwb/$AWM" \
  || fail "PS-REV-32: AccessibilityWindowManager does not use WindowManagerInternal.isWindowOfUsers"
grep -q 'user != null ? user.getIdentifier() : UserHandle.getCallingUserId()' "$OUT/fwb/$NMS" \
  || fail "PS-REV-33: NotificationManagerService channel callbacks do not gate on target user"
grep -q 'defaulting private-profile check to false' "$OUT/fwb/$EXT" \
  || fail "PS-REV-34: ExtSettings log message still stale"
grep -q 'flushPrivateSpaceDnsCache(userId);' "$OUT/fwb/$UMS" \
  || fail "PS-REV-35: UserManagerService does not flush Private Space DNS cache"
grep -q 'resolv_flush_cache_for_user(userId)' "$OUT/dns/$DNSSVC" \
  || fail "PS-REV-35: DnsResolverService does not handle user-flush sentinel"
grep -q '_cache_remove_oldest_for_user(cache, userId)' "$OUT/dns/$CACHE" \
  || fail "PS-REV-35: res_cache.cpp does not isolate LRU eviction per user"
grep -q 'shouldHideOverlayForPrivateSpaceLocked(win)' "$OUT/fwb/$WMS" \
  || fail "PS-25: WindowManagerService.shouldHideNonSystemOverlayWindow misses Private Space"
has "$OUT/fwb/$WS" 'void setForceHideAccessibilityOverlayForPrivateSpace\(' 'mIsForceHiddenA11yOverlayForPrivateSpace = forceHide;' \
  || fail "PS-25: WindowState.setForceHideAccessibilityOverlayForPrivateSpace missing"
has "$OUT/fwb/$AASC" 'public void attachAccessibilityOverlayToDisplay\(' 'if \(mSystemSupport\.isClosedPrivateSpaceVisible\(\)\) \{' \
  || fail "PS-25: AbstractAccessibilityServiceConnection.attachAccessibilityOverlayToDisplay not gated"
has "$OUT/fwb/$AMS" 'private void updatePrivateSpaceOverlayVisibility\(' 't\.setVisibility\(layer, visible\);' \
  || fail "PS-25: AccessibilityManagerService does not hide service overlay container"

grep -q 'isSameProfileGroup && !isHiddenProfile(targetUserId);' "$OUT/fwb/$UC" \
  || fail "PS-REV-39: handleIncomingUser does not test for a hidden profile"
grep -q 'allowMode, visibleGroup, callingPid' "$OUT/fwb/$UC" \
  || fail "PS-REV-39: the cross profile permission reaches a Private Space"
grep -q 'ALLOW_NON_FULL_IN_PROFILE && visibleGroup' "$OUT/fwb/$UC" \
  && grep -q 'if (visibleGroup && allowMode == ALLOW_PROFILES_OR_NON_FULL)' "$OUT/fwb/$UC" \
  || fail "PS-REV-39: the refusal names a Private Space"

grep -q 'UserHandle.getUserHandleForUid(uid), group,' "$OUT/fwb/$NMS" \
  || fail "PS-REV-33: a changed channel group is sent under the caller's user"

grep -B2 'public boolean isWithheldFromAccessibilityTree()' "$OUT/fwb/core/java/android/view/View.java" | grep -qE '^ +\* @hide$' \
  || fail "PS-REV-40: isWithheldFromAccessibilityTree is public API"

echo "audit fixes wiring check: OK (28 points)"
