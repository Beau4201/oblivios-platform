package com.android.server.pm;

import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;
import org.junit.runner.Result;
import org.junit.runner.manipulation.Filter;
import org.junit.runner.notification.Failure;

/** Runs the tests of our parts of the package manager whose name matches the first argument, or all of them. */
public class PackageManagerTests {
    public static void main(String[] args) {
        final String only = args.length == 0 ? ".*" : args[0];
        final Result result = new JUnitCore().run(
                Request.classes(SlotKeepsNoDataTest.class, HiddenCopiesStayHiddenTest.class).filterWith(new Filter() {
            @Override
            public boolean shouldRun(Description test) {
                return test.isTest() ? test.getMethodName().matches(only) : test.getChildren().stream().anyMatch(this::shouldRun);
            }

            @Override
            public String describe() {
                return only;
            }
        }));
        for (Failure failure : result.getFailures()) {
            System.out.println("FAILED " + failure.getDescription().getMethodName() + ": " + String.valueOf(failure.getException()).lines()
                    .findFirst().orElse(""));
            failure.getException().printStackTrace();
            for (StackTraceElement at : failure.getException().getStackTrace()) {
                if (at.getClassName().startsWith("com.android.server")) System.out.println("    at " + at);
            }
        }
        System.out.println("PackageManagerTests: " + (result.getRunCount() - result.getFailureCount()) + " of " + result.getRunCount()
                + " passed");
        System.exit(result.wasSuccessful() && result.getRunCount() > 0 ? 0 : 1);
    }
}
