// SPDX-License-Identifier: Apache-2.0
package com.android.providers.contacts;

import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.test.StateWalk;
import org.oblivios.tripwire.decoy.DecoyContext;
import org.oblivios.tripwire.decoy.ServedApp;
import org.oblivios.tripwire.decoy.TripwireDecoy;
import org.oblivios.tripwire.decoy.TripwireDoor;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The life of a decoy and its folder (ADR-524): calls that start and end, decoys that are dropped, days that change and threads
 * that go on writing, in any order. After each event a call that runs has its files and can write, and a decoy that nobody
 * uses any more has no folder. What is true is counted here and never asked of the library.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = Application.class, shadows = ServedApp.Services.class)
public class DecoyWalkTest {
    private static final String READ = Manifest.permission.READ_CONTACTS;
    private static final int WALKS = 60;
    private static final int LENGTH = 30;

    private enum Event {
        /** An app asks, and its call goes on until it ends. */
        CALL_OF_A, CALL_OF_B,
        /** The same, for a decoy that is dropped while it is made. */
        CALL_OF_A_DROPPED_WHILE_MADE,
        /** The maker fails. */
        CALL_OF_B_WITHOUT_A_DECOY,
        OLDEST_CALL_ENDS, NEWEST_CALL_ENDS, NEWEST_CALL_FAILS,
        /** The entries are taken out of the list. */
        DROP,
        /** The same, while a thread that a provider left behind makes files. */
        DROP_WHILE_A_THREAD_WRITES,
        /** The next call drops what is there. */
        NEXT_DAY,
        /** A thread of a decoy that is gone asks for its folder and makes a file at a path that it had. */
        LATE_WRITE,
        RESTART
    }

    /** What is true of one decoy. */
    private static final class Decoy {
        Context context;
        File parts;
        boolean fails;
        boolean listed = true;
        int calls;

        boolean isUsed() { return listed || calls > 0; }
        String folder() { return parts.getParentFile().getName(); }
    }

    private static final class Call {
        Decoy decoy;
        Thread thread;
        final CountDownLatch runs = new CountDownLatch(1);
        final CountDownLatch ends = new CountDownLatch(1);
        volatile String answer;
    }

    private static class Provider extends ContentProvider {
        private final Decoy mDecoy;
        Provider(Decoy decoy) { mDecoy = decoy; }
        @Override public boolean onCreate() { return true; }
        @Override public Cursor query(Uri uri, String[] projection, String where, String[] args, String order) { return null; }
        @Override public String getType(Uri uri) {
            if (mDecoy == null) throw new AssertionError("the real provider was asked");
            if (mDecoy.fails) throw new IllegalStateException("asked");
            return "decoy";
        }
        @Override public Uri insert(Uri uri, ContentValues values) { return null; }
        @Override public int delete(Uri uri, String where, String[] args) { return 0; }
        @Override public int update(Uri uri, ContentValues values, String where, String[] args) { return 0; }
    }

    private static <T extends ContentProvider> T attach(T provider, Context context) {
        ProviderInfo info = new ProviderInfo();
        info.authority = "x";
        provider.attachInfo(context, info);
        return provider;
    }

    private static final class World implements StateWalk.World<Event> {
        private final List<Decoy> mDecoys = new ArrayList<>();
        /** Per app, by its seed. */
        private final Map<Long, Decoy> mCurrent = new HashMap<>();
        private final List<Call> mCalls = new ArrayList<>();
        private Provider mReal;
        private Runnable mWhileMade;
        private boolean mNextDay;
        private int mFile;

        World() {
            restart();
        }

        /** A new process: nothing is known any more, and the files of the last one are there until the provider starts. */
        private void restart() {
            ServedApp.decoys().clear();
            ReflectionHelpers.<Set<?>>getStaticField(DecoyContext.class, "sFolders").clear();
            mCurrent.clear();
            mDecoys.clear();
            mNextDay = false;
            mReal = attach(new Provider(null), RuntimeEnvironment.getApplication());
            TripwireDoor.hang(mReal, TripwireDecoy.CHANNEL_CONTACTS, READ, READ, () -> "a source", (context, persona) -> {
                Decoy made = new Decoy();
                made.context = context;
                made.parts = context.getDir("parts", 0);
                file(made.parts, "made");
                Runnable once = mWhileMade;
                mWhileMade = null;
                // it lists the decoy before it runs what drops it
                mCurrent.put(ServedApp.sSeed, made);
                if (once != null) once.run();
                mDecoys.add(made);
                return attach(new Provider(made), context);
            }, decoy -> decoy);
        }

        private static boolean file(File folder, String name) {
            try {
                return new File(folder, name).createNewFile();
            } catch (IOException e) {
                return false;
            }
        }

        private void dropped() {
            mCurrent.values().forEach(decoy -> decoy.listed = false);
            mCurrent.clear();
        }

        private void drop() {
            dropped();
            ServedApp.drop();
        }

        private boolean call(long app, Runnable whileMade) throws Exception {
            if (mCalls.size() == 4) return false;
            ServedApp.sSeed = app;
            if (mNextDay) {
                // what was there is dropped by this call, before it gets one of its own
                mNextDay = false;
                dropped();
            }
            if (whileMade != null && mCurrent.containsKey(app)) return false;
            mWhileMade = whileMade;
            Call call = new Call();
            ServedApp.sWhenTold = () -> {
                call.runs.countDown();
                await(call.ends);
            };
            call.thread = new Thread(() -> {
                try {
                    call.answer = ServedApp.answer(mReal, true, () -> new ServedApp.Door(mReal).getType(Uri.EMPTY));
                } catch (Throwable e) {
                    call.answer = e.toString();
                }
                call.runs.countDown();
            });
            int made = mDecoys.size();
            Decoy before = mCurrent.get(app);
            call.thread.start();
            await(call.runs);
            if (call.answer != null) {
                ServedApp.sWhenTold = null;
                call.thread.join();
                if (!call.answer.equals("throws IllegalStateException not made")) throw new IllegalStateException(call.answer);
                mCurrent.remove(app);
                return true;
            }
            call.decoy = before != null ? before : mDecoys.get(made);
            call.decoy.calls++;
            mCalls.add(call);
            return true;
        }

        private static void await(CountDownLatch latch) {
            try {
                if (!latch.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("nobody goes on");
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }

        private boolean end(int which, boolean fails) throws Exception {
            if (mCalls.isEmpty()) return false;
            Call call = mCalls.remove(which < 0 ? mCalls.size() - 1 : which);
            call.decoy.fails = fails;
            call.ends.countDown();
            call.thread.join();
            call.decoy.fails = false;
            call.decoy.calls--;
            if (!call.answer.equals(fails ? "throws IllegalStateException asked" : "decoy")) throw new IllegalStateException(call.answer);
            return true;
        }

        @Override public boolean step(Event event) throws Exception {
            switch (event) {
                case CALL_OF_A: return call(1, null);
                case CALL_OF_B: return call(2, null);
                case CALL_OF_A_DROPPED_WHILE_MADE: return call(1, this::drop);
                case CALL_OF_B_WITHOUT_A_DECOY: return call(2, () -> {
                    throw new IllegalStateException("not made");
                });
                case OLDEST_CALL_ENDS: return end(0, false);
                case NEWEST_CALL_ENDS: return end(-1, false);
                case NEWEST_CALL_FAILS: return end(-1, true);
                case DROP: {
                    if (mCurrent.isEmpty()) return false;
                    drop();
                    return true;
                }
                case DROP_WHILE_A_THREAD_WRITES: {
                    if (mCurrent.isEmpty()) return false;
                    File parts = mCurrent.values().iterator().next().parts;
                    CountDownLatch some = new CountDownLatch(20);
                    String name = "thread" + mFile++ + "_";
                    Thread writer = new Thread(() -> {
                        for (int i = 0; i < 3_000 && file(parts, name + i); i++) some.countDown();
                    });
                    writer.start();
                    await(some);
                    drop();
                    writer.join();
                    return true;
                }
                case NEXT_DAY: {
                    if (mCurrent.isEmpty() || mNextDay) return false;
                    Map<Object, Object> list = (Map<Object, Object>) ServedApp.decoys();
                    Map<Object, Object> old = new HashMap<>(list);
                    list.clear();
                    old.forEach((key, kept) -> {
                        List<Object> yesterday = new ArrayList<>((List<?>) key);
                        yesterday.replaceAll(part -> part instanceof LocalDate day ? day.minusDays(1) : part);
                        list.put(yesterday, kept);
                    });
                    mNextDay = true;
                    return true;
                }
                case LATE_WRITE: {
                    boolean gone = false;
                    for (Decoy decoy : mDecoys) {
                        if (decoy.isUsed()) continue;
                        gone = true;
                        file(decoy.parts, "late");
                        file(decoy.context.getDir("parts", 0), "late");
                        file(decoy.context.getFilesDir(), "late");
                    }
                    return gone;
                }
                default: {
                    if (!mCalls.isEmpty()) return false;
                    restart();
                    return true;
                }
            }
        }

        @Override public String broken() {
            for (Call call : mCalls) {
                if (!file(call.decoy.context.getDir("parts", 0), "call" + mFile++)) return "a call that runs cannot write";
                if (!file(call.decoy.parts, "call" + mFile++)) return "a call that runs lost the folder that it had";
                if (!new File(call.decoy.parts, "made").exists()) return "a call that runs lost a file";
            }
            Set<String> used = new TreeSet<>();
            for (Decoy decoy : mDecoys) if (decoy.isUsed()) used.add(decoy.folder());
            Set<String> there = new TreeSet<>(ServedApp.folders());
            if (!there.containsAll(used)) return "a decoy in use has no files";
            return used.containsAll(there) ? null : "a folder stays that nobody uses";
        }
    }

    @Before public void setUp() {
        ServedApp.install();
        shadowOf((Application) RuntimeEnvironment.getApplication()).grantPermissions(READ);
    }

    @Test public void lifeOfADecoy() {
        assertEquals("promises that a walk broke; they are printed", 0, StateWalk.run(World::new, List.of(Event.values()), WALKS, LENGTH, Map.of()));
    }
}
