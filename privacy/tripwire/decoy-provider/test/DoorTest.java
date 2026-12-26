package com.android.providers.contacts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ContentInterface;
import android.content.ContentProvider;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ProviderInfo;
import android.content.pm.UserInfo;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.UserManager;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.tripwire.decoy.ServedApp;
import org.oblivios.tripwire.decoy.TripwireDecoy;
import org.oblivios.tripwire.decoy.TripwireDoor;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The door alone (ADR-535), before a provider that only tells which of its methods was asked: every method of the interface that
 * the framework calls, read from that interface, with each set of permissions.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = Application.class, shadows = ServedApp.Services.class)
public class DoorTest {
    private static final String READ = Manifest.permission.READ_CONTACTS;
    private static final String WRITE = Manifest.permission.WRITE_CONTACTS;
    /** The method, with the mode of an open, and the permissions of which one is enough; as the framework asks for them. */
    private static final Map<String, Set<String>> NEEDS = new TreeMap<>(Map.ofEntries(Map.entry("query", Set.of(READ)), Map.entry("getType", Set.of(READ)),
            Map.entry("getStreamTypes", Set.of(READ)), Map.entry("canonicalize", Set.of(READ)), Map.entry("uncanonicalize", Set.of(READ)),
            Map.entry("refresh", Set.of(READ)), Map.entry("openTypedAssetFile", Set.of(READ)), Map.entry("openFile r", Set.of(READ)),
            Map.entry("openAssetFile r", Set.of(READ)), Map.entry("openFile rw", Set.of(WRITE)), Map.entry("openAssetFile rw", Set.of(WRITE)),
            Map.entry("insert", Set.of(WRITE)), Map.entry("bulkInsert", Set.of(WRITE)), Map.entry("delete", Set.of(WRITE)), Map.entry("update", Set.of(WRITE)),
            Map.entry("applyBatch", Set.of(READ, WRITE)), Map.entry("call", Set.of(READ, WRITE)), Map.entry("checkUriPermission", Set.of())));

    /** Tells what it was asked, and by whom. */
    private static final class Probe extends ContentProvider {
        final List<String> mAsked = new ArrayList<>();
        boolean mFails;

        private <T> T told(String method, T answer) {
            if (mFails) throw new IllegalStateException("asked");
            mAsked.add(method + " by " + getCallingPackageUnchecked());
            return answer;
        }

        @Override public boolean onCreate() { return true; }
        @Override public Cursor query(Uri uri, String[] projection, Bundle args, CancellationSignal signal) { return told("query", null); }
        @Override public Cursor query(Uri uri, String[] projection, String where, String[] args, String order) { return told("other", null); }
        @Override public String getType(Uri uri) { return told("getType", null); }
        @Override public String[] getStreamTypes(Uri uri, String filter) { return told("getStreamTypes", null); }
        @Override public Uri canonicalize(Uri uri) { return told("canonicalize", null); }
        @Override public Uri uncanonicalize(Uri uri) { return told("uncanonicalize", null); }
        @Override public boolean refresh(Uri uri, Bundle extras, CancellationSignal signal) { return told("refresh", true); }
        @Override public int checkUriPermission(Uri uri, int uid, int flags) { return told("checkUriPermission", 0); }
        @Override public Uri insert(Uri uri, ContentValues values, Bundle extras) { return told("insert", null); }
        @Override public Uri insert(Uri uri, ContentValues values) { return told("other", null); }
        @Override public int bulkInsert(Uri uri, ContentValues[] values) { return told("bulkInsert", 0); }
        @Override public int delete(Uri uri, Bundle extras) { return told("delete", 0); }
        @Override public int delete(Uri uri, String where, String[] args) { return told("other", 0); }
        @Override public int update(Uri uri, ContentValues values, Bundle extras) { return told("update", 0); }
        @Override public int update(Uri uri, ContentValues values, String where, String[] args) { return told("other", 0); }
        @Override public ParcelFileDescriptor openFile(Uri uri, String mode, CancellationSignal signal) { return told("openFile " + mode, null); }
        @Override public AssetFileDescriptor openAssetFile(Uri uri, String mode, CancellationSignal signal) { return told("openAssetFile " + mode, null); }
        @Override public AssetFileDescriptor openTypedAssetFile(Uri uri, String filter, Bundle opts, CancellationSignal signal) {
            return told("openTypedAssetFile", null);
        }
        @Override public ContentProviderResult[] applyBatch(String authority, ArrayList<ContentProviderOperation> batch) { return told("applyBatch", null); }
        @Override public Bundle call(String authority, String method, String arg, Bundle extras) { return told("call", null); }
    }

    private final Probe mReal = new Probe();
    private Probe mDecoy;
    private Context mAround;

    @Before public void setUp() {
        ServedApp.install();
        attach(mReal, RuntimeEnvironment.getApplication());
        TripwireDoor.hang(mReal, TripwireDecoy.CHANNEL_CONTACTS, READ, WRITE, () -> "a source",
                (context, persona) -> mDecoy = attach(new Probe(), mAround = context), decoy -> decoy);
    }

    private static Probe attach(Probe probe, Context context) {
        ProviderInfo info = new ProviderInfo();
        info.authority = "x";
        probe.attachInfo(context, info);
        return probe;
    }

    private void ask(boolean served, Method method, String mode) throws Exception {
        ContentInterface door = ReflectionHelpers.getField(ReflectionHelpers.getField(mReal, "mTransport"), "mInterface");
        Object[] args = new Object[method.getParameterCount()];
        for (int i = 0; i < args.length; i++) {
            Class<?> type = method.getParameterTypes()[i];
            args[i] = type == Uri.class ? Uri.EMPTY : type == String.class ? mode : type == int.class ? (Object) 0 : type == ArrayList.class ? new ArrayList<>() : null;
        }
        ServedApp.as(mReal, served, () -> method.invoke(door, args));
    }

    @Test public void everyMethodIsOfTheDecoy() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        Set<String> methods = new TreeSet<>();
        for (Set<String> held : List.of(Set.of(READ), Set.of(WRITE), Set.of(READ, WRITE), Set.<String>of())) {
            shadowOf(app).denyPermissions(READ, WRITE);
            shadowOf(app).grantPermissions(held.toArray(new String[0]));
            for (Method method : ContentInterface.class.getMethods()) {
                if (!Modifier.isAbstract(method.getModifiers())) continue;  // an old form, which goes on to one of these
                for (String mode : List.of("r", "rw")) {
                    String name = method.getName() + (method.getName().matches("open(Asset)?File") ? " " + mode : "");
                    methods.add(name);
                    boolean hidden = NEEDS.get(name).stream().anyMatch(held::contains);
                    for (boolean served : new boolean[] {true, false}) {
                        mReal.mAsked.clear();
                        if (mDecoy != null) mDecoy.mAsked.clear();
                        int told = ServedApp.sTold;
                        ask(served, method, mode);
                        String who = held + " " + served + " " + name;
                        List<String> once = List.of(name + " by " + ServedApp.NAME);
                        assertEquals(who, served && hidden ? List.of() : once, mReal.mAsked);
                        assertEquals(who, served && hidden ? once : List.of(), mDecoy == null ? List.of() : mDecoy.mAsked);
                        assertEquals(who, told + (served && hidden ? 1 : 0), ServedApp.sTold);
                    }
                }
            }
        }
        assertEquals(NEEDS.keySet(), methods);
    }

    private List<String> asked(boolean served, ServedApp.Call<?> question) throws Exception {
        mReal.mAsked.clear();
        if (mDecoy != null) mDecoy.mAsked.clear();
        ServedApp.as(mReal, served, question);
        return List.of(mReal.mAsked.isEmpty() ? "" : "real", mDecoy == null || mDecoy.mAsked.isEmpty() ? "" : "decoy");
    }

    /** TW2-REV-52: a provider without a permission for a write. The framework let a write through before it comes here; a call it did not check. */
    @Test public void writeWithoutAPermissionIsOfTheDecoy() throws Exception {
        List<String> real = List.of("real", "");
        List<String> decoy = List.of("", "decoy");
        boolean[] writer = new boolean[1];
        TripwireDoor.hang(mReal, TripwireDecoy.CHANNEL_MESSAGES, READ, app -> {
            assertEquals(ServedApp.NAME, app);
            return writer[0];
        }, () -> "a source", (context, persona) -> mDecoy = attach(new Probe(), context), one -> one);
        ServedApp.Door door = new ServedApp.Door(mReal);
        Uri u = Uri.parse("content://x");
        ArrayList<ContentProviderOperation> write = new ArrayList<>(List.of(ContentProviderOperation.newCall(u, "a", "b").build(),
                ContentProviderOperation.newDelete(u).build()));
        ArrayList<ContentProviderOperation> none = new ArrayList<>(List.of(ContentProviderOperation.newCall(u, "a", "b").build()));
        for (boolean reads : new boolean[] {false, true}) {
            if (reads) shadowOf((Application) RuntimeEnvironment.getApplication()).grantPermissions(READ);
            for (boolean writes : new boolean[] {false, true}) {
                writer[0] = writes;
                String who = "reads " + reads + " writes " + writes;
                for (ServedApp.Call<?> let : List.<ServedApp.Call<?>>of(() -> door.insert(u, null), () -> door.bulkInsert(u, null), () -> door.update(u, null, null, null),
                        () -> door.delete(u, null, null), () -> door.openFile(u, "w"), () -> door.openAssetFile(u, "rw"), () -> door.applyBatch(write))) {
                    assertEquals(who, decoy, asked(true, let));
                    assertEquals(who, real, asked(false, let));
                }
                for (ServedApp.Call<?> any : List.<ServedApp.Call<?>>of(() -> door.call("a", "b", null), () -> door.applyBatch(none))) {
                    assertEquals(who, reads || writes ? decoy : real, asked(true, any));
                    assertEquals(who, real, asked(false, any));
                }
                for (ServedApp.Call<?> read : List.<ServedApp.Call<?>>of(() -> door.getType(u), () -> door.query(u, null, null, null, null), () -> door.openFile(u, "r"))) {
                    assertEquals(who, reads ? decoy : real, asked(true, read));
                }
            }
        }
        // the system and the provider itself are asked about by nobody
        assertEquals(real, asked(true, () -> ServedApp.asSystem(mReal, () -> door.delete(u, null, null))));
    }

    /** When it cannot be told whether the app may write, its call fails and the real provider is not asked. */
    @Test public void callOfAnUnknownWriterFails() throws Exception {
        TripwireDoor.hang(mReal, TripwireDecoy.CHANNEL_MESSAGES, READ, app -> {
            throw new IllegalStateException(app);
        }, () -> "a source", (context, persona) -> mDecoy = attach(new Probe(), context), one -> one);
        assertEquals("throws IllegalStateException " + ServedApp.NAME, ServedApp.answer(mReal, true, () -> new ServedApp.Door(mReal).call("a", "b", null)));
        assertEquals(List.of(), mReal.mAsked);
    }

    /** The provider knows who asks before and after its decoy answered, and the decoy knows nobody when it is done, also by an error. */
    @Test public void callerIsTheSameAfterTheDecoy() throws Exception {
        shadowOf((Application) RuntimeEnvironment.getApplication()).grantPermissions(READ);
        ServedApp.Door door = new ServedApp.Door(mReal);
        ServedApp.as(mReal, true, () -> {
            door.getType(Uri.EMPTY);
            assertEquals(ServedApp.NAME, mReal.getCallingPackage());
            return null;
        });
        assertEquals(null, mDecoy.getCallingPackageUnchecked());
        assertFalse(mDecoy.mAsked.isEmpty());
        assertTrue(mReal.mAsked.isEmpty());
    }

    /** The system, the provider itself and an app with its uid are never served. */
    @Test public void neighbourIsNotServed() throws Exception {
        shadowOf((Application) RuntimeEnvironment.getApplication()).grantPermissions(READ, WRITE);
        ServedApp.as(mReal, true, () -> null);  // from here on Tripwire serves whoever it is asked about
        ServedApp.asNeighbour(mReal, () -> new ServedApp.Door(mReal).getType(Uri.EMPTY));
        assertEquals(List.of("getType by org.example.neighbour"), mReal.mAsked);
        ServedApp.typeForSystem(mReal, "content://x");
        ServedApp.typeForNobody(mReal, "content://x");
        assertEquals(3, mReal.mAsked.size());
        ServedApp.asSystem(mReal, () -> new ServedApp.Door(mReal).getType(Uri.EMPTY));
        assertEquals("getType by android", mReal.mAsked.get(3));
        assertEquals(null, mDecoy);
    }

    /** Runs in the maker of the next decoy, after it wrote a file. */
    private void whileMade(Runnable what) {
        TripwireDoor.hang(mReal, TripwireDecoy.CHANNEL_CONTACTS, READ, WRITE, () -> "a source", (context, persona) -> {
            mAround = context;
            write(context);
            Runnable once = mWhileMade;
            mWhileMade = null;
            if (once != null) once.run();
            return mDecoy = attach(new Probe(), context);
        }, decoy -> decoy);
        mWhileMade = what;
    }

    private Runnable mWhileMade;

    /** Writes wherever a provider can, or finds no place. */
    private static void write(Context context) {
        for (File folder : List.of(context.getFilesDir(), context.getCacheDir(), context.getDir("parts", 0), context.getDatabasePath("x.db").getParentFile())) {
            try {
                new File(folder, "x").createNewFile();
            } catch (IOException e) {
                // as on a phone without room
            }
        }
        context.getSharedPreferences("x", 0).edit().putString("a", "b").commit();
    }

    /** TW2-REV-57: a dropped decoy leaves no file, whether it was made, was being made or still answers a call. */
    @Test public void droppedDecoyLeavesNoFile() throws Exception {
        shadowOf((Application) RuntimeEnvironment.getApplication()).grantPermissions(READ);
        List<String> before = ServedApp.folders();
        List<String> decoy = List.of("", "decoy");
        whileMade(ServedApp::drop);
        ServedApp.Door asked = new ServedApp.Door(mReal);
        assertEquals("dropped while it is made", decoy, asked(true, () -> asked.getType(Uri.EMPTY)));
        assertEquals("dropped while it is made", before, ServedApp.folders());
        write(mAround);
        assertEquals("a call that goes on", before, ServedApp.folders());

        assertEquals(decoy, asked(true, () -> asked.getType(Uri.EMPTY)));
        assertEquals("a decoy in use has its files", before.size() + 1, ServedApp.folders().size());
        assertTrue(new File(mAround.getFilesDir(), "x").exists());
        ServedApp.drop();
        assertEquals("dropped after it was made", before, ServedApp.folders());
        write(mAround);
        assertEquals("a call that goes on", before, ServedApp.folders());
    }

    /** Whether a provider can write a file in the folder of its decoy. */
    private static boolean writes(Context context) {
        try {
            return new File(context.getDir("parts", 0), "y" + System.nanoTime()).createNewFile();
        } catch (IOException e) {
            return false;
        }
    }

    /** TW2-REV-62: a call that runs on a decoy which is dropped meanwhile ends as any other, and the last one takes the files along. */
    @Test public void callOnADroppedDecoyGoesOn() throws Exception {
        shadowOf((Application) RuntimeEnvironment.getApplication()).grantPermissions(READ, WRITE);
        List<String> before = ServedApp.folders();
        Uri u = Uri.parse("content://x");
        for (boolean made : new boolean[] {false, true}) {
            String when = "made before: " + made;
            whileMade(made ? null : ServedApp::drop);
            ServedApp.Door asked = new ServedApp.Door(mReal);
            if (made) ServedApp.as(mReal, true, () -> asked.getType(u));
            ServedApp.sWhenTold = () -> {
                if (made) ServedApp.drop();
                assertTrue("a call that goes on can write, " + when, writes(mAround));
            };
            ServedApp.as(mReal, true, () -> asked.insert(u, null));
            assertEquals("the call asked, " + when, null, ServedApp.sWhenTold);
            assertEquals("its files, " + when, before, ServedApp.folders());
        }

        // two calls: the files are there until the last of them is over, also when that ends in an error
        ServedApp.Door door = new ServedApp.Door(mReal);
        java.util.concurrent.CountDownLatch dropped = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch over = new java.util.concurrent.CountDownLatch(1);
        Thread[] first = new Thread[1];
        ServedApp.as(mReal, true, () -> door.getType(u));
        Context around = mAround;
        boolean[] wrote = new boolean[1];
        ServedApp.sWhenTold = () -> {
            // the other call takes this decoy too, and ends first
            first[0] = new Thread(() -> {
                try {
                    ServedApp.as(mReal, true, () -> door.getType(u));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                over.countDown();
            });
            first[0].start();
            try {
                assertTrue(over.await(20, java.util.concurrent.TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            ServedApp.drop();
            wrote[0] = writes(around);
            mDecoy.mFails = true;
        };
        assertEquals("throws IllegalStateException asked", ServedApp.answer(mReal, true, () -> door.getType(u)));
        first[0].join();
        assertTrue("a call that goes on can write after another one", wrote[0]);
        assertEquals("after a call that failed", before, ServedApp.folders());
    }

    /** TW2-REV-61: a provider that goes on in a thread after its call has a path of the decoy, and writes there while the files go. */
    @Test public void fileThatComesWhileTheFilesGoLeavesNoFolder() throws Exception {
        shadowOf((Application) RuntimeEnvironment.getApplication()).grantPermissions(READ);
        List<String> before = ServedApp.folders();
        for (int round = 0; round < 20; round++) {
            ServedApp.as(mReal, true, () -> new ServedApp.Door(mReal).getType(Uri.EMPTY));
            File parts = mAround.getDir("parts", 0);
            java.util.concurrent.CountDownLatch some = new java.util.concurrent.CountDownLatch(50);
            Thread writer = new Thread(() -> {
                try {
                    for (int file = 0; !Thread.interrupted() && new File(parts, "x" + file).createNewFile(); file++) some.countDown();
                } catch (IOException e) {
                    // the folder is gone
                }
            });
            writer.start();
            assertTrue(some.await(20, java.util.concurrent.TimeUnit.SECONDS));
            ServedApp.drop();
            writer.join(3_000);
            writer.interrupt(); // where the folder stays it would go on
            writer.join();
            assertEquals("a folder is left in round " + round, before, ServedApp.folders());
        }
    }

    /** A call that got no decoy, for its maker failed, does not keep the one that is made after it. */
    @Test public void failedCallKeepsNoFiles() throws Exception {
        shadowOf((Application) RuntimeEnvironment.getApplication()).grantPermissions(READ);
        List<String> before = ServedApp.folders();
        whileMade(() -> {
            throw new IllegalStateException("not made");
        });
        ServedApp.Door door = new ServedApp.Door(mReal);
        assertEquals("throws IllegalStateException not made", ServedApp.answer(mReal, true, () -> door.getType(Uri.EMPTY)));
        assertEquals("a decoy that was not made", before, ServedApp.folders());
        ServedApp.as(mReal, true, () -> door.getType(Uri.EMPTY));
        assertEquals(before.size() + 1, ServedApp.folders().size());
        ServedApp.drop();
        assertEquals("the one after it", before, ServedApp.folders());
    }

    /** TW2-REV-58: the call that drops the decoy of another app does not wait until it is made. */
    @Test public void noAppWaitsForTheDecoyOfAnother() throws Exception {
        shadowOf((Application) RuntimeEnvironment.getApplication()).grantPermissions(READ);
        int before = ServedApp.folders().size();
        boolean[] done = new boolean[1];
        whileMade(() -> {
            Thread others = new Thread(() -> {
                try {
                    for (int app = 0; app < 32; app++) {
                        ServedApp.sSeed++;
                        ServedApp.as(mReal, true, () -> new ServedApp.Door(mReal).getType(Uri.EMPTY));
                    }
                    done[0] = true;
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            others.setDaemon(true);
            others.start();
            try {
                others.join(20_000);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            assertTrue("another app waits", done[0]);
        });
        ServedApp.as(mReal, true, () -> new ServedApp.Door(mReal).getType(Uri.EMPTY));
        assertEquals(32, ServedApp.decoys().size());
        assertEquals("the dropped one leaves no file", before + 32, ServedApp.folders().size());
    }

    /** What the provider of a decoy reaches through its context is of the decoy, and it starts and keeps nothing of the phone. */
    @Test public void aroundADecoyIsItsOwn() throws Exception {
        Application phone = RuntimeEnvironment.getApplication();
        shadowOf(phone).grantPermissions(READ);
        ServedApp.as(mReal, true, () -> new ServedApp.Door(mReal).getType(Uri.EMPTY));
        File own = mAround.getFilesDir().getParentFile();
        assertEquals(new File(phone.getNoBackupFilesDir(), "store"), own.getParentFile());
        for (File file : List.of(mAround.getCacheDir(), mAround.getDir("parts", 0), mAround.getDatabasePath("x.db"))) {
            assertTrue(file.toString(), file.toPath().startsWith(own.toPath()));
        }
        phone.getSharedPreferences("x", 0).edit().putString("a", "real").commit();
        assertFalse(mAround.getSharedPreferences("x", 0).contains("a"));

        List<Integer> outside = List.of(shadowOf(phone).getRegisteredReceivers().size(), shadowOf(phone).getBroadcastIntents().size());
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {}
        };
        mAround.registerReceiver(receiver, new IntentFilter("x"));
        mAround.registerReceiver(receiver, new IntentFilter("x"), Context.RECEIVER_NOT_EXPORTED);
        mAround.sendBroadcast(new Intent("x"));
        mAround.startService(new Intent("x").setPackage("x"));
        assertEquals(outside, List.of(shadowOf(phone).getRegisteredReceivers().size(), shadowOf(phone).getBroadcastIntents().size()));
        assertEquals("a service for the decoy", null, shadowOf(phone).getNextStartedService());

        UserManager users = phone.getSystemService(UserManager.class);
        shadowOf(users).addUser(10, "work", UserInfo.FLAG_MANAGED_PROFILE);
        shadowOf(users).addProfile(0, 10, "work", UserInfo.FLAG_MANAGED_PROFILE);
        UserManager alone = (UserManager) mAround.getSystemService(Context.USER_SERVICE);
        assertEquals(2, users.getUsers().size());
        assertEquals(1, alone.getUsers().size());
        assertEquals(0, users.getProfileParent(10).id);
        assertEquals(null, alone.getProfileParent(10));
    }
}
