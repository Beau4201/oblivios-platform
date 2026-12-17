package com.android.settings.core;

/**
 * ObliviOS (AP-REV-27): where a sub-page asked for an app of a slot opens. No component of Settings is enabled in
 * a slot (ADR-479), so starting it there ends in an {@code ActivityNotFoundException}. The three notification
 * pages read the package of the uid in their arguments and open in the current user. Every other page reads the
 * current user's package and would show and change the owner's copy, so it does not open.
 * Plain Java for the host test.
 */
final class AppSlotPageRouting {
    /** Not a slot: start the page as the user the caller named. */
    static final int AS_USER = 0;
    /** Start the page in the current user. */
    static final int HERE = 1;
    /** Start nothing. */
    static final int NOTHING = 2;

    static int route(String destination, boolean appSlot) {
        if (!appSlot) {
            return AS_USER;
        }
        switch (destination) {
            case "com.android.settings.notification.app.AppNotificationSettings":
            case "com.android.settings.notification.app.ChannelNotificationSettings":
            case "com.android.settings.notification.app.ConversationNotificationSettings":
                return HERE;
            default:
                return NOTHING;
        }
    }
}
