// SPDX-License-Identifier: Apache-2.0
package com.android.settings.appprofiles;

import java.util.Arrays;
import java.util.Collections;

public final class ProfilePageModelTest {
    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        check(ProfilePageModel.neighbours(Arrays.asList("a", "b", "a", "c"), "a").equals(Arrays.asList("b", "c")),
                "the others of the slot, in slot order, once, without the own app");
        check(ProfilePageModel.neighbours(Arrays.asList("b", "a", "b"), "a").equals(Arrays.asList("b")),
                "a neighbour that is listed twice is named once");
        check(ProfilePageModel.neighbours(Arrays.asList("a"), "a").isEmpty(), "alone in the slot");
        check(ProfilePageModel.neighbours(Collections.<String>emptyList(), "a").isEmpty(), "an empty slot");
        System.out.println("ProfilePageModelTest: OK");
    }
}
