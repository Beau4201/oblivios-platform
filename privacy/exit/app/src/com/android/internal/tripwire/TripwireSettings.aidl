/*
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.tripwire;

/** Global Tripwire settings for the owner user (ADR-449). */
parcelable TripwireSettings {
    boolean historyEnabled;
    int retentionDays;
    boolean defaultBaitEnabled;
    boolean clipboardDecoyGlobal;
}
