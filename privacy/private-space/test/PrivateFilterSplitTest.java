package com.android.server.pm;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs PrivateProfileCallFilters itself (extracted from patch 0010) and reads the three lists of the patched
 * DefaultCrossProfileIntentFiltersUtils.java as text (its path is the argument), because that file cannot be
 * compiled on the host. The wiring in UserManagerService (the install branch, the observer, the boot restore)
 * is covered by the type-check, not by this test.
 */
public class PrivateFilterSplitTest {
    private static final List<String> EMERGENCY = Arrays.asList("E_DATA", "E_MIME");
    private static final List<String> CALLS_SMS =
            Arrays.asList("DIAL_MIME", "DIAL_DATA", "DIAL_RAW", "CALL", "CALL_BUTTON", "SMS");
    // the upstream order, emergency in the middle
    private static final List<String> UPSTREAM = Arrays.asList(
            "DIAL_MIME", "DIAL_DATA", "DIAL_RAW", "CALL", "CALL_BUTTON", "E_DATA", "E_MIME", "SMS");

    public static void main(String[] args) throws Exception {
        emergencyAlwaysInstalled();
        callsSmsOnlyWhenAllowed();
        togglingOffRemovesSixKeepsTwo();
        orderIsKeptAndInputsAreNotChanged();
        emptyAndUnrelatedLists();
        unionEqualsOldDefaultSet(new String(Files.readAllBytes(Paths.get(args[0]))));
        System.out.println("PrivateFilterSplitTest: OK (6 tests)");
    }

    private static void emergencyAlwaysInstalled() {
        List<String> off = PrivateProfileCallFilters.select(UPSTREAM, CALLS_SMS, false);
        List<String> on = PrivateProfileCallFilters.select(UPSTREAM, CALLS_SMS, true);
        check(off.containsAll(EMERGENCY), "emergency kept when off");
        check(on.containsAll(EMERGENCY), "emergency kept when on");
    }

    private static void callsSmsOnlyWhenAllowed() {
        List<String> off = PrivateProfileCallFilters.select(UPSTREAM, CALLS_SMS, false);
        for (String f : CALLS_SMS) {
            check(!off.contains(f), f + " absent when off");
        }
        List<String> on = PrivateProfileCallFilters.select(UPSTREAM, CALLS_SMS, true);
        check(on.containsAll(CALLS_SMS), "calls and SMS present when on");
    }

    private static void togglingOffRemovesSixKeepsTwo() {
        check(PrivateProfileCallFilters.select(UPSTREAM, CALLS_SMS, true).size() == 8, "on: eight");
        check(PrivateProfileCallFilters.select(UPSTREAM, CALLS_SMS, false).size() == 2, "off: two");
        check(PrivateProfileCallFilters.select(UPSTREAM, CALLS_SMS, true).equals(UPSTREAM), "on: the upstream set");
    }

    private static void orderIsKeptAndInputsAreNotChanged() {
        List<String> all = new ArrayList<>(UPSTREAM);
        List<String> callsSms = new ArrayList<>(CALLS_SMS);
        List<String> off = PrivateProfileCallFilters.select(all, callsSms, false);
        check(off.equals(Arrays.asList("E_DATA", "E_MIME")), "order of the kept filters");
        List<String> on = PrivateProfileCallFilters.select(all, callsSms, true);
        check(on != all, "a new list when allowed");
        on.clear();
        off.clear();
        check(all.equals(UPSTREAM) && callsSms.equals(CALLS_SMS), "inputs unchanged");
    }

    private static void emptyAndUnrelatedLists() {
        check(PrivateProfileCallFilters.select(new ArrayList<String>(), CALLS_SMS, false).isEmpty(), "empty all");
        List<String> other = Arrays.asList("X", "Y");
        check(PrivateProfileCallFilters.select(other, CALLS_SMS, false).equals(other), "unrelated filters stay");
    }

    private static void unionEqualsOldDefaultSet(String utils) {
        List<String> emergency = names(utils, "getDefaultPrivateProfileEmergencyFilters");
        List<String> callsSms = names(utils, "getDefaultPrivateProfileCallsSmsFilters");
        List<String> all = names(utils, "getDefaultPrivateProfileFilters");
        check(emergency.equals(Arrays.asList("EMERGENCY_CALL_DATA", "EMERGENCY_CALL_MIME")), "emergency pair: " + emergency);
        check(callsSms.size() == 6, "six calls and SMS filters: " + callsSms);
        Set<String> union = new HashSet<>(emergency);
        union.addAll(callsSms);
        check(union.size() == emergency.size() + callsSms.size(), "the two lists do not overlap");
        check(union.equals(new HashSet<>(all)) && all.size() == 8, "the union is the upstream default set: " + all);
        check(callsSms.contains("SMS_MMS_PRIVATE_PROFILE") && callsSms.contains("CALL_BUTTON_PRIVATE_PROFILE"),
                "SMS and the call button are routed only when allowed");
    }

    /** The names listed in Arrays.asList(...) of the method {@code method}. */
    private static List<String> names(String source, String method) {
        Matcher m = Pattern.compile("List<DefaultCrossProfileIntentFilter> " + method
                + "\\(\\) \\{\\s*return Arrays\\.asList\\(([^;]*)\\);").matcher(source);
        check(m.find(), "method " + method + " not found");
        List<String> out = new ArrayList<>();
        for (String s : m.group(1).split(",")) {
            if (!s.trim().isEmpty()) {
                out.add(s.trim());
            }
        }
        return out;
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
