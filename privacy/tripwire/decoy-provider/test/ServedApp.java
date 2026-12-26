package org.oblivios.tripwire.decoy;

import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.AttributionSource;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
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
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

/** An app that asks a real provider on this host, and the Tripwire service that says whether it is served the decoy. */
public final class ServedApp {
    public static final long SEED = 7;
    public static final int APP = 10123;
    public static final String NAME = "org.example.app";

    /** How often the decoy told that it answered. */
    public static int sTold;
    /** What it said was asked, the last time. */
    public static int sChannel;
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
            }
            return m.getReturnType() == boolean.class ? (Object) false : m.getReturnType() == int.class ? (Object) 0 : null;
        });
        sTripwire = new Binder();
        sTripwire.attachInterface((ITripwireService) service, ITripwireService.DESCRIPTOR);
        shadowOf(context.getPackageManager()).setPackagesForUid(APP, NAME);
        shadowOf(context).grantPermissions(permissions);
    }

    /** What the app gets, from the real rows or from the decoy. */
    public static <T> T as(ContentProvider provider, boolean served, Call<T> call) throws Exception {
        sServed = served;
        return as(provider, APP, NAME, call);
    }

    /** What an app with the uid of the provider gets, as the MMS service has that of the messages. */
    public static <T> T asNeighbour(ContentProvider provider, Call<T> call) throws Exception {
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).setPackagesForUid(Process.myUid(), "org.example.neighbour");
        return as(provider, Process.myUid(), "org.example.neighbour", call);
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
