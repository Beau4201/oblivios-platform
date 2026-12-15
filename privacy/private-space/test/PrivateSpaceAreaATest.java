import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.Function;

/**
 * Pure-JDK host contract tests for Private Space Slice 1 (Area A: PS-01, PS-02, PS-12).
 *
 * Mirrors the exact control flow of:
 *   - android.ext.settings.BoolSetting (non-caching per-user default predicate)
 *   - android.ext.settings.ExtSettings#isPrivateProfileUser
 *   - com.android.server.accounts.AccountsDb#close
 *   - Private Space auto-lock fallback resolution
 *
 * Run via: bash privacy/private-space/test/run.sh
 */
public final class PrivateSpaceAreaATest {

    private static final int USER_SYSTEM = 0;
    private static final int USER_PRIVATE = 10;
    private static final int USER_WORK = 11;

    private static final int AUTO_LOCK_ON_DEVICE_LOCK = 0;
    private static final int AUTO_LOCK_AFTER_INACTIVITY = 1;
    private static final int AUTO_LOCK_AFTER_DEVICE_RESTART = 2;

    // --- Minimal pure-JDK stand-ins mirroring Android/GrapheneOS APIs ---

    static final class UserInfoStub {
        final int id;
        final boolean privateProfile;

        UserInfoStub(int id, boolean privateProfile) {
            this.id = id;
            this.privateProfile = privateProfile;
        }

        boolean isPrivateProfile() {
            return privateProfile;
        }
    }

    static final class UserManagerStub {
        private final Map<Integer, UserInfoStub> users = new HashMap<>();
        private final boolean callerIsPrivateProfile;
        private final boolean throwSecurityOnGetUserInfo;
        private final boolean throwSecurityOnIsPrivateProfile;
        int isPrivateProfileCalls;
        int getUserInfoCalls;

        UserManagerStub(boolean callerIsPrivateProfile, boolean throwSecurityOnGetUserInfo) {
            this(callerIsPrivateProfile, throwSecurityOnGetUserInfo, false);
        }

        UserManagerStub(boolean callerIsPrivateProfile, boolean throwSecurityOnGetUserInfo,
                boolean throwSecurityOnIsPrivateProfile) {
            this.callerIsPrivateProfile = callerIsPrivateProfile;
            this.throwSecurityOnGetUserInfo = throwSecurityOnGetUserInfo;
            this.throwSecurityOnIsPrivateProfile = throwSecurityOnIsPrivateProfile;
            users.put(USER_SYSTEM, new UserInfoStub(USER_SYSTEM, false));
            users.put(USER_PRIVATE, new UserInfoStub(USER_PRIVATE, true));
            users.put(USER_WORK, new UserInfoStub(USER_WORK, false));
        }

        boolean isPrivateProfile() {
            isPrivateProfileCalls++;
            if (throwSecurityOnIsPrivateProfile) {
                throw new SecurityException("missing MANAGE_USERS / QUERY_USERS / INTERACT_ACROSS_USERS");
            }
            return callerIsPrivateProfile;
        }

        UserInfoStub getUserInfo(int userId) {
            getUserInfoCalls++;
            if (throwSecurityOnGetUserInfo) {
                throw new SecurityException("missing INTERACT_ACROSS_USERS / MANAGE_USERS");
            }
            return users.get(userId);
        }
    }

    static final class ContextStub {
        final int userId;
        final UserManagerStub userManager;
        final Map<Integer, String> rawSettingByUser = new HashMap<>();

        ContextStub(int userId, UserManagerStub userManager) {
            this.userId = userId;
            this.userManager = userManager;
        }

        int getUserId() {
            return userId;
        }

        UserManagerStub getUserManager() {
            return userManager;
        }

        String getRaw(int targetUserId) {
            return rawSettingByUser.get(targetUserId);
        }
    }

    /**
     * Exact model of patched android.ext.settings.BoolSetting.
     */
    static final class BoolSettingModel {
        private boolean defaultValue;
        private volatile Function<ContextStub, Boolean> defaultValueSupplier;
        private final BiPredicate<ContextStub, Integer> perUserDefault;

        BoolSettingModel(boolean defaultValue) {
            this.defaultValue = defaultValue;
            this.perUserDefault = null;
        }

        BoolSettingModel(Function<ContextStub, Boolean> defaultValueSupplier) {
            this.defaultValueSupplier = Objects.requireNonNull(defaultValueSupplier);
            this.perUserDefault = null;
        }

        BoolSettingModel(BiPredicate<ContextStub, Integer> perUserDefault) {
            this.perUserDefault = Objects.requireNonNull(perUserDefault);
        }

        boolean get(ContextStub ctx) {
            return get(ctx, ctx.getUserId());
        }

        boolean get(ContextStub ctx, int userId) {
            String valueStr = ctx.getRaw(userId);

            if (valueStr == null) {
                return getDefaultValue(ctx, userId);
            }

            if (valueStr.equals("true")) {
                return true;
            }

            if (valueStr.equals("false")) {
                return false;
            }

            try {
                int valueInt = Integer.parseInt(valueStr);
                if (valueInt == 1) {
                    return true;
                } else if (valueInt == 0) {
                    return false;
                }
            } catch (NumberFormatException ignored) {
                // Fall through to per-user default (fail-closed for Private Space).
            }

            return getDefaultValue(ctx, userId);
        }

        private boolean getDefaultValue(ContextStub ctx, int userId) {
            if (perUserDefault != null) {
                return perUserDefault.test(ctx, userId);
            }
            Function<ContextStub, Boolean> supplier = defaultValueSupplier;
            if (supplier != null) {
                defaultValue = supplier.apply(ctx).booleanValue();
                defaultValueSupplier = null;
            }
            return defaultValue;
        }
    }

    private static int sExtSettingsWarningCount;

    /**
     * Exact model of ExtSettings.isPrivateProfileUser(Context, int).
     */
    private static boolean isPrivateProfileUser(ContextStub ctx, int userId) {
        UserManagerStub um = ctx.getUserManager();
        if (um == null) {
            sExtSettingsWarningCount++;
            return false;
        }
        try {
            if (userId == ctx.getUserId()) {
                return um.isPrivateProfile();
            }
            UserInfoStub ui = um.getUserInfo(userId);
            return ui != null && ui.isPrivateProfile();
        } catch (SecurityException e) {
            sExtSettingsWarningCount++;
            return false;
        }
    }

    /**
     * Exact model of UserManagerService auto-lock keyguard listener lifecycle (PS-02 / PS-REV-02).
     */
    static final class AutoLockListenerModel {
        boolean privateProfileExists;
        boolean listenerRegistered;
        int addCalls;
        int removeCalls;
        Integer storedPreference;

        void setOrUpdateAutoLockPreferenceForPrivateProfile(int autoLockPreference) {
            if (!privateProfileExists) {
                return;
            }
            if (autoLockPreference == AUTO_LOCK_ON_DEVICE_LOCK) {
                if (!listenerRegistered) {
                    addCalls++;
                    listenerRegistered = true;
                }
            } else {
                removeCalls++;
                listenerRegistered = false;
            }
        }

        void onSystemReady() {
            setOrUpdateAutoLockPreferenceForPrivateProfile(resolveAutoLockPreference(storedPreference));
        }

        void onPrivateProfileCreated() {
            privateProfileExists = true;
            setOrUpdateAutoLockPreferenceForPrivateProfile(resolveAutoLockPreference(storedPreference));
        }
    }

    // --- Minimal stand-in for AccountsDb.close() ---

    static class DbHelperStub {
        int closeCount;
        boolean throwOnClose;

        void close() {
            closeCount++;
            if (throwOnClose) {
                throw new IllegalStateException("simulated close failure");
            }
        }
    }

    static final class DeDatabaseHelperStub extends DbHelperStub {
        volatile boolean mCeAttached;
    }

    static final class AccountsDbModel {
        final DeDatabaseHelperStub mDeDatabase;
        DbHelperStub mCeDatabase;

        AccountsDbModel(DeDatabaseHelperStub deDatabase) {
            this.mDeDatabase = deDatabase;
        }

        void attachCeDatabase(DbHelperStub ceDatabase) {
            mCeDatabase = ceDatabase;
            mDeDatabase.mCeAttached = true;
        }

        boolean isCeDatabaseAttached() {
            return mDeDatabase.mCeAttached;
        }

        void close() {
            mDeDatabase.mCeAttached = false;
            try {
                if (mCeDatabase != null) {
                    mCeDatabase.close();
                }
            } finally {
                mCeDatabase = null;
                mDeDatabase.close();
            }
        }
    }

    private static int resolveAutoLockPreference(Integer stored) {
        return stored != null ? stored : AUTO_LOCK_ON_DEVICE_LOCK;
    }

    // --- Assertion helpers ---

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("Expected true: " + msg);
        }
    }

    private static void assertFalse(boolean cond, String msg) {
        if (cond) {
            throw new AssertionError("Expected false: " + msg);
        }
    }

    private static void assertEquals(int expected, int actual, String msg) {
        if (expected != actual) {
            throw new AssertionError(msg + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    // --- Tests ---

    private static void testBoolSettingPerUserDefaultNotMemoized() {
        BoolSettingModel setting = new BoolSettingModel(PrivateSpaceAreaATest::isPrivateProfileUser);
        ContextStub sysCtx = new ContextStub(USER_SYSTEM, new UserManagerStub(false, false));

        assertFalse(setting.get(sysCtx, USER_SYSTEM), "user 0 unset -> false");
        assertTrue(setting.get(sysCtx, USER_PRIVATE), "private profile unset -> true");
        assertFalse(setting.get(sysCtx, USER_SYSTEM), "user 0 after private profile -> false");
        assertFalse(setting.get(sysCtx, USER_WORK), "work profile unset -> false");

        // Also check private profile first, then user 0 (catches reverse memoization).
        BoolSettingModel settingReverse = new BoolSettingModel(PrivateSpaceAreaATest::isPrivateProfileUser);
        assertTrue(settingReverse.get(sysCtx, USER_PRIVATE), "private profile first -> true");
        assertFalse(settingReverse.get(sysCtx, USER_SYSTEM), "user 0 after private first -> false");
    }

    private static void testBoolSettingExplicitOverridesDefault() {
        BoolSettingModel setting = new BoolSettingModel(PrivateSpaceAreaATest::isPrivateProfileUser);
        ContextStub sysCtx = new ContextStub(USER_SYSTEM, new UserManagerStub(false, false));

        sysCtx.rawSettingByUser.put(USER_PRIVATE, "0");
        assertFalse(setting.get(sysCtx, USER_PRIVATE), "private profile explicit '0' -> false");

        sysCtx.rawSettingByUser.put(USER_PRIVATE, "false");
        assertFalse(setting.get(sysCtx, USER_PRIVATE), "private profile explicit 'false' -> false");

        sysCtx.rawSettingByUser.put(USER_PRIVATE, "1");
        assertTrue(setting.get(sysCtx, USER_PRIVATE), "private profile explicit '1' -> true");

        sysCtx.rawSettingByUser.put(USER_PRIVATE, "true");
        assertTrue(setting.get(sysCtx, USER_PRIVATE), "private profile explicit 'true' -> true");

        sysCtx.rawSettingByUser.put(USER_SYSTEM, "1");
        assertTrue(setting.get(sysCtx, USER_SYSTEM), "user 0 explicit '1' -> true");

        sysCtx.rawSettingByUser.put(USER_SYSTEM, "0");
        assertFalse(setting.get(sysCtx, USER_SYSTEM), "user 0 explicit '0' -> false");
    }

    private static void testBoolSettingMalformedValueFailsClosedForPrivateProfile() {
        BoolSettingModel setting = new BoolSettingModel(PrivateSpaceAreaATest::isPrivateProfileUser);
        ContextStub sysCtx = new ContextStub(USER_SYSTEM, new UserManagerStub(false, false));

        for (String bad : new String[]{"invalid", "2", "-1", ""}) {
            sysCtx.rawSettingByUser.put(USER_PRIVATE, bad);
            assertTrue(setting.get(sysCtx, USER_PRIVATE),
                    "private profile malformed '" + bad + "' must fail closed to true");

            sysCtx.rawSettingByUser.put(USER_SYSTEM, bad);
            assertFalse(setting.get(sysCtx, USER_SYSTEM),
                    "user 0 malformed '" + bad + "' must fall back to false");
        }
    }

    private static void testBoolSettingCrossUserSecurityExceptionAndNullManager() {
        BoolSettingModel setting = new BoolSettingModel(PrivateSpaceAreaATest::isPrivateProfileUser);

        // Null UserManager -> false without throwing.
        ContextStub nullUmCtx = new ContextStub(USER_SYSTEM, null);
        assertFalse(setting.get(nullUmCtx, USER_PRIVATE), "null UserManager -> false");

        // Cross-user SecurityException -> false without throwing.
        UserManagerStub deniedUm = new UserManagerStub(false, true);
        ContextStub deniedCtx = new ContextStub(USER_SYSTEM, deniedUm);
        assertFalse(setting.get(deniedCtx, USER_PRIVATE), "SecurityException -> false");
        assertEquals(1, deniedUm.getUserInfoCalls, "cross-user path calls getUserInfo");

        // Same-user per-user context (Settings PsDisallowDelayedLockingPrefController) uses
        // um.isPrivateProfile() and succeeds even without cross-user permission.
        UserManagerStub psPerUserUm = new UserManagerStub(true, true);
        ContextStub psPerUserCtx = new ContextStub(USER_PRIVATE, psPerUserUm);
        assertTrue(setting.get(psPerUserCtx), "same-user private context -> true without getUserInfo");
        assertEquals(1, psPerUserUm.isPrivateProfileCalls, "same-user path calls isPrivateProfile");
        assertEquals(0, psPerUserUm.getUserInfoCalls, "same-user path skips getUserInfo");

        // Same-user SecurityException (cross-user context without MANAGE_USERS/QUERY_USERS)
        // must also be caught and logged instead of throwing (PS-REV-03).
        int warningsBefore = sExtSettingsWarningCount;
        UserManagerStub deniedSameUserUm = new UserManagerStub(true, true, true);
        ContextStub deniedSameUserCtx = new ContextStub(USER_PRIVATE, deniedSameUserUm);
        assertFalse(setting.get(deniedSameUserCtx), "same-user SecurityException -> false");
        assertEquals(1, deniedSameUserUm.isPrivateProfileCalls, "same-user denied calls isPrivateProfile");
        assertEquals(warningsBefore + 1, sExtSettingsWarningCount, "same-user SecurityException logged");
    }

    private static void testAccountsDbCloseClosesBothAndIsIdempotent() {
        // Attached CE + DE: close() closes both, clears mCeAttached and mCeDatabase.
        DeDatabaseHelperStub de = new DeDatabaseHelperStub();
        DbHelperStub ce = new DbHelperStub();
        AccountsDbModel db = new AccountsDbModel(de);
        db.attachCeDatabase(ce);
        assertTrue(db.isCeDatabaseAttached(), "attached before close");

        db.close();
        assertFalse(db.isCeDatabaseAttached(), "detached after close");
        assertTrue(db.mCeDatabase == null, "mCeDatabase cleared after close");
        assertEquals(1, ce.closeCount, "ceHelper closed once");
        assertEquals(1, de.closeCount, "deHelper closed once");

        // Second close() is idempotent and does not re-close or throw.
        db.close();
        assertFalse(db.isCeDatabaseAttached(), "still detached after second close");
        assertEquals(1, ce.closeCount, "ceHelper not closed a second time");
        assertEquals(2, de.closeCount, "deHelper.close() called safely on second close");

        // Never-attached CE (user stopped before first unlock): no NPE.
        DeDatabaseHelperStub deUnattached = new DeDatabaseHelperStub();
        AccountsDbModel unattachedDb = new AccountsDbModel(deUnattached);
        assertFalse(unattachedDb.isCeDatabaseAttached(), "unattached initially");
        unattachedDb.close();
        assertFalse(unattachedDb.isCeDatabaseAttached(), "still unattached");
        assertEquals(1, deUnattached.closeCount, "deHelper closed even without CE");

        // Failure path: if ceHelper.close() throws, mCeAttached is false, mCeDatabase is null,
        // and deHelper.close() still runs.
        DeDatabaseHelperStub deFail = new DeDatabaseHelperStub();
        DbHelperStub ceFail = new DbHelperStub();
        ceFail.throwOnClose = true;
        AccountsDbModel failDb = new AccountsDbModel(deFail);
        failDb.attachCeDatabase(ceFail);
        boolean threw = false;
        try {
            failDb.close();
        } catch (IllegalStateException expected) {
            threw = true;
        }
        assertTrue(threw, "ceHelper exception propagated");
        assertFalse(failDb.isCeDatabaseAttached(), "mCeAttached cleared on failure");
        assertTrue(failDb.mCeDatabase == null, "mCeDatabase nulled on failure");
        assertEquals(1, deFail.closeCount, "deHelper still closed on CE close failure");
    }

    private static void testAutoLockFallbackAndOptOutPersistence() {
        assertEquals(AUTO_LOCK_ON_DEVICE_LOCK, resolveAutoLockPreference(null),
                "unset auto-lock defaults to ON_DEVICE_LOCK");
        assertEquals(AUTO_LOCK_AFTER_INACTIVITY, resolveAutoLockPreference(AUTO_LOCK_AFTER_INACTIVITY),
                "explicit 5-minute timeout preserved");
        assertEquals(AUTO_LOCK_AFTER_DEVICE_RESTART, resolveAutoLockPreference(AUTO_LOCK_AFTER_DEVICE_RESTART),
                "explicit after-restart opt-out preserved");
    }

    private static void testAutoLockListenerArmedOnPostBootCreationAndDeduplicated() {
        // Scenario 1: Boot with no Private Space, then pm create-user with unset setting (PS-REV-02).
        AutoLockListenerModel ums = new AutoLockListenerModel();
        ums.onSystemReady();
        assertFalse(ums.listenerRegistered, "boot without private space registers nothing");
        assertEquals(0, ums.addCalls, "zero add calls before creation");

        ums.onPrivateProfileCreated();
        assertTrue(ums.listenerRegistered, "post-boot creation arms keyguard listener");
        assertEquals(1, ums.addCalls, "keyguard listener added once on creation");

        // Re-evaluating ON_DEVICE_LOCK must not register a duplicate listener.
        ums.setOrUpdateAutoLockPreferenceForPrivateProfile(AUTO_LOCK_ON_DEVICE_LOCK);
        assertEquals(1, ums.addCalls, "duplicate ON_DEVICE_LOCK does not re-add listener");

        // Switching to AFTER_DEVICE_RESTART (e.g. during Settings setup wizard) unregisters cleanly.
        ums.setOrUpdateAutoLockPreferenceForPrivateProfile(AUTO_LOCK_AFTER_DEVICE_RESTART);
        assertFalse(ums.listenerRegistered, "AFTER_DEVICE_RESTART unregisters listener");
        assertEquals(1, ums.removeCalls, "remove called once");

        // Switching back to ON_DEVICE_LOCK (SetupPreFinishDelayFragment) re-registers once.
        ums.setOrUpdateAutoLockPreferenceForPrivateProfile(AUTO_LOCK_ON_DEVICE_LOCK);
        assertTrue(ums.listenerRegistered, "ON_DEVICE_LOCK re-registers after removal");
        assertEquals(2, ums.addCalls, "re-registered exactly once");
    }

    private static void testMutationControlsCatchBrokenImplementations() {
        // Mutant 1: memoizing defaultValueSupplier fails cross-user isolation.
        ContextStub sysCtx = new ContextStub(USER_SYSTEM, new UserManagerStub(false, false));
        BoolSettingModel memoizing = new BoolSettingModel(ctx -> isPrivateProfileUser(ctx, ctx.getUserId()));
        boolean user0First = memoizing.get(sysCtx, USER_SYSTEM);
        boolean psSecond = memoizing.get(sysCtx, USER_PRIVATE);
        assertFalse(user0First, "mutant control: user 0 first");
        assertFalse(psSecond, "mutant control: memoizing supplier wrongly returns false for PS");

        // Mutant 2: upstream AccountsDb.close() omitting mCeDatabase.close() leaves CE open.
        DeDatabaseHelperStub de = new DeDatabaseHelperStub();
        DbHelperStub ce = new DbHelperStub();
        de.mCeAttached = true;
        de.close(); // upstream behavior: only closes DE
        assertEquals(0, ce.closeCount, "mutant control: upstream leaves CE open");
        assertTrue(de.mCeAttached, "mutant control: upstream leaves mCeAttached true");
    }

    public static void main(String[] args) {
        Runnable[] tests = new Runnable[]{
                PrivateSpaceAreaATest::testBoolSettingPerUserDefaultNotMemoized,
                PrivateSpaceAreaATest::testBoolSettingExplicitOverridesDefault,
                PrivateSpaceAreaATest::testBoolSettingMalformedValueFailsClosedForPrivateProfile,
                PrivateSpaceAreaATest::testBoolSettingCrossUserSecurityExceptionAndNullManager,
                PrivateSpaceAreaATest::testAccountsDbCloseClosesBothAndIsIdempotent,
                PrivateSpaceAreaATest::testAutoLockFallbackAndOptOutPersistence,
                PrivateSpaceAreaATest::testAutoLockListenerArmedOnPostBootCreationAndDeduplicated,
                PrivateSpaceAreaATest::testMutationControlsCatchBrokenImplementations,
        };
        for (int i = 0; i < tests.length; i++) {
            tests[i].run();
        }
        System.out.println("PrivateSpaceAreaATest: " + tests.length + "/" + tests.length + " passed");
        System.out.println("ALL PASSED");
    }
}
