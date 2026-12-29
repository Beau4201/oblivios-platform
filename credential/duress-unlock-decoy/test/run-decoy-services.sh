#!/bin/bash
# Two services that work for every user, asked for a decoy (REB-155, REB-156). The method is cut out of its source and
# runs against the stubs below.
#   mms:       MmsService.sendMessage starts no message upgrade for a decoy or a user that cannot be read.
#   appsearch: AppSearchMaintenanceService.isPersistable keeps no job of a decoy, of a removed user or of a failed lookup.
# Usage: run-decoy-services.sh mms|appsearch <packages/services/Mms or packages/modules/AppSearch with the patches>
set -euo pipefail
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# The method of the file whose first line matches, up to the brace at the same indent.
cut_method() { awk -v p="$2" '!on && $0 ~ p { on = 1; match($0, /^ */); e = substr($0, 1, RLENGTH) "}" } on { print } on && $0 == e { exit }' "$1"; }

case $1 in
mms)
    {
        echo 'import java.util.*; import java.util.concurrent.*; import java.util.function.*;
class Uri {} class Bundle {} class PendingIntent {}
class Context { Context getApplicationContext() { return this; } }
class Flags { static boolean on; static boolean messagePromotion() { return on; } }
class LogUtil { static void d(String s) {} }
class DecoyUsers { static boolean isDecoy(Context c, int user) { return user == 12 || user == 13; } } // the decoy, unreadable
class MessageUpgradeController { static List<Integer> workers = new ArrayList<>();
    static boolean isMessageUpgradeSupportedForPackage(Context c, int user, String p, boolean log) { workers.add(user); return true; }
    static void upgradeMessage(Context c, int user, Uri u, List<?> s, List<?> d, Executor e, IntConsumer r) { r.accept(0); } }
class MmsService extends Context {
    static final int UPGRADE_STATUS_ACCEPTED = 1; static int sent;
    static String formatCrossStackMessageId(long id) { return ""; }
    void enforceSystemUid() {}
    Uri persistPendingMmsIfRequired(Uri u, int user, String c) { return DecoyUsers.isDecoy(this, user) ? null : new Uri(); }
    class Stub {
        void sendMessageWithoutUpgrade(int s, int user, String p, Uri u, String l, Bundle b, PendingIntent i, long m,
                String a, boolean minted) { sent++; }'
        cut_method "$2/src/com/android/mms/service/MmsService.java" 'public void sendMessage\('
        echo '    }
    public static void main(String[] args) {
        int failed = 0;
        for (boolean on : new boolean[] {true, false}) for (int user : new int[] {0, 10, 12, 13}) {
            Flags.on = on; sent = 0; MessageUpgradeController.workers.clear();
            new MmsService().new Stub().sendMessage(1, user, "app", new Uri(), "", null, null, 1, null);
            List<Integer> workers = on && user < 12 ? List.of(user) : List.of();
            if (sent != 1 || !MessageUpgradeController.workers.equals(workers)) {
                failed++;
                System.out.println("FAIL: user " + user + ", promotion " + on + ": sent " + sent + ", a worker for "
                        + MessageUpgradeController.workers);
            }
        }
        System.out.println(failed == 0 ? "OK" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}'
    } > "$OUT/T.java"
    MAIN=MmsService ;;
appsearch)
    {
        echo 'import java.util.*;
@interface NonNull {} @interface UserIdInt {}
record UserHandle(int id) { static UserHandle of(int id) { return new UserHandle(id); } }
class UserManager { static final String USER_TYPE_FULL_OBLIVIOS_DECOY = "decoy"; final int user; UserManager(int u) { user = u; }
    static Map<Integer, String> users; static boolean broken;
    boolean isUserOfType(String t) { if (broken) throw new RuntimeException(); return t.equals(users.get(user)); }
    List<UserHandle> getUserHandles(boolean excludeDying) { if (excludeDying) throw new AssertionError();
        return users.keySet().stream().map(UserHandle::of).toList(); } }
class Context { int user; Context createContextAsUser(UserHandle u, int flags) { Context c = new Context(); c.user = u.id(); return c; }
    <T> T getSystemService(Class<T> c) { return c.cast(new UserManager(user)); } }
class AppSearchMaintenanceService {'
        cut_method "$2/service/java/com/android/server/appsearch/AppSearchMaintenanceService.java" 'static boolean isPersistable\('
        echo '    static int failed;
    static void check(String who, int user, boolean kept) {
        if (isPersistable(new Context(), user) != kept) { failed++; System.out.println("FAIL: a job of " + who + (kept ? " is not kept" : " is kept")); }
    }
    public static void main(String[] args) {
        UserManager.users = Map.of(0, "system", 10, "secondary", 12, "decoy");
        check("the owner", 0, true); check("a secondary user", 10, true); check("the decoy", 12, false);
        check("a removed decoy", 13, false);
        UserManager.broken = true; check("a user that cannot be read", 0, false);
        System.out.println(failed == 0 ? "OK" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}'
    } > "$OUT/T.java"
    MAIN=AppSearchMaintenanceService ;;
*) sed -n '2,7p' "$0"; exit 2 ;;
esac
javac --release 17 -nowarn -d "$OUT" "$OUT/T.java"
java -ea -cp "$OUT" "$MAIN"
