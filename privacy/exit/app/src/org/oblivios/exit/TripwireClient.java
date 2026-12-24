// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.os.IBinder;
import android.os.RemoteException;

import com.android.internal.tripwire.ITripwireService;
import com.android.internal.tripwire.TripwireAppDetail;
import com.android.internal.tripwire.TripwireAppSummary;
import com.android.internal.tripwire.TripwireSettings;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Compartments exit app client for the system_server Tripwire service (ADR-449).
 *
 * <p>Uses {@link ProfileClient.Reader} and {@link ProfileClient#write} so Binder calls
 * never run on the main thread. Returns safe defaults (null, empty list, false) if the
 * service is unavailable or refuses a call.
 */
final class TripwireClient {
    static final String SERVICE_NAME = "tripwire";

    private volatile ITripwireService mService;
    private volatile boolean mLooked;

    private TripwireClient() {}

    static TripwireClient find() {
        return new TripwireClient();
    }

    private ITripwireService service() {
        ITripwireService current = mService;
        if (mLooked && (current == null || current.asBinder().isBinderAlive())) {
            return current;
        }
        ITripwireService found = null;
        try {
            Method get = Class.forName("android.os.ServiceManager").getMethod("getService", String.class);
            IBinder binder = (IBinder) get.invoke(null, SERVICE_NAME);
            found = binder == null ? null : ITripwireService.Stub.asInterface(binder);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Image without TripwireService: stay unavailable cleanly.
        }
        mService = found;
        mLooked = true;
        return mService;
    }

    boolean available() {
        return service() != null;
    }

    List<TripwirePresenter.OverviewItem> getOverview() {
        ITripwireService s = service();
        if (s == null) {
            return Collections.emptyList();
        }
        try {
            TripwireAppSummary[] raw = s.getOverview();
            if (raw == null || raw.length == 0) {
                return Collections.emptyList();
            }
            List<TripwirePresenter.OverviewItem> out = new ArrayList<>(raw.length);
            for (TripwireAppSummary a : raw) {
                if (a != null && a.packageName != null) {
                    out.add(new TripwirePresenter.OverviewItem(
                            a.userId, a.packageName, a.lastSeenSec,
                            a.totalSessions, a.bgSessions, a.decoyHits, a.channels, a.profileLabel));
                }
            }
            return out;
        } catch (RemoteException | RuntimeException e) {
            return Collections.emptyList();
        }
    }

    TripwireAppDetail getAppDetail(int userId, String packageName) {
        ITripwireService s = service();
        if (s == null || packageName == null) {
            return null;
        }
        try {
            return s.getAppDetail(userId, packageName);
        } catch (RemoteException | RuntimeException e) {
            return null;
        }
    }

    TripwireSettings getSettings() {
        ITripwireService s = service();
        if (s == null) {
            return null;
        }
        try {
            return s.getSettings();
        } catch (RemoteException | RuntimeException e) {
            return null;
        }
    }

    boolean setHistory(boolean enabled, int retentionDays) {
        ITripwireService s = service();
        if (s == null) {
            return false;
        }
        try {
            s.setHistory(enabled, retentionDays);
            return true;
        } catch (RemoteException | RuntimeException e) {
            return false;
        }
    }

    boolean setDefaultBaitEnabled(boolean enabled) {
        ITripwireService s = service();
        if (s == null) {
            return false;
        }
        try {
            s.setDefaultBaitEnabled(enabled);
            return true;
        } catch (RemoteException | RuntimeException e) {
            return false;
        }
    }

    boolean setClipboardDecoyGlobal(boolean enabled) {
        ITripwireService s = service();
        if (s == null) {
            return false;
        }
        try {
            s.setClipboardDecoyGlobal(enabled);
            return true;
        } catch (RemoteException | RuntimeException e) {
            return false;
        }
    }

    /** Sets an explicit decoy mode of one app for one surface; false when the service refuses it or is absent. */
    boolean setAppDecoyMode(int userId, String packageName, int surface, int mode) {
        ITripwireService s = service();
        if (s == null || packageName == null) {
            return false;
        }
        try {
            s.setAppDecoyMode(userId, packageName, surface, mode);
            return true;
        } catch (RemoteException | RuntimeException e) {
            return false;
        }
    }

    boolean clearAll() {
        ITripwireService s = service();
        if (s == null) {
            return false;
        }
        try {
            s.clearAll();
            return true;
        } catch (RemoteException | RuntimeException e) {
            return false;
        }
    }

    /** Says that the page which states the decoy photo is open (ADR-509). */
    void armDecoyPhoto() {
        ITripwireService s = service();
        if (s == null) {
            return;
        }
        try {
            s.armDecoyPhoto();
        } catch (RemoteException | RuntimeException e) {
            // Not planted: the next opening of the page asks again.
        }
    }

    /** Takes away the findings of the last update of one app. */
    boolean dismissUpdate(int userId, String packageName) {
        ITripwireService s = service();
        if (s == null || packageName == null) {
            return false;
        }
        try {
            s.dismissUpdate(userId, packageName);
            return true;
        } catch (RemoteException | RuntimeException e) {
            return false;
        }
    }

    boolean clearApp(int userId, String packageName) {
        ITripwireService s = service();
        if (s == null || packageName == null) {
            return false;
        }
        try {
            s.clearApp(userId, packageName);
            return true;
        } catch (RemoteException | RuntimeException e) {
            return false;
        }
    }
}
