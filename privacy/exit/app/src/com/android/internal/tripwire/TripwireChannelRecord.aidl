/*
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.tripwire;

/** Aggregated session counts for one Tripwire channel of one application (ADR-449). */
parcelable TripwireChannelRecord {
    int channel;
    int surface;
    int fgSessions;
    int bgSessions;
    int deniedAttempts;
    int decoyHits;
    int substituteSessions;
    long firstSeenSec;
    long lastSeenSec;
    /** SurfaceCatalog.LABEL_OBSERVED (0) or LABEL_INFERRED (1). */
    int label;
}
