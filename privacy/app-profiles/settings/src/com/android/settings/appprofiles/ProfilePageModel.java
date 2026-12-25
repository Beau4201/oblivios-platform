/*
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.settings.appprofiles;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The decisions of the App profiles pages that need no framework, so a host test can run them. */
public final class ProfilePageModel {
    private ProfilePageModel() {}

    /** Why a name cannot be the name of a profile. */
    enum NameProblem { NONE, EMPTY, INVALID, LONG, TAKEN }

    /** What "Uninstall" on an app's info page does (ADR-371). */
    public enum Uninstall { PLAIN, DELETE_PROFILE, ASK_COPIES }

    /** The other packages that share a slot with {@code own}: in slot order, each once. */
    static List<String> neighbours(List<String> packagesInSlot, String own) {
        Set<String> others = new LinkedHashSet<>(packagesInSlot);
        others.remove(own);
        return new ArrayList<>(others);
    }

    /**
     * The check of a stripped name. {@code siblings} holds the label of each profile of the same app by its id;
     * {@code ownId} is the profile being renamed, or 0 for a new one.
     */
    static NameProblem nameProblem(String name, boolean forbiddenChars, int maxCodePoints, Map<Long, String> siblings,
            long ownId) {
        if (name.isEmpty()) {
            return NameProblem.EMPTY;
        }
        if (forbiddenChars) {
            return NameProblem.INVALID;
        }
        if (name.codePointCount(0, name.length()) > maxCodePoints) {
            return NameProblem.LONG;
        }
        for (Map.Entry<Long, String> other : siblings.entrySet()) {
            if (other.getKey() != ownId
                    && other.getValue().toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT))) {
                return NameProblem.TAKEN;
            }
        }
        return NameProblem.NONE;
    }

    /**
     * {@code userId} is the user of the copy on the page. A copy in a slot that has a profile is deleted as that
     * profile; the owner's copy of an app that has profiles asks which copies go.
     */
    public static Uninstall uninstall(boolean owner, int userId, boolean slotHasProfile, boolean ownerHasProfiles) {
        if (!owner) {
            return Uninstall.PLAIN;
        }
        if (userId != 0) {
            return slotHasProfile ? Uninstall.DELETE_PROFILE : Uninstall.PLAIN;
        }
        return ownerHasProfiles ? Uninstall.ASK_COPIES : Uninstall.PLAIN;
    }

    /** The Play row exists only where Sandboxed Google Play is installed for the owner and there is a slot. */
    static boolean showsPlayRow(boolean playInstalledForOwner, boolean slotKnown) {
        return playInstalledForOwner && slotKnown;
    }
}
