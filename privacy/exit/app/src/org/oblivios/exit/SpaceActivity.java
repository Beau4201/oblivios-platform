// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;

import androidx.fragment.app.FragmentActivity;

/**
 * ObliviOS (PS-11): a page of Compartments that can be about the apps of a Private Space. The user is named by the intent
 * ({@link #EXTRA_USER_ID}, absent is this user). The page ends itself, and leaves the recents, when {@link SpaceTarget} refuses
 * that user: at creation, at every return, and at the moment the space locks while the page is shown.
 */
abstract class SpaceActivity extends FragmentActivity {
    static final String EXTRA_USER_ID = "org.oblivios.exit.USER_ID";

    private final BroadcastReceiver locked = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            endWhenRefused();
        }
    };

    /** The user whose apps this page is about. */
    final int userId() {
        return getIntent().getIntExtra(EXTRA_USER_ID, UserHandle.myUserId());
    }

    /** The package manager of {@code userId}. */
    static PackageManager packagesOf(Context ctx, int userId) {
        return userId == UserHandle.myUserId() ? ctx.getPackageManager()
                : AndroidPlatform.contextAsUser(ctx, UserHandle.of(userId)).getPackageManager();
    }

    /** True when this page targets a Private Space (not User 0 and not an App Profiles slot). */
    final boolean isPrivateSpace() {
        int userId = userId();
        if (userId <= 0 || userId == UserHandle.myUserId()) {
            return false;
        }
        UserManager targetUm = AndroidPlatform.contextAsUser(this, UserHandle.of(userId))
                .getSystemService(UserManager.class);
        return targetUm != null && targetUm.isPrivateProfile();
    }

    private boolean allowed() {
        int userId = userId();
        int own = UserHandle.myUserId();
        if (userId == own) {
            return true;
        }
        if (userId < 0) {
            return false;
        }
        UserManager users = getSystemService(UserManager.class);
        UserManager targetUm = AndroidPlatform.contextAsUser(this, UserHandle.of(userId))
                .getSystemService(UserManager.class);
        boolean isPrivate = targetUm != null && targetUm.isPrivateProfile();
        boolean isAppSlot = AppProfilesClient.isAppSlotProfile(targetUm);
        return SpaceTarget.accepts(userId, own, isPrivate, isAppSlot,
                users.isSameProfileGroup(Process.myUserHandle(), UserHandle.of(userId)) ? own : -1,
                users.isQuietModeEnabled(UserHandle.of(userId)));
    }

    private boolean endWhenRefused() {
        if (allowed()) {
            return false;
        }
        finishAndRemoveTask();
        return true;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(allowed() ? b : null);  // a refused page restores no fragment
    }

    /** True when the page may be built; a subclass that gets false sets no content, so no fragment reads anything. */
    final boolean created() {
        return !endWhenRefused();
    }

    @Override
    protected void onStart() {
        registerReceiver(locked, new IntentFilter(Intent.ACTION_PROFILE_UNAVAILABLE), Context.RECEIVER_NOT_EXPORTED);
        endWhenRefused();
        super.onStart();
    }

    @Override
    protected void onStop() {
        unregisterReceiver(locked);
        super.onStop();
    }
}
