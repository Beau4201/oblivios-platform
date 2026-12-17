package com.android.systemui.statusbar.phone;

/**
 * ObliviOS (AP-REV-23): as which user the notification menu starts a page for a notification of an app slot.
 * No component of Settings is enabled in a slot (ADR-479), so a Settings page started there ends in an
 * {@code ActivityNotFoundException} that nothing catches. The notification pages take the app's uid from an extra
 * and open in the owner's Settings. App info and the overlay page name only the package and would show the
 * owner's copy, so they start nothing. Every other intent is the app's own page or one that resolves in the slot.
 * Plain Java for the host test; the literals are the values of the {@code Settings.ACTION_*} constants.
 */
final class AppSlotGutsRouting {
    /** Start nothing. The value of {@code UserHandle.USER_NULL}. */
    static final int NONE = -10000;

    static int userFor(String action, int appUserId, boolean appSlot, int parentUserId) {
        if (!appSlot || action == null) {
            return appUserId;
        }
        switch (action) {
            case "android.settings.APP_NOTIFICATION_SETTINGS":
            case "android.settings.CONVERSATION_SETTINGS":
            case "android.settings.NOTIFICATION_BUNDLES":
                return parentUserId;
            case "android.settings.APPLICATION_DETAILS_SETTINGS":
            case "android.settings.action.MANAGE_OVERLAY_PERMISSION":
                return NONE;
            default:
                return appUserId;
        }
    }
}
