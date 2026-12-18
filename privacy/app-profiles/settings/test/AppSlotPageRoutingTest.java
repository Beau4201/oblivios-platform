package com.android.settings.core;

/** Host test of where Settings opens a sub-page asked for an app of a slot (AP-REV-27, PRF-030). */
public final class AppSlotPageRoutingTest {
    private static final String PAGES = "com.android.settings.notification.app.";
    private static int checks;

    private static void check(int got, int want, String what) {
        checks++;
        if (got != want) {
            throw new AssertionError(what + ": got " + got + ", want " + want);
        }
    }

    private static int slot(String destination) {
        return AppSlotPageRouting.route(destination, true);
    }

    public static void main(String[] args) {
        check(slot(PAGES + "ChannelNotificationSettings"), AppSlotPageRouting.HERE,
                "the channel page of a slot app opens in the owner");
        check(slot(PAGES + "AppNotificationSettings"), AppSlotPageRouting.HERE,
                "the notification page of a slot app opens in the owner");
        check(slot(PAGES + "ConversationNotificationSettings"), AppSlotPageRouting.HERE,
                "the conversation page of a slot app opens in the owner");
        check(slot("com.android.settings.vpn2.AppManagementFragment"), AppSlotPageRouting.NOTHING,
                "a page that reads the current user's package does not open for a slot app");
        check(slot(PAGES + "ConversationListSettings"), AppSlotPageRouting.NOTHING,
                "a notification page that is not named does not open for a slot app");
        check(AppSlotPageRouting.route(PAGES + "ChannelNotificationSettings", false),
                AppSlotPageRouting.AS_USER, "a user that is no slot is left alone");
        check(AppSlotPageRouting.route("com.android.settings.vpn2.AppManagementFragment", false),
                AppSlotPageRouting.AS_USER, "every page of a user that is no slot is left alone");
        System.out.println("AppSlotPageRoutingTest: " + checks + " checks passed");
    }
}
