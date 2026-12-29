package com.android.externalstorage;

import static com.android.externalstorage.RealFiles.CAMERA;
import static com.android.externalstorage.RealFiles.file;
import static com.android.externalstorage.RealFiles.later;
import static com.android.externalstorage.RealFiles.sAnswer;
import static com.android.externalstorage.RealFiles.told;

import android.database.Cursor;
import android.os.Bundle;

import com.android.providers.media.HostOs;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.test.StateWalk;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * REB-97: several readers ask for the photo at once, and their questions end in any order, with an answer or without one
 * (ADR-524). The clock stands still or moves by one millisecond, so that no look of this test asks a question of its own.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = android.app.Application.class, shadows = {HostOs.class, RealFiles.NoVolumes.class, RealFiles.NoWatching.class})
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class FilesAnswersTest {
    enum Event { STARTED, ASKED, PLANTED, FIRST_ANSWERED, LAST_ANSWERED, FIRST_FAILED, LAST_FAILED, MOMENT, SETTLED }

    @After public void tearDown() throws Exception { RealFiles.clear(); }

    @Test public void anyOrder() {
        int problems = StateWalk.run(Host::new, List.of(Event.values()), 20 * Integer.getInteger("walks", 60), 12, Map.of());
        if (problems != 0) throw new AssertionError(problems + " problems");
    }

    /** One question to the media provider that has not ended; it is answered with what was true when it was asked. */
    private static final class Question {
        final CompletableFuture<Bundle> end = new CompletableFuture<>();
        final Bundle truth = sAnswer;
        final int number;
        Thread reader;

        Question(int number) { this.number = number; }
    }

    /** A list that lacks the own picture, on the screen of an app. */
    private static final class Shown {
        final Cursor cursor;
        volatile int told;

        Shown(Cursor cursor) {
            this.cursor = cursor;
            cursor.registerContentObserver(new android.database.ContentObserver(null) {
                @Override public void onChange(boolean self) { told++; }
            });
        }
    }

    private static final class Host implements StateWalk.World<Event> {
        private final RealFiles mHost;
        private final List<Question> mOpen = new ArrayList<>();
        private final List<Shown> mIncomplete = new ArrayList<>();
        private final Thread mTest = Thread.currentThread();
        private volatile int mAsked;
        private File mPhoto;
        /** The number of questions that were asked before the photo was planted. */
        private int mPlantedAfter;
        /** The last asked question that ended, and whether it was answered; the answer from before the walk is number 0. */
        private int mEnded;
        private boolean mAnswered = true;
        private int mName;
        private boolean mOver;
        private String mBroken;

        /** What the walk before this one left open. */
        private static List<Question> sLeft = List.of();

        Host() {
            try {
                RealFiles.sCall = null;
                for (Question question : sLeft) {
                    question.end.complete(null);
                    question.reader.join(10_000);
                }
                sLeft = mOpen;
                mHost = new RealFiles();
                file("DCIM/Camera/own.jpg", "own".getBytes());
                sAnswer = new Bundle();
                // What the provider of the walk before this one still asks in the background ends here.
                RealFiles.behind(130_000);
                mHost.isMissing("primary:DCIM");
                later(1_001);
                RealFiles.sCall = this::ask;
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }

        private Bundle ask() {
            if (Thread.currentThread() == mTest) throw new AssertionError("the test asked by itself");
            Question question;
            synchronized (mOpen) {
                question = new Question(++mAsked);
                question.reader = Thread.currentThread();
                mOpen.add(question);
                mOpen.notifyAll();
            }
            return question.end.join();
        }

        @Override public boolean step(Event event) throws Exception {
            if (mOver) return false;
            switch (event) {
                case STARTED -> {
                    // A new process, before anybody asked it: it knows nothing.
                    if (mAsked != 0 || !mAnswered) return false;
                    mHost.start();
                    mAnswered = false;
                }
                case ASKED -> {
                    // After the end of one, what it said counts for a while and nobody asks.
                    if (mEnded != 0 || mOpen.size() == 4) return false;
                    int before = mAsked;
                    Thread reader = new Thread(() -> mHost.isMissing(CAMERA + "/own.jpg"));
                    reader.start();
                    synchronized (mOpen) {
                        while (mAsked == before) mOpen.wait(10_000);
                    }
                }
                case PLANTED -> {
                    if (mPhoto != null) mPhoto.delete();
                    mPhoto = file("DCIM/Camera/IMG_" + mName++ + ".jpg", ("photo " + mName).getBytes());
                    sAnswer = told(mPhoto);
                    mPlantedAfter = mAsked;
                }
                case FIRST_ANSWERED, FIRST_FAILED, LAST_ANSWERED, LAST_FAILED -> {
                    if (mOpen.isEmpty()) return false;
                    boolean answered = event == Event.FIRST_ANSWERED || event == Event.LAST_ANSWERED;
                    boolean first = event == Event.FIRST_ANSWERED || event == Event.FIRST_FAILED;
                    Question question = mOpen.remove(first ? 0 : mOpen.size() - 1);
                    if (answered) question.end.complete(question.truth);
                    else question.end.completeExceptionally(new IllegalStateException("not up yet"));
                    question.reader.join(10_000);
                    if (question.reader.isAlive()) throw new AssertionError("a reader asks twice");
                    if (question.number > mEnded) {
                        mEnded = question.number;
                        mAnswered = answered;
                    }
                }
                case MOMENT -> later(1);
                case SETTLED -> {
                    // The questions that are open never end; every other one is answered at once.
                    if (mEnded == 0) return false;
                    mOver = true;
                    RealFiles.sCall = null;
                    RealFiles.background(2_000);
                    for (Shown list : mIncomplete) if (list.told == 0) mBroken = "a list without the pictures is never told";
                    if (!shows("own.jpg")) mBroken = "an own picture stays away";
                    if (mPhoto != null && shows(mPhoto.getName())) mBroken = "the photo is shown in the end";
                }
            }
            return true;
        }

        @Override public String broken() throws Exception {
            if (mBroken != null || mOver || mEnded == 0) return mBroken;
            // Who asked after the photo was planted knows it, or knows that nothing is known.
            if (mPhoto != null && mEnded > mPlantedAfter && shows(mPhoto.getName())) return mBroken = "the photo is shown";
            if (mAnswered && !shows("own.jpg")) return mBroken = "an own picture is hidden after an answer";
            return null;
        }

        private boolean shows(String name) throws Exception {
            boolean missing = mHost.isMissing(CAMERA + "/" + name);
            if (mHost.listed(CAMERA, true).contains(name) == missing) throw new AssertionError("a list and an id differ");
            if (missing && name.equals("own.jpg")) mIncomplete.add(new Shown(mHost.files.queryChildDocuments(CAMERA, null, (String) null)));
            return !missing;
        }
    }
}
