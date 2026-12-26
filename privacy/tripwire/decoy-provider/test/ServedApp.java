package org.oblivios.tripwire.decoy;

import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.AttributionSource;
import android.content.ContentInterface;
import android.content.ContentProvider;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteCallback;
import android.os.ServiceManager;
import android.telephony.TelephonyManager;

import com.android.internal.tripwire.ITripwireService;
import com.android.internal.tripwire.TripwireDecoyConfig;

import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowBinder;
import org.robolectric.shadows.ShadowServiceManager;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.lang.reflect.Proxy;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** An app that asks a real provider on this host, and the Tripwire service that says whether it is served the decoy. */
public final class ServedApp {
    public static final long SEED = 7;
    public static final int APP = 10123;
    public static final String NAME = "org.example.app";

    /** How often the decoy told that it answered. */
    public static int sTold;
    /** What it said was asked, the last time. */
    public static int sChannel;
    /** Runs once in the next served call: the app has its decoy, which has not answered yet. */
    public static Runnable sWhenTold;
    /** What tells this app from another one; a test sets it back. */
    public static long sSeed;
    private static Binder sTripwire;
    private static boolean sServed;

    @Implements(ServiceManager.class)
    public static class Services extends ShadowServiceManager {
        @Implementation protected static IBinder getService(String name) {
            return name.equals("tripwire") ? sTripwire : ShadowServiceManager.getService(name);
        }
    }

    public interface Call<T> { T run() throws Exception; }

    private ServedApp() {}

    /** What was made for the served apps so far; found by its type, since the test also runs on the code before ADR-533. */
    public static Map<?, ?> decoys() {
        return ReflectionHelpers.getStaticField(Arrays.stream(TripwireDecoy.class.getDeclaredFields())
                .filter(field -> field.getType() == Map.class).findFirst().orElseThrow());
    }

    /** The app on a Dutch phone, with these permissions, before its first question. */
    public static void install(String... permissions) {
        sSeed = SEED;
        sWhenTold = null;
        decoys().clear();
        Locale.setDefault(new Locale("nl", "NL"));
        Application context = RuntimeEnvironment.getApplication();
        TelephonyManager phones = context.getSystemService(TelephonyManager.class);
        shadowOf(phones).setSimCountryIso("nl");
        shadowOf(phones).setNetworkCountryIso("nl");
        Object service = Proxy.newProxyInstance(ServedApp.class.getClassLoader(), new Class<?>[] {ITripwireService.class}, (p, m, a) -> {
            if (m.getName().equals("getDecoyConfigForUid")) {
                TripwireDecoyConfig config = new TripwireDecoyConfig();
                config.mode = sServed ? 2 : 0;
                config.seed = sSeed;
                return config;
            }
            if (m.getName().equals("reportExternalTouch")) {
                sTold++;
                sChannel = (int) a[2];
                Runnable once = sWhenTold;
                sWhenTold = null;
                if (once != null) once.run();
            }
            return m.getReturnType() == boolean.class ? (Object) false : m.getReturnType() == int.class ? (Object) 0 : null;
        });
        sTripwire = new Binder();
        sTripwire.attachInterface((ITripwireService) service, ITripwireService.DESCRIPTOR);
        shadowOf(context.getPackageManager()).setPackagesForUid(APP, NAME);
        shadowOf(context).grantPermissions(permissions);
    }

    /** A provider as an app calls it: by its transport, past which no call goes to it on a phone (ADR-535). */
    public static final class Door {
        private final ContentInterface mDoor;

        public Door(ContentProvider provider) {
            mDoor = ReflectionHelpers.getField(ReflectionHelpers.getField(provider, "mTransport"), "mInterface");
        }

        public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) throws Exception {
            return mDoor.query(uri, projection, ContentResolver.createSqlQueryBundle(selection, args, order), null);
        }
        public String getType(Uri uri) throws Exception { return mDoor.getType(uri); }
        public Uri insert(Uri uri, ContentValues values) throws Exception { return mDoor.insert(uri, values, null); }
        public int bulkInsert(Uri uri, ContentValues[] values) throws Exception { return mDoor.bulkInsert(uri, values); }
        public int update(Uri uri, ContentValues values, String selection, String[] args) throws Exception {
            return mDoor.update(uri, values, ContentResolver.createSqlQueryBundle(selection, args));
        }
        public int delete(Uri uri, String selection, String[] args) throws Exception {
            return mDoor.delete(uri, ContentResolver.createSqlQueryBundle(selection, args));
        }
        public ContentProviderResult[] applyBatch(ArrayList<ContentProviderOperation> batch) throws Exception { return mDoor.applyBatch("", batch); }
        public Bundle call(String method, String arg, Bundle extras) throws Exception { return mDoor.call("", method, arg, extras); }
        public ParcelFileDescriptor openFile(Uri uri, String mode) throws Exception { return mDoor.openFile(uri, mode, null); }
        public AssetFileDescriptor openAssetFile(Uri uri, String mode) throws Exception { return mDoor.openAssetFile(uri, mode, null); }
        public AssetFileDescriptor openTypedAssetFile(Uri uri, String filter, Bundle opts) throws Exception {
            return mDoor.openTypedAssetFile(uri, filter, opts, null);
        }
    }

    /** The decoys that are ready, as the providers made them. */
    public static List<Object> made() {
        return decoys().values().stream().map(kept -> ReflectionHelpers.<Object>getField(kept, "decoy")).filter(Objects::nonNull).toList();
    }

    /** Drops every decoy, as the change of the day does. */
    public static void drop() {
        List<Object> dropped = new ArrayList<>(decoys().values());
        decoys().clear();
        // the name before TW2-REV-62, on which the test runs too
        dropped.forEach(kept -> ReflectionHelpers.callInstanceMethod(kept, kept instanceof AutoCloseable ? "close" : "remove"));
    }

    /** The folders of the decoys on the disk. */
    public static List<String> folders() {
        String[] folders = new File(RuntimeEnvironment.getApplication().getNoBackupFilesDir(), "store").list();
        return folders == null ? List.of() : List.of(folders);
    }

    /** ADR-535: a database of a decoy is in memory, and an app cannot fill the phone through it. */
    public static void inMemoryAndBounded(SQLiteOpenHelper... databases) {
        for (SQLiteOpenHelper database : databases) {
            if (database.getDatabaseName() != null || database.getReadableDatabase().getMaximumSize() > 16 << 20) {
                throw new AssertionError(database + " " + database.getDatabaseName() + " " + database.getReadableDatabase().getMaximumSize());
            }
        }
    }

    /** Puts the decoy that a test makes in the place of the first one. */
    public static void replace(TripwireDecoy.Maker<?> maker) {
        ReflectionHelpers.setField(decoys().values().iterator().next(), "decoy", maker.make(new DecoyContext(RuntimeEnvironment.getApplication()), null));
    }

    /** What the app gets, from the real rows or from the decoy. */
    public static <T> T as(ContentProvider provider, boolean served, Call<T> call) throws Exception {
        sServed = served;
        return as(provider, APP, NAME, call);
    }

    /** The same in words, or how it fails; the runtime of this host names a variable that is null, that of the phone does not. */
    public static String answer(ContentProvider provider, boolean served, Call<Object> call) throws Exception {
        return as(provider, served, () -> {
            try {
                Object answer = call.run();
                return answer instanceof Object[] all ? Arrays.toString(all) : String.valueOf(answer);
            } catch (Exception e) {
                return "throws " + e.getClass().getSimpleName() + " " + String.valueOf(e.getMessage()).replaceAll("because \".*\" is null", "on null");
            }
        });
    }

    /** What an app with the uid of the provider gets, as the MMS service has that of the messages. */
    public static <T> T asNeighbour(ContentProvider provider, Call<T> call) throws Exception {
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).setPackagesForUid(Process.myUid(), "org.example.neighbour");
        return as(provider, Process.myUid(), "org.example.neighbour", call);
    }

    /** What a part of the system gets that asks under its name. */
    public static <T> T asSystem(ContentProvider provider, Call<T> call) throws Exception {
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).setPackagesForUid(Process.SYSTEM_UID, "android");
        return as(provider, Process.SYSTEM_UID, "android", call);
    }

    private static <T> T as(ContentProvider provider, int uid, String name, Call<T> call) throws Exception {
        ShadowBinder.setCallingUid(uid);
        AttributionSource app = new AttributionSource.Builder(uid).setPackageName(name).build();
        Object before = ReflectionHelpers.callInstanceMethod(ContentProvider.class, provider, "setCallingAttributionSource",
                ClassParameter.from(AttributionSource.class, app));
        try {
            return call.run();
        } finally {
            ReflectionHelpers.callInstanceMethod(ContentProvider.class, provider, "setCallingAttributionSource",
                    ClassParameter.from(AttributionSource.class, before));
            ShadowBinder.setCallingUid(Process.myUid());
        }
    }

    /** The type that the activity manager hands to an app which cannot reach the provider: the provider is told no name. */
    public static String typeForNobody(ContentProvider provider, String uri) throws Exception {
        return typeForSystem(uri, answer -> provider.getIContentProvider().getTypeAnonymousAsync(Uri.parse(uri), answer));
    }

    /** The type that the system finds for an intent of any app: for a share screen, a shortcut or a start in a task fragment. */
    public static String typeForSystem(ContentProvider provider, String uri) throws Exception {
        AttributionSource system = new AttributionSource.Builder(Process.SYSTEM_UID).setPackageName("android").build();
        return typeForSystem(uri, answer -> provider.getIContentProvider().getTypeAsync(system, Uri.parse(uri), answer));
    }

    private interface Question { void ask(RemoteCallback answer) throws Exception; }

    private static String typeForSystem(String uri, Question question) throws Exception {
        Bundle[] answer = new Bundle[1];
        ShadowBinder.setCallingUid(Process.SYSTEM_UID);
        try {
            question.ask(new RemoteCallback(result -> answer[0] = result));
        } finally {
            ShadowBinder.setCallingUid(Process.myUid());
        }
        if (answer[0] == null || answer[0].containsKey(ContentResolver.REMOTE_CALLBACK_ERROR)) {
            throw new AssertionError("no answer on " + uri + ": " + answer[0]);
        }
        return answer[0].getString(ContentResolver.REMOTE_CALLBACK_RESULT);
    }
}
