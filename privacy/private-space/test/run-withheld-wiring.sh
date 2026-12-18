#!/bin/bash
# Wiring check of patches 0018 and 0019 (PS-22): a view that is withheld from accessibility must be left out by every
# way a service learns of a view (the node tree, the text of the event of a parent, the events of the view, its
# announcements, the toast event), and SystemUI must set the flag for each thing it shows of a closed Private Space.
# This applies both patches and asserts, per choke point, that the call is in the right method. It reads text; it does
# not run the views (WithheldViewTest of 0018 does that, with the module build; the type-check proves that it compiles).
# usage: run-withheld-wiring.sh <frameworks/base directory at the base commit of 0018 in ../SOURCE.md>
# With PATCH=none the patches are not applied (the check then fails: that is the control).
# With MUTANT=<n> the patched files are changed by one deliberate defect; the check must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=${1:?usage: run-withheld-wiring.sh <frameworks/base directory at the base commit of SOURCE.md>}
V=core/java/android/view
UI=packages/SystemUI/src/com/android/systemui
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
for f in $V/View.java $V/ViewGroup.java $V/AccessibilityInteractionController.java \
    core/java/android/widget/ToastPresenter.java $UI/statusbar/StatusBarIconView.java $UI/toast/ToastUI.java \
    $UI/statusbar/notification/collection/inflation/NotificationRowBinderImpl.java; do
  mkdir -p "$OUT/src/$(dirname "$f")"
  cp "$SRC/$f" "$OUT/src/$f"
done
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply "$T"/../patches/frameworks-base/0018-*.patch "$T"/../patches/frameworks-base/0019-*.patch "$T"/../patches/frameworks-base/0028-*.patch)
fi
W=$OUT/src/$V/View.java
G=$OUT/src/$V/ViewGroup.java
A=$OUT/src/$V/AccessibilityInteractionController.java
P=$OUT/src/core/java/android/widget/ToastPresenter.java
I=$OUT/src/$UI/statusbar/StatusBarIconView.java
U=$OUT/src/$UI/toast/ToastUI.java
B=$OUT/src/$UI/statusbar/notification/collection/inflation/NotificationRowBinderImpl.java
S=$OUT/src/$UI/statusbar/notification/PrivateSpaceA11y.java
touch "$S"
cp -r "$OUT/src" "$OUT/patched"
case "${MUTANT:-}" in
  "") ;;
  1) sed -i 's/if (mAttachInfo == null || isWithheldFromAccessibilityTree()) {/if (mAttachInfo == null || mWithheldFromAccessibility) {/' "$W" ;; # direct child bypasses withheld parent in includeForAccessibility
  2) perl -0pi -e 's/(public boolean dispatchPopulateAccessibilityEvent\(AccessibilityEvent event\) \{)\s*\/\/ ObliviOS[^\n]*\n\s*if \(isWithheldFromAccessibilityTree\(\)\) \{\s*return false;\s*\}/$1\n        if (mWithheldFromAccessibility) { return false; }/' "$W" ;; # direct child bypasses withheld parent in dispatchPopulateAccessibilityEvent
  3) perl -0pi -e 's/(public void sendAccessibilityEventUncheckedInternal\(AccessibilityEvent event\) \{)\s*\/\/ ObliviOS[^\n]*\n[^\n]*\n\s*if \(isWithheldFromAccessibilityTree\(\)\) \{\s*return;\s*\}/$1/' "$W" ;; # it sends events
  4) perl -0pi -e 's/\n\s*\/\/ ObliviOS \(PS-22\): what changes inside[^\n]*\n\s*if \(isWithheldFromAccessibilityTree\(\)\) \{\s*return;\s*\}//' "$W" ;; # its changes are announced
  5) sed -i 's/if (child.isWithheldFromAccessibility()) {/if (false) {/' "$G" ;; # no child is skipped (both loops)
  6) perl -0pi -e 's/(addChildrenForAccessibility\(ArrayList<View> outChildren\) \{.*?)if \(child\.isWithheldFromAccessibility\(\)\) \{\s*continue;\s*\}/$1/s' "$G" ;; # the node tree keeps it
  7) perl -0pi -e 's/(dispatchPopulateAccessibilityEventInternal\(AccessibilityEvent event\) \{.*?)if \(child\.isWithheldFromAccessibility\(\)\) \{\s*continue;\s*\}/$1/s' "$G" ;; # its text fills a parent event
  8) sed -i 's/ \&\& view.isShown()$/ \&\& view.isShown());/; /\&\& !view.isWithheldFromAccessibilityTree());/d' "$A" ;; # a service finds it by id or text
  9) perl -0pi -e 's/\n\s*\/\/ ObliviOS \(PS-22\): no event for a toast[^\n]*\n[^\n]*\n\s*if \(view\.isWithheldFromAccessibilityTree\(\)\) \{\s*return;\s*\}//' "$P" ;; # the toast event names the app
  10) sed -i 's/PrivateSpaceA11y.apply(row, mContext, entry.getSbn().getUser().getIdentifier());//' "$B" ;; # the row is not withheld
  11) sed -i 's/PrivateSpaceA11y.apply(this, mContext,/PrivateSpaceA11y.apply(new View(mContext), mContext,/' "$I" ;; # another view is withheld
  12) sed -i 's/PrivateSpaceA11y.apply(mToast.getView(), mContext, userHandle.getIdentifier());//' "$U" ;; # the toast is not withheld
  13) sed -i 's/ \&\& !ExtSettings.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY.get(context, userId);/;/' "$S" ;; # the owner'"'"'s switch is ignored
  14) sed -i 's/info != null \&\& info.isPrivateProfile()/info != null/' "$S" ;; # every user is treated as a space
  15) sed -i 's/view.setWithheldFromAccessibility(isClosed(context, userId));/;/g' "$S" ;; # a changed switch is not applied
  16) sed -i 's/false \/\* notifyForDescendants \*\/, sObserver, UserHandle.USER_ALL/false \/* notifyForDescendants *\/, sObserver, UserHandle.USER_SYSTEM/' "$S" ;; # only user 0'"'"'s switch is watched
  17) sed -i 's/if (context == null || userId < 0) {/if (false) {/' "$S" ;; # USER_ALL and USER_NULL reach getUserInfo
  18) sed -i 's/if (view != null && userId != null) {/if (true) {/' "$S" ;; # WeakHashMap GC null guard removed
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && diff -rq "$OUT/patched" "$OUT/src" >/dev/null; then echo "mutant changed nothing" >&2; exit 2; fi

fail() { echo "FAIL: $1" >&2; exit 1; }
# has <file> <method header regex> <needle regex> [indent]: the needle is inside the method, up to its closing brace
has() {
  perl -0e 'my ($f,$h,$n,$i)=@ARGV; $i//=4; local $/; open F,$f or die; $_=<F>; $h=qr/$h/; $n=qr/$n/; my $e="\n"." " x $i."}\n"; exit(!(/$h(.*?)\Q$e\E/s && $1 =~ $n))' "$1" "$2" "$3" "${4:-4}"
}
has_any() { perl -0ne 'exit(!/'"$2"'/s)' "$1" "$2"; }

# the flag and its walk
has "$W" 'public void setWithheldFromAccessibility\(boolean withheld\)' 'mWithheldFromAccessibility = withheld;\s+(?s:.*?)notifySubtreeAccessibilityStateChanged\(this, this,' || fail "the flag is not set, or the parent does not announce the change"
has "$W" 'public boolean isWithheldFromAccessibilityTree\(\)' 'current\.mWithheldFromAccessibility(?s:.*?)parent instanceof View \? \(View\) parent : null;' || fail "the flag is not read up the parents"
# 1: the node tree
has "$W" 'public boolean includeForAccessibility\(boolean considerDataSensitivity\)' 'mAttachInfo == null \|\| isWithheldFromAccessibilityTree\(\)\) \{\s+return false;(?s:.*?)FLAG_SERVICE_REQUESTS_INCLUDE_NOT_IMPORTANT_VIEWS' || fail "a withheld view or descendant is included, or the check comes after the importance"
has "$G" 'public void addChildrenForAccessibility\(ArrayList<View> outChildren\)' 'child\.isWithheldFromAccessibility\(\)\) \{\s+continue;\s+\}\s+if \(child\.includeForAccessibility\(\)\)' || fail "a withheld child is not skipped before it is looked through"
has "$A" 'private boolean isShown\(View view\)' '\&\& view\.isShown\(\)\s+\&\& !view\.isWithheldFromAccessibilityTree\(\)\);' || fail "a withheld view, or one below it, is shown to a service that asks for it"
# 2: the text of the events
has "$G" 'public boolean dispatchPopulateAccessibilityEventInternal\(AccessibilityEvent event\)' 'child\.isWithheldFromAccessibility\(\)\) \{\s+continue;\s+\}\s+if \(sRestrictViewGroupAccessibilityEventPopulation\)' || fail "a withheld child fills the event of its parent"
has "$W" 'public boolean dispatchPopulateAccessibilityEvent\(AccessibilityEvent event\)' 'if \(isWithheldFromAccessibilityTree\(\)\) \{\s+return false;\s+\}\s+if \(mAccessibilityDelegate != null\)' || fail "a withheld view or descendant fills its own event"
# 3: the events of the view and its announcements
has "$W" 'public void sendAccessibilityEventUncheckedInternal\(AccessibilityEvent event\)' '\A\s*(?s:.{0,300}?)if \(isWithheldFromAccessibilityTree\(\)\) \{\s+return;\s+\}\s+// Panes disappearing' || fail "a withheld view sends an event"
has "$W" 'public void notifyViewAccessibilityStateChangedIfNeeded\(int changeType\)' 'mAttachInfo == null\) \{\s+return;\s+\}\s+// ObliviOS \(PS-22\)[^\n]*\n\s+if \(isWithheldFromAccessibilityTree\(\)\) \{\s+return;' || fail "a change inside a withheld view is announced"
has "$P" 'public void trySendAccessibilityEvent\(View view, String packageName\)' 'if \(view\.isWithheldFromAccessibilityTree\(\)\) \{\s+return;\s+\}\s+final Context context' || fail "the toast event is sent for a withheld toast"
# 4: SystemUI sets the flag
has "$B" 'private void updateRow\(' 'PrivateSpaceA11y\.apply\(row, mContext, entry\.getSbn\(\)\.getUser\(\)\.getIdentifier\(\)\);' || fail "a notification row is not withheld"
has "$I" 'public void setNotification\(@Nullable StatusBarNotification notification,' 'mNotification = notification;(?s:.*?)PrivateSpaceA11y\.apply\(this, mContext,\s+notification != null \? notification\.getUser\(\)\.getIdentifier\(\)\s+: UserHandle\.USER_NULL\);' || fail "the icon of a notification is not withheld"
has_any "$U" 'PrivateSpaceA11y\.apply\(mToast\.getView\(\), mContext, userHandle\.getIdentifier\(\)\);\s+mToastLogger\.logOnShowToast(?s:.*?)mPresenter\.show\(mToast\.getView\(\)' || fail "a toast is not withheld before it is shown"
# 5: what closed means, and that a change of the switch is applied
has "$S" 'public static boolean isClosed\(Context context, int userId\)' 'if \(context == null \|\| userId < 0\) \{\s+return false;(?s:.*?)info != null && info\.isPrivateProfile\(\)\s+&& !ExtSettings\.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY\.get\(context, userId\);' || fail "a closed space is not a private profile whose switch is off, or a negative user id is looked up"
has "$S" 'public static void apply\(View view, Context context, int userId\)' 'if \(view == null \|\| context == null\) \{\s+return;\s+\}\s+view\.setWithheldFromAccessibility\(isClosed\(context, userId\)\);\s+sViews\.put\(view, userId\);' || fail "apply does not guard null or set the flag and remember the view"
has "$S" 'private static void observe\(Context context\)' 'if \(view != null && userId != null\) \{\s+view\.setWithheldFromAccessibility\(isClosed\(context, userId\)\);(?s:.*?)PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY\),\s+false /\* notifyForDescendants \*/, sObserver, UserHandle\.USER_ALL\);' || fail "a change of the switch of any user is not safely applied to the views shown"
echo "withheld wiring check: OK (18 points)"
