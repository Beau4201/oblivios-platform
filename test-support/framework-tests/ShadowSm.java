package org.oblivios.test;

import android.os.IBinder;
import android.os.ServiceManager;

import java.util.concurrent.ConcurrentHashMap;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowServiceManager;

/** The registry of the service manager, without a service manager. */
@Implements(value = ServiceManager.class, isInAndroidSdk = false)
public class ShadowSm extends ShadowServiceManager {
    private static final ConcurrentHashMap<String, IBinder> sAll = new ConcurrentHashMap<>();

    @Implementation
    protected static void addService(String n, IBinder b) {
        sAll.put(n, b);
    }

    @Implementation
    protected static void addService(String n, IBinder b, boolean i) {
        sAll.put(n, b);
    }

    @Implementation
    protected static void addService(String n, IBinder b, boolean i, int d) {
        sAll.put(n, b);
    }

    @Implementation
    protected static IBinder getService(String n) {
        IBinder b = sAll.get(n);
        return b != null ? b : ShadowServiceManager.getService(n);
    }

    @Implementation
    protected static IBinder checkService(String n) {
        return getService(n);
    }
}
