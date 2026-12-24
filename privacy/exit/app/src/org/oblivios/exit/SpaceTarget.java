// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

/**
 * ObliviOS (ADR-462): whose apps a page of Compartments may show (ADR-462, ADR-466): those of the user it runs in, and, from
 * the main user only, those of its own Private Space while that space is unlocked. Pure Java.
 */
public final class SpaceTarget {
    private SpaceTarget() {}

    public static boolean accepts(int requested, int ownUserId, boolean isPrivateProfile, int profileGroupId, boolean quietMode) {
        return accepts(requested, ownUserId, isPrivateProfile, false, profileGroupId, quietMode);
    }

    /**
     * ObliviOS (ADR-462, ADR-371): accepts this user, an unlocked Private Space of user 0, or an
     * active App Profiles slot ({@code APP_SLOT}) of user 0.
     */
    public static boolean accepts(int requested, int ownUserId, boolean isPrivateProfile,
            boolean isAppSlotProfile, int profileGroupId, boolean quietMode) {
        return requested == ownUserId
                || (ownUserId == 0 && profileGroupId == ownUserId && !quietMode
                        && (isPrivateProfile || isAppSlotProfile));
    }

    /**
     * ObliviOS (ADR-462): as above, and refused for another user that is not {@code listed} among the users that stay: a
     * space that is being removed answers the questions above until it is gone (PS-REV-97).
     */
    public static boolean accepts(int requested, int ownUserId, boolean isPrivateProfile,
            boolean isAppSlotProfile, int profileGroupId, boolean quietMode, boolean listed) {
        return (requested == ownUserId || listed)
                && accepts(requested, ownUserId, isPrivateProfile, isAppSlotProfile, profileGroupId, quietMode);
    }
}
