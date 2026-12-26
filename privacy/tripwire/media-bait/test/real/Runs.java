package com.android.providers.media;

import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;
import org.junit.runner.Result;
import org.junit.runner.manipulation.Filter;
import org.junit.runner.notification.Failure;
import org.junit.runner.notification.RunListener;

/** Runs the test methods of one class whose name matches -Donly; with -Dfirst=true until one fails. */
public final class Runs {
    public static void main(String[] args) throws Exception {
        String only = System.getProperty("only", "");
        Request request = Request.aClass(Class.forName(args[0])).filterWith(new Filter() {
            @Override public boolean shouldRun(Description test) {
                return !test.isTest() || only.isEmpty() || test.getMethodName().matches(only);
            }
            @Override public String describe() { return only; }
        });
        JUnitCore core = new JUnitCore();
        if (Boolean.getBoolean("first")) {
            core.addListener(new RunListener() {
                @Override public void testFailure(Failure failure) {
                    print(failure);
                    System.out.println("RESULT stopped at the first failure");
                    System.out.flush();
                    Runtime.getRuntime().halt(1);
                }
            });
        }
        Result result = core.run(request);
        result.getFailures().forEach(Runs::print);
        System.out.println("RESULT " + (result.getRunCount() - result.getFailureCount()) + " of " + result.getRunCount() + " passed");
        System.exit(result.wasSuccessful() ? 0 : 1);
    }

    private static void print(Failure failure) {
        System.out.println("FAILED " + failure.getDescription().getMethodName() + ": "
                + String.valueOf(failure.getException()).split("\n")[0]);
        for (StackTraceElement at : failure.getException().getStackTrace()) {
            if (at.getClassName().startsWith("com.android.providers") || at.getClassName().contains("ExternalStorage") || at.getClassName().contains("FilesTest") || at.getClassName().contains("FileSystemProvider")) {
                System.out.println("    at " + at);
            }
        }
    }
}
