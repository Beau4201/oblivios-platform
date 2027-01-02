#!/bin/bash
# No package of a Private Space enters the battery statistics by name (PSP-006): the history and the daily file are on
# disk and outlive the space. The two statements of BroadcastController that name a package and the gate of
# PackageMetrics that they ask are cut out of their sources; the classes around them are stubs.
# Usage: run-package-history.sh <frameworks/base with the patches>
set -euo pipefail
S=$1/services/core/java/com/android/server
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# The block of the file whose first line matches, up to the brace at the same indent.
cut_block() {
    awk -v p="$2" '!on && $0 ~ p { on = 1; found = 1; match($0, /^ */); e = substr($0, 1, RLENGTH) "}" }
        on { print } on && $0 == e { exit } END { exit !found }' "$1" \
        || { echo "no block $2 in $1" >&2; exit 1; }
}

{
    cat <<'EOF'
import java.util.*;
@interface Nullable {}
class UserHandle { static final int USER_ALL = -1; }
class UserInfo { final boolean privateProfile; UserInfo(boolean p) { privateProfile = p; }
    boolean isPrivateProfile() { return privateProfile; } }
class UserManagerInternal { static final Map<Integer, UserInfo> USERS = new HashMap<>();
    UserInfo getUserInfo(int id) { return USERS.get(id); } }
class LocalServices { static <T> T getService(Class<T> type) { return type.cast(new UserManagerInternal()); } }
class PrivateSpaceStats { static boolean seen = true; static boolean isSeen() { return seen; } }
class RemoteException extends Exception {}
class ApplicationInfo { long longVersionCode = 7; }
class AppGlobals { static PackageManager getPackageManager() { return new PackageManager(); } }
class PackageManager { ApplicationInfo getApplicationInfo(String name, long flags, int user) throws RemoteException {
    return new ApplicationInfo(); } }
class Uri { String getSchemeSpecificPart() { return "space.app"; } }
class Intent { static final String EXTRA_REPLACING = "r", ACTION_PACKAGE_ADDED = "added";
    Uri getData() { return new Uri(); } boolean getBooleanExtra(String key, boolean fallback) { return fallback; } }
class Stats { final List<String> named = new ArrayList<>();
    void notePackageInstalled(String name, long version) { named.add("installed " + name); }
    void notePackageUninstalled(String name) { named.add("uninstalled " + name); } }
class Any { void removeUriPermissionsForPackage(String p, int u, boolean a, boolean b) {}
    void removeRecentTasksByPackageName(String p, int u) {} void forceStopPackageLocked(String p, int u) {}
    void onPackageUninstalled(String p, int u) {} void onPackageAdded(String p, boolean replacing) {} }
class Service { final Stats mBatteryStatsService = new Stats();
    final Any mUgmInternal = new Any(), mAtmInternal = new Any(), mServices = new Any(); }
class PackageMetrics {
EOF
    cut_block "$S/pm/PackageMetrics.java" 'static boolean mayFailInPrivateSpace\('
    cut_block "$S/pm/PackageMetrics.java" 'public static boolean mayTellOfPrivateSpace\(int'
    cat <<'EOF'
}
public class T {
    static final int STOCK_PM_FLAGS = 0;
    static final Service mService = new Service();
    static void removed(String ssp, int userId) {
        final boolean fullUninstall = true;
EOF
    cut_block "$S/am/BroadcastController.java" '^ *if \(fullUninstall\) \{$'
    cat <<'EOF'
    }
    static void added(int userId) {
        final Intent intent = new Intent();
        switch (Intent.ACTION_PACKAGE_ADDED) {
EOF
    cut_block "$S/am/BroadcastController.java" 'case Intent.ACTION_PACKAGE_ADDED: \{'
    cat <<'EOF'
        }
    }
    static int failed;
    static void check(String what, int user, boolean named) {
        final List<String> got = mService.mBatteryStatsService.named;
        final List<String> expected = named ? List.of("installed space.app", "uninstalled space.app") : List.of();
        if (!got.equals(expected)) { failed++; System.out.println("FAIL: " + what + ", user " + user + ": " + got); }
        got.clear();
    }
    static void both(String what, int user, boolean named) {
        added(user);
        removed("space.app", user);
        check(what, user, named);
    }
    public static void main(String[] args) {
        UserManagerInternal.USERS.put(0, new UserInfo(false));
        UserManagerInternal.USERS.put(10, new UserInfo(false));
        UserManagerInternal.USERS.put(13, new UserInfo(true));
        both("the owner", 0, true);
        both("a secondary user", 10, true);
        both("a Private Space", 13, false);
        both("a removed or unknown user", 99, false);
        both("all users once a space was seen", UserHandle.USER_ALL, false);
        PrivateSpaceStats.seen = false;
        both("all users, never a space", UserHandle.USER_ALL, true);
        System.out.println(failed == 0 ? "PackageHistory: OK" : "PackageHistory: " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
EOF
} > "$OUT/T.java"

javac --release 17 -nowarn -d "$OUT/classes" "$OUT/T.java"
java -ea -cp "$OUT/classes" T
