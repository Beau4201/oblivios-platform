#!/bin/bash
# Wiring check of the fixes of the Private Space audit of 2026-12-20 (patches 0040 to 0056): it applies the one patch
# of the finding to the files it touches and asserts, per method, that the fix is in the right place. It reads text; it
# does not run the services (the type-check and the emulator rows do that).
# usage: PS_REV=<44|45|46|47|62|48|49|50|51|52|53|63|65|61|54|55|58> run-audit-2-wiring.sh <frameworks/base directory without these patches>
# PS_REV 44: PS-25 overlay of a service with a null callback        (0040, AccessibilityManagerService)
# PS_REV 45: PS-18 oracle and INTERACT_ACROSS_PROFILES               (0041, ComputerEngine)
# PS_REV 46: PS-22 focus search hands out a withheld view            (0042, AccessibilityInteractionController)
# PS_REV 47: PS-16 owner of a window by the window manager's test    (0043, AccessibilityWindowManager, AccessibilitySecurityPolicy)
# PS_REV 62: PS-16 overlays of a window of a closed space stay       (0044, AccessibilityWindowManager, AccessibilityManagerService, AbstractAccessibilityServiceConnection)
# PS_REV 48: listener cancel-all gated on Private Space visibility   (0045, NotificationManagerService, SnoozeHelper)
# PS_REV 49: per-thread StrictMode CE-while-locked suppression       (0046, StrictMode)
# PS_REV 50: flush Private Space DNS cache on onUserStopped          (0047, UserManagerService)
# PS_REV 51: evict delayed-locked Private Space on Duress PIN        (0048, UserManagerService, UserController, UserState)
# PS_REV 52: suppress Private Space install metrics & security log   (0049, PackageMetrics, PackageInstallerSession)
# PS_REV 53: isolate hidden profiles in CrossProfileAppsServiceImpl  (0050, CrossProfileAppsServiceImpl)
# PS_REV 63: gate StorageManagerService.isCeStorageUnlocked          (0051, StorageManagerService)
# PS_REV 65: gate AccessibilityManagerService.getWindowTransformationSpec (0052, AccessibilityManagerService)
# PS_REV 61: hide Private Space before PM permission checks          (0053, ComputerEngine, PackageManagerService, ResolveIntentHelper)
# PS_REV 54: remove sync IPC under core locks and on hot paths       (0054, DragDropController, DragState, WM, IMMS, ASP, AMS, PrivateSpaceA11y)
# PS_REV 55: null IME client and fail-closed PrivateSpaceA11y       (0055, the files of 0054)
# PS_REV 58: recycle queued motion events on a cancelled gesture     (0056, MotionEventInjector)
# With PATCH=none the patch is not applied (the check then fails: that is the control; a missing patch file is the same).
# With MUTANT=<n> the patched files are changed by one deliberate defect (see the case below); the check must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=${1:?usage: PS_REV=<44|45|46|47|62|48|49|50|51|52|53|63|65|61|54|55|58> run-audit-2-wiring.sh <frameworks/base directory without these patches>}
A=services/accessibility/java/com/android/server/accessibility
case "${PS_REV:?set PS_REV to 44, 45, 46, 47, 62, 48..55, 58, 61, 63 or 65}" in
  44) NUM=0040; FILES="$A/AccessibilityManagerService.java" ;;
  45) NUM=0041; FILES="services/core/java/com/android/server/pm/ComputerEngine.java" ;;
  46) NUM=0042; FILES="core/java/android/view/AccessibilityInteractionController.java" ;;
  47) NUM=0043; FILES="$A/AccessibilityWindowManager.java $A/AccessibilitySecurityPolicy.java" ;;
  # 0044 is written on 0040 and 0043: their patches are applied first, whatever PATCH says
  62) NUM=0044; PRE="0040 0043"; FILES="$A/AccessibilityManagerService.java $A/AccessibilityWindowManager.java $A/AccessibilitySecurityPolicy.java $A/AbstractAccessibilityServiceConnection.java" ;;
  48) NUM=0045; FILES="services/core/java/com/android/server/notification/NotificationManagerService.java services/core/java/com/android/server/notification/SnoozeHelper.java" ;;
  49) NUM=0046; FILES="core/java/android/os/StrictMode.java" ;;
  50) NUM=0047; FILES="services/core/java/com/android/server/pm/UserManagerService.java" ;;
  51) NUM=0048; PRE="0047"; FILES="services/core/java/com/android/server/pm/UserManagerService.java services/core/java/com/android/server/am/UserController.java services/core/java/com/android/server/am/UserState.java" ;;
  52) NUM=0049; FILES="services/core/java/com/android/server/pm/PackageMetrics.java services/core/java/com/android/server/pm/PackageInstallerSession.java" ;;
  53) NUM=0050; FILES="services/core/java/com/android/server/pm/CrossProfileAppsServiceImpl.java" ;;
  63) NUM=0051; FILES="services/core/java/com/android/server/StorageManagerService.java" ;;
  65) NUM=0052; PRE="0040 0043 0044"; FILES="$A/AccessibilityManagerService.java $A/AccessibilityWindowManager.java $A/AccessibilitySecurityPolicy.java $A/AbstractAccessibilityServiceConnection.java" ;;
  61) NUM=0053; PRE="0041"; FILES="services/core/java/com/android/server/pm/ComputerEngine.java services/core/java/com/android/server/pm/PackageManagerService.java services/core/java/com/android/server/pm/ResolveIntentHelper.java" ;;
  54) NUM=0054; PRE="0040 0043 0044 0052"; FILES="services/core/java/com/android/server/wm/DragDropController.java services/core/java/com/android/server/wm/DragState.java services/core/java/com/android/server/wm/WindowManagerInternal.java services/core/java/com/android/server/wm/WindowManagerService.java services/core/java/com/android/server/inputmethod/InputMethodManagerService.java $A/AccessibilitySecurityPolicy.java $A/AccessibilityManagerService.java $A/AccessibilityWindowManager.java $A/AbstractAccessibilityServiceConnection.java packages/SystemUI/src/com/android/systemui/statusbar/notification/PrivateSpaceA11y.java" ;;
  55) NUM=0055; PRE="0040 0043 0044 0052 0054"; FILES="services/core/java/com/android/server/wm/DragDropController.java services/core/java/com/android/server/wm/DragState.java services/core/java/com/android/server/wm/WindowManagerInternal.java services/core/java/com/android/server/wm/WindowManagerService.java services/core/java/com/android/server/inputmethod/InputMethodManagerService.java $A/AccessibilitySecurityPolicy.java $A/AccessibilityManagerService.java $A/AccessibilityWindowManager.java $A/AbstractAccessibilityServiceConnection.java packages/SystemUI/src/com/android/systemui/statusbar/notification/PrivateSpaceA11y.java" ;;
  58) NUM=0056; FILES="$A/MotionEventInjector.java" ;;
  *) echo "unknown PS_REV" >&2; exit 2 ;;
esac
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
for f in $FILES; do
  mkdir -p "$OUT/src/$(dirname "$f")"
  cp "$SRC/$f" "$OUT/src/$f"
done
for p in ${PRE:-}; do # the patches that the one of the finding is written on
  (cd "$OUT/src" && git apply "$T"/../patches/frameworks-base/$p-*.patch)
done
PATCHFILE=$(ls "$T"/../patches/frameworks-base/$NUM-*.patch 2>/dev/null | head -n1 || true)
if [ "${PATCH:-}" != none ] && [ -n "$PATCHFILE" ]; then
  (cd "$OUT/src" && git apply "$PATCHFILE")
fi
cp -r "$OUT/src" "$OUT/patched"
ACS=$OUT/src/$A/AbstractAccessibilityServiceConnection.java
AMS=$OUT/src/$A/AccessibilityManagerService.java
CE=$OUT/src/services/core/java/com/android/server/pm/ComputerEngine.java
AIC=$OUT/src/core/java/android/view/AccessibilityInteractionController.java
AWM=$OUT/src/$A/AccessibilityWindowManager.java
ASP=$OUT/src/$A/AccessibilitySecurityPolicy.java
NMS=$OUT/src/services/core/java/com/android/server/notification/NotificationManagerService.java
SH=$OUT/src/services/core/java/com/android/server/notification/SnoozeHelper.java
SM=$OUT/src/core/java/android/os/StrictMode.java
UMS=$OUT/src/services/core/java/com/android/server/pm/UserManagerService.java
PM=$OUT/src/services/core/java/com/android/server/pm/PackageMetrics.java
PIS=$OUT/src/services/core/java/com/android/server/pm/PackageInstallerSession.java
UC=$OUT/src/services/core/java/com/android/server/am/UserController.java
US=$OUT/src/services/core/java/com/android/server/am/UserState.java
CPAS=$OUT/src/services/core/java/com/android/server/pm/CrossProfileAppsServiceImpl.java
SMS=$OUT/src/services/core/java/com/android/server/StorageManagerService.java
PMS=$OUT/src/services/core/java/com/android/server/pm/PackageManagerService.java
RIH=$OUT/src/services/core/java/com/android/server/pm/ResolveIntentHelper.java
DDC=$OUT/src/services/core/java/com/android/server/wm/DragDropController.java
DS=$OUT/src/services/core/java/com/android/server/wm/DragState.java
WMI=$OUT/src/services/core/java/com/android/server/wm/WindowManagerInternal.java
WMS=$OUT/src/services/core/java/com/android/server/wm/WindowManagerService.java
IMMS=$OUT/src/services/core/java/com/android/server/inputmethod/InputMethodManagerService.java
PSA=$OUT/src/packages/SystemUI/src/com/android/systemui/statusbar/notification/PrivateSpaceA11y.java
MEI=$OUT/src/$A/MotionEventInjector.java
case "${MUTANT:-}" in
  "") ;;
  # 44
  1) sed -i '/callback,$/{n;s/true))/false))/}' "$AMS" ;; # a service entry says it is the system's
  2) sed -i '/null,$/{n;s/false))/true))/}' "$AMS" ;; # the system entry says it is a service's
  3) sed -i 's/if (serviceOverlay \&\& isClosedPrivateSpaceVisible())/if (callback != null \&\& isClosedPrivateSpaceVisible())/' "$AMS" ;; # refusal tied to the callback
  4) sed -i 's/if (serviceOverlay) {/if (callback != null) {/' "$AMS" ;; # parent layer tied to the callback
  5) sed -i 's/if (serviceOverlay \&\& isClosedPrivateSpaceVisible())/if (false)/' "$AMS" ;; # nothing refused
  # 45
  6) sed -i 's/\&\& !mInjector.getUserManagerInternal().hidesProfileFromCaller(callingUid, userId);/;/' "$CE" ;; # a hidden profile counts as the group
  7) sed -i 's/if (isVisibleProfileGroup \&\& PermissionChecker/if (isSameProfileGroup(callingUserId, userId) \&\& PermissionChecker/' "$CE" ;; # the permission arm ignores the gate
  8) sed -i 's/requireFullPermission, isVisibleProfileGroup);/requireFullPermission, isSameProfileGroup(callingUserId, userId));/' "$CE" ;; # the text names the profile permission
  9) sed -i 's/hidesProfileFromCaller(callingUid, userId)/hidesProfileFromCaller(callingUid, callingUserId)/' "$CE" ;; # the gate asks about the caller's own user
  # 46
  10) sed -i 's/if (nextView != null \&\& isShown(nextView)) {/if (nextView != null) {/' "$AIC" ;; # the found view is not tested
  11) sed -i 's/if (nextView != null \&\& isShown(nextView)) {/if (nextView != null \&\& isShown(root)) {/' "$AIC" ;; # the start view is tested twice
  # 47
  12) sed -i 's/final int wmSpaceUserId = getPrivateSpaceUserOfWindowToken(token);/final int wmSpaceUserId = UserHandle.USER_NULL;/' "$AWM" ;; # the window manager's test is not asked
  13) sed -i 's/final int ownerUserId = wmSpaceUserId != UserHandle.USER_NULL ? wmSpaceUserId/final int ownerUserId = false ? wmSpaceUserId/' "$AWM" ;; # its answer is not used
  14) sed -i 's/isWindowOfUsers(token, new int\[\] {spaceUserId})/isWindowOfUsers(token, new int[] {UserHandle.USER_NULL})/' "$AWM" ;; # another user is asked about
  15) sed -i 's/if (profile.isPrivateProfile()) {/if (!profile.isPrivateProfile()) {/' "$ASP" ;; # every other profile is taken for a space
  16) sed -i 's/mUserManager.getProfiles(userId)) {/mUserManager.getProfiles(0)) {/' "$ASP" ;; # only the main user's profiles are asked
  17) perl -0pi -e 's/(final int wmSpaceUserId = getPrivateSpaceUserOfWindowToken\(token\);\n)(\s+synchronized \(mLock\) \{)/$2\n$1/' "$AWM" ;; # the window manager is asked under mLock
  18) sed -i '/final ArrayList<Integer> spaces = new ArrayList<>();/a\            ExtSettings.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY.get(mContext, userId);' "$ASP" ;; # the list reads the owner's switch
  # 62
  19) sed -i '/mA11yWindowManager.addWindowOverlayLocked(resolvedWindowId, sc);/d' "$ACS" ;; # the overlay is not told to the window manager
  20) sed -i 's/addWindowOverlayLocked(resolvedWindowId, sc)/addWindowOverlayLocked(accessibilityWindowId, sc)/' "$ACS" ;; # it is told under the window id the service gave
  21) sed -i '/mA11yWindowManager.detachOverlaysOfBlockedWindows();/d' "$AMS" ;; # nothing is detached when the space closes
  22) perl -0pi -e 's/if \(closed\) \{(\s+\/\/ ObliviOS \(ADR-462, PS-REV-62\))/if (!closed) {$1/' "$AMS" ;; # it is detached while the space is open
  23) sed -i 's/if (!mSecurityPolicy.isPrivateSpaceWindowBlockedLocked(mWindowOverlays.keyAt(i))) {/if (mSecurityPolicy.isPrivateSpaceWindowBlockedLocked(mWindowOverlays.keyAt(i))) {/' "$AWM" ;; # the overlays of the other windows are detached
  24) sed -i '/t.reparent(overlay, null);/d' "$AWM" ;; # the overlay stays on its window
  25) sed -i '/^                            overlay.release();/d' "$AWM" ;; # the overlay is not released
  26) sed -i '/t.setVisibility(overlay, false);/d' "$AWM" ;; # the overlay is not hidden
  27) sed -i '/^                    mWindowOverlays.removeAt(i);/d' "$AWM" ;; # the entry stays after the detach
  28) sed -i '/^                            detached = true;/a\                            t.apply();' "$AWM" ;; # the transaction is applied under mLock
  29) sed -i '/^        mWindowOverlays.delete(windowId);/d' "$AWM" ;; # the entry of a removed window stays
  30) sed -i '/^        overlays.add(overlay);/d' "$AWM" ;; # the overlay is not kept
  # 48
  31) perl -0pi -e 's/if \(listener != null\s+&& !isVisibleToListener\(r\.getSbn\(\), r\.getNotificationType\(\), listener\)\) \{\s+continue;\s+\}//' "$NMS" ;; # list cancel skips visibility check
  32) sed -i 's/listenerName, true, cancellationElapsedTimeMs, listener);/listenerName, true, cancellationElapsedTimeMs, null);/' "$NMS" ;; # active list cancel drops listener
  33) sed -i 's/reason, listenerName, false, cancellationElapsedTimeMs, listener);/reason, listenerName, false, cancellationElapsedTimeMs, null);/' "$NMS" ;; # enqueued list cancel drops listener
  34) sed -i 's/if (listener != null) {/if (false) {/' "$NMS" ;; # snoozed cancel ignores listener
  35) perl -0pi -e 's/if \(!isVisibleToListener\(r\.getSbn\(\), r\.getNotificationType\(\), listener\)\) \{\s+continue;\s+\}//' "$NMS" ;; # snoozed filter skips visibility check
  36) sed -i 's/mSnoozeHelper.cancelByKeys(visibleKeys)/new ArrayList<NotificationRecord>()/' "$NMS" ;; # snoozed filter never cancels matched keys
  37) perl -0pi -e 's/if \(!isVisibleToListener\(notificationRecord\.getSbn\(\),\s+notificationRecord\.getNotificationType\(\), info\)\) \{\s+continue;\s+\}//' "$NMS" ;; # rapid clear loop ignores visibility
  38) perl -0pi -e 's/if \(listener != null && !isVisibleToListener\(record\.getSbn\(\),\s+record\.getNotificationType\(\), listener\)\) \{\s+continue;\s+\}//' "$NMS" ;; # lifetime-extended update ignores visibility
  39) sed -i 's/mNotificationList, packageImportance, info);/mNotificationList, packageImportance, null);/' "$NMS" ;; # lifetime-extended caller drops listener
  40) perl -0pi -e 's/(protected List<NotificationRecord> cancelByKeys.*?if \(r != null\) \{\s+)r\.isCanceled = true;/$1/s' "$SH" ;; # cancelByKeys never marks record canceled
  # 49
  41) perl -0pi -e 's/if \(\(sVmPolicy\.mask & DETECT_VM_CREDENTIAL_PROTECTED_WHILE_LOCKED\) == 0\) \{\s+return false;\s+\}//' "$SM" ;; # suppresses even when VM policy bit is off
  42) perl -0pi -e 's/if \(Boolean\.TRUE\.equals\(sCredentialProtectedWhileLockedSuppressed\.get\(\)\)\) \{\s+return false;\s+\}//' "$SM" ;; # returns true twice on same thread
  43) sed -i '/sCredentialProtectedWhileLockedSuppressed.set(Boolean.TRUE);/d' "$SM" ;; # never sets thread-local suppression
  44) perl -0pi -e 's/(enableCredentialProtectedWhileLocked\(\) \{.*?if \(Boolean\.TRUE\.equals\(sCredentialProtectedWhileLockedSuppressed\.get\(\)\)\) \{\s+)sCredentialProtectedWhileLockedSuppressed\.remove\(\);/$1/s' "$SM" ;; # never clears thread-local suppression
  45) perl -0pi -e 's/(enableCredentialProtectedWhileLocked\(\) \{.*?sCredentialProtectedWhileLockedSuppressed\.remove\(\);\s+)return;/$1/s' "$SM" ;; # falls through to mutate global sVmPolicy
  46) sed -i 's/&& !Boolean.TRUE.equals(sCredentialProtectedWhileLockedSuppressed.get());/;/' "$SM" ;; # vmCredentialProtectedWhileLockedEnabled ignores thread-local
  47) perl -0pi -e 's/(public static void setVmPolicy\(final VmPolicy policy\) \{.*?)\s+sCredentialProtectedWhileLockedSuppressed\.remove\(\);/$1/s' "$SM" ;; # setVmPolicy leaves stale thread-local
  # 50
  48) sed -i '/mUms.flushPrivateSpaceDnsCache(userId);/d' "$UMS" ;; # onUserStopped never flushes
  49) sed -i 's/? user.info.isPrivateProfile()/? false/' "$UMS" ;; # live Private Space not flushed on stop
  50) sed -i 's/: mUms.mRecentlyRemovedPrivateIds.contains(userId);/: false;/' "$UMS" ;; # removed Private Space not flushed on stop
  51) perl -0pi -e 's/(\s+synchronized \(mUms\.mUsersLock\) \{.*?)(            \}\n            if \(isPrivateSpace\) \{\n                mUms\.flushPrivateSpaceDnsCache\(userId\);\n            \})/$1                if (isPrivateSpace) { mUms.flushPrivateSpaceDnsCache(userId); }\n            }/s' "$UMS" ;; # flush runs under mUsersLock
  52) sed -i 's/if (isPrivateSpace) {/if (true) {/' "$UMS" ;; # flushes for every non-private user
  53) sed -i 's/isPrivateSpace = user != null/isPrivateSpace = user == null/' "$UMS" ;; # inverted null check
  # 51
  54) sed -i 's/if (!isQuietModeEnabledUnchecked(privateProfileUserId) || ceUnlocked) {/if (!isQuietModeEnabledUnchecked(privateProfileUserId)) {/' "$UMS" ;; # ignores ceUnlocked
  55) sed -i 's/boolean ceUnlocked = true;/boolean ceUnlocked = false;/' "$UMS" ;; # fails open if StorageManager throws
  56) sed -i '/ceUnlocked = StorageManager.isCeStorageUnlocked(privateProfileUserId);/d' "$UMS" ;; # never checks CE unlock state
  57) sed -i 's/StorageManager.isCeStorageUnlocked(privateProfileUserId)/StorageManager.isCeStorageUnlocked(parentUserId)/' "$UMS" ;; # checks parent user instead of private space
  58) perl -0pi -e 's/if \(privateProfileUserId == UserHandle\.USER_NULL\) \{\s+return;\s+\}//' "$UMS" ;; # missing USER_NULL guard
  59) sed -i 's/new QuietModeEnabledParams(\/\* alwaysLockImmediately \*\/ true)/new QuietModeEnabledParams(\/* alwaysLockImmediately *\/ false)/' "$UMS" ;; # does not request immediate key eviction
  # 52
  60) perl -0pi -e 's/\s+\|\| \(targetUser != null\s+&& isPrivateProfileUser\(userManagerInternal,\s+targetUser\.getIdentifier\(\)\)\)//s' "$PM" ;; # onVerificationFailed ignores targetUser
  61) perl -0pi -e 's/(onVerificationFailed.*?if \()userManagerInternal == null\s+\|\| /$1/s' "$PM" ;; # onVerificationFailed does not fail closed on null umi
  62) perl -0pi -e 's/(onDependencyInstallationFailure.*?)\|\| isPrivateProfileUser\(userManagerInternal, userId\)\s+/$1/s' "$PM" ;; # onDependencyInstallationFailure ignores target userId
  63) perl -0pi -e 's/(onDependencyInstallationFailure.*?if \()userManagerInternal == null\s+\|\| /$1/s' "$PM" ;; # onDependencyInstallationFailure does not fail closed on null umi
  64) sed -i 's/e.error, mInstallerUid, userId, params,/e.error, mInstallerUid, 0, params,/' "$PIS" ;; # PackageInstallerSession passes 0 instead of userId
  65) perl -0pi -e 's/(private void reportInstallationToSecurityLog.*?)\|\| isPrivateProfileUser\(userManagerInternal, userId\)\s+/$1/s' "$PM" ;; # SecurityLog ignores target userId
  66) perl -0pi -e 's/(private void reportInstallationToSecurityLog.*?)\|\| isPrivateProfileUser\(userManagerInternal,\s+UserHandle\.getUserId\(mInstallRequest\.getInstallerPackageUid\(\)\)\)/$1/s' "$PM" ;; # SecurityLog ignores installer uid
  67) perl -0pi -e 's/final int\[\] rawNewUsers = mInstallRequest\.getNewUsers\(\);\s+if \(rawNewUsers != null && rawNewUsers\.length > 0\s+&& withoutPrivateProfileUsers\(userManagerInternal, rawNewUsers\)\.length == 0\) \{\s+return;\s+\}//s' "$PM" ;; # SecurityLog ignores newUsers all-private case
  68) perl -0pi -e 's/(private void reportInstallationToSecurityLog.*?if \()userManagerInternal == null\s+\|\| /$1/s' "$PM" ;; # SecurityLog does not fail closed on null umi
  # 51 (in-flight delayed stop)
  69) sed -i '/uss.forceLockOnStop = true;/d' "$UC" ;; # stopSingleUserLU drops immediate-lock flag during in-flight stop
  70) sed -i 's/uss.forceLockOnStop || !keyEvictedCallbacks.isEmpty()/!keyEvictedCallbacks.isEmpty()/' "$UC" ;; # finishUserStopped ignores forceLockOnStop
  71) sed -i '/public boolean forceLockOnStop;/d' "$US" ;; # UserState lacks forceLockOnStop field
  72) sed -i '/forceLockOnStop = false;/d' "$US" ;; # UserState.setState fails to reset forceLockOnStop on restart
  # 52 (dataloader sibling)
  73) perl -0pi -e 's/(private void logDataLoaderInstallationSession.*?)\|\| PackageMetrics\.isPrivateProfileUser\(userManagerInternal, userId\)\s+/$1/s' "$PIS" ;; # dataloader log ignores target userId
  74) perl -0pi -e 's/(private void logDataLoaderInstallationSession.*?)\|\| PackageMetrics\.isPrivateProfileUser\(userManagerInternal,\s+UserHandle\.getUserId\(mInstallerUid\)\)/$1/s' "$PIS" ;; # dataloader log ignores installer uid
  75) perl -0pi -e 's/(private void logDataLoaderInstallationSession.*?if \()userManagerInternal == null\s+\|\| /$1/s' "$PIS" ;; # dataloader log does not fail closed on null umi
  # 53
  76) perl -0pi -e 's/if \(isHiddenProfile\(userId\)\) \{\s+return new int\[0\];\s+\}//s' "$CPAS" ;; # getCrossProfileIds does not reject hidden caller user
  77) sed -i 's/if (isHiddenProfile(callerUserId) || isHiddenProfile(userId)) {/if (isHiddenProfile(userId)) {/' "$CPAS" ;; # isSameProfileGroup ignores hidden callerUserId
  78) sed -i 's/if (isHiddenProfile(callerUserId) || isHiddenProfile(userId)) {/if (isHiddenProfile(callerUserId)) {/' "$CPAS" ;; # isSameProfileGroup ignores hidden target userId
  79) sed -i 's/getCrossProfileIds(userId, \/\* enabled= \*\/ true)/mInjector.getUserManager().getProfileIdsExcludingHidden(userId, true)/' "$CPAS" ;; # getTargetUserProfilesUnchecked bypasses getCrossProfileIds
  80) sed -i 's/getCrossProfileIds(callingUserId, \/\* enabled= \*\/ true)/mInjector.getUserManager().getProfileIdsExcludingHidden(callingUserId, true)/' "$CPAS" ;; # canRequestInteractAcrossProfilesUnchecked bypasses getCrossProfileIds
  81) sed -i 's/if (userId < 0) {/if (false) {/' "$CPAS" ;; # isHiddenProfile lacks negative userId guard
  82) sed -i 's/return info != null && info.isPrivateProfile();/return false;/' "$CPAS" ;; # isHiddenProfile drops isPrivateProfile check
  # 63
  83) perl -0pi -e 's/if \(umi\.hidesProfileFromCaller\(callingUid, userId\)\) \{\s+return false;\s+\}//s' "$SMS" ;; # Binder isCeStorageUnlocked drops hidesProfileFromCaller check
  84) sed -i 's/} else if (callingUid != Process.SYSTEM_UID && callingUid != Process.ROOT_UID) {/} else if (false) {/' "$SMS" ;; # Binder isCeStorageUnlocked fails open when umi is null
  85) sed -i 's/hidesProfileFromCaller(callingUid, userId)/hidesProfileFromCaller(Process.SYSTEM_UID, userId)/' "$SMS" ;; # checks SYSTEM_UID instead of callingUid
  86) sed -i 's/!isCeStorageUnlockedInternal(user.id)/!isCeStorageUnlocked(user.id)/' "$SMS" ;; # movePrimaryStorage calls gated Binder entry under mLock
  87) perl -0pi -e 's/if \(!isCeStorageUnlockedInternal\(userId\)\) \{\s+Slog\.d\(TAG, "User "/if (!isCeStorageUnlocked(userId)) {\n            Slog.d(TAG, "User "/s' "$SMS" ;; # lockCeStorage calls gated Binder entry
  88) sed -i 's/ceStorageUnlocked = isCeStorageUnlockedInternal(userId);/ceStorageUnlocked = isCeStorageUnlocked(userId);/' "$SMS" ;; # getVolumeList calls gated Binder entry
  89) perl -0pi -e 's/if \(!isCeStorageUnlockedInternal\(userId\)\) \{\s+throw new IllegalStateException/if (!isCeStorageUnlocked(userId)) {\n            throw new IllegalStateException/s' "$SMS" ;; # mkdirs calls gated Binder entry
  # 65
  90) sed -i 's/boolean hide = blocked;/boolean hide = false;/' "$AMS" ;; # ignores accessibility block for closed Private Space
  91) sed -i 's/hide = umi == null || umi.hidesProfileFromCaller(callingUid, ownerUserId);/hide = false;/' "$AMS" ;; # ignores hidesProfileFromCaller for unprivileged callers
  92) sed -i 's/umi == null || umi.hidesProfileFromCaller(callingUid, ownerUserId)/umi != null \&\& umi.hidesProfileFromCaller(callingUid, ownerUserId)/' "$AMS" ;; # fails open if UserManagerInternal is null
  93) sed -i 's/&& UserHandle.getUserId(callingUid) != ownerUserId//' "$AMS" ;; # blocks Private Space app querying its own window
  94) sed -i '/new Matrix().getValues(identityMatrix);/d' "$AMS" ;; # returns zeroed matrix instead of identity matrix (oracle)
  95) perl -0pi -e 's/synchronized \(mLock\) \{\s+ownerUserId = mA11yWindowManager\.getPrivateSpaceOwnerOfWindowLocked\(windowId\);\s+blocked = ownerUserId != UserHandle\.USER_NULL\s+&& mSecurityPolicy\.isPrivateSpaceWindowBlockedLocked\(windowId\);\s+\}/synchronized (mLock) {\n            ownerUserId = mA11yWindowManager.getPrivateSpaceOwnerOfWindowLocked(windowId);\n            blocked = ownerUserId != UserHandle.USER_NULL \&\& mSecurityPolicy.isPrivateSpaceWindowBlockedLocked(windowId);\n            LocalServices.getService(UserManagerInternal.class).hidesProfileFromCaller(callingUid, ownerUserId);\n        }/s' "$AMS" ;; # calls hidesProfileFromCaller under mLock
  # 61
  96) sed -i 's/return umi == null || !umi.hidesProfileFromCaller(callingUid, userId);/return true;/' "$CE" ;; # ComputerEngine helper drops hidesProfileFromCaller
  97) sed -i 's/return umi == null || !umi.hidesProfileFromCaller(callingUid, userId);/return true;/' "$PMS" ;; # PackageManagerService helper drops hidesProfileFromCaller
  98) sed -i 's/return umi == null || !umi.hidesProfileFromCaller(callingUid, userId);/return true;/' "$RIH" ;; # ResolveIntentHelper helper drops hidesProfileFromCaller
  99) perl -0pi -e 's/if \(!isUserVisibleToCaller\(callingUid, userId\)\) \{\s+return null;\s+\}\s+enforceCrossUserPermission\(callingUid, userId, false, false,\s+"resolveContentProvider"\);/enforceCrossUserPermission(callingUid, userId, false, false,\n                        "resolveContentProvider");/s' "$CE" ;; # resolveContentProvider drops hidden gate before enforceCrossUserPermission
  100) sed -i 's/if (!forceAllowCrossUser && !isUserVisibleToCaller(Binder.getCallingUid(), userId)) {/if (!isUserVisibleToCaller(Binder.getCallingUid(), userId)) {/' "$CE" ;; # getInstalledApplications ignores forceAllowCrossUser
  101) perl -0pi -e 's/if \(!isUserVisibleToCaller\(queryingUid, userId\)\) return Collections\.emptyList\(\);/if (!isUserVisibleToCaller(Binder.getCallingUid(), userId)) return Collections.emptyList();/' "$RIH" ;; # queryIntentReceiversInternal ignores forSend queryingUid
  102) sed -i 's/if (!isUserVisibleToCaller(callingUid, userId)) {/if (!mUserManager.exists(userId)) {/' "$PMS" ;; # PackageManagerService reverts to bare exists
  103) perl -0pi -e 's/if \(!isRecentsAccessingChildProfiles\(Binder\.getCallingUid\(\), userId\)\s+&& !isUserVisibleToCaller\(Binder\.getCallingUid\(\), userId\)\) \{\s+return null;\s+\}//s' "$CE" ;; # getActivityInfoInternal/getApplicationInfoInternal drops hidden check
  # 54
  104) sed -i '/mDragState.setCrossProfileClipboardPolicy(/,+1d' "$DDC" ;; # DragDropController does not pass preloaded policy to DragState
  105) sed -i 's/return !mClipboardPolicyPreloaded;/return true;/' "$DS" ;; # DragState fails open on missing preloaded user
  106) sed -i 's/mHasVisiblePrivateSpaceWindow = isPrivateSpaceVisible;//' "$WMS" ;; # WM stops updating volatile private space visibility flag
  107) sed -i 's/&& mWindowManagerService.hasVisiblePrivateSpaceWindow();/\&\& mWindowManagerService.hasVisibleWindowOfUsers(new int[0]);/' "$AMS" ;; # isClosedPrivateSpaceVisible reverts to locked WM call
  108) sed -i '/mHasClosedPrivateSpace = closed;/d' "$AMS" ;; # updatePrivateSpaceOverlayVisibility stops updating mHasClosedPrivateSpace
  109) sed -i '/mSecurityPolicy.onUserRemoved(userId);/d' "$AMS" ;; # AMS removeUser leaves stale ASP cache
  110) perl -0pi -e 's/private boolean isPrivateSpaceAllowedForMainA11yCached\(int userId\) \{.*?return false;\s+\}/private boolean isPrivateSpaceAllowedForMainA11yCached(int userId) {\n        return ExtSettings.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY.get(mContext, userId);\n    }/s' "$ASP" ;; # ASP reverts to sync IPC under mLock
  111) sed -i 's/mService.mPrivateSpaceAllowMainA11y.remove(userId);//' "$IMMS" ;; # IMMS onUserRemoved leaves stale cache
  112) perl -0pi -e 's/(isClientOfClosedPrivateSpaceLocked.*?if \(allowed == null\) \{.*?)return true;/$1return false;/s' "$IMMS" ;; # IMMS cache miss fails open instead of closed
  113) sed -i 's/if (context == null || userId <= UserHandle.USER_SYSTEM) {/if (context == null || userId < 0) {/' "$PSA" ;; # PrivateSpaceA11y.isClosed drops user 0 fast path
  114) sed -i '/sViews.remove(view);/d' "$PSA" ;; # PrivateSpaceA11y.apply keeps recycled user-0 view in sViews
  115) sed -i '/sClosedCache.clear();/d' "$PSA" ;; # PrivateSpaceA11y onChange fails to invalidate cache
  # 55
  116) perl -0pi -e 's/if \(userData\.mCurClient != null\s+&& isClientOfClosedPrivateSpaceLocked\(userData\.mCurClient\)\) \{\s+clearClientSessionForAccessibilityLocked/if (isClientOfClosedPrivateSpaceLocked(userData.mCurClient)) {\n            clearClientSessionForAccessibilityLocked/s' "$IMMS" ;; # attachNewInputLocked drops null check
  117) perl -0pi -e 's/if \(userData\.mCurClient != null\s+&& isClientOfClosedPrivateSpaceLocked\(userData\.mCurClient\)\) \{\s+setEnabledSessionForAccessibilityLocked/if (isClientOfClosedPrivateSpaceLocked(userData.mCurClient)) {\n            setEnabledSessionForAccessibilityLocked/s' "$IMMS" ;; # attachNewAccessibilityLocked drops null check
  118) perl -0pi -e 's/private boolean isClientOfClosedPrivateSpaceLocked\(\@Nullable ClientState cs\) \{\s+if \(cs == null\) \{\s+return false;\s+\}/private boolean isClientOfClosedPrivateSpaceLocked(\@Nullable ClientState cs) {/s' "$IMMS" ;; # helper drops null cs guard
  119) perl -0pi -e 's/catch \(RuntimeException e\) \{\s+\/\/[^\n]*\n\s+\/\/[^\n]*\n\s+return true;/catch (RuntimeException e) {\n            return false;/s' "$PSA" ;; # PrivateSpaceA11y fails open on RuntimeException
  # 58
  120) sed -i '/mQueuedEvents.add(event);/d' "$MEI" ;; # injectEventsMainThread stops tracking queued events
  121) sed -i '/mQueuedEvents.remove(motionEvent);/d' "$MEI" ;; # handleMessage leaves delivered event in mQueuedEvents (double recycle risk)
  122) perl -0pi -e 's/(cancelBlockedInjectedEvents\(\) \{\s+mHandler\.removeMessages\(MESSAGE_SEND_MOTION_EVENT\);\s+)recycleQueuedEvents\(\);/$1/s' "$MEI" ;; # cancelBlockedInjectedEvents leaks queued MotionEvents
  123) perl -0pi -e 's/(cancelAnyPendingInjectedEvents\(\) \{\s+if \(mHandler\.hasMessages\(MESSAGE_SEND_MOTION_EVENT\)\) \{\s+mHandler\.removeMessages\(MESSAGE_SEND_MOTION_EVENT\);\s+)recycleQueuedEvents\(\);/$1/s' "$MEI" ;; # cancelAnyPendingInjectedEvents leaks queued MotionEvents
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && diff -rq "$OUT/patched" "$OUT/src" >/dev/null; then echo "mutant changed nothing" >&2; exit 2; fi

fail() { echo "FAIL: $1" >&2; exit 1; }
# has <file> <method header regex> <needle regex> [indent]: the needle is inside the method, up to its closing brace
has() {
  perl -0e 'my ($f,$h,$n,$i)=@ARGV; $i//=4; local $/; open F,$f or die; $_=<F>; $h=qr/$h/; $n=qr/$n/; my $e="\n"." " x $i."}\n"; exit(!(/$h(.*?)\Q$e\E/s && $1 =~ $n))' "$1" "$2" "$3" "${4:-4}"
}
# in <file> the regex matches somewhere
has_any() { perl -0ne 'exit(!/'"$2"'/s)' "$1"; }
# hasnot <file> <method header regex> <needle regex> [indent]: the needle is nowhere in the method
hasnot() { ! has "$@"; }

case "$PS_REV" in
  44)
    has "$AMS" 'public void attachAccessibilityOverlayToDisplay\(int displayId, SurfaceControl sc\) \{' 'sc,\s+null,\s+false\)\);' \
      || fail "the system entry does not tell that the overlay is not a service's"
    has "$AMS" 'public void attachAccessibilityOverlayToDisplay\(\s+int interactionId,' 'callback,\s+true\)\);' \
      || fail "the entry of a service does not tell that the overlay is a service's"
    has "$AMS" 'void attachAccessibilityOverlayToDisplayInternal\(\s+int interactionId,[^)]*boolean serviceOverlay\) \{' 'if \(serviceOverlay && isClosedPrivateSpaceVisible\(\)\) \{' \
      || fail "the refusal over a closed Private Space does not depend on the entry point"
    has "$AMS" 'void attachAccessibilityOverlayToDisplayInternal\(' 'if \(serviceOverlay\) \{\s+targetParent = getOrCreateServiceA11yOverlayLayer\(displayId, parent\);' \
      || fail "the layer of the overlay does not depend on the entry point"
    hasnot "$AMS" 'void attachAccessibilityOverlayToDisplayInternal\(' 'if \(callback != null( &&|\) \{\s+targetParent)' \
      || fail "the service or the system is still told from the callback"
    echo "audit 2 wiring check PS-REV-44: OK (5 points)"
    ;;
  45)
    has "$CE" 'void enforceCrossUserOrProfilePermission\(' 'final boolean isVisibleProfileGroup = isSameProfileGroup\(callingUserId, userId\)\s+&& !mInjector\.getUserManagerInternal\(\)\.hidesProfileFromCaller\(callingUid, userId\);' \
      || fail "the profile group is not cut by the gate of the hidden profile"
    has "$CE" 'void enforceCrossUserOrProfilePermission\(' 'if \(isVisibleProfileGroup && PermissionChecker\.checkPermissionForPreflight\(' \
      || fail "the profile permission is granted through the profile group without the gate"
    has "$CE" 'void enforceCrossUserOrProfilePermission\(' 'requireFullPermission, isVisibleProfileGroup\);' \
      || fail "the refusal names the profile permission for a hidden profile"
    hasnot "$CE" 'void enforceCrossUserOrProfilePermission\(' 'isSameProfileGroup && |, isSameProfileGroup\)' \
      || fail "a bare profile group test is still used"
    echo "audit 2 wiring check PS-REV-45: OK (4 points)"
    ;;
  46)
    has "$AIC" 'private void focusSearchUiThread\(Message message\) \{' 'if \(root != null && isShown\(root\)\) \{\s+View nextView = root\.focusSearch\(direction\);(?s:.*?)if \(nextView != null && isShown\(nextView\)\) \{\s+next = nextView\.createAccessibilityNodeInfo\(\);' \
      || fail "the view that the focus search found is not tested before its node is made"
    echo "audit 2 wiring check PS-REV-46: OK (1 point)"
    ;;
  47)
    has "$AWM" 'public int addAccessibilityInteractionConnection\(' 'final int wmSpaceUserId = getPrivateSpaceUserOfWindowToken\(token\);\s+synchronized \(mLock\) \{' \
      || fail "the window manager is not asked before mLock is taken"
    has "$AWM" 'public int addAccessibilityInteractionConnection\(' 'final int ownerUserId = wmSpaceUserId != UserHandle\.USER_NULL \? wmSpaceUserId\s+: mSecurityPolicy\.isPrivateSpaceUser\(wmOwnerUserId\)\s+\? wmOwnerUserId : UserHandle\.getCallingUserId\(\);' \
      || fail "the owner of the window is not the space that the window manager names"
    has "$AWM" 'private int getPrivateSpaceUserOfWindowToken\(IBinder token\) \{' 'mSecurityPolicy\.getPrivateSpaceUserIds\(UserHandle\.getCallingUserId\(\)\);(?s:.*?)isWindowOfUsers\(token, new int\[\] \{spaceUserId\}\)(?s:.*?)return spaceUserId;(?s:.*?)return UserHandle\.USER_NULL;' \
      || fail "the helper does not ask the window manager about each space of the caller's group"
    has "$ASP" 'int\[\] getPrivateSpaceUserIds\(int userId\) \{' 'mUserManager\.getProfiles\(userId\)\) \{\s+if \(profile\.isPrivateProfile\(\)\) \{\s+spaces\.add\(profile\.id\);' \
      || fail "the list of spaces is not the private profiles of the given user's group"
    hasnot "$ASP" 'int\[\] getPrivateSpaceUserIds\(int userId\) \{' 'ALLOW_MAIN_ACCESSIBILITY' \
      || fail "the list of spaces depends on the owner's switch, which can change while a window lives"
    echo "audit 2 wiring check PS-REV-47: OK (5 points)"
    ;;
  62)
    has "$ACS" 'public void attachAccessibilityOverlayToWindow\(' 'mOverlays\.add\(sc\);(?s:.*?)mA11yWindowManager\.addWindowOverlayLocked\(resolvedWindowId, sc\);' \
      || fail "the overlay of a window is not told to the window manager under the resolved window id"
    has "$AMS" 'private void updatePrivateSpaceOverlayVisibility\(\) \{' 'if \(closed\) \{(?s:.*?)mA11yWindowManager\.detachOverlaysOfBlockedWindows\(\);\s+\}(?s:.*?)mServiceA11yOverlayLayers\.size\(\) == 0' \
      || fail "the overlays of the windows of a closed space are not detached when the space closes"
    has "$AWM" 'void detachOverlaysOfBlockedWindows\(\) \{' 'if \(!mSecurityPolicy\.isPrivateSpaceWindowBlockedLocked\(mWindowOverlays\.keyAt\(i\)\)\) \{\s+continue;' \
      || fail "an overlay is detached although its window is not blocked"
    has "$AWM" 'void detachOverlaysOfBlockedWindows\(\) \{' 't\.setVisibility\(overlay, false\);\s+t\.reparent\(overlay, null\);\s+overlay\.release\(\);' \
      || fail "an overlay is not hidden, unparented and released"
    has "$AWM" 'void detachOverlaysOfBlockedWindows\(\) \{' 'mWindowOverlays\.removeAt\(i\);' \
      || fail "the entry of a detached window stays"
    hasnot "$AWM" 'void detachOverlaysOfBlockedWindows\(\) \{' 'synchronized \(mLock\) \{(?s:(?:(?!\n            \}\n).)*)t\.apply\(\)' \
      || fail "the transaction is applied under mLock"
    has "$AWM" 'private void onAccessibilityInteractionConnectionRemovedLocked\(' 'mWindowOverlays\.delete\(windowId\);' \
      || fail "the overlays of a removed window stay listed"
    has "$AWM" 'void addWindowOverlayLocked\(int windowId, @NonNull SurfaceControl overlay\) \{' 'mWindowOverlays\.put\(windowId, overlays\);(?s:.*?)overlays\.add\(overlay\);' \
      || fail "the overlay is not kept under its window"
    echo "audit 2 wiring check PS-REV-62: OK (8 points)"
    ;;
  48)
    has "$NMS" 'private void cancelAllNotificationsByListLocked\(' 'if \(listener != null\s+&& !isVisibleToListener\(r\.getSbn\(\), r\.getNotificationType\(\), listener\)\) \{\s+continue;' \
      || fail "cancelAllNotificationsByListLocked does not gate on isVisibleToListener"
    has "$NMS" 'void cancelAllLocked\(' 'cancelAllNotificationsByListLocked\(mNotificationList,(?s:.*?)listenerName, true, cancellationElapsedTimeMs, listener\);' \
      || fail "cancelAllLocked does not pass listener for mNotificationList"
    has "$NMS" 'void cancelAllLocked\(' 'cancelAllNotificationsByListLocked\(mEnqueuedNotifications,(?s:.*?)reason, listenerName, false, cancellationElapsedTimeMs, listener\);' \
      || fail "cancelAllLocked does not pass listener for mEnqueuedNotifications"
    has "$NMS" 'void cancelAllLocked\(' 'if \(listener != null\) \{(?s:.*?)snoozed = cancelSnoozedForListenerLocked\(userId, includeCurrentProfiles,\s+listener\);' \
      || fail "cancelAllLocked does not filter snoozed notifications for a listener"
    has "$NMS" 'private List<NotificationRecord> cancelSnoozedForListenerLocked\(' 'if \(!isVisibleToListener\(r\.getSbn\(\), r\.getNotificationType\(\), listener\)\) \{\s+continue;(?s:.*?)visibleKeys\.add\(r\.getKey\(\)\);(?s:.*?)mSnoozeHelper\.cancelByKeys\(visibleKeys\)' \
      || fail "cancelSnoozedForListenerLocked does not filter by isVisibleToListener and cancel by keys"
    has "$NMS" 'public void cancelNotificationsFromListener\(' 'for \(NotificationRecord notificationRecord : mNotificationList\) \{(?s:.*?)if \(!isVisibleToListener\(notificationRecord\.getSbn\(\),\s+notificationRecord\.getNotificationType\(\), info\)\) \{\s+continue;(?s:.*?)maybeNotifySystemUiListenerLifetimeExtendedListLocked\(\s+mNotificationList, packageImportance, info\);' 8 \
      || fail "cancelNotificationsFromListener(null) does not gate rapid-clear and lifetime-extended updates on info"
    has "$NMS" 'private void maybeNotifySystemUiListenerLifetimeExtendedListLocked\(' 'if \(listener != null && !isVisibleToListener\(record\.getSbn\(\),\s+record\.getNotificationType\(\), listener\)\) \{\s+continue;' \
      || fail "maybeNotifySystemUiListenerLifetimeExtendedListLocked does not gate on isVisibleToListener"
    has "$SH" 'protected List<NotificationRecord> cancelByKeys\(@NonNull Set<String> keys\) \{' 'synchronized \(mLock\) \{(?s:.*?)NotificationRecord r = mSnoozedNotifications\.get\(key\);\s+if \(r != null\) \{\s+r\.isCanceled = true;\s+records\.add\(r\);' \
      || fail "SnoozeHelper.cancelByKeys does not mark matching snoozed records canceled under mLock"
    echo "audit 2 wiring check PS-REV-48: OK (8 points)"
    ;;
  49)
    has_any "$SM" 'private static final ThreadLocal<Boolean> sCredentialProtectedWhileLockedSuppressed =' \
      || fail "sCredentialProtectedWhileLockedSuppressed ThreadLocal is missing"
    has "$SM" 'public static boolean getAndDisableCredentialProtectedWhileLocked\(\) \{' 'if \(\(sVmPolicy\.mask & DETECT_VM_CREDENTIAL_PROTECTED_WHILE_LOCKED\) == 0\) \{\s+return false;\s+\}\s+if \(Boolean\.TRUE\.equals\(sCredentialProtectedWhileLockedSuppressed\.get\(\)\)\) \{\s+return false;\s+\}\s+sCredentialProtectedWhileLockedSuppressed\.set\(Boolean\.TRUE\);\s+return true;' \
      || fail "getAndDisableCredentialProtectedWhileLocked does not enforce policy check and per-thread suppression"
    hasnot "$SM" 'public static boolean getAndDisableCredentialProtectedWhileLocked\(\) \{' 'sVmPolicy\s*=' \
      || fail "getAndDisableCredentialProtectedWhileLocked still mutates process-wide sVmPolicy"
    has "$SM" 'public static void enableCredentialProtectedWhileLocked\(\) \{' 'if \(Boolean\.TRUE\.equals\(sCredentialProtectedWhileLockedSuppressed\.get\(\)\)\) \{\s+sCredentialProtectedWhileLockedSuppressed\.remove\(\);\s+return;\s+\}' \
      || fail "enableCredentialProtectedWhileLocked does not clear thread-local suppression and return"
    has "$SM" 'public static void setVmPolicy\(final VmPolicy policy\) \{' 'sCredentialProtectedWhileLockedSuppressed\.remove\(\);' \
      || fail "setVmPolicy does not clear thread-local suppression"
    has "$SM" 'public static boolean vmCredentialProtectedWhileLockedEnabled\(\) \{' '&& !Boolean\.TRUE\.equals\(sCredentialProtectedWhileLockedSuppressed\.get\(\)\);' \
      || fail "vmCredentialProtectedWhileLockedEnabled does not check thread-local suppression"
    echo "audit 2 wiring check PS-REV-49: OK (6 points)"
    ;;
  50)
    has "$UMS" 'public void onUserStopped\(@NonNull TargetUser targetUser\) \{' 'synchronized \(mUms\.mUsersLock\) \{\s+final UserData user = mUms\.getUserDataLU\(userId\);\s+isPrivateSpace = user != null\s+\? user\.info\.isPrivateProfile\(\)\s+: mUms\.mRecentlyRemovedPrivateIds\.contains\(userId\);\s+\}\s+if \(isPrivateSpace\) \{\s+mUms\.flushPrivateSpaceDnsCache\(userId\);\s+\}' 8 \
      || fail "LifeCycle.onUserStopped does not identify Private Space under mUsersLock and flush DNS cache outside it"
    hasnot "$UMS" 'public void onUserStopped\(@NonNull TargetUser targetUser\) \{' 'synchronized \(mUms\.mUsersLock\) \{(?s:(?:(?!\n            \}\n).)*)flushPrivateSpaceDnsCache' 8 \
      || fail "flushPrivateSpaceDnsCache runs under mUsersLock in onUserStopped"
    echo "audit 2 wiring check PS-REV-50: OK (2 points)"
    ;;
  51)
    has "$UMS" 'public void lockPrivateSpaceOnDuressAsync\(@UserIdInt int parentUserId\) \{' 'if \(privateProfileUserId == UserHandle\.USER_NULL\) \{\s+return;\s+\}' 8 \
      || fail "lockPrivateSpaceOnDuressAsync does not guard USER_NULL"
    has "$UMS" 'public void lockPrivateSpaceOnDuressAsync\(@UserIdInt int parentUserId\) \{' 'boolean ceUnlocked = true;\s+try \{\s+ceUnlocked = StorageManager\.isCeStorageUnlocked\(privateProfileUserId\);\s+\} catch \(RuntimeException e\)' 8 \
      || fail "lockPrivateSpaceOnDuressAsync does not fail-closed read StorageManager.isCeStorageUnlocked(privateProfileUserId)"
    has "$UMS" 'public void lockPrivateSpaceOnDuressAsync\(@UserIdInt int parentUserId\) \{' 'if \(!isQuietModeEnabledUnchecked\(privateProfileUserId\) \|\| ceUnlocked\) \{\s+setQuietModeEnabledAsync\(privateProfileUserId,(?s:.*?)new QuietModeEnabledParams\(/\* alwaysLockImmediately \*/ true\)\);' 8 \
      || fail "lockPrivateSpaceOnDuressAsync does not lock immediately when already quiet with CE storage unlocked"
    has "$UC" 'private void stopSingleUserLU\(' 'if \(!allowDelayedLocking\) \{\s+uss\.forceLockOnStop = true;\s+\}' \
      || fail "UserController.stopSingleUserLU does not set uss.forceLockOnStop when allowDelayedLocking is false"
    has "$UC" 'void finishUserStopped\(UserState uss, boolean allowDelayedLocking\) \{' 'if \(allowDelayedLocking && \(uss\.forceLockOnStop \|\| !keyEvictedCallbacks\.isEmpty\(\)\)\) \{(?s:.*?)allowDelayedLocking = false;' \
      || fail "UserController.finishUserStopped does not honor uss.forceLockOnStop"
    has_any "$US" 'public boolean forceLockOnStop;' \
      || fail "UserState lacks forceLockOnStop field"
    has "$US" 'public void setState\(int newState\) \{' 'if \(newState != STATE_STOPPING && newState != STATE_SHUTDOWN\) \{\s+forceLockOnStop = false;\s+\}' \
      || fail "UserState.setState does not clear forceLockOnStop outside stopping/shutdown"
    echo "audit 2 wiring check PS-REV-51: OK (7 points)"
    ;;
  52)
    has "$PM" 'public static void onVerificationFailed\(VerifyingSession verifyingSession\) \{' 'final UserHandle targetUser = verifyingSession\.getUser\(\);\s+if \(userManagerInternal == null\s+\|\| isPrivateProfileUser\(userManagerInternal,\s+UserHandle\.getUserId\(verifyingSession\.getInstallerPackageUid\(\)\)\)\s+\|\| \(targetUser != null\s+&& isPrivateProfileUser\(userManagerInternal,\s+targetUser\.getIdentifier\(\)\)\)\) \{\s+return;' \
      || fail "onVerificationFailed does not gate on targetUser and null userManagerInternal"
    has "$PM" 'static void onDependencyInstallationFailure\(\s+int sessionId, String packageName, int errorCode, int installerPackageUid,\s+int userId, PackageInstaller\.SessionParams params, int missingDependenciesCount\) \{' 'if \(userManagerInternal == null\s+\|\| isPrivateProfileUser\(userManagerInternal, userId\)\s+\|\| isPrivateProfileUser\(userManagerInternal,\s+UserHandle\.getUserId\(installerPackageUid\)\)\) \{\s+return;' \
      || fail "onDependencyInstallationFailure does not take userId and gate on it and null userManagerInternal"
    has "$PIS" 'private void handleDependencyResolutionFailure\(' 'PackageMetrics\.onDependencyInstallationFailure\(\s+sessionId, getPackageName\(\), e\.error, mInstallerUid, userId, params,' \
      || fail "PackageInstallerSession does not pass userId to onDependencyInstallationFailure"
    has "$PM" 'private void reportInstallationToSecurityLog\(int userId\) \{' 'if \(userManagerInternal == null\s+\|\| isPrivateProfileUser\(userManagerInternal, userId\)\s+\|\| isPrivateProfileUser\(userManagerInternal,\s+UserHandle\.getUserId\(mInstallRequest\.getInstallerPackageUid\(\)\)\)\) \{\s+return;\s+\}\s+final int\[\] rawNewUsers = mInstallRequest\.getNewUsers\(\);\s+if \(rawNewUsers != null && rawNewUsers\.length > 0\s+&& withoutPrivateProfileUsers\(userManagerInternal, rawNewUsers\)\.length == 0\) \{\s+return;' \
      || fail "reportInstallationToSecurityLog does not gate on Private Space userId, installer, newUsers, and null userManagerInternal"
    has "$PIS" 'private void logDataLoaderInstallationSession\(int returnCode\) \{' 'if \(userManagerInternal == null\s+\|\| PackageMetrics\.isPrivateProfileUser\(userManagerInternal, userId\)\s+\|\| PackageMetrics\.isPrivateProfileUser\(userManagerInternal,\s+UserHandle\.getUserId\(mInstallerUid\)\)\) \{\s+return;' \
      || fail "logDataLoaderInstallationSession does not suppress Private Space dataloader statsd atoms"
    echo "audit 2 wiring check PS-REV-52: OK (5 points)"
    ;;
  53)
    has "$CPAS" 'private int\[\] getCrossProfileIds\(@UserIdInt int userId, boolean enabled\) \{' 'if \(isHiddenProfile\(userId\)\) \{\s+return new int\[0\];\s+\}\s+return mInjector\.getUserManager\(\)\.getProfileIdsExcludingHidden\(userId, enabled\);' \
      || fail "getCrossProfileIds does not return empty for hidden profiles"
    has "$CPAS" 'private boolean isHiddenProfile\(@UserIdInt int userId\) \{' 'if \(userId < 0\) \{\s+return false;\s+\}(?s:.*?)PROFILE_API_VISIBILITY_HIDDEN(?s:.*?)info != null && info\.isPrivateProfile\(\)' \
      || fail "isHiddenProfile does not guard negative userId and check hidden visibility / isPrivateProfile"
    has "$CPAS" 'private boolean isSameProfileGroup\(@UserIdInt int callerUserId, @UserIdInt int userId\) \{' 'if \(isHiddenProfile\(callerUserId\) \|\| isHiddenProfile\(userId\)\) \{\s+return false;\s+\}' \
      || fail "isSameProfileGroup does not reject hidden profiles in either direction"
    has "$CPAS" 'private boolean canRequestInteractAcrossProfilesUnchecked\(String packageName\) \{' 'getCrossProfileIds\(callingUserId, /\* enabled= \*/ true\)' \
      || fail "canRequestInteractAcrossProfilesUnchecked does not use getCrossProfileIds"
    has "$CPAS" 'private List<UserHandle> getTargetUserProfilesUnchecked\(' 'getCrossProfileIds\(userId, /\* enabled= \*/ true\)' \
      || fail "getTargetUserProfilesUnchecked does not use getCrossProfileIds"
    has "$CPAS" 'private void setInteractAcrossProfilesAppOpUnchecked\(' 'getCrossProfileIds\(userId, /\* enabled= \*/ false\)' \
      || fail "setInteractAcrossProfilesAppOpUnchecked does not use getCrossProfileIds"
    has "$CPAS" 'private boolean canUserAttemptToConfigureInteractAcrossProfiles\(' 'getCrossProfileIds\(userId, /\* enabled= \*/ false\)' \
      || fail "canUserAttemptToConfigureInteractAcrossProfiles does not use getCrossProfileIds"
    has "$CPAS" 'private boolean hasOtherProfileWithPackageInstalled\(String packageName, @UserIdInt int userId\) \{' 'getCrossProfileIds\(userId, /\* enabled= \*/ false\)' \
      || fail "hasOtherProfileWithPackageInstalled does not use getCrossProfileIds"
    echo "audit 2 wiring check PS-REV-53: OK (8 points)"
    ;;
  63)
    has "$SMS" 'private boolean isCeStorageUnlockedInternal\(int userId\) \{' 'synchronized \(mLock\) \{\s+return mCeUnlockedUsers\.contains\(userId\);\s+\}' \
      || fail "isCeStorageUnlockedInternal does not read mCeUnlockedUsers under mLock"
    has "$SMS" 'public boolean isCeStorageUnlocked\(int userId\) \{' 'final int callingUid = Binder\.getCallingUid\(\);\s+final UserManagerInternal umi = LocalServices\.getService\(UserManagerInternal\.class\);\s+if \(umi != null\) \{\s+if \(umi\.hidesProfileFromCaller\(callingUid, userId\)\) \{\s+return false;\s+\}\s+\} else if \(callingUid != Process\.SYSTEM_UID && callingUid != Process\.ROOT_UID\) \{\s+return false;\s+\}\s+return isCeStorageUnlockedInternal\(userId\);' \
      || fail "isCeStorageUnlocked does not gate Binder callers on hidesProfileFromCaller and fail closed on null umi"
    hasnot "$SMS" 'public boolean isCeStorageUnlocked\(int userId\) \{' 'synchronized \(mLock\)' \
      || fail "isCeStorageUnlocked holds mLock around hidesProfileFromCaller"
    has_any "$SMS" 'StorageManager\.isFileEncrypted\(\) && !isCeStorageUnlockedInternal\(user\.id\)' \
      || fail "movePrimaryStorage does not use isCeStorageUnlockedInternal"
    has_any "$SMS" 'if \(!isCeStorageUnlockedInternal\(userId\)\) \{\s+Slog\.d\(TAG, "User "' \
      || fail "lockCeStorage does not use isCeStorageUnlockedInternal"
    has_any "$SMS" 'if \(!isCeStorageUnlockedInternal\(userId\)\) \{\s+throw new IllegalStateException\("Failed to prepare "' \
      || fail "mkdirs does not use isCeStorageUnlockedInternal"
    has_any "$SMS" 'ceStorageUnlocked = isCeStorageUnlockedInternal\(userId\);' \
      || fail "getVolumeList does not use isCeStorageUnlockedInternal"
    echo "audit 2 wiring check PS-REV-63: OK (7 points)"
    ;;
  65)
    has "$AMS" 'public IAccessibilityManager\.WindowTransformationSpec getWindowTransformationSpec\(' 'synchronized \(mLock\) \{\s+ownerUserId = mA11yWindowManager\.getPrivateSpaceOwnerOfWindowLocked\(windowId\);\s+blocked = ownerUserId != UserHandle\.USER_NULL\s+&& mSecurityPolicy\.isPrivateSpaceWindowBlockedLocked\(windowId\);\s+\}' \
      || fail "getWindowTransformationSpec does not read Private Space owner and blocked state under mLock"
    has "$AMS" 'public IAccessibilityManager\.WindowTransformationSpec getWindowTransformationSpec\(' 'if \(ownerUserId != UserHandle\.USER_NULL\s+&& callingUid != Process\.SYSTEM_UID\s+&& callingUid != Process\.ROOT_UID\s+&& UserHandle\.getUserId\(callingUid\) != ownerUserId\)' \
      || fail "getWindowTransformationSpec does not exempt system, root, and owning Private Space callers"
    has "$AMS" 'public IAccessibilityManager\.WindowTransformationSpec getWindowTransformationSpec\(' 'boolean hide = blocked;\s+if \(!hide\) \{\s+final UserManagerInternal umi =\s+LocalServices\.getService\(UserManagerInternal\.class\);\s+hide = umi == null \|\| umi\.hidesProfileFromCaller\(callingUid, ownerUserId\);\s+\}' \
      || fail "getWindowTransformationSpec does not combine blocked check and hidesProfileFromCaller with fail-closed null umi"
    has "$AMS" 'public IAccessibilityManager\.WindowTransformationSpec getWindowTransformationSpec\(' 'new Matrix\(\)\.getValues\(identityMatrix\);\s+hiddenSpec\.transformationMatrix = identityMatrix;\s+hiddenSpec\.magnificationSpec = new MagnificationSpec\(\);\s+return hiddenSpec;' \
      || fail "getWindowTransformationSpec does not return identity matrix and nop MagnificationSpec when hiding"
    hasnot "$AMS" 'public IAccessibilityManager\.WindowTransformationSpec getWindowTransformationSpec\(' 'synchronized \(mLock\) \{(?s:(?:(?!\n        \}\n).)*)hidesProfileFromCaller' \
      || fail "getWindowTransformationSpec calls hidesProfileFromCaller under mLock"
    echo "audit 2 wiring check PS-REV-65: OK (5 points)"
    ;;
  61)
    has "$CE" 'private boolean isUserVisibleToCaller\(int callingUid, @UserIdInt int userId\) \{' 'if \(!mUserManager\.exists\(userId\)\) \{\s+return false;\s+\}\s+final UserManagerInternal umi = mInjector\.getUserManagerInternal\(\);\s+return umi == null \|\| !umi\.hidesProfileFromCaller\(callingUid, userId\);' \
      || fail "ComputerEngine.isUserVisibleToCaller does not combine exists and hidesProfileFromCaller"
    has "$PMS" 'private boolean isUserVisibleToCaller\(int callingUid, @UserIdInt int userId\) \{' 'if \(!mUserManager\.exists\(userId\)\) \{\s+return false;\s+\}\s+final UserManagerInternal umi = mInjector\.getUserManagerInternal\(\);\s+return umi == null \|\| !umi\.hidesProfileFromCaller\(callingUid, userId\);' \
      || fail "PackageManagerService.isUserVisibleToCaller does not combine exists and hidesProfileFromCaller"
    has "$RIH" 'private boolean isUserVisibleToCaller\(int callingUid, @UserIdInt int userId\) \{' 'if \(!mUserManager\.exists\(userId\)\) \{\s+return false;\s+\}\s+final UserManagerInternal umi = LocalServices\.getService\(UserManagerInternal\.class\);\s+return umi == null \|\| !umi\.hidesProfileFromCaller\(callingUid, userId\);' \
      || fail "ResolveIntentHelper.isUserVisibleToCaller does not combine exists and hidesProfileFromCaller"
    has "$CE" 'public final ActivityInfo getActivityInfoInternal\(' 'if \(!isRecentsAccessingChildProfiles\(Binder\.getCallingUid\(\), userId\)\s+&& !isUserVisibleToCaller\(Binder\.getCallingUid\(\), userId\)\) \{\s+return null;\s+\}' \
      || fail "getActivityInfoInternal does not guard hidden profiles while preserving Recents"
    has "$CE" 'public final ApplicationInfo getApplicationInfoInternal\(' 'if \(!isRecentsAccessingChildProfiles\(Binder\.getCallingUid\(\), userId\)\s+&& !isUserVisibleToCaller\(Binder\.getCallingUid\(\), userId\)\) \{\s+return null;\s+\}' \
      || fail "getApplicationInfoInternal does not guard hidden profiles while preserving Recents"
    has "$CE" 'public List<ApplicationInfo> getInstalledApplications\(' 'if \(!forceAllowCrossUser && !isUserVisibleToCaller\(Binder\.getCallingUid\(\), userId\)\) \{\s+return Collections\.emptyList\(\);\s+\}' \
      || fail "getInstalledApplications does not respect forceAllowCrossUser when hiding profiles"
    has "$CE" 'public ProviderInfo resolveContentProvider\(' 'if \(enforceCrossUser\) \{\s+if \(!isUserVisibleToCaller\(callingUid, userId\)\) \{\s+return null;\s+\}\s+enforceCrossUserPermission\(callingUid, userId, false, false,\s+"resolveContentProvider"\);' \
      || fail "resolveContentProvider does not gate after URI grants and before enforceCrossUserPermission"
    has "$RIH" 'int filterCallingUid, int callingPid, boolean forSend\) \{' 'final int queryingUid = forSend \? Process\.SYSTEM_UID : filterCallingUid;\s+if \(!isUserVisibleToCaller\(queryingUid, userId\)\) return Collections\.emptyList\(\);' \
      || fail "queryIntentReceiversInternal does not gate on queryingUid"
    perl -0e 'my ($f,$min)=@ARGV; local $/; open F,$f or die; $_=<F>; my @m=/isUserVisibleToCaller\(/g; exit(@m < $min)' "$CE" 19 \
      || fail "ComputerEngine has fewer than 18 isUserVisibleToCaller call sites plus definition"
    perl -0e 'my ($f,$min)=@ARGV; local $/; open F,$f or die; $_=<F>; my @m=/isUserVisibleToCaller\(/g; exit(@m < $min)' "$PMS" 8 \
      || fail "PackageManagerService has fewer than 7 isUserVisibleToCaller call sites plus definition"
    perl -0e 'my ($f,$min)=@ARGV; local $/; open F,$f or die; $_=<F>; my @m=/isUserVisibleToCaller\(/g; exit(@m < $min)' "$RIH" 6 \
      || fail "ResolveIntentHelper has fewer than 5 isUserVisibleToCaller call sites plus definition"
    echo "audit 2 wiring check PS-REV-61: OK (11 points)"
    ;;
  54)
    has "$DDC" 'IBinder performDrag\(' 'isExportAccessAllowed\(mService\.mContext, sourceUserId\)(?s:.*?)isImportAccessAllowed\(mService\.mContext, uid\)(?s:.*?)synchronized \(mService\.mGlobalLock\)(?s:.*?)mDragState\.setCrossProfileClipboardPolicy\(\s+sourceExportAllowed, importAllowedByUser\);' \
      || fail "DragDropController does not preload clipboard policy outside mGlobalLock"
    hasnot "$DS" 'void broadcastDragStartedLocked\(' 'CrossProfileClipboardAccessSettings' \
      || fail "DragState.broadcastDragStartedLocked still performs sync SettingsProvider IPC"
    has "$DS" 'private boolean isImportAllowed\(int userId\) \{' 'return !mClipboardPolicyPreloaded;' \
      || fail "DragState.isImportAllowed does not fail closed on preloaded miss"
    hasnot "$DS" 'private boolean isImportAllowed\(int userId\) \{' 'CrossProfileClipboardAccessSettings' \
      || fail "DragState.isImportAllowed still performs sync SettingsProvider IPC"
    has "$WMS" 'void updateNonSystemOverlayWindowsVisibilityIfNeeded\(' 'mHasVisiblePrivateSpaceWindow = isPrivateSpaceVisible;' \
      || fail "WindowManagerService does not update volatile mHasVisiblePrivateSpaceWindow"
    has "$WMI" 'public boolean hasVisiblePrivateSpaceWindow\(\) \{' 'return false;' \
      || fail "WindowManagerInternal lacks default hasVisiblePrivateSpaceWindow"
    has "$AMS" 'public boolean isClosedPrivateSpaceVisible\(\) \{' 'return mHasClosedPrivateSpace\s+&& mWindowManagerService != null\s+&& mWindowManagerService\.hasVisiblePrivateSpaceWindow\(\);' \
      || fail "isClosedPrivateSpaceVisible is not lock-free via mHasClosedPrivateSpace and WM volatile flag"
    has "$AMS" 'private void updatePrivateSpaceOverlayVisibility\(\) \{' 'mHasClosedPrivateSpace = closed;' \
      || fail "updatePrivateSpaceOverlayVisibility does not update mHasClosedPrivateSpace"
    has "$AMS" 'private void removeUser\(int userId\) \{' 'mSecurityPolicy\.onUserRemoved\(userId\);' \
      || fail "AMS.removeUser does not clear ASP private space cache"
    has "$ASP" 'private boolean isPrivateSpaceAllowedForMainA11yCached\(int userId\) \{' 'mPrivateSpaceAllowMainA11y\.get\(userId\)(?s:.*?)return false;' \
      || fail "ASP cached helper does not read cache and fail closed on miss"
    hasnot "$ASP" 'private boolean isPrivateSpaceAllowedForMainA11yCached\(int userId\) \{' 'ExtSettings\.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY' \
      || fail "ASP cached helper still calls ExtSettings under mLock"
    hasnot "$ASP" 'int\[\] getBlockedPrivateSpaceUserIdsLocked\(\) \{' 'ExtSettings\.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY' \
      || fail "getBlockedPrivateSpaceUserIdsLocked still calls ExtSettings under mLock"
    has "$IMMS" 'public void onUserRemoved\(UserInfo user\) \{' 'mService\.mPrivateSpaceAllowMainA11y\.remove\(userId\);' 8 \
      || fail "IMMS.onUserRemoved does not evict cached private space entry"
    has "$IMMS" 'private boolean isClientOfClosedPrivateSpaceLocked\(@NonNull ClientState cs\) \{' 'final Boolean allowed = mPrivateSpaceAllowMainA11y\.get\(userId\);\s+if \(allowed == null\) \{\s+if \(mPendingPrivateSpaceA11yRefreshes\.add\(userId\)\) \{\s+mIoHandler\.post\(\(\) -> refreshPrivateSpaceAllowMainA11y\(userId\)\);\s+\}\s+return true;\s+\}\s+return !allowed;' \
      || fail "IMMS.isClientOfClosedPrivateSpaceLocked does not read cache and fail closed on miss"
    hasnot "$IMMS" 'private boolean isClientOfClosedPrivateSpaceLocked\(@NonNull ClientState cs\) \{' 'ExtSettings\.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY' \
      || fail "IMMS.isClientOfClosedPrivateSpaceLocked still calls ExtSettings under ImfLock"
    has "$PSA" 'public static boolean isClosed\(Context context, int userId\) \{' 'if \(context == null \|\| userId <= UserHandle\.USER_SYSTEM\) \{\s+return false;\s+\}' \
      || fail "PrivateSpaceA11y.isClosed does not fast-path userId <= USER_SYSTEM"
    has "$PSA" 'public static void apply\(View view, Context context, int userId\) \{' 'if \(userId <= UserHandle\.USER_SYSTEM\) \{\s+view\.setWithheldFromAccessibility\(false\);\s+sViews\.remove\(view\);\s+return;\s+\}' \
      || fail "PrivateSpaceA11y.apply does not fast-path user 0 and remove recycled views from sViews"
    has "$PSA" 'private static void observe\(Context context\) \{' 'sClosedCache\.clear\(\);(?s:.*?)sClosedCache\.delete\(removedUserId\);(?s:.*?)Intent\.ACTION_USER_REMOVED' \
      || fail "PrivateSpaceA11y.observe does not clear cache on setting change and user removal"
    echo "audit 2 wiring check PS-REV-54: OK (18 points)"
    ;;
  55)
    has "$IMMS" 'InputBindResult attachNewInputLocked\(' 'if \(userData\.mCurClient != null\s+&& isClientOfClosedPrivateSpaceLocked\(userData\.mCurClient\)\) \{\s+clearClientSessionForAccessibilityLocked\(userData\.mCurClient\);' \
      || fail "attachNewInputLocked does not guard null userData.mCurClient"
    has "$IMMS" 'private void attachNewAccessibilityLocked\(' 'if \(userData\.mCurClient != null\s+&& isClientOfClosedPrivateSpaceLocked\(userData\.mCurClient\)\) \{\s+setEnabledSessionForAccessibilityLocked' \
      || fail "attachNewAccessibilityLocked does not guard null userData.mCurClient"
    has "$IMMS" 'private boolean isClientOfClosedPrivateSpaceLocked\(@Nullable ClientState cs\) \{' 'if \(cs == null\) \{\s+return false;\s+\}' \
      || fail "isClientOfClosedPrivateSpaceLocked does not guard null cs"
    has "$PSA" 'public static boolean isClosed\(Context context, int userId\) \{' 'try \{(?s:.*?)userManager\.getUserInfo\(userId\)(?s:.*?)\} catch \(RuntimeException e\) \{(?s:.*?)return true;\s+\}' \
      || fail "PrivateSpaceA11y.isClosed does not catch RuntimeException and fail closed"
    echo "audit 2 wiring check PS-REV-55: OK (4 points)"
    ;;
  58)
    has "$MEI" 'public boolean handleMessage\(Message message\) \{' 'MotionEvent motionEvent = \(MotionEvent\) message\.obj;\s+mQueuedEvents\.remove\(motionEvent\);' \
      || fail "handleMessage does not remove dequeued event from mQueuedEvents"
    has "$MEI" 'private void injectEventsMainThread\(' 'mQueuedEvents\.add\(event\);\s+mHandler\.sendMessageDelayed\(' \
      || fail "injectEventsMainThread does not track queued MotionEvents"
    has "$MEI" 'private void cancelAnyPendingInjectedEvents\(\) \{' 'mHandler\.removeMessages\(MESSAGE_SEND_MOTION_EVENT\);\s+recycleQueuedEvents\(\);' \
      || fail "cancelAnyPendingInjectedEvents does not recycle queued MotionEvents"
    has "$MEI" 'private void cancelBlockedInjectedEvents\(\) \{' 'mHandler\.removeMessages\(MESSAGE_SEND_MOTION_EVENT\);\s+recycleQueuedEvents\(\);' \
      || fail "cancelBlockedInjectedEvents does not recycle queued MotionEvents"
    has "$MEI" 'private void recycleQueuedEvents\(\) \{' 'mQueuedEvents\.get\(i\)\.recycle\(\);(?s:.*?)mQueuedEvents\.clear\(\);' \
      || fail "recycleQueuedEvents does not recycle and clear mQueuedEvents"
    echo "audit 2 wiring check PS-REV-58: OK (5 points)"
    ;;
esac
