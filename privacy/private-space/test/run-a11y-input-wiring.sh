#!/bin/bash
# Wiring check of patches 0016 and 0017 (PS-21, PS-23): the gate decides, but only if every way of input from an
# accessibility service into a space asks it. This applies both patches and asserts, per choke point, that the call
# is in the right method. It reads text; it does not run the services (the type-check and the emulator row PSP-020
# do that).
# usage: run-a11y-input-wiring.sh <frameworks/base directory at the base commit of 0016 in ../SOURCE.md>
# With PATCH=none the patches are not applied (the check then fails: that is the control).
# With MUTANT=<n> the patched files are changed by one deliberate defect; the check must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=${1:?usage: run-a11y-input-wiring.sh <frameworks/base directory at the base commit of SOURCE.md>}
A=services/accessibility/java/com/android/server/accessibility
WM=services/core/java/com/android/server/wm
IM=services/core/java/com/android/server/inputmethod
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
for f in $A/AbstractAccessibilityServiceConnection.java $A/AccessibilityServiceConnection.java \
    $A/AccessibilityInputFilter.java $A/AccessibilityManagerService.java $A/KeyEventDispatcher.java \
    $A/MotionEventInjector.java $A/PrivateSpaceA11yGate.java $WM/WindowManagerInternal.java \
    $WM/WindowManagerService.java $IM/InputMethodManagerService.java; do
  mkdir -p "$OUT/src/$(dirname "$f")"
  cp "$SRC/$f" "$OUT/src/$f"
done
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply "$T"/../patches/frameworks-base/0016-*.patch "$T"/../patches/frameworks-base/0017-*.patch "$T"/../patches/frameworks-base/0022-*.patch)
fi
C=$OUT/src/$A/AbstractAccessibilityServiceConnection.java
V=$OUT/src/$A/AccessibilityServiceConnection.java
F=$OUT/src/$A/AccessibilityInputFilter.java
M=$OUT/src/$A/AccessibilityManagerService.java
K=$OUT/src/$A/KeyEventDispatcher.java
J=$OUT/src/$A/MotionEventInjector.java
G=$OUT/src/$A/PrivateSpaceMotionGate.java
I=$OUT/src/$WM/WindowManagerInternal.java
S=$OUT/src/$WM/WindowManagerService.java
N=$OUT/src/$IM/InputMethodManagerService.java
touch "$G"
cp -r "$OUT/src" "$OUT/patched"
case "${MUTANT:-}" in
  "") ;;
  1) sed -i 's/ \&\& !spaceVisible$//' "$V" ;; # a gesture is injected into the space
  2) sed -i 's/spaceVisible = mSystemSupport.isClosedPrivateSpaceVisible();/spaceVisible = false;/' "$V" ;; # not asked
  3) sed -i '/if (PrivateSpaceA11yGate.closesGlobalAction(action,/,+3d' "$C" ;; # global actions not gated
  4) sed -i 's/if (spaceVisible) {/if (false) {/' "$M" ;; # keys reach the services
  5) sed -i '/getKeyEventDispatcher().passKeyEventOnLocked(event, policyFlags);/d' "$M" ;; # keys are dropped
  6) sed -i 's/addFirstEventHandler(displayId, new PrivateSpaceMotionGate(/discard(displayId, new PrivateSpaceMotionGate(/' "$F" ;; # no motion gate
  7) sed -i 's/if (closed) {/if (false) {/' "$G" ;; # the gate passes everything to the consumers
  8) sed -i '/super.clearEvents(event.getSource());/d' "$G" ;; # pending events of the explorer survive
  9) sed -i 's/mPastServices.onMotionEvent(event, rawEvent, policyFlags);/super.onMotionEvent(event, rawEvent, policyFlags);/' "$G" ;; # closed gestures still reach the consumers
  10) sed -i 's/if (isClientOfClosedPrivateSpaceLocked(userData.mCurClient)) {\r\?$/if (false) {/' "$N" ;; # no IME guard at attach
  11) perl -0pi -e 's/AccessibilityManagerInternal\.get\(\)\.unbindInput\(\);(\s+userData\.mBoundToAccessibility = false;\s+\}\s+return;)/$1/' "$N" ;; # previous input stays bound
  12) sed -i 's/ \&\& !isClientOfClosedPrivateSpaceLocked(cs)//' "$N" ;; # sessions are requested for a closed client
  13) perl -0pi -e 's/if \(isClientOfClosedPrivateSpaceLocked\(userData\.mCurClient\)\) \{\s+clearClientSessionForAccessibilityLocked\(userData\.mCurClient\);\s+\}\s+final SparseArray/final SparseArray/' "$N" ;; # old sessions stay in the bind result
  14) perl -0pi -e 's/&& isClientOfClosedPrivateSpaceLocked\(userData\.mCurClient\)\) \{/&& false) {/' "$N" ;; # a late session reaches the client
  15) sed -i 's/\&\& !ExtSettings.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY.get(mContext, userId);/;/' "$N" ;; # the owner's switch is ignored
  16) sed -i 's/info != null \&\& info.isPrivateProfile()/info != null/' "$N" ;; # every client is treated as a space's
  17) sed -i 's/w.isVisible() \&\& isWindowOfUsers(w, userIds)/isWindowOfUsers(w, userIds)/' "$S" ;; # hidden windows count
  18) sed -i 's/|| (task != null \&\& ArrayUtils.contains(userIds, task.mUserId));/;/' "$S" ;; # the task's user is not used
  19) sed -i 's/return blocked.length > 0 \&\& mWindowManagerService.hasVisibleWindowOfUsers(blocked);/return false;/' "$M" ;; # never visible
  20) sed -i 's/mAms::isClosedPrivateSpaceVisible//' "$F" ;; # MotionEventInjector not wired with visibility check
  21) sed -i 's/if (mIsClosedPrivateSpaceVisible.getAsBoolean()) {/if (false) {/' "$J" ;; # queued gestures not checked at delivery
  22) sed -i '/cancelBlockedInjectedEvents();/d' "$J" ;; # blocked gestures not cancelled
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && diff -rq "$OUT/patched" "$OUT/src" >/dev/null; then echo "mutant changed nothing" >&2; exit 2; fi

fail() { echo "FAIL: $1" >&2; exit 1; }
# has <file> <method header regex> <needle regex> [indent]: the needle is inside the method, up to its closing brace
has() {
  perl -0e 'my ($f,$h,$n,$i)=@ARGV; $i//=4; local $/; open F,$f or die; $_=<F>; $h=qr/$h/; $n=qr/$n/; my $e="\n"." " x $i."}\n"; exit(!(/$h(.*?)\Q$e\E/s && $1 =~ $n))' "$1" "$2" "$3" "${4:-4}"
}
has_any() { perl -0ne 'exit(!/'"$2"'/s)' "$1"; }

# 1: gestures
has "$V" 'public void dispatchGesture\(' 'spaceVisible = mSystemSupport\.isClosedPrivateSpaceVisible\(\);(?s:.*?)synchronized \(mLock\)' || fail "dispatchGesture does not ask before it takes the lock"
has "$V" 'public void dispatchGesture\(' 'motionEventInjector != null && !spaceVisible\s' || fail "dispatchGesture injects with a space on screen"
# 2: keys
has "$M" 'public boolean notifyKeyEvent\(KeyEvent event, int policyFlags\)' 'spaceVisible = isClosedPrivateSpaceVisible\(\);\s+synchronized' || fail "notifyKeyEvent does not ask before it takes the lock"
has "$M" 'public boolean notifyKeyEvent\(KeyEvent event, int policyFlags\)' 'if \(spaceVisible\) \{(?s:.*?)passKeyEventOnLocked\(event, policyFlags\);\s+return false;(?s:.*?)notifyKeyEventLocked' || fail "a key is not passed on past the services"
has "$K" 'public void passKeyEventOnLocked\(' 'sendKeyEventToInputFilterLocked\(KeyEvent\.obtain\(event\), policyFlags\);' || fail "passKeyEventOnLocked does not send the key on"
has "$K" 'private void sendKeyEventToInputFilterLocked\(' 'policyFlags \| WindowManagerPolicy\.FLAG_PASS_TO_USER(?s:.*?)sendToTarget\(\);' || fail "the passed key does not reach the user"
# 3: global actions
has "$C" 'public boolean performGlobalAction\(int action\)' 'closesGlobalAction\(action,\s+mSystemSupport::isClosedPrivateSpaceVisible\)\) \{\s+return false;(?s:.*?)performSystemAction\(action\)' || fail "global actions are not gated"
has "$M" 'public boolean isClosedPrivateSpaceVisible\(\)' 'blocked = mSecurityPolicy\.getBlockedPrivateSpaceUserIdsLocked\(\);(?s:.*?)return blocked\.length > 0 && mWindowManagerService\.hasVisibleWindowOfUsers\(blocked\);' || fail "the service does not ask the window manager for the blocked users"
# 4: motion events
has_any "$F" 'pastServices = mEventHandler\.get\(displayId\);.*?new TouchExplorer\(.*?addFirstEventHandler\(displayId, new PrivateSpaceMotionGate\(\s+pastServices != null \? pastServices : this,\s+mAms::isClosedPrivateSpaceVisible\)\);.*?createMagnificationGestureHandler\(' || fail "the motion gate is not between the services' consumers and magnification"
has "$G" 'public void onMotionEvent\(' 'super\.clearEvents\(event\.getSource\(\)\);' || fail "pending events of the explorer are not cleared"
has "$G" 'public void onMotionEvent\(' 'if \(closed\) \{\s+mPastServices\.onMotionEvent\(event, rawEvent, policyFlags\);\s+\} else \{\s+super\.onMotionEvent' || fail "a closed gesture reaches the consumers"
# 5: input method
has "$N" 'void attachNewAccessibilityLocked\(' 'if \(isClientOfClosedPrivateSpaceLocked\(userData\.mCurClient\)\) \{\s+setEnabledSessionForAccessibilityLocked\(new SparseArray<>\(\), userData\);\s+clearClientSessionForAccessibilityLocked\(userData\.mCurClient\);(?s:.*?)unbindInput\(\);\s+userData\.mBoundToAccessibility = false;\s+\}\s+return;(?s:.*?)startInput\(' || fail "a closed client still gets an accessibility input"
has "$N" 'void requestClientSessionForAccessibilityLocked\(' '!isClientOfClosedPrivateSpaceLocked\(cs\)' || fail "sessions are requested for a closed client"
has_any "$N" 'if \(isClientOfClosedPrivateSpaceLocked\(userData\.mCurClient\)\) \{\s+clearClientSessionForAccessibilityLocked\(userData\.mCurClient\);\s+\}\s+final SparseArray<IAccessibilityInputMethodSession> accessibilityInputMethodSessions' || fail "the bind result of a closed client can carry sessions"
has "$N" 'public void onSessionForAccessibilityCreated\(' '&& isClientOfClosedPrivateSpaceLocked\(userData\.mCurClient\)\) \{(?s:.*?)finishSession\(\);(?s:.*?)return;(?s:.*?)mAccessibilitySessions\.put\(' 8 || fail "a late session reaches a closed client"
has "$N" 'boolean isClientOfClosedPrivateSpaceLocked\(' 'UserHandle\.getUserId\(cs\.mUid\)(?s:.*?)info != null && info\.isPrivateProfile\(\)\s+&& !ExtSettings\.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY\.get\(mContext, userId\);' || fail "a closed client is not a client of a space whose switch is off"
# the window manager
has_any "$I" 'public abstract boolean hasVisibleWindowOfUsers\(int\[\] userIds\);' || fail "WindowManagerInternal lacks hasVisibleWindowOfUsers"
has "$S" 'public boolean hasVisibleWindowOfUsers\(' 'w\.isVisible\(\) && isWindowOfUsers\(w, userIds\)' 8 || fail "the visibility or the owner of a window is not tested"
has "$S" 'private boolean isWindowOfUsers\(' 'w\.mShowUserId\)\s+\|\| ArrayUtils\.contains\(userIds, UserHandle\.getUserId\(w\.getOwningUid\(\)\)\)\s+\|\| \(task != null && ArrayUtils\.contains\(userIds, task\.mUserId\)\);' 8 || fail "a window is not chosen by the user it is shown for, by its app and by its task"
# 6: queued/delayed gesture injection (PS-REV-23)
has_any "$F" 'new MotionEventInjector\(mContext\.getMainLooper\(\), mAms\.getTraceManager\(\),\s+mAms::isClosedPrivateSpaceVisible\)' || fail "MotionEventInjector is not wired with isClosedPrivateSpaceVisible"
has "$J" 'public boolean handleMessage\(Message message\)' 'if \(mIsClosedPrivateSpaceVisible\.getAsBoolean\(\)\) \{\s+motionEvent\.recycle\(\);\s+cancelBlockedInjectedEvents\(\);\s+return true;' || fail "handleMessage does not block queued injected events when a closed space is visible"
has "$J" 'private void injectEventsMainThread\(' 'if \(mIsClosedPrivateSpaceVisible\.getAsBoolean\(\)\) \{\s+cancelBlockedInjectedEvents\(\);\s+notifyService\(serviceInterface, sequence, false\);\s+return;' || fail "injectEventsMainThread does not block when a closed space is visible"
echo "a11y input wiring check: OK (22 points)"
