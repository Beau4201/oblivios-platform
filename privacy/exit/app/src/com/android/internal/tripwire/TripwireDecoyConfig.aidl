/*
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.tripwire;

/** Per-UID decoy mode and deterministic seed returned to authorized providers (ADR-449). */
parcelable TripwireDecoyConfig {
    int mode;
    long seed;
}
