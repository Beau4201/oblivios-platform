package android.ext.settings;

import android.content.Context;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs the patched IntSetting and CrossProfileClipboardAccessSettings themselves; Context, Setting,
 * Settings and the question "is this user a Private Space" (ExtSettings) are stubs.
 */
public class CrossProfileClipboardDefaultTest {
    private static final int OWNER = 0;
    private static final int PRIVATE = 10;
    private static final int WORK = 11;
    private static final int CORRUPT = 9;

    private static final Context CTX = new Context(OWNER);

    public static void main(String[] args) {
        unsetValueOfPrivateSpaceIsBlock();
        unsetValueOfOtherUsersFollowsDefault();
        defaultIsResolvedPerReadAndNotCached();
        storedValueOfPrivateSpaceIsTheOwnersChoice();
        storedValueOfOtherUsersIsKept();
        invalidStoredValueFallsBackToTheDefaultOfThatUser();
        ownUserWhenNoUserIdIsGiven();
        putStillRejectsInvalidValues();
        upstreamConstructorsBehaveAsBefore();
        copyOfAnAppStillBlocksThePrivateSpace();
        System.out.println("CrossProfileClipboardDefaultTest: OK (10 tests)");
    }

    /** PS-REV-16: the clipboard service asks while it serves an app, under the app's identity. */
    private static void copyOfAnAppStillBlocksThePrivateSpace() {
        reset();
        android.os.Binder.appIdentity = true;
        try {
            check(!CrossProfileClipboardAccessSettings.isImportAccessAllowed(CTX, PRIVATE),
                    "an app's copy does not reach the space");
            check(!CrossProfileClipboardAccessSettings.isExportAccessAllowed(CTX, PRIVATE),
                    "an app's copy in the space does not leave it");
            check(CrossProfileClipboardAccessSettings.isImportAccessAllowed(CTX, WORK), "work as before");
            check(android.os.Binder.appIdentity, "the identity of the app is restored");
        } finally {
            android.os.Binder.appIdentity = false;
        }
    }

    private static void reset() {
        Setting.RAW.clear();
        ExtSettings.PRIVATE.clear();
        ExtSettings.PRIVATE.add(PRIVATE);
    }

    private static void unsetValueOfPrivateSpaceIsBlock() {
        reset();
        check(CrossProfileClipboardAccessSettings.CROSS_PROFILE_CLIPBOARD_ACCESS_SETTINGS.get(CTX, PRIVATE)
                == CrossProfileClipboardAccessSettings.BLOCK, "private space unset is BLOCK");
        check(!CrossProfileClipboardAccessSettings.isExportAccessAllowed(CTX, PRIVATE), "no export from the space");
        check(!CrossProfileClipboardAccessSettings.isImportAccessAllowed(CTX, PRIVATE), "no import into the space");
    }

    private static void unsetValueOfOtherUsersFollowsDefault() {
        reset();
        for (int user : new int[] {OWNER, WORK}) {
            check(CrossProfileClipboardAccessSettings.CROSS_PROFILE_CLIPBOARD_ACCESS_SETTINGS.get(CTX, user)
                    == CrossProfileClipboardAccessSettings.FOLLOW_DEFAULT, "unset follows default, user " + user);
            check(CrossProfileClipboardAccessSettings.isExportAccessAllowed(CTX, user), "export, user " + user);
            check(CrossProfileClipboardAccessSettings.isImportAccessAllowed(CTX, user), "import, user " + user);
        }
    }

    private static void defaultIsResolvedPerReadAndNotCached() {
        reset();
        IntSetting s = CrossProfileClipboardAccessSettings.CROSS_PROFILE_CLIPBOARD_ACCESS_SETTINGS;
        check(s.get(CTX, OWNER) == CrossProfileClipboardAccessSettings.FOLLOW_DEFAULT, "owner first");
        check(s.get(CTX, PRIVATE) == CrossProfileClipboardAccessSettings.BLOCK, "private after owner");
        check(s.get(CTX, OWNER) == CrossProfileClipboardAccessSettings.FOLLOW_DEFAULT, "owner after private");
        // a user that becomes a Private Space later is read again, not remembered
        ExtSettings.PRIVATE.add(WORK);
        check(s.get(CTX, WORK) == CrossProfileClipboardAccessSettings.BLOCK, "default follows the user type now");
    }

    private static void storedValueOfPrivateSpaceIsTheOwnersChoice() {
        reset();
        IntSetting s = CrossProfileClipboardAccessSettings.CROSS_PROFILE_CLIPBOARD_ACCESS_SETTINGS;
        Setting.RAW.put(PRIVATE, "0");
        check(s.get(CTX, PRIVATE) == CrossProfileClipboardAccessSettings.FOLLOW_DEFAULT, "stored 0 is kept");
        check(CrossProfileClipboardAccessSettings.isExportAccessAllowed(CTX, PRIVATE), "stored 0 exports");
        check(CrossProfileClipboardAccessSettings.isImportAccessAllowed(CTX, PRIVATE), "stored 0 imports");
        Setting.RAW.put(PRIVATE, "1");
        check(CrossProfileClipboardAccessSettings.isImportAccessAllowed(CTX, PRIVATE), "stored 1 imports");
        check(!CrossProfileClipboardAccessSettings.isExportAccessAllowed(CTX, PRIVATE), "stored 1 does not export");
        Setting.RAW.put(PRIVATE, "2");
        check(!CrossProfileClipboardAccessSettings.isImportAccessAllowed(CTX, PRIVATE), "stored 2 does not import");
        check(CrossProfileClipboardAccessSettings.isExportAccessAllowed(CTX, PRIVATE), "stored 2 exports");
        Setting.RAW.put(PRIVATE, "3");
        check(s.get(CTX, PRIVATE) == CrossProfileClipboardAccessSettings.BLOCK, "stored 3 blocks");
    }

    private static void storedValueOfOtherUsersIsKept() {
        reset();
        IntSetting s = CrossProfileClipboardAccessSettings.CROSS_PROFILE_CLIPBOARD_ACCESS_SETTINGS;
        Setting.RAW.put(OWNER, "3");
        check(s.get(CTX, OWNER) == CrossProfileClipboardAccessSettings.BLOCK, "owner stored 3");
        check(!CrossProfileClipboardAccessSettings.isExportAccessAllowed(CTX, OWNER), "owner blocked");
        check(s.get(CTX, WORK) == CrossProfileClipboardAccessSettings.FOLLOW_DEFAULT, "work not affected by owner");
    }

    private static void invalidStoredValueFallsBackToTheDefaultOfThatUser() {
        reset();
        IntSetting s = CrossProfileClipboardAccessSettings.CROSS_PROFILE_CLIPBOARD_ACCESS_SETTINGS;
        for (String bad : new String[] {"7", "-1", "abc", ""}) {
            Setting.RAW.put(PRIVATE, bad);
            Setting.RAW.put(OWNER, bad);
            check(s.get(CTX, PRIVATE) == CrossProfileClipboardAccessSettings.BLOCK,
                    "private space corrupt '" + bad + "' fails closed");
            check(s.get(CTX, OWNER) == CrossProfileClipboardAccessSettings.FOLLOW_DEFAULT,
                    "owner corrupt '" + bad + "' follows default");
        }
    }

    private static void ownUserWhenNoUserIdIsGiven() {
        reset();
        IntSetting s = CrossProfileClipboardAccessSettings.CROSS_PROFILE_CLIPBOARD_ACCESS_SETTINGS;
        check(s.get(new Context(PRIVATE)) == CrossProfileClipboardAccessSettings.BLOCK, "context of the space");
        check(s.get(new Context(OWNER)) == CrossProfileClipboardAccessSettings.FOLLOW_DEFAULT, "context of the owner");
    }

    private static void putStillRejectsInvalidValues() {
        reset();
        IntSetting s = CrossProfileClipboardAccessSettings.CROSS_PROFILE_CLIPBOARD_ACCESS_SETTINGS;
        try {
            s.put(new Context(PRIVATE), 4);
            throw new AssertionError("put(4) must be refused");
        } catch (IllegalArgumentException expected) {
            // refused as before
        }
        check(s.put(new Context(PRIVATE), CrossProfileClipboardAccessSettings.FOLLOW_DEFAULT), "put 0");
        check(Setting.RAW.get(PRIVATE).equals("0"), "0 is stored, so the owner's allow survives");
    }

    private static void upstreamConstructorsBehaveAsBefore() {
        reset();
        check(new IntSetting(Setting.Scope.PER_USER, "key", 5).get(CTX, PRIVATE) == 5, "constant default");
        AtomicInteger calls = new AtomicInteger();
        IntSetting supplied = new IntSetting(Setting.Scope.PER_USER, "key", c -> calls.incrementAndGet() + 40);
        check(supplied.get(CTX, OWNER) == 41, "supplier first read");
        check(supplied.get(CTX, PRIVATE) == 41, "supplier result is cached as before");
        check(calls.get() == 1, "supplier asked once");
        IntSetting checked = new IntSetting(Setting.Scope.PER_USER, "key", 1, 1, 2);
        Setting.RAW.put(CORRUPT, "3");
        check(checked.get(CTX, CORRUPT) == 1, "invalid value gives the constant default");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
