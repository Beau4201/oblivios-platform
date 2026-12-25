// SPDX-License-Identifier: Apache-2.0
package com.android.settings.appprofiles;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.android.settings.appprofiles.ProfilePageModel.NameProblem;
import com.android.settings.appprofiles.ProfilePageModel.Uninstall;

public final class ProfilePageModelTest {
    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        neighbours();
        names();
        uninstall();
        playRow();
        System.out.println("ProfilePageModelTest: OK");
    }

    private static void neighbours() {
        check(ProfilePageModel.neighbours(Arrays.asList("a", "b", "a", "c"), "a").equals(Arrays.asList("b", "c")),
                "the others of the slot, in slot order, once, without the own app");
        check(ProfilePageModel.neighbours(Arrays.asList("b", "a", "b"), "a").equals(Arrays.asList("b")),
                "a neighbour that is listed twice is named once");
        check(ProfilePageModel.neighbours(Arrays.asList("a"), "a").isEmpty(), "alone in the slot");
        check(ProfilePageModel.neighbours(Collections.<String>emptyList(), "a").isEmpty(), "an empty slot");
    }

    private static void names() {
        Map<Long, String> siblings = new LinkedHashMap<>();
        siblings.put(7L, "Work");
        check(problem("Test", false, siblings, 0) == NameProblem.NONE, "a free name");
        check(problem("", false, siblings, 0) == NameProblem.EMPTY, "no name");
        check(problem("a", true, siblings, 0) == NameProblem.INVALID, "forbidden characters");
        check(problem("abcd", false, siblings, 0) == NameProblem.NONE, "as long as allowed");
        check(problem("abcde", false, siblings, 0) == NameProblem.LONG, "one too long");
        // Two code points outside the BMP are four chars: length is counted in code points.
        check(problem("\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00", false, siblings, 0) == NameProblem.NONE,
                "four code points");
        check(problem("wORK", false, siblings, 0) == NameProblem.TAKEN, "taken, whatever the case");
        check(problem("work", false, siblings, 7) == NameProblem.NONE, "a profile keeps its own name");
    }

    private static NameProblem problem(String name, boolean forbidden, Map<Long, String> siblings, long ownId) {
        return ProfilePageModel.nameProblem(name, forbidden, 4, siblings, ownId);
    }

    private static void uninstall() {
        check(ProfilePageModel.uninstall(true, 0, false, true) == Uninstall.ASK_COPIES, "the owner copy with profiles asks");
        check(ProfilePageModel.uninstall(true, 0, false, false) == Uninstall.PLAIN, "no profiles");
        check(ProfilePageModel.uninstall(true, 12, true, false) == Uninstall.DELETE_PROFILE, "a profile's copy");
        check(ProfilePageModel.uninstall(true, 12, false, true) == Uninstall.PLAIN, "another user's copy without a profile");
        check(ProfilePageModel.uninstall(false, 0, false, true) == Uninstall.PLAIN, "not the owner: copies");
        check(ProfilePageModel.uninstall(false, 12, true, false) == Uninstall.PLAIN, "not the owner: a slot");
    }

    private static void playRow() {
        check(ProfilePageModel.showsPlayRow(true, true), "Play installed and a slot");
        check(!ProfilePageModel.showsPlayRow(false, true), "no Play for the owner, no row");
        check(!ProfilePageModel.showsPlayRow(true, false), "no slot, no row");
    }
}
