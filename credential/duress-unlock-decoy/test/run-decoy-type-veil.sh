#!/bin/bash
# Runs the real UserInfo, and DecoyTypeVeil where the tree has it, on the host (DecoyTypeVeilTest.java). Everything
# around the two is a stub, written below. Usage: run-decoy-type-veil.sh <frameworks/base with the patches> [one test]
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
P=$1/core/java/android/content/pm
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# stub <path below the source root> <the body of the file>
stub() { mkdir -p "$(dirname "$OUT/src/$1")"; printf 'package %s;\n%s\n' "$(dirname "$1" | tr / .)" "$2" > "$OUT/src/$1"; }

for name in Hide NonNull Nullable TestApi UserIdInt; do
    stub "android/annotation/$name.java" "public @interface $name {}"
done
for name in RavenwoodKeepWholeClass RavenwoodThrow; do
    stub "android/ravenwood/annotation/$name.java" "public @interface $name {}"
done
stub android/annotation/FlaggedApi.java 'public @interface FlaggedApi { String value(); }'
stub android/annotation/IntDef.java 'public @interface IntDef { boolean flag() default false; String[] prefix() default {}; int[] value() default {}; }'
stub android/compat/annotation/UnsupportedAppUsage.java 'public @interface UnsupportedAppUsage { int maxTargetSdk() default 0; long trackingBug() default 0; }'
stub com/android/internal/annotations/VisibleForTesting.java 'public @interface VisibleForTesting {}'
stub com/android/internal/R.java 'public final class R { public static final class bool {
    public static final int config_canSwitchToHeadlessSystemUser = 1, config_isMainUserPermanentAdmin = 2,
            config_supportManagedProfileOnNonMainUser = 3, config_supportProfilesOnNonMainUser = 4,
            config_showUserSwitcherByDefault = 5; } }'
stub android/content/res/Resources.java 'public class Resources {
    public static final java.util.Set<Integer> ON = new java.util.HashSet<>();
    public static Resources getSystem() { return new Resources(); } public boolean getBoolean(int id) { return ON.contains(id); } }'
stub android/util/DebugUtils.java 'public class DebugUtils {
    public static String flagsToString(Class<?> c, String prefix, int flags) { return Integer.toHexString(flags); } }'
stub android/os/Binder.java 'public class Binder { public static int uid;
    public static java.util.concurrent.CountDownLatch cleared = new java.util.concurrent.CountDownLatch(0);
    private static final ThreadLocal<Boolean> SYSTEM = ThreadLocal.withInitial(() -> false);
    public static int getCallingUid() { return SYSTEM.get() ? 1000 : uid; }
    public static long clearCallingIdentity() { final long was = SYSTEM.get() ? 1 : 0; SYSTEM.set(true);
        cleared.countDown(); try { cleared.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) {}
        return was; }
    public static void restoreCallingIdentity(long token) { SYSTEM.set(token == 1); } }'
stub android/os/Process.java 'public class Process { public static final int SYSTEM_UID = 1000, SHELL_UID = 2000; }'
stub android/os/Build.java 'public class Build { public static boolean IS_DEBUGGABLE; }'
stub android/os/Flags.java 'public final class Flags { public static final String FLAG_ALLOW_PRIVATE_PROFILE = ""; }'
stub android/multiuser/Flags.java 'public final class Flags { public static final String FLAG_SUPPORT_COMMUNAL_PROFILE = "";
    public static boolean forAll;
    public static boolean privateProfilesForAll() { return forAll; } public static boolean profilesForAll() { return forAll; }
    public static boolean restrictedProfilesForAdmins() { return false; }
    public static boolean disablePrecreatedUsers() { return true; } }'
stub android/os/UserHandle.java 'public class UserHandle { public static final int USER_NULL = -10000, USER_SYSTEM = 0;
    public static UserHandle of(int id) { return new UserHandle(); }
    public static int getAppId(int uid) { return uid % 100000; } }'
stub android/os/Parcelable.java 'public interface Parcelable { int describeContents(); void writeToParcel(Parcel dest, int flags);
    interface Creator<T> { T createFromParcel(Parcel source); T[] newArray(int size); } }'
stub android/os/Parcel.java 'public class Parcel {
    private final java.util.ArrayList<Object> values = new java.util.ArrayList<>(); private int at;
    public void setDataPosition(int position) { at = position; }
    public void writeInt(int v) { values.add(v); } public void writeLong(long v) { values.add(v); }
    public void writeBoolean(boolean v) { values.add(v); } public void writeString8(String v) { values.add(v); }
    public int readInt() { return (Integer) values.get(at++); } public long readLong() { return (Long) values.get(at++); }
    public boolean readBoolean() { return (Boolean) values.get(at++); }
    public String readString8() { return (String) values.get(at++); } }'
{
    echo 'package android.os; public class UserManager {'
    n=0
    for type in USER_TYPE_FULL_DEMO USER_TYPE_FULL_GUEST USER_TYPE_FULL_RESTRICTED USER_TYPE_FULL_SECONDARY \
            USER_TYPE_FULL_OBLIVIOS_DECOY USER_TYPE_PROFILE_MANAGED USER_TYPE_PROFILE_PRIVATE USER_TYPE_PROFILE_CLONE \
            USER_TYPE_SYSTEM_HEADLESS USER_TYPE_FULL_SYSTEM; do
        echo "    public static final String $type = \"$type\";"
    done
    for kind in AppSlotProfile CloneProfile CommunalProfile DedicatedTask Demo Guest PrivateProfile \
            Restricted SupervisingProfile; do
        echo "    public static boolean isUserType$kind(String type) { return false; }"
    done
    echo '    public static boolean isUserTypeManagedProfile(String type) { return USER_TYPE_PROFILE_MANAGED.equals(type); }'
    echo '    public static final String DISALLOW_USER_SWITCH = "no_user_switch";'
    echo '    public static boolean supportsMultipleUsers() { return true; }'
    echo '    public static boolean isDeviceInDemoMode(Object context) { return false; }'
    echo '    public static final int MAX_USER_NAME_LENGTH = 100, USER_OPERATION_ERROR_UNKNOWN = 1,'
    echo '            USER_OPERATION_ERROR_MAX_USERS = 6, USER_OPERATION_ERROR_LOW_STORAGE = 5,'
    echo '            USER_OPERATION_ERROR_DISABLED_USER = 9, USER_OPERATION_ERROR_FEATURE_UNSUPPORTED = 10;'
    echo '    public static final class CheckedUserOperationException extends Exception {'
    echo '        public final int code; public CheckedUserOperationException(int code) { this.code = code; } }'
    echo '    public static void logStaticDeprecation() {} }'
} > "$OUT/src/android/os/UserManager.java"

sources=("$P/UserInfo.java")
veil=
if [ -f "$P/DecoyTypeVeil.java" ]; then
    sources+=("$P/DecoyTypeVeil.java")
    veil='import android.content.pm.DecoyTypeVeil;'
fi
if [ -f "$P/DecoyWorld.java" ]; then
    sources+=("$P/DecoyWorld.java")
    veil+=$'\nimport android.content.pm.DecoyWorld;'
fi

# The methods of UserManagerService that answer how many users of a type there are, and which, cut out of the source.
S=$1/services/core/java/com/android/server/pm/UserManagerService.java
# method <the start of its declaration, a regular expression> [last line]: up to the brace that closes it, or up
# to the first line that holds [last line]
method() {
    START="^    $1" END_AT="${2:-^    \}}" awk '$0 ~ ENVIRON["START"] { on = 1; found = 1 } on { print }
            on && $0 ~ ENVIRON["END_AT"] { done = 1; exit } END { exit !(found && done) }' "$S" \
        || { echo "no method: $1" >&2; exit 1; }
}
{
    echo "package org.oblivios.test;
import android.content.pm.UserInfo;
import android.multiuser.Flags;
import android.os.Binder;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
$veil
import java.util.ArrayList;
import java.util.List;
@interface UserIdInt {}
@interface UserInfoFlag {}
@interface CanBeNULL {}
@interface NonNull {}
@interface Nullable {}
final class TimingsTraceAndSlog {}
final class DeviceStorageMonitorInternal { boolean isMemoryLow() { return false; } }
final class LocalServices { static DeviceStorageMonitorInternal getService(Class<?> c) { return new DeviceStorageMonitorInternal(); } }
final class UserTypeDetails {
    int getDefaultUserInfoFlags() { return UserInfo.FLAG_FULL; }
    boolean isProfile() { return false; } boolean isProfileParentRequired() { return false; }
    final String name; final int max; final boolean counted;
    UserTypeDetails(String name, int max, boolean counted) { this.name = name; this.max = max; this.counted = counted; }
    String getName() { return name; } int getMaxAllowed() { return max; } boolean isSystem() { return false; }
    boolean supportsSwitchTo() { return true; } boolean isSubjectToSwitchableUserMax() { return counted; }
}
final class UserData { final UserInfo info; UserData(UserInfo info) { this.info = info; } }
final class Users {
    static int maxSwitchable = 4;
    int current;
    final Object mUsersLock = new Object();
    final Rows mUsers = new Rows();
    final Removing mRemovingUserIds = new Removing();
    final java.util.Map<String, UserTypeDetails> mUserTypes = java.util.Map.of(
            UserManager.USER_TYPE_FULL_SECONDARY, new UserTypeDetails(UserManager.USER_TYPE_FULL_SECONDARY, 3, true),
            UserManager.USER_TYPE_FULL_SYSTEM, new UserTypeDetails(UserManager.USER_TYPE_FULL_SYSTEM, 1, true),
            UserManager.USER_TYPE_FULL_OBLIVIOS_DECOY,
            new UserTypeDetails(UserManager.USER_TYPE_FULL_OBLIVIOS_DECOY, 1, false));
    static final class Rows extends ArrayList<UserData> { UserData valueAt(int i) { return get(i); } }
    static final class Removing { boolean get(int id) { return false; } }
    void add(int id, String type) { mUsers.add(new UserData(new UserInfo(id, \"\", null, UserInfo.FLAG_FULL, type))); }
    UserInfo info(int id) { return getUserInfoLU(id); }
    void addProfile(int id, String type, int parent) {
        final UserInfo profile = new UserInfo(id, null, null, UserInfo.FLAG_PROFILE, type);
        profile.profileGroupId = parent;
        info(parent).profileGroupId = parent;
        mUsers.add(new UserData(profile));
    }
    private UserInfo getUserInfoLU(int id) { for (UserData d : mUsers) if (d.info.id == id) return d.info; return null; }
    private String getUserTypeNoChecks(int id) { return getUserInfoLU(id).userType; }
    private UserTypeDetails getUserTypeDetails(UserInfo info) { return mUserTypes.get(info.userType); }
    private int getCurrentUserId() { return current; }
    private List<UserInfo> getUsers(boolean excludeDying) { return mUsers.stream().map(d -> d.info).toList(); }
    private boolean isUserTypeSupported(UserTypeDetails details) { return true; }
    private static boolean isCreationOverrideEnabled() { return false; }
    private void checkCreateUsersPermission(String why) {}
    private void checkQueryOrCreateUsersPermission(String why) {}
    private void checkManageUsersPermission(String why) {}
    private boolean isDeviceCurrentlyLocked() { return false; }
    private boolean hasUserRestriction(String restriction, int userId) { return false; }
    static final String DISALLOW_USER_SWITCH = UserManager.DISALLOW_USER_SWITCH;
    final Context mContext = new Context();
    static final class Context { Object getContentResolver() { return null; } }
    static final class Resources { boolean getBoolean(int id) { return true; } }
    private Resources getContextResources() { return new Resources(); }
    static final class Settings { static final class Global { static final String USER_SWITCHER_ENABLED = \"\";
        static int getInt(Object resolver, String name, int fallback) { return 1; } } }"
    method 'boolean isUserSwitcherEnabled\(@UserIdInt int userId'
    method 'public boolean isMainForUiDisplay\('
    method 'public @NonNull List<UserInfo> getUsersForUiDisplay\('
    method 'public boolean isUserOfType\('
    method 'public int getCurrentAllowedNumberOfUsers\('
    method 'private boolean canAddMoreUsersOfType\('
    method 'public int getRemainingCreatableUserCount\('
    method 'private int getRemainingCreatableUserCount\('
    method 'private int getNumberOfUsersOfType\('
    method 'public boolean canAddMoreUsersOfType\('
    method 'private boolean isUserTypeSubjectToSwitchableUserMaximum\(UserTypeDetails'
    method 'private boolean isUserTypeSubjectToSwitchableUserMaximum\(UserInfo'
    method 'private int getSwitchableUsersForQuotaCountLU\('
    # The creation up to the number of the new user; the user is added here, as the rest of the method does.
    echo '    final Object mPackagesLock = new Object(); boolean mForceEphemeralUsers;
    static final int USER_OPERATION_ERROR_UNKNOWN = UserManager.USER_OPERATION_ERROR_UNKNOWN;
    static String truncateString(String s, int max) { return s; }
    static boolean checkUserTypeConsistency(int flags) { return true; }
    boolean isUserTypeEnabled(UserTypeDetails d) { return true; }
    boolean doSystemFeaturesSupportUserType(String type) { return true; }
    boolean isUserTypeEligibleForPreCreation(UserTypeDetails d) { return false; }
    UserInfo convertPreCreatedUserIfPossible(String type, int flags, String name, Object token) { return null; }
    UserData getUserDataLU(int id) { return null; }
    int getMainUserIdUnchecked() { return UserHandle.USER_NULL; }
    boolean canAddMoreProfilesToUser(UserTypeDetails d, int parent) { return true; }
    boolean canHaveRestrictedProfileNoChecks(int parent) { return true; }
    int next = 20;
    int getNextAvailableId() { return next++; }
    static void throwCheckedUserOperationException(String message, int code)
            throws UserManager.CheckedUserOperationException { throw new UserManager.CheckedUserOperationException(code); }
    void create(String type) throws UserManager.CheckedUserOperationException {
        createUserInternalUncheckedNoTracing("u", type, 0, UserHandle.USER_NULL, false, null, null, null, null); }'
    method 'private @NonNull UserInfo createUserInternalUncheckedNoTracing\(' 'userId = getNextAvailableId\(\);'
    echo '                add(userId, userType);
                return null;
            }
        } finally {
            Binder.restoreCallingIdentity(ident);
        }
    }'
    echo '}'
} | sed 's/UserManager\.getMaxSwitchableUsers()/maxSwitchable/' > "$OUT/Users.java"

javac --release 17 -nowarn -d "$OUT/classes" $(find "$OUT/src" -name '*.java') "${sources[@]}" "$T/DecoyTypeVeilTest.java" \
    "$OUT/Users.java" "$T/DecoyTypeTwinTest.java" "$T/DecoyCreationQuotaTest.java"
failed=0
for test in ${2:-DecoyTypeVeilTest DecoyTypeTwinTest DecoyCreationQuotaTest}; do
    java -ea -cp "$OUT/classes" "org.oblivios.test.$test" || failed=1
done
exit $failed
