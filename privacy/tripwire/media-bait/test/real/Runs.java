package com.android.providers.media;

import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;
import org.junit.runner.Result;
import org.junit.runner.manipulation.Filter;
import org.junit.runner.notification.Failure;

/** Runs the test methods of one class whose name matches -Donly. */
public final class Runs {
    public static void main(String[] args) throws Exception {
        String only = System.getProperty("only", "");
        Request request = Request.aClass(Class.forName(args[0])).filterWith(new Filter() {
            @Override public boolean shouldRun(Description test) {
                return !test.isTest() || only.isEmpty() || test.getMethodName().matches(only);
            }
            @Override public String describe() { return only; }
        });
        Result result = new JUnitCore().run(request);
        for (Failure failure : result.getFailures()) {
            System.out.println("FAILED " + failure.getDescription().getMethodName() + ": "
                    + String.valueOf(failure.getException()).split("\n")[0]);
            for (StackTraceElement at : failure.getException().getStackTrace()) {
                if (at.getClassName().startsWith("com.android.providers") || at.getClassName().contains("ExternalStorage") || at.getClassName().contains("FilesTest") || at.getClassName().contains("FileSystemProvider")) {
                    System.out.println("    at " + at);
                }
            }
        }
        System.out.println("RESULT " + (result.getRunCount() - result.getFailureCount()) + " of " + result.getRunCount() + " passed");
        System.exit(result.wasSuccessful() ? 0 : 1);
    }
}
