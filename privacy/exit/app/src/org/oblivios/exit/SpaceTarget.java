// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

/**
 * ObliviOS (PS-11): whose apps a page of Compartments may show (ADR-462, ADR-466): those of the user it runs in, and, from
 * the main user only, those of its own Private Space while that space is unlocked. Pure Java.
 */
public final class SpaceTarget {
    private SpaceTarget() {}

    public static boolean accepts(int requested, int ownUserId, boolean isPrivateProfile, int profileGroupId, boolean quietMode) {
        return requested == ownUserId
                || ownUserId == 0 && isPrivateProfile && profileGroupId == ownUserId && !quietMode;
    }
}
