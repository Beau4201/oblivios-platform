// SPDX-License-Identifier: Apache-2.0
package org.oblivios.tripwire.decoy;

import android.content.ContentProvider;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.sqlite.SQLiteDatabase;
import android.os.Binder;
import android.os.Process;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.os.StrictMode;
import android.os.UserHandle;
import android.telephony.TelephonyManager;
import android.util.Log;
import com.android.internal.tripwire.ITripwireService;
import com.android.internal.tripwire.TripwireDecoyConfig;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.oblivios.decoy.content.TripwirePersona;
import org.oblivios.decoy.content.TripwirePersonaFactory;
import org.oblivios.decoy.content.country.Packs;

/**
 * What {@link TripwireDoor} needs to serve a chosen app a decoy (ADR-470): ask Tripwire about the caller, keep the decoy
 * that the provider makes for it, and count the served call. Nothing here touches the data of the provider.
 */
public final class TripwireDecoy {
    // The values of SurfaceCatalog and DecoyPolicy in system_server; tools/check-decoy-provider.py keeps them equal.
    public static final int SURFACE_PEOPLE = 2;
    public static final int CHANNEL_CONTACTS = 7;
    public static final int CHANNEL_CALL_LOG = 8;
    public static final int CHANNEL_MESSAGES = 9;
    public static final int CHANNEL_CALENDAR = 10;
    private static final int DECOY_OFF = 0;
    private static final int DECOY_SUBSTITUTE = 2;

    private static final String TAG = "TripwireDecoy";
    private static final int MAX_DECOYS = 32;
    // room for some ten thousand contacts; the process that holds the decoys also runs the real providers
    private static final long MAX_BYTES = 16 << 20;
    /** The one that was asked last is the last. */
    private static final Map<List<Object>, Kept<?>> sDecoys = new LinkedHashMap<>(16, 0.75f, true);
    private static volatile boolean sWarned;

    /** Makes the decoy of a persona with the code of the provider, in the surroundings given (ADR-533, ADR-535). */
    public interface Maker<T> {
        T make(DecoyContext context, TripwirePersona persona);
    }

    private TripwireDecoy() {}

    /** Bounds what an app can write into a decoy: beyond it the database is full, as on a phone without room. */
    public static SQLiteDatabase bounded(SQLiteDatabase database) {
        database.setMaximumSize(MAX_BYTES);
        return database;
    }

    /**
     * The decoy mode and seed of the calling app for one surface. Never throws: without the service, or without the
     * permission, the mode is off and the app reads as today.
     */
    public static TripwireDecoyConfig configFor(int callingUid, int surface) {
        try {
            ITripwireService service = service();
            TripwireDecoyConfig config = service == null ? null : service.getDecoyConfigForUid(callingUid, surface);
            if (config != null) {
                return config;
            }
        } catch (RemoteException | RuntimeException e) {
            warnOnce("no decoy config", e);
        }
        TripwireDecoyConfig off = new TripwireDecoyConfig();
        off.mode = DECOY_OFF;
        return off;
    }

    public static boolean serves(TripwireDecoyConfig config) {
        return config.mode == DECOY_SUBSTITUTE;
    }

    /**
     * The package that asks {@code provider}, or null when nobody is to be served: also for the provider's own calls. A
     * provider that queries itself does so under its own identity, where {@code getCallingPackage} throws because the
     * package of the outer caller is not of this uid (TW2-REV-07). Ask this, never {@code getCallingPackage}.
     */
    public static String callingPackage(ContentProvider provider) {
        return Binder.getCallingUid() == Process.myUid() ? null : provider.getCallingPackage();
    }

    /**
     * The decoy that answers the Binder caller, or null: the call then goes on as today. The provider itself and the
     * system are never served. {@code permissions} are those the call needs, any of them: an app without one is here only
     * through a grant for the one item the owner picked, and that choice wins (owner, 2026-12-17). Null stands for a call
     * that was let through by something else than a permission. {@code source} is what the decoy depends on beside the
     * persona: another one gives a new decoy, and null serves this caller the real data. A decoy is kept until the next
     * day, a restart or the turn of {@link #MAX_DECOYS} others, for every app with the same seed, and what an app writes
     * into it is kept as long (ADR-535).
     * The caller closes it when the call is over.
     */
    static <T> Kept<T> forCaller(Context context, Supplier<Object> source, Maker<T> maker, String... permissions) {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid() || UserHandle.getAppId(uid) < Process.FIRST_APPLICATION_UID) {
            return null;
        }
        // the permission first: an app without one must not cost a call into system_server per query
        for (String permission : permissions) {
            if (permission == null || context.checkCallingPermission(permission) == PackageManager.PERMISSION_GRANTED) {
                TripwireDecoyConfig config = configFor(uid, SURFACE_PEOPLE);
                Object from = serves(config) ? source.get() : null;
                return from == null ? null : decoy(context, from, config.seed, maker);
            }
        }
        return null;
    }

    /** Counts one served decoy read of {@code packageName}. Never throws: a lost count does not change what is served. */
    public static void report(int callingUid, String packageName, int channel) {
        try {
            ITripwireService service = service();
            if (service != null) {
                service.reportExternalTouch(callingUid, packageName, channel, false, true, true);
            }
        } catch (RemoteException | RuntimeException e) {
            warnOnce("decoy hit not counted", e);
        }
    }

    /** One trace per process: a missing service or permission would otherwise log on every query of every app. */
    private static void warnOnce(String what, Exception e) {
        if (!sWarned) {
            sWarned = true;
            Log.w(TAG, what, e);
        }
    }

    /**
     * The decoy of one app for today. Null on a device without a country pack: the real data then stays (ADR-470). Any
     * other failure is thrown, so that the call of a served app fails instead of reaching the real data.
     */
    @SuppressWarnings("unchecked")  // a source belongs to one provider, which makes one type
    private static <T> Kept<T> decoy(Context context, Object source, long seed, Maker<T> maker) {
        TelephonyManager phone = context.getSystemService(TelephonyManager.class);
        String simCountry = phone == null ? "" : phone.getSimCountryIso();
        ZoneId zone = ZoneId.systemDefault();
        Locale locale = Locale.getDefault();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        // the region is part of the key: after a change to a region without a pack the real data stays (ADR-470)
        List<Object> key = Arrays.asList(source, seed, today, simCountry, zone, locale);
        List<Kept<?>> dropped = new ArrayList<>();
        Kept<T> kept;
        synchronized (sDecoys) {
            sDecoys.entrySet().removeIf(old -> !old.getKey().contains(today) && dropped.add(old.getValue()));
            kept = (Kept<T>) sDecoys.computeIfAbsent(key, unused -> new Kept<T>());
            // here, where nobody can drop it before it is counted
            kept.mUsers.incrementAndGet();
            if (sDecoys.size() > MAX_DECOYS) {
                Iterator<Kept<?>> oldest = sDecoys.values().iterator();
                dropped.add(oldest.next());
                oldest.remove();
            }
        }
        // the memory of an old one is not closed: a cursor may still read it, and the collector closes it
        dropped.forEach(Kept::close);
        boolean served = false;
        try {
            // a lock of its own: no app waits for the decoy of another one
            synchronized (kept) {
                if (kept.decoy == null) {
                    Optional<TripwirePersona> persona = TripwirePersonaFactory.make(seed,
                            Packs.forDevice(simCountry, zone, locale), Instant.now());
                    if (!persona.isPresent()) {
                        return null;
                    }
                    kept.make(context, maker, persona.get());
                }
            }
            served = true;
            return kept;
        } finally {
            if (!served) {
                kept.close();
            }
        }
    }

    /**
     * One decoy and its surroundings; both are null until it is made. The list of decoys uses it and each call that got it,
     * and the last of them to close it takes its files along. So a call ends as any other when its decoy is dropped
     * meanwhile (TW2-REV-62), and the app that drops it waits for nobody (TW2-REV-58).
     */
    static final class Kept<T> implements AutoCloseable {
        T decoy;
        private volatile DecoyContext mContext;
        private final AtomicInteger mUsers = new AtomicInteger(1);

        /** On its own identity, as the start of a provider: what the decoy asks itself is no call of the app. */
        void make(Context phone, Maker<T> maker, TripwirePersona persona) {
            DecoyContext context = new DecoyContext(phone);
            // the start of a provider changes this for its thread, which is here that of any call
            StrictMode.ThreadPolicy policy = StrictMode.getThreadPolicy();
            long identity = Binder.clearCallingIdentity();
            try {
                decoy = maker.make(context, persona);
                context.filled();
                mContext = context;
            } finally {
                Binder.restoreCallingIdentity(identity);
                StrictMode.setThreadPolicy(policy);
                if (mContext == null) {
                    context.remove();
                }
            }
        }

        @Override
        public void close() {
            if (mUsers.decrementAndGet() == 0 && mContext != null) {
                mContext.remove();
            }
        }
    }

    private static ITripwireService service() {
        return ITripwireService.Stub.asInterface(ServiceManager.getService("tripwire"));
    }
}
