// SPDX-License-Identifier: Apache-2.0
package org.oblivios.test;

import com.android.server.policy.keyguard.OrderedCalls;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** Four threads on the real OrderedCalls (REB-107): every call is made, alone, and in the order in which it was added. */
public final class TellOrder {
    private static int sBad;

    private static void check(boolean holds, String what) {
        if (!holds) {
            sBad++;
            System.out.println("BROKEN " + what);
        }
    }

    private static void threads() throws InterruptedException {
        final OrderedCalls calls = new OrderedCalls();
        final Object decides = new Object();
        final List<Integer> made = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger inside = new AtomicInteger();
        final AtomicInteger overlaps = new AtomicInteger();
        final int[] last = {0};
        final CountDownLatch start = new CountDownLatch(1);
        final Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                for (int i = 0; i < 20_000; i++) {
                    synchronized (decides) {
                        final int number = ++last[0];
                        calls.add(() -> {
                            if (inside.incrementAndGet() != 1) {
                                overlaps.incrementAndGet();
                            }
                            made.add(number);
                            inside.decrementAndGet();
                        });
                    }
                    calls.run();
                }
            });
            threads[t].start();
        }
        start.countDown();
        for (Thread thread : threads) {
            thread.join();
        }
        check(made.size() == last[0], "a call is lost");
        check(overlaps.get() == 0, "two calls at once");
        boolean ordered = true;
        for (int i = 1; i < made.size(); i++) {
            ordered &= made.get(i) > made.get(i - 1);
        }
        check(ordered, "a call overtakes an older one");
    }

    private static void oneThread() {
        final List<String> made = new ArrayList<>();
        final OrderedCalls calls = new OrderedCalls();
        calls.add(() -> {
            calls.add(() -> made.add("inner"));
            calls.run();
            made.add("outer");
        });
        calls.run();
        check(made.equals(List.of("outer", "inner")), "a call that adds one is cut in two");

        made.clear();
        calls.add(() -> {
            throw new IllegalStateException();
        });
        calls.add(() -> made.add("behind"));
        try {
            calls.run();
            check(false, "what a call throws is lost");
        } catch (IllegalStateException expected) {
            // The caller hears of it.
        }
        check(made.equals(List.of("behind")), "a call behind one that throws is not made");
        calls.add(() -> made.add("later"));
        calls.run();
        check(made.equals(List.of("behind", "later")), "nothing is called after one that throws");
    }

    private TellOrder() {}

    public static void main(String[] args) throws InterruptedException {
        for (int i = 0; i < 20; i++) {
            threads();
        }
        oneThread();
        System.out.println("TellOrder: " + sBad + " broken");
        System.exit(sBad == 0 ? 0 : 1);
    }
}
