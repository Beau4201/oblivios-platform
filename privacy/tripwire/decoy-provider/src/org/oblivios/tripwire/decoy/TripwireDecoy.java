// SPDX-License-Identifier: Apache-2.0
package org.oblivios.tripwire.decoy;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Binder;
import android.os.Process;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.os.UserHandle;
import android.provider.BaseColumns;
import android.telephony.TelephonyManager;
import android.util.Log;
import com.android.internal.tripwire.ITripwireService;
import com.android.internal.tripwire.TripwireDecoyConfig;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import org.oblivios.decoy.content.TripwirePersona;
import org.oblivios.decoy.content.TripwirePersonaFactory;
import org.oblivios.decoy.content.country.Packs;

/**
 * What a data provider needs to serve a chosen app a decoy (ADR-470): ask Tripwire about the caller, build the decoy
 * tables in memory and count the served read. Nothing here opens a file or a socket, and nothing touches the database of
 * the provider.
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
    private static final int MAX_DATABASES = 32;
    private static final Map<String, SQLiteDatabase> sDatabases = new HashMap<>();
    private static volatile boolean sWarned;

    /** The tables a provider serves. */
    public enum Kind {
        CONTACTS(DecoyRows::contacts),
        CALLS((persona, phonebook) -> DecoyRows.calls(persona)),
        MESSAGES((persona, phonebook) -> DecoyRows.messages(persona)),
        CALENDAR((persona, phonebook) -> DecoyRows.calendar(persona));

        private final BiFunction<TripwirePersona, DecoyRows.Phonebook, Map<String, List<Map<String, Object>>>> mRows;

        Kind(BiFunction<TripwirePersona, DecoyRows.Phonebook, Map<String, List<Map<String, Object>>>> rows) {
            mRows = rows;
        }
    }

    private TripwireDecoy() {}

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
     * The decoy tables that answer the Binder caller, or empty: the call then goes on as today. The provider itself and
     * the system are never served. {@code permissions} are those the call needs, any of them: an app without one is here
     * only through a grant for the one item the owner picked, and that choice wins (owner, 2026-12-17).
     */
    public static Optional<SQLiteDatabase> forCaller(Context context, Kind kind,
            Map<String, ? extends Collection<String>> columns, String... permissions) {
        return forCaller(context, kind, null, columns, permissions);
    }

    /** As above, for {@link Kind#CONTACTS}, whose rows need the {@code phonebook} of the provider. */
    public static Optional<SQLiteDatabase> forCaller(Context context, Kind kind, DecoyRows.Phonebook phonebook,
            Map<String, ? extends Collection<String>> columns, String... permissions) {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid() || UserHandle.getAppId(uid) < Process.FIRST_APPLICATION_UID) {
            return Optional.empty();
        }
        // the permission first: an app without one must not cost a call into system_server per query
        for (String permission : permissions) {
            if (context.checkCallingPermission(permission) == PackageManager.PERMISSION_GRANTED) {
                TripwireDecoyConfig config = configFor(uid, SURFACE_PEOPLE);
                return serves(config) ? database(context, kind, config.seed, phonebook, columns)
                        : Optional.empty();
            }
        }
        return Optional.empty();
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
     * The decoy tables of one app for today, in memory. Empty on a device without a country pack: the real data then
     * stays (ADR-470). Any other failure is thrown, so that the query of a served app fails instead of reading the real
     * database. {@code columns} names, per table, what the provider may be asked for; it is fixed per kind.
     */
    private static synchronized Optional<SQLiteDatabase> database(Context context, Kind kind, long seed,
            DecoyRows.Phonebook phonebook, Map<String, ? extends Collection<String>> columns) {
        TelephonyManager phone = context.getSystemService(TelephonyManager.class);
        String simCountry = phone == null ? "" : phone.getSimCountryIso();
        ZoneId zone = ZoneId.systemDefault();
        Locale locale = Locale.getDefault();
        // the region is part of the key: after a change to a region without a pack the real data stays (ADR-470)
        String key = kind + ":" + seed + ":" + LocalDate.now(ZoneOffset.UTC) + ":" + simCountry + ":" + zone + ":" + locale;
        if (phonebook != null) {
            // a second language alone, or a provider that has not followed a change yet, files names another way
            key += ":" + phonebook.labels().get();
        }
        SQLiteDatabase db = sDatabases.get(key);
        if (db == null) {
            Optional<TripwirePersona> persona = TripwirePersonaFactory.make(seed,
                    Packs.forDevice(simCountry, zone, locale), Instant.now());
            if (!persona.isPresent()) {
                return Optional.empty();
            }
            db = build(kind.mRows.apply(persona.get(), phonebook), columns);
            // not closed: a cursor may still read an old one; the collector closes it
            if (sDatabases.size() >= MAX_DATABASES) {
                sDatabases.clear();
            }
            sDatabases.put(key, db);
        }
        return Optional.of(db);
    }

    /** The query of a served app on the decoy tables: its projection, selection and order on the rows of the route. */
    public static Cursor query(SQLiteDatabase db, DecoyRoutes.Route route, String[] projection, String selection,
            String[] selectionArgs, String sortOrder, String limit) {
        if (projection != null && projection.length == 1 && BaseColumns._COUNT.equals(projection[0])) {
            projection = new String[] {"COUNT(*) AS " + BaseColumns._COUNT};
        }
        return db.query(route.table(), projection, DecoyRoutes.and(route.where(), selection),
                DecoyRoutes.args(route.args(), selectionArgs), null, null, sortOrder, limit);
    }

    private static ITripwireService service() {
        return ITripwireService.Stub.asInterface(ServiceManager.getService("tripwire"));
    }

    private static SQLiteDatabase build(Map<String, List<Map<String, Object>>> tables,
            Map<String, ? extends Collection<String>> columns) {
        SQLiteDatabase db = SQLiteDatabase.createInMemory(new SQLiteDatabase.OpenParams.Builder().build());
        for (Map.Entry<String, List<Map<String, Object>>> table : tables.entrySet()) {
            Collection<String> asked = columns.containsKey(table.getKey()) ? columns.get(table.getKey()) : List.of();
            db.execSQL(DecoyRows.createTable(table.getKey(), table.getValue(), asked));
            for (Map<String, Object> row : table.getValue()) {
                ContentValues values = new ContentValues(row.size());
                for (Map.Entry<String, Object> column : row.entrySet()) {
                    if (column.getValue() instanceof Long number) {
                        values.put(column.getKey(), number);
                    } else {
                        values.put(column.getKey(), (String) column.getValue());
                    }
                }
                db.insertOrThrow(table.getKey(), null, values);
            }
        }
        return db;
    }
}
