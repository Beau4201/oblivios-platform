#!/bin/bash
# A profile of the decoy is the decoy's (ADR-571): every gate that keeps the owner's data or a trace of a session away
# from the decoy, asked for each kind of user. The methods are cut out of their sources and run against the stubs below;
# the two DecoyUsers classes and DecoyWorld, where the tree has it, are compiled whole.
# Usage: run-decoy-world.sh <frameworks/base> <frameworks/opt/telephony> <packages/services/Mms>
#        <packages/services/Telephony> <packages/apps/Settings>, each with the patches
# A checkout on an older head than oblivios-<tag> ends with exit 1 and no message: read its files with
# git show oblivios-<tag>:<path> into a directory of its own.
# The last part asks the screens that tell the decoy session by the list of users that they may show.
set -euo pipefail
BASE=$1 OPT=$2 MMS=$3 PHONE=$4 SETTINGS=$5
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# stub <path below the source root> <the body of the file>
stub() { mkdir -p "$(dirname "$OUT/src/$1")"; printf 'package %s;\n%s\n' "$(dirname "$1" | tr / .)" "$2" > "$OUT/src/$1"; }
# The method of the file whose first line matches, up to the brace at the same indent.
cut_method() {
    awk -v p="$2" '!on && $0 ~ p { on = 1; found = 1; match($0, /^ */); e = substr($0, 1, RLENGTH) "}" }
        on { print } on && $0 == e { exit } END { exit !found }' "$1" | sed 's/^\( *\)private /\1/' \
        || { echo "no method $2 in $1" >&2; exit 1; }
}

stub android/annotation/Hide.java 'public @interface Hide {}'
stub android/content/Context.java 'public class Context {
    public <T> T getSystemService(Class<T> type) { return type.cast(new android.os.UserManager()); } }'
stub android/content/pm/UserInfo.java 'public class UserInfo {
    public static final int NO_PROFILE_GROUP_ID = -10000;
    public final int id; public final String userType; public int profileGroupId = NO_PROFILE_GROUP_ID;
    public UserInfo(int id, String userType) { this.id = id; this.userType = userType; }
    public boolean isProfile() { return userType.startsWith("profile."); }
    public boolean isAppSlotProfile() { return userType.equals("profile.SLOT"); }
    public boolean isPrivateProfile() { return userType.equals("profile.PRIVATE"); } }'
stub android/os/UserManager.java 'public class UserManager {
    public static final String USER_TYPE_FULL_OBLIVIOS_DECOY = "full.DECOY", USER_TYPE_PROFILE_PRIVATE = "profile.PRIVATE";
    public static final java.util.Map<Integer, android.content.pm.UserInfo> USERS = new java.util.HashMap<>();
    public static final java.util.List<android.content.pm.UserInfo> SHOWN = new java.util.ArrayList<>();
    public java.util.List<android.content.pm.UserInfo> getUsersForUiDisplay(boolean excludeDying) { return SHOWN; }
    public android.content.pm.UserInfo getUserInfo(int id) { return USERS.get(id); } }'
stub android/os/UserHandle.java 'public class UserHandle { public static final int USER_SYSTEM = 0; public static int calling;
    private final int id; public UserHandle(int id) { this.id = id; } public int getIdentifier() { return id; }
    public static int getCallingUserId() { return calling; } }'

sources=()
world=
if [ -f "$BASE/core/java/android/content/pm/DecoyWorld.java" ]; then
    sources+=("$BASE/core/java/android/content/pm/DecoyWorld.java")
    world='import android.content.pm.DecoyWorld;'
fi
sources+=("$OPT/src/java/com/android/internal/telephony/DecoyUsers.java")
sources+=("$MMS/src/com/android/mms/service/DecoyUsers.java")
stub com/android/internal/telephony/Bridge.java 'public class Bridge {
    public static boolean decoy(int user) { return DecoyUsers.isDecoy(new android.content.Context(), user); }
    public static boolean noMessages(int user) { return DecoyUsers.readsNoOwnerMessages(new android.content.Context(), user); } }'
stub com/android/mms/service/Bridge.java 'public class Bridge {
    public static boolean decoy(int user) { return DecoyUsers.isDecoy(new android.content.Context(), user); } }'

S=$BASE/services/core/java/com/android/server
{
    echo "import android.content.Context;
import android.content.pm.UserInfo;
import android.os.UserHandle;
import android.os.UserManager;
import java.util.*;
$world
@interface UserIdInt {}
class LocalServices { static <T> T getService(Class<T> type) { return type.cast(new UserManagerInternal()); } }
class UserManagerInternal { UserInfo getUserInfo(int id) { return UserManager.USERS.get(id); } }
class ProviderInfo { String packageName, name; }
class DecoyProviderRouting { static boolean isMessageStore(String p, String n) { return true; } }
class ProviderMap {"
    cut_method "$S/am/ProviderMap.java" 'static boolean hasOwnInstance\('
    echo '}
class MmsServiceBroker {'
    cut_method "$S/MmsServiceBroker.java" 'boolean hasOwnMessageStore\('
    echo '}
class UsageStatsIdle {'
    cut_method "$BASE/services/usage/java/com/android/server/usage/UsageStatsIdleService.java" 'boolean mayPersist\('
    echo '}
class Tripwire { final Map<Integer, Boolean> mDecoyUserCache = new HashMap<>(); final UserManagerInternal mUmi = new UserManagerInternal();'
    cut_method "$S/tripwire/TripwireService.java" 'boolean isDecoyUser\('
    echo '}
class UserController { UserInfo getUserInfo(int id) { return UserManager.USERS.get(id); }'
    cut_method "$S/am/UserController.java" 'boolean isDecoyTypeUser\('
    echo '}
class Users { UserInfo getUserInfoNoChecks(int id) { return UserManager.USERS.get(id); }'
    cut_method "$S/pm/UserManagerService.java" 'boolean keepsNoLoginTime\('
    echo '}
class Phone { final UserManager mUserManager = new UserManager();
    boolean refusesUssd(int user) {
        final UserHandle userHandle = new UserHandle(user);'
    # the statements of the USSD hook, up to and with the condition that refuses
    awk '/ObliviOS \(ADR-315\): a USSD request/ { on = 1; found = 1 } on { print } on && /USER_TYPE_FULL_OBLIVIOS_DECOY/ { exit }
        END { exit !found }' "$PHONE/src/com/android/phone/PhoneInterfaceManager.java"
    echo '            return true;
        }
        return false;
    }
}
class BatteryStatsHistory { static boolean hidden; static void setUserHidden(int userId, boolean hide) { hidden = hide; } }
class Start { UserInfo getUserInfo(int id) { return UserManager.USERS.get(id); }
    boolean hidesBatteryHistory(int userId) {
        final UserInfo userInfo = getUserInfo(userId);'
    # the statement of startUser that hides a user from the battery history
    awk '/BatteryStatsHistory\.setUserHidden\(userId,/ { on = 1; found = 1 } on { print } on && /\);$/ { exit }
        END { exit !found }' "$S/am/UserController.java"
    echo '        return BatteryStatsHistory.hidden;
    }
}
class Wallet { final UserManager mUserManager = new UserManager();'
    cut_method "$BASE/packages/SystemUI/src/com/android/systemui/qs/tiles/QuickAccessWalletTile.java" 'boolean isDecoySession\('
    echo '}
class MoveConfirm {'
    cut_method "$SETTINGS/src/com/android/settings/deviceinfo/StorageWizardMoveConfirm.java" 'boolean isDecoySession\('
    echo '}
class MigrateConfirm {'
    cut_method "$SETTINGS/src/com/android/settings/deviceinfo/StorageWizardMigrateConfirm.java" 'boolean isDecoySession\('
    echo '}
class HiddenUsers { static List<UserInfo> getShownUsers(UserManager um) { return UserManager.SHOWN; } }
class Utils {'
    cut_method "$SETTINGS/src/com/android/settings/Utils.java" 'public static boolean hasMultipleUsers\('
    echo '}'
    cat <<'EOF'
public class T {
    static int failed;
    static void add(int id, String type, int parent) {
        final UserInfo user = new UserInfo(id, type);
        user.profileGroupId = parent;
        UserManager.USERS.put(id, user);
    }
    static void check(String gate, int user, boolean expected, boolean got) {
        if (expected != got) { failed++; System.out.println("FAIL: " + gate + ", user " + user + ": " + got); }
    }
    public static void main(String[] args) {
        final int none = UserInfo.NO_PROFILE_GROUP_ID;
        add(0, "full.SYSTEM", 0);
        add(10, "full.SECONDARY", 10);
        add(11, "profile.PRIVATE", 10);
        add(12, "full.DECOY", 12);
        add(13, "profile.PRIVATE", 12);
        add(14, "profile.CLONE", 12);
        add(15, "profile.PRIVATE", 98); // its parent cannot be read
        add(16, "profile.SLOT", 0);
        final Set<Integer> decoys = Set.of(12, 13, 14, 15);
        for (int user : new int[] {0, 10, 11, 12, 13, 14, 15, 16, 99}) {
            final boolean decoy = decoys.contains(user), unknown = user == 99;
            check("own message store (ProviderMap)", user, decoy || user == 16,
                    ProviderMap.hasOwnInstance(new ProviderInfo(), user));
            UserHandle.calling = user;
            check("own message store (MmsServiceBroker)", user, decoy || user == 16, MmsServiceBroker.hasOwnMessageStore());
            check("persisted usage job", user, !decoy && !unknown, UsageStatsIdle.mayPersist(user));
            check("left out by Tripwire", user, decoy, new Tripwire().isDecoyUser(user));
            check("no process record", user, decoy, new UserController().isDecoyTypeUser(user));
            if (!unknown) {
                check("no battery history", user, decoy || user == 11, new Start().hidesBatteryHistory(user));
            }
            if (!unknown) {
                check("no login time", user, decoy || user == 11, new Users().keepsNoLoginTime(UserManager.USERS.get(user)));
            }
            check("SMS as the decoy", user, decoy || unknown, com.android.internal.telephony.Bridge.decoy(user));
            check("reads no message of the owner", user, decoy || unknown || user == 16,
                    com.android.internal.telephony.Bridge.noMessages(user));
            check("MMS as the decoy", user, decoy || unknown, com.android.mms.service.Bridge.decoy(user));
            check("no USSD", user, decoy || unknown, new Phone().refusesUssd(user));
        }
        // the list that a screen may show: the decoy's own session starts with the decoy, another one never does
        for (int[] shown : new int[][] {{12}, {12, 13}, {0}, {0, 11}, {0, 10, 12}, {}}) {
            UserManager.SHOWN.clear();
            for (int user : shown) {
                UserManager.SHOWN.add(UserManager.USERS.get(user));
            }
            final boolean session = shown.length > 0 && shown[0] == 12;
            final int size = shown.length * 100 + (shown.length == 0 ? 0 : shown[0]);
            check("decoy session (Wallet tile), list", size, session, new Wallet().isDecoySession());
            check("decoy session (move to storage), list", size, session,
                    new MoveConfirm().isDecoySession(new UserManager()));
            check("decoy session (migrate storage), list", size, session,
                    new MigrateConfirm().isDecoySession(new UserManager()));
        }
        // what an app that adds an account is told, from the owner's session: the decoy and its profiles count for none
        for (int[] shown : new int[][] {{0}, {0, 12}, {0, 12, 13}, {0, 12, 14}, {0, 12, 15}, {0, 16}, {0, 10}, {0, 10, 11}}) {
            UserManager.SHOWN.clear();
            int code = 0;
            for (int user : shown) {
                UserManager.SHOWN.add(UserManager.USERS.get(user));
                code = code * 100 + user;
            }
            check("multiple users (Settings), list", code, Arrays.stream(shown).anyMatch(user -> user == 10),
                    Utils.hasMultipleUsers(new Context()));
        }
        // and from the decoy session, as an ordinary user with the same profiles is told (REB-203)
        for (int[] shown : new int[][] {{12}, {12, 13}, {12, 14}}) {
            UserManager.SHOWN.clear();
            int code = 0;
            for (int user : shown) {
                UserManager.SHOWN.add(UserManager.USERS.get(user));
                code = code * 100 + user;
            }
            check("multiple users (Settings, decoy session), list", code,
                    Arrays.stream(shown).anyMatch(user -> user == 14), Utils.hasMultipleUsers(new Context()));
        }
        System.out.println(failed == 0 ? "DecoyWorld: OK" : "DecoyWorld: " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
EOF
} > "$OUT/T.java"

javac --release 17 -nowarn -d "$OUT/classes" $(find "$OUT/src" -name '*.java') "${sources[@]}" "$OUT/T.java"
java -ea -cp "$OUT/classes" T
