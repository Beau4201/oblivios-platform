/*
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.tripwire;

import com.android.internal.tripwire.TripwireAppDetail;
import com.android.internal.tripwire.TripwireAppSummary;
import com.android.internal.tripwire.TripwireDecoyConfig;
import com.android.internal.tripwire.TripwireSettings;

/**
 * Binder interface of the ObliviOS Tripwire service (ADR-311, ADR-449).
 *
 * <p>Management and read methods require org.oblivios.permission.MANAGE_TRIPWIRE (held exclusively
 * by org.oblivios.exit in User 0). External reporting requires REPORT_TRIPWIRE (write-only).
 * Decoy-config queries require READ_TRIPWIRE_DECOY_CONFIG (zero touch history).
 *
 * <p>Transaction order is part of the ABI with org.oblivios.exit; append new methods at the end.
 */
interface ITripwireService {
    /** Overview across User 0 and its APP_SLOT children. */
    TripwireAppSummary[] getOverview();

    /** Per-surface session breakdown and decoy modes for one (userId, packageName). */
    TripwireAppDetail getAppDetail(int userId, String packageName);

    /** Current history and default-bait settings. */
    TripwireSettings getSettings();

    /** Turns per-user CE history on or off (retentionDays in 1..90). */
    void setHistory(boolean enabled, int retentionDays);

    /** Turns default invisible bait on or off for non-Identified apps. */
    void setDefaultBaitEnabled(boolean enabled);

    /** Sets an explicit decoy mode (0=off, 1=bait, 2=substitute) for one app surface. */
    void setAppDecoyMode(int userId, String packageName, int surface, int mode);

    /** Clears all live and persisted touch records for User 0 and its APP_SLOT children. */
    void clearAll();

    /** Clears touch records for one (userId, packageName). */
    void clearApp(int userId, String packageName);

    /** Write-only external touch report from allowlisted providers (REPORT_TRIPWIRE). */
    oneway void reportExternalTouch(int targetUid, String targetPackage, int channel,
            boolean wasDenied, boolean isDecoyHit, boolean usedSubstitute);

    /** Read-only decoy mode and seed for one target UID (READ_TRIPWIRE_DECOY_CONFIG). */
    TripwireDecoyConfig getDecoyConfigForUid(int targetUid, int surface);

    /** Turns the clipboard decoy on or off for every app that has no override of its own (ADR-471). */
    void setClipboardDecoyGlobal(boolean enabled);

    void dismissUpdate(int userId, String packageName);

    /** The owner opened the Tripwire page that states the decoy photo: it is planted (ADR-509). */
    void armDecoyPhoto();
}
