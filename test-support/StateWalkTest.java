// SPDX-License-Identifier: Apache-2.0
package org.oblivios.test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.Map;

/** Whether StateWalk finds a defect that needs an order of events, shows the shortest one and fails when it proves nothing. */
public final class StateWalkTest {
    enum Event { SAVE, WIPE, RESTART, NOISE, NEVER }

    private static final List<Event> REAL = List.of(Event.SAVE, Event.WIPE, Event.RESTART, Event.NOISE);
    private static final String LOST = "what was saved is gone after a restart";

    /** A store that, once wiped, writes nothing any more: what is saved after that is gone after a restart. */
    private static final class Store implements StateWalk.World<Event> {
        private final boolean mRepaired;
        private boolean mWiped;
        private boolean mMemory;
        private boolean mFile;
        private boolean mSaved; // what is true

        Store(boolean repaired) {
            mRepaired = repaired;
        }

        @Override
        public boolean step(Event event) {
            switch (event) {
                case SAVE -> {
                    mMemory = true;
                    mFile |= mRepaired || !mWiped;
                    mSaved = true;
                }
                case WIPE -> {
                    mWiped = true;
                    mMemory = false;
                    mFile = false;
                    mSaved = false;
                }
                case RESTART -> mMemory = mFile;
                case NOISE -> { }
                case NEVER -> {
                    return false;
                }
            }
            return true;
        }

        @Override
        public String broken() {
            return mSaved && !mMemory ? LOST : null;
        }
    }

    public static void main(String[] args) {
        String out = run(false, REAL, Map.of(), 1);
        check(out.contains("BROKEN " + LOST + ": [WIPE, SAVE, RESTART]"), "the shortest order is shown: " + out);
        check(run(false, REAL, Map.of(), 1).equals(out), "the same walks every time");
        run(true, REAL, Map.of(), 0);
        run(false, REAL, Map.of(LOST, "XX-01"), 0);
        check(run(true, REAL, Map.of(LOST, "XX-01"), 1).contains("STALE"), "a known limit that is gone is named");
        check(run(true, List.of(Event.values()), Map.of(), 1).contains("NEVER NEVER"), "an event that never happened is named");
        System.out.println("StateWalkTest: OK");
    }

    private static String run(boolean repaired, List<Event> events, Map<String, String> known, int want) {
        PrintStream shown = System.out;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out, true));
        int problems;
        try {
            problems = StateWalk.run(() -> new Store(repaired), events, 300, 8, known);
        } finally {
            System.setOut(shown);
        }
        check(problems == want, "problems " + problems + ", want " + want + ": " + out);
        return out.toString();
    }

    private static void check(boolean holds, String what) {
        if (!holds) {
            throw new AssertionError("not so: " + what);
        }
    }
}
