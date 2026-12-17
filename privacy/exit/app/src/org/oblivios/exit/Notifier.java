// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.UserHandle;

/**
 * The one notification per app and company and window (the dedupe is {@link Ladder}'s): "App X cannot reach host Y while it
 * is hidden", with two actions, or for an app on Tor "App X uses Tor, Tor may be why it fails". The company comes from the
 * mask list of the image; the daemon never reports a host name.
 */
final class Notifier {
    /** The first question of the consent: default importance, it needs the user's attention once. */
    static final String CHANNEL = "exit_failures";
    /**
     * Failures and promotions: low importance (no sound, no heads-up), because they can come in numbers and the user may ignore
     * them. A channel keeps the importance of its first creation, so these have a channel of their own.
     */
    static final String CHANNEL_QUIET = "exit_notes";
    /** A notification that nobody answered goes away by itself. */
    private static final long TIMEOUT_MS = 3 * 60 * 60 * 1000L;
    static final String ACTION_SHOW = "org.oblivios.exit.SHOW_ADDRESS";
    static final String ACTION_KEEP = "org.oblivios.exit.KEEP_HIDING";
    static final String ACTION_DIRECT = "org.oblivios.exit.SWITCH_TOR_OFF";
    static final String ACTION_REHIDE = "org.oblivios.exit.HIDE_AGAIN";
    static final String EXTRA_PACKAGE = "package";
    static final String EXTRA_USER_ID = "user_id";
    static final String EXTRA_UID = "uid";
    static final String EXTRA_COMPANY = "company";
    private static final int CONSENT_ID = 1;
    private static final int TABLE_LIMIT_ID = 2;

    private final Context ctx;
    private final CompanyNames names;

    Notifier(Context ctx, CompanyNames names) {
        this.ctx = ctx;
        this.names = names;
    }

    void post(String pkg, int company) {
        post(0, pkg, company);
    }

    void post(int userId, String pkg, int company) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(quietChannel());
        String app = label(userId, pkg);
        Notification.Builder b = new Notification.Builder(ctx, CHANNEL_QUIET)
                .setSmallIcon(R.drawable.ic_compartments)
                .setVisibility(Notification.VISIBILITY_SECRET) // names an app and a company: nothing of it on the lock screen
                .setTimeoutAfter(TIMEOUT_MS)
                .setAutoCancel(true);
        if (company == 0) {
            b.setContentTitle(ctx.getString(R.string.notif_tor_title, app))
                    .setContentText(ctx.getString(R.string.notif_tor_text))
                    .setStyle(new Notification.BigTextStyle().bigText(ctx.getString(R.string.notif_tor_text)))
                    .addAction(action(R.string.notif_tor_action, ACTION_DIRECT, userId, pkg, company));
        } else {
            String host = names.nameOf(company);
            if (host == null) {
                host = ctx.getString(R.string.notif_unknown_company);
            }
            b.setContentTitle(ctx.getString(R.string.notif_mask_title, app, host))
                    .setContentText(ctx.getString(R.string.notif_mask_text, host))
                    .setStyle(new Notification.BigTextStyle().bigText(ctx.getString(R.string.notif_mask_text, host)))
                    .addAction(action(R.string.notif_action_show, ACTION_SHOW, userId, pkg, company))
                    .addAction(action(R.string.notif_action_keep, ACTION_KEEP, userId, pkg, company));
        }
        nm.notify(idOf(userId, pkg, company), b.build());
    }

    private NotificationChannel quietChannel() {
        return new NotificationChannel(CHANNEL_QUIET, ctx.getString(R.string.notif_channel_quiet_name),
                NotificationManager.IMPORTANCE_LOW);
    }

    /**
     * The speed guard passes a company on to an app (ADR-188): the app loads a lot from it, which Tor would slow down. One
     * notification per promotion (the daemon reports each as fresh once), with one action that hides the company again.
     */
    void postPromotion(String pkg, long uid, int company) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(quietChannel());
        int userId = UserHandle.getUserHandleForUid((int) uid).getIdentifier();
        String app = label(userId, pkg);
        String host = names.nameOf(company);
        if (host == null) {
            host = ctx.getString(R.string.notif_unknown_company);
        }
        Intent i = new Intent(ctx, ActionReceiver.class).setAction(ACTION_REHIDE)
                .putExtra(EXTRA_USER_ID, userId)
                .putExtra(EXTRA_PACKAGE, pkg).putExtra(EXTRA_COMPANY, company).putExtra(EXTRA_UID, uid);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, (userId + "/" + pkg + ACTION_REHIDE + company + uid).hashCode(), i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(promotionId(userId, pkg, company), new Notification.Builder(ctx, CHANNEL_QUIET)
                .setSmallIcon(R.drawable.ic_compartments)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setTimeoutAfter(TIMEOUT_MS)
                .setContentTitle(ctx.getString(R.string.notif_promo_title, app, host))
                .setContentText(ctx.getString(R.string.notif_promo_text, app, host))
                .setStyle(new Notification.BigTextStyle().bigText(ctx.getString(R.string.notif_promo_text, app, host)))
                .addAction(new Notification.Action.Builder(null, ctx.getString(R.string.notif_action_rehide), pi).build())
                .setAutoCancel(true)
                .build());
    }

    /** The one question of the first start: opens the settings screen, where the consent card is. */
    void postConsent() {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, ctx.getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(ctx, 0, new Intent(ctx, ExitSettingsActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(CONSENT_ID, new Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_compartments)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setContentTitle(ctx.getString(R.string.consent_title))
                .setContentText(ctx.getString(R.string.notif_consent_text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build());
    }

    /** Warns the user when policy table limits are exceeded so a fallback is never silent (audit M7). */
    void postTableLimit(Policy.Warning warning) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, ctx.getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(ctx, TABLE_LIMIT_ID, new Intent(ctx, ExitSettingsActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        // The same texts as the warnings of the settings screen (ExitSettingsActivity.warningText).
        int textId = warning == Policy.Warning.MASK_TIER_OFF_TOO_MANY_APPS ? R.string.warn_masks_off
                : warning == Policy.Warning.TOO_MANY_OPEN_APPS ? R.string.warn_too_many_open : R.string.warn_too_many;
        String text = ctx.getString(textId);
        nm.notify(TABLE_LIMIT_ID, new Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_compartments)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setContentTitle(ctx.getString(R.string.notif_limit_title))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build());
    }

    void cancelTableLimit() {
        ctx.getSystemService(NotificationManager.class).cancel(TABLE_LIMIT_ID);
    }

    private static int idOf(int userId, String pkg, int company) {
        return (userId * 31 + pkg.hashCode()) * 31 + company;
    }

    private static int promotionId(int userId, String pkg, int company) {
        return idOf(userId, pkg, company) ^ 0x50524f4d;
    }

    /** Takes the notification of a promotion down once the user has hidden the company again. */
    static void cancelPromotion(Context ctx, int userId, String pkg, int company) {
        ctx.getSystemService(NotificationManager.class).cancel(promotionId(userId, pkg, company));
    }

    /** Takes the notification down once the user has chosen. */
    static void cancel(Context ctx, int userId, String pkg, int company) {
        ctx.getSystemService(NotificationManager.class).cancel(idOf(userId, pkg, company));
    }

    private Notification.Action action(int label, String action, int userId, String pkg, int company) {
        Intent i = new Intent(ctx, ActionReceiver.class).setAction(action)
                .putExtra(EXTRA_USER_ID, userId).putExtra(EXTRA_PACKAGE, pkg).putExtra(EXTRA_COMPANY, company);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, (userId + "/" + pkg + action + company).hashCode(), i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(null, ctx.getString(label), pi).build();
    }

    private String label(int userId, String pkg) {
        String appLabel = pkg;
        try {
            PackageManager pm = SpaceActivity.packagesOf(ctx, userId);
            appLabel = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
        }
        String profileLabel = userId != 0 ? AppProfilesClient.profileLabel(userId, pkg) : null;
        return AppProfilesClient.formatDisplayName(appLabel, profileLabel);
    }
}
