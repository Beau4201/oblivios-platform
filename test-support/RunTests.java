// SPDX-License-Identifier: Apache-2.0
package org.oblivios.test;

import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;
import org.junit.runner.Result;
import org.junit.runner.manipulation.Filter;

/** Runs the tests of a class, or those whose names match: {@code RunTests <class> [<expression>]}. */
public class RunTests {
    public static void main(String[] args) throws Exception {
        final String only = args.length < 2 ? ".*" : args[1];
        final Result result = new JUnitCore().run(Request.aClass(Class.forName(args[0])).filterWith(new Filter() {
            @Override
            public boolean shouldRun(Description test) {
                return !test.isTest() || test.getMethodName().matches(only);
            }

            @Override
            public String describe() {
                return only;
            }
        }));
        result.getFailures().forEach(f -> System.out.println("FAILED " + f.getDescription().getMethodName() + ": "
                + f.getTrace()));
        System.out.println((result.wasSuccessful() ? "OK " : "FAILED ") + result.getRunCount() + " tests");
        System.exit(result.wasSuccessful() && result.getRunCount() > 0 ? 0 : 1);
    }
}
