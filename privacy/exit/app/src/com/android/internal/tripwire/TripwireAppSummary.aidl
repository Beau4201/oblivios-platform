/*
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.tripwire;

/** Summary of Tripwire activity for one (userId, packageName) instance (ADR-449). */
parcelable TripwireAppSummary {
    int userId;
    String packageName;
    long lastSeenSec;
    int totalSessions;
    int bgSessions;
    int decoyHits;
    /** Channel ids that recorded at least one touch. */
    int[] channels;
    /** AppProfilesService badge label for APP_SLOT profiles; empty or null for User 0. */
    String profileLabel;
}
