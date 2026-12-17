package com.android.systemui.statusbar.phone;

/** Host test of where the notification menu starts a page for an app of a slot (AP-REV-23, PRF-030). */
public final class AppSlotGutsRoutingTest {
    private static int checks;

    private static void check(int got, int want, String what) {
        checks++;
        if (got != want) {
            throw new AssertionError(what + ": got " + got + ", want " + want);
        }
    }

    private static int slot(String action) {
        return AppSlotGutsRouting.userFor(action, 11, true, 0);
    }

    public static void main(String[] args) {
        check(slot("android.settings.APP_NOTIFICATION_SETTINGS"), 0,
                "the notification page of a slot app opens in the owner");
        check(slot("android.settings.CONVERSATION_SETTINGS"), 0,
                "the conversation page opens in the owner");
        check(slot("android.settings.NOTIFICATION_BUNDLES"), 0,
                "the bundle page opens in the owner");
        check(slot("android.settings.APPLICATION_DETAILS_SETTINGS"), AppSlotGutsRouting.NONE,
                "app info of a slot app starts nothing");
        check(slot("android.settings.action.MANAGE_OVERLAY_PERMISSION"), AppSlotGutsRouting.NONE,
                "the overlay page of a slot app starts nothing");
        check(slot("android.intent.action.MAIN"), 11, "the app's own page stays in the slot");
        check(slot(null), 11, "an intent without an action stays in the slot");
        check(AppSlotGutsRouting.userFor("android.settings.APP_NOTIFICATION_SETTINGS", 10, false, 0), 10,
                "a user that is no slot is left alone");
        check(AppSlotGutsRouting.userFor("android.settings.APPLICATION_DETAILS_SETTINGS", 10, false, 0),
                10, "app info of a user that is no slot is left alone");
        check(AppSlotGutsRouting.userFor("android.settings.APP_NOTIFICATION_SETTINGS", 11, true,
                AppSlotGutsRouting.NONE), AppSlotGutsRouting.NONE,
                "a slot without a parent starts no Settings page");
        System.out.println("AppSlotGutsRoutingTest: " + checks + " checks passed");
    }
}
