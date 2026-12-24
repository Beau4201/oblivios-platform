// SPDX-License-Identifier: Apache-2.0
package com.android.server.tripwire;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/**
 * Clears that could not reach a user's CE history file because that profile was not unlocked,
 * kept as empty marker files in the owner's CE directory until the profile's history is loaded
 * again. Without them a reboot would restore what the owner cleared.
 */
public final class PendingWipes {
    private static final String PREFIX = "wipe-";

    private final File mDir;

    public PendingWipes(File dir) {
        mDir = dir;
    }

    public void markUser(int userId) throws IOException {
        new File(mDir, name(userId)).createNewFile();
        // ObliviOS (ADR-449): a wiped history takes the clears and dismisses with it, and the package names they hold
        forgetApps(userId);
        forgetDismisses(userId);
    }

    public void markApp(int userId, String packageName) throws IOException {
        if (!SurfaceCatalog.validPackage(packageName)) {
            throw new IllegalArgumentException("invalid package name");
        }
        // the whole history of this user goes at the next load: no mark has to name an app
        if (isUserMarked(userId)) {
            return;
        }
        new File(mDir, name(userId) + "-" + packageName).createNewFile();
    }

    /** A finding the owner dismissed while the file of {@code userId} could not be written. */
    public void markDismissed(int userId, String packageName) throws IOException {
        if (!SurfaceCatalog.validPackage(packageName)) {
            throw new IllegalArgumentException("invalid package name");
        }
        if (isUserMarked(userId)) {
            return;
        }
        new File(mDir, dismissed(userId) + packageName).createNewFile();
    }

    public Set<String> dismissedApps(int userId) {
        return marked(dismissed(userId));
    }

    public boolean isUserMarked(int userId) {
        return new File(mDir, name(userId)).exists();
    }

    public Set<String> markedApps(int userId) {
        return marked(name(userId) + "-");
    }

    private Set<String> marked(String prefix) {
        Set<String> apps = new HashSet<>();
        for (String file : list()) {
            if (file.startsWith(prefix)) {
                apps.add(file.substring(prefix.length()));
            }
        }
        return apps;
    }

    /** Drops every marker of {@code userId} once its history file reflects the clears. */
    public void done(int userId) {
        forgetApps(userId);
        new File(mDir, name(userId)).delete();
        forgetDismisses(userId);
    }

    private void forgetApps(int userId) {
        for (String app : markedApps(userId)) {
            new File(mDir, name(userId) + "-" + app).delete();
        }
    }

    private void forgetDismisses(int userId) {
        for (String app : dismissedApps(userId)) {
            new File(mDir, dismissed(userId) + app).delete();
        }
    }

    private static String dismissed(int userId) {
        return "seen-" + name(userId).substring(PREFIX.length()) + "-";
    }

    private String[] list() {
        String[] files = mDir.list();
        return files == null ? new String[0] : files;
    }

    private static String name(int userId) {
        if (userId < 0) {
            throw new IllegalArgumentException("negative userId: " + userId);
        }
        return PREFIX + userId;
    }
}
