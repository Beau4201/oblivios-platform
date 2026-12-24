/*
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.tripwire;

import com.android.internal.tripwire.TripwireChannelRecord;

/** Full Tripwire view for one (userId, packageName) instance (ADR-449). */
parcelable TripwireAppDetail {
    int userId;
    String packageName;
    long lastSeenSec;
    int totalSessions;
    int bgSessions;
    int decoyHits;
    TripwireChannelRecord[] channels;
    /** Effective decoy mode per surface (length SurfaceCatalog.SURFACE_COUNT = 5). */
    int[] decoyModes;
    /** AppProfilesService badge label for APP_SLOT profiles; empty or null for User 0. */
    String profileLabel;
    long updatedSec;
    String[] newPermissions;
    int[] newChannels;
    int[] newBackgroundChannels;
    /** The app has Contact Scopes on, which wins over the People decoy for contacts (design 5.3). */
    boolean contactScopes;
}
