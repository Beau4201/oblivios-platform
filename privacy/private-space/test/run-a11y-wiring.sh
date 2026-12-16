#!/bin/bash
# Wiring check of patch 0011 (PS-16): the gate decides, but only if every place that hands window state, events or
# notifications to an accessibility service asks it. This applies the patch to the seven files it touches and asserts,
# per delivery point, that the call is in the right method. It reads text; it does not run the service (the type-check
# and the emulator row PSP-015 do that).
# usage: run-a11y-wiring.sh <frameworks/base directory at the base commit of ../SOURCE.md>
# With PATCH=none the patch is not applied (the check then fails: that is the control).
# With MUTANT=<n> the patched files are changed by one deliberate defect (a call is removed or weakened); the check must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=${1:?usage: run-a11y-wiring.sh <frameworks/base directory at the base commit of SOURCE.md>}
A=services/accessibility/java/com/android/server/accessibility
WM=services/core/java/com/android/server/wm
N=services/core/java/com/android/server/notification
FILES="$A/AccessibilitySecurityPolicy.java $A/AccessibilityWindowManager.java $A/AbstractAccessibilityServiceConnection.java $WM/WindowManagerInternal.java $WM/WindowManagerService.java $N/NotificationAttentionHelper.java"
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
for f in $FILES; do
  mkdir -p "$OUT/src/$(dirname "$f")"
  cp "$SRC/$f" "$OUT/src/$f"
done
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply "$T"/../patches/frameworks-base/0011-*.patch)
fi
cp -r "$OUT/src" "$OUT/patched"
P=$OUT/src/$A/AccessibilitySecurityPolicy.java
W=$OUT/src/$A/AccessibilityWindowManager.java
C=$OUT/src/$A/AbstractAccessibilityServiceConnection.java
I=$OUT/src/$WM/WindowManagerInternal.java
S=$OUT/src/$WM/WindowManagerService.java
H=$OUT/src/$N/NotificationAttentionHelper.java
case "${MUTANT:-}" in
  "") ;;
  1) sed -i '/if (isPrivateSpaceEventBlockedLocked(event)) {/,+2d' "$P" ;; # event not gated
  2) sed -i 's/\&\& !isPrivateSpaceWindowBlockedLocked(windowId)//' "$P" ;; # node retrieval not gated
  3) sed -i 's/windows = withoutBlockedPrivateSpaceWindowsLocked(userId, windows);//' "$W" ;; # window list not filtered
  4) sed -i 's/mPrivateSpaceWindowOwners.put(windowId, ownerUserId);//' "$W" ;; # owner never recorded
  5) sed -i 's/mPrivateSpaceWindowOwners.delete(windowId);//' "$W" ;; # owner never forgotten
  6) sed -i 's/privateSpaceBlocked = mSecurityPolicy.isPrivateSpaceWindowBlockedLocked(resolvedWindowId);/privateSpaceBlocked = false;/' "$C" ;; # window screenshot not gated
  7) sed -i 's/mSecurityPolicy.isPrivateSpaceWindowBlockedLocked(resolvedWindowId) ? null/false ? null/' "$C" ;; # overlay not gated
  8) sed -i 's/.setExcludeLayers(excluded)//' "$C" ;; # display screenshot excludes nothing
  9) sed -i 's/blockedUsers = mSecurityPolicy.getBlockedPrivateSpaceUserIdsLocked();/blockedUsers = new int[0];/' "$C" ;; # no user is excluded
  10) sed -i 's/layer.release();//' "$C" ;; # copies leak
  11) sed -i 's/ArrayUtils.contains(userIds, UserHandle.getUserId(w.getOwningUid()))/false/' "$S" ;; # owning uid not used
  12) sed -i 's/ownerUserId != resolvedUserId \&\& //' "$W" ;; # every window recorded as owned by the caller's user
  13) sed -i 's/if (ownerUserId != resolvedUserId \&\& mSecurityPolicy.isPrivateSpaceUser(ownerUserId)) {/if (false) {/' "$W" ;; # spaces never recorded
  14) perl -0pi -e 's/Binder\.getCallingUid\(\) != Process\.SYSTEM_UID\n\s+&& isPrivateSpaceOwnerBlocked\(UserHandle\.getCallingUserId\(\)\)/false/' "$P" ;; # event sender's user ignored
  15) sed -i 's/if (isNotificationOfClosedPrivateSpace(record)) {/if (false) {/' "$H" ;; # notification events not gated
  16) sed -i 's/if (isPrivateSpaceWindowBlockedLocked(event.getRealWindowId())) {/if (Binder.getCallingUid() != Process.SYSTEM_UID \&\& isPrivateSpaceWindowBlockedLocked(event.getRealWindowId())) {/' "$P" ;; # the system is exempt from the window test
  17) sed -i 's/mWindowManagerInternal.getWindowOwnerUserId(window.token)/-1/' "$W" ;; # window list does not use the window manager's owner
  18) sed -i 's/if (mSecurityPolicy.isPrivateSpaceWindowBlockedLocked(window.getId())) {/if (false) {/' "$C" ;; # list not filtered at read time
  19) sed -i 's/ \&\& !mSecurityPolicy.isPrivateSpaceWindowBlockedLocked(windowId)//' "$C" ;; # single window not filtered at read time
  20) sed -i 's/task\.mUserId/-12345/' "$S" ;; # the task's user is not used
  21) sed -i 's/w\.mShowUserId/-12345/' "$S" ;; # the user the window is shown for is not used
  22) sed -i 's/info.isPrivateProfile()/true/' "$H" ;; # every notification is treated as a space's
  23) sed -i 's/\&\& !ExtSettings.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY.get(mContext, userId)//' "$H" ;; # the owner's switch is ignored
  24) sed -i 's/final int wmOwnerUserId = mWindowManagerInternal.getWindowOwnerUserId(token);/final int wmOwnerUserId = UserHandle.USER_NULL;/' "$W" ;; # the window manager's owner not read at registration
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

# events
has "$P" 'boolean canDispatchAccessibilityEventLocked\(' 'isPrivateSpaceEventBlockedLocked\(event\)' || fail "events are not gated in canDispatchAccessibilityEventLocked"
has_any "$P" 'isPrivateSpaceEventBlockedLocked\(event\).*?switch \(eventType\)' || fail "the event gate comes after the switch of always-dispatched types"
has "$P" 'boolean isPrivateSpaceEventBlockedLocked\(' 'if \(isPrivateSpaceWindowBlockedLocked\(event\.getRealWindowId\(\)\)\) \{' || fail "the window of an event is not tested for every sender"
has_any "$P" 'getRealWindowId\(\)\)\) \{\s+return true;\s+\}\s+return Binder\.getCallingUid\(\) != Process\.SYSTEM_UID\s+&& isPrivateSpaceOwnerBlocked\(UserHandle\.getCallingUserId\(\)\)' || fail "the sender's user is not asked for an app sender, or the system is asked"
has_any "$P" 'PrivateSpaceA11yGate\.blocks\(' || fail "the policy does not use the gate"
has "$H" 'boolean sendAccessibilityEvent\(NotificationRecord record\)' 'if \(isNotificationOfClosedPrivateSpace\(record\)\) \{\s+return false;' || fail "the notification event is not gated"
has_any "$H" 'isNotificationOfClosedPrivateSpace\(record\)\) \{.*?AccessibilityEvent\.obtain\(' || fail "the notification gate comes after the event is made"
has "$H" 'boolean isNotificationOfClosedPrivateSpace\(' 'info\.isPrivateProfile\(\)\s+&& !ExtSettings\.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY\.get\(mContext, userId\)' || fail "a notification of a space is not tested against the owner's switch"
# nodes and actions
has "$P" 'boolean canGetAccessibilityNodeInfoLocked\(' '!isPrivateSpaceWindowBlockedLocked\(windowId\)' || fail "node retrieval is not gated in canGetAccessibilityNodeInfoLocked"
# the window list
has "$W" 'List<WindowInfo> withoutBlockedPrivateSpaceWindowsLocked\(' 'getBlockedPrivateSpaceUserIdsLocked\(\)' 8 || fail "the window list does not ask which users are blocked"
has "$W" 'List<WindowInfo> withoutBlockedPrivateSpaceWindowsLocked\(' 'ArrayUtils\.contains\(blocked,\s+mWindowManagerInternal\.getWindowOwnerUserId\(window\.token\)\)' 8 || fail "the window list does not use the owner the window manager knows"
has "$W" 'void updateWindowsLocked\(int userId' 'windows = withoutBlockedPrivateSpaceWindowsLocked\(userId, windows\);' 8 || fail "the window list is not filtered in updateWindowsLocked"
has "$C" 'List<AccessibilityWindowInfo> getWindowsByDisplayLocked\(' 'isPrivateSpaceWindowBlockedLocked\(window\.getId\(\)\)' || fail "the list a service gets is not filtered at read time"
has "$C" 'AccessibilityWindowInfo getWindow\(int windowId\)' '!mSecurityPolicy\.isPrivateSpaceWindowBlockedLocked\(windowId\)' || fail "getWindow is not filtered at read time"
# registration of the owner
has "$W" 'int addAccessibilityInteractionConnection\(' 'mPrivateSpaceWindowOwners\.put\(windowId, ownerUserId\)' || fail "the owner of a space window is not recorded at registration"
has "$W" 'int addAccessibilityInteractionConnection\(' 'ownerUserId != resolvedUserId && mSecurityPolicy\.isPrivateSpaceUser\(ownerUserId\)' || fail "only windows of a space are recorded"
has "$W" 'int addAccessibilityInteractionConnection\(' 'wmOwnerUserId = mWindowManagerInternal\.getWindowOwnerUserId\(token\);(?s:.*?)isPrivateSpaceUser\(wmOwnerUserId\)\s+\? wmOwnerUserId : UserHandle\.getCallingUserId\(\)' || fail "the owner is not the user the window manager shows the window for, or the caller's"
has "$W" 'void onAccessibilityInteractionConnectionRemovedLocked\(' 'mPrivateSpaceWindowOwners\.delete\(windowId\)' || fail "the owner is not forgotten when the connection goes"
# other ways to a window
has "$C" 'void takeScreenshotOfWindow\(' 'isPrivateSpaceWindowBlockedLocked\(resolvedWindowId\)' || fail "takeScreenshotOfWindow is not gated"
has "$C" 'void attachAccessibilityOverlayToWindow\(' 'isPrivateSpaceWindowBlockedLocked\(resolvedWindowId\) \? null' || fail "attachAccessibilityOverlayToWindow is not gated"
# the display screenshot
has "$C" 'void takeScreenshot\(' 'getBlockedPrivateSpaceUserIdsLocked\(\)' || fail "takeScreenshot does not ask which users are blocked"
has "$C" 'void takeScreenshot\(' 'copyWindowSurfacesOfUsers\(displayId, blockedUsers\)' || fail "takeScreenshot does not copy the surfaces to exclude"
has "$C" 'void takeScreenshot\(' '\.setExcludeLayers\(excluded\)' || fail "takeScreenshot does not exclude the layers"
has "$C" 'void takeScreenshot\(' 'layer\.release\(\)' || fail "takeScreenshot does not release the copies"
has_any "$I" 'public abstract SurfaceControl\[\] copyWindowSurfacesOfUsers\(int displayId, int\[\] userIds\);' || fail "WindowManagerInternal lacks copyWindowSurfacesOfUsers"
has "$S" 'SurfaceControl\[\] copyWindowSurfacesOfUsers\(' 'ArrayUtils\.contains\(userIds, w\.mShowUserId\)\s+\|\| ArrayUtils\.contains\(userIds, UserHandle\.getUserId\(w\.getOwningUid\(\)\)\)\s+\|\| \(task != null && ArrayUtils\.contains\(userIds, task\.mUserId\)\)' 8 || fail "the surfaces are not chosen by the user the window is shown for, by its app and by its task"
has "$S" 'SurfaceControl\[\] copyWindowSurfacesOfUsers\(' 'new SurfaceControl\(surface, ' 8 || fail "the surfaces are not copied"
echo "a11y wiring check: OK (27 points)"
