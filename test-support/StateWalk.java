// SPDX-License-Identifier: Apache-2.0
package org.oblivios.test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * Random walks over a component on the host: events in an order that nobody thought of, judged after each one by the
 * promises of the component (ADR-524). It prints the shortest walk that breaks a promise, which is the test case.
 *
 * What is true is kept by the world itself and never asked of the component: a world that asks the code whether the photo
 * is still there agrees with the code that lost it. Every state goes through the real path: a restart writes and reads the
 * real file format.
 */
public final class StateWalk {
    /** The component with the world around it, new for every walk. */
    public interface World<O> {
        /** Does one event; false when it cannot happen now, and then nothing changed. */
        boolean step(O op) throws Exception;

        /** The promise that does not hold now, in words without values (equal words are one finding), or null. */
        String broken() throws Exception;
    }

    private StateWalk() {}

    /**
     * Walks and prints. {@code known} holds the broken promises that are accepted, each with its finding or decision.
     *
     * @return the number of problems: a promise that breaks and is not known, a known one that does not break any more,
     *         and an event that never happened, as a walk without it says nothing of it
     */
    public static <O> int run(Supplier<World<O>> fresh, List<O> events, int walks, int length, Map<String, String> known) {
        Map<String, List<O>> shortest = new TreeMap<>();
        Map<String, Integer> times = new TreeMap<>();
        Map<O, Integer> done = new LinkedHashMap<>();
        events.forEach(e -> done.put(e, 0));
        for (int seed = 0; seed < walks; seed++) {
            Random random = new Random(seed);
            List<O> walk = new ArrayList<>();
            for (int i = 0; i < length; i++) {
                walk.add(events.get(random.nextInt(events.size())));
            }
            String broken = walk(fresh, walk, done);
            if (broken == null) {
                continue;
            }
            times.merge(broken, 1, Integer::sum);
            List<O> least = shrink(fresh, walk, broken);
            shortest.merge(broken, least, (a, b) -> b.size() < a.size() ? b : a);
        }
        int problems = 0;
        for (Map.Entry<String, List<O>> e : shortest.entrySet()) {
            String why = known.get(e.getKey());
            problems += why == null ? 1 : 0;
            System.out.println((why == null ? "BROKEN " : "known (" + why + ") ") + e.getKey() + ": " + e.getValue()
                    + ", " + times.get(e.getKey()) + " of " + walks + " walks");
        }
        for (Map.Entry<String, String> e : known.entrySet()) {
            if (!shortest.containsKey(e.getKey())) {
                problems++;
                System.out.println("STALE " + e.getKey() + ": known as " + e.getValue() + " and not broken by any walk");
            }
        }
        for (Map.Entry<O, Integer> e : done.entrySet()) {
            if (e.getValue() == 0) {
                problems++;
                System.out.println("NEVER " + e.getKey() + ": this event happened in no walk");
            }
        }
        System.out.println("StateWalk: " + walks + " walks of " + length + " events, " + problems + " problems");
        return problems;
    }

    /** Leaves out every event that the same broken promise does not need, until none can go. */
    private static <O> List<O> shrink(Supplier<World<O>> fresh, List<O> walk, String broken) {
        List<O> least = walk;
        for (boolean again = true; again; ) {
            again = false;
            for (int i = least.size() - 1; i >= 0; i--) {
                List<O> less = new ArrayList<>(least);
                less.remove(i);
                if (broken.equals(walk(fresh, less, null))) {
                    least = less;
                    again = true;
                }
            }
        }
        return least;
    }

    private static <O> String walk(Supplier<World<O>> fresh, List<O> walk, Map<O, Integer> done) {
        try {
            World<O> world = fresh.get();
            String broken = world.broken();
            for (O op : walk) {
                if (broken != null) {
                    break;
                }
                if (world.step(op)) {
                    if (done != null) {
                        done.merge(op, 1, Integer::sum);
                    }
                    broken = world.broken();
                }
            }
            return broken;
        } catch (Exception | AssertionError e) {
            // without the message, which can hold a path of this run
            return "throws " + e.getClass().getSimpleName();
        }
    }
}
