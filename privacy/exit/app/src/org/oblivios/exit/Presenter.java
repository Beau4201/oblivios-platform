// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * What the settings screens list, as plain data: the apps with their choice, filtered by the search text, and the
 * (app, company) pairs the user chose to show the real address to. The activity only draws these rows, so the choices that
 * lead to a {@link Policy.Out} are host checks. Pure Java.
 */
public final class Presenter {
    private Presenter() {}

    /** An installed app that can be listed: its optional userId (-1 = caller's userId), package, label, and uid. */
    public static final class Listed {
        public final int userId;
        public final String pkg;
        public final String label;
        public final int uid;

        public Listed(String pkg, String label, int uid) {
            this(-1, pkg, label, uid);
        }

        public Listed(int userId, String pkg, String label, int uid) {
            this.userId = userId;
            this.pkg = pkg;
            this.label = label;
            this.uid = uid;
        }
    }

    public static final class AppRow {
        public final int userId;
        public final String pkg;
        public final String label;
        public final boolean tor;
        /** What the app is set to: Direct (trackers hidden), Tor or Open (never hidden). */
        public final Choices.Choice choice;

        AppRow(String pkg, String label, Choices.Choice choice) {
            this(0, pkg, label, choice);
        }

        AppRow(int userId, String pkg, String label, Choices.Choice choice) {
            this.userId = userId;
            this.pkg = pkg;
            this.label = label;
            this.tor = choice == Choices.Choice.TOR;
            this.choice = choice;
        }
    }

    public static final class OverrideRow {
        public final int userId;
        public final String pkg;
        public final int company;
        /** The company's name, or null when the list does not know it. */
        public final String companyName;

        OverrideRow(String pkg, int company, String companyName) {
            this(0, pkg, company, companyName);
        }

        OverrideRow(int userId, String pkg, int company, String companyName) {
            this.userId = userId;
            this.pkg = pkg;
            this.company = company;
            this.companyName = companyName;
        }
    }

    /**
     * The apps whose label or package contains {@code query} (any case), sorted by label and then by package. The exit app
     * and the updater are left out: they are never routed through Tor or masked, so there is nothing to choose.
     */
    public static List<AppRow> appRows(Choices choices, List<Listed> apps, String query) {
        return appRows(choices, 0, apps, query);
    }

    public static List<AppRow> appRows(Choices choices, int userId, List<Listed> apps, String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<AppRow> rows = new ArrayList<>();
        for (Listed a : apps) {
            if (Policy.EXEMPT_PACKAGES.contains(a.pkg)) {
                continue;
            }
            // A package with a system uid gets no preference and no rule (Policy.compute skips it), so a row for it would
            // show a choice that is never applied (review of 2026-10-23, C2-03).
            if (!UidRanges.isAppUid(a.uid)) {
                continue;
            }
            if (!q.isEmpty() && !a.label.toLowerCase(Locale.ROOT).contains(q) && !a.pkg.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            int rowUser = a.userId >= 0 ? a.userId : userId;
            rows.add(new AppRow(rowUser, a.pkg, a.label, choices.choiceOf(rowUser, a.pkg)));
        }
        Collections.sort(rows, (x, y) -> {
            int c = x.label.compareToIgnoreCase(y.label);
            if (c != 0) {
                return c;
            }
            c = x.pkg.compareTo(y.pkg);
            return c != 0 ? c : Integer.compare(x.userId, y.userId);
        });
        return rows;
    }

    /** What the place of an Isolated app asks of its exit (ADR-208). */
    public enum Exit {
        /** The place is in the user's own country, or the app has none: nothing to change. */
        NONE,
        /** The place is abroad and the app is on Tor: its connections leave through exits in that country. */
        COUNTRY,
        /** The place is abroad and the app is not on Tor: its address still shows the user's country (the page says so). */
        MISMATCH
    }

    /**
     * What the exit of an app does about the country of its persona. A country that is not two capital letters is no
     * country. An app on Direct or Open is not moved by itself: only the user may send it through Tor.
     */
    public static Exit exitFor(String personaCountry, String ownCountry, Choices.Choice stand) {
        if (!ControlCodec.validCountry(personaCountry) || personaCountry.equals(ownCountry)) {
            return Exit.NONE;
        }
        return stand == Choices.Choice.TOR ? Exit.COUNTRY : Exit.MISMATCH;
    }

    /** The choices a tap on an app row offers, in the order of the dialog. */
    public static Choices.Choice[] options() {
        return new Choices.Choice[] {Choices.Choice.DIRECT, Choices.Choice.TOR, Choices.Choice.OPEN};
    }

    /**
     * ObliviOS (PS-REV-24, AP-REV-03): every (app, company) pair with "show my address" in a user of {@code users}
     * (user 0 and its App Profile slots), sorted by package, user and company. A user outside the set, a Private Space
     * among them, is not listed: its package names never reach the main pages.
     */
    public static List<OverrideRow> overrideRows(Choices choices, Set<Integer> users, CompanyNames names) {
        List<OverrideRow> rows = new ArrayList<>();
        for (String key : choices.packagesWithOverrides()) {
            int userId = Choices.userIdOfKey(key);
            if (!users.contains(userId)) {
                continue;
            }
            String pkg = Choices.packageOfKey(key);
            for (int company : choices.shownCompanies(userId, pkg)) {
                rows.add(new OverrideRow(userId, pkg, company, names.nameOf(company)));
            }
        }
        // The keys sort a slot ("11/pkg") before user 0 ("pkg"): list by package, then user, then company.
        rows.sort(Comparator.comparing((OverrideRow r) -> r.pkg).thenComparingInt(r -> r.userId).thenComparingInt(r -> r.company));
        return rows;
    }

    /** ObliviOS (PS-24): every (app, company) pair with "show my address" in {@code userId}, as bare package names. */
    public static List<OverrideRow> overrideRows(Choices choices, int userId, CompanyNames names) {
        List<OverrideRow> rows = new ArrayList<>();
        for (String pkg : choices.packagesWithOverrides(userId)) {
            for (int company : choices.shownCompanies(userId, pkg)) {
                rows.add(new OverrideRow(pkg, company, names.nameOf(company)));
            }
        }
        return rows;
    }

    /**
     * ObliviOS (PS-REV-24): temporary speed-guard promotions of the users in {@code users} (user 0 and its App Profile
     * slots); the promotion of an app in any other user, a Private Space among them, is not listed.
     */
    public static List<Status.Promoted> ownerPromotions(List<Status.Promoted> promotions, Set<Integer> users) {
        List<Status.Promoted> out = new ArrayList<>();
        if (promotions == null) {
            return out;
        }
        for (Status.Promoted q : promotions) {
            if (q.uid >= 0 && q.uid <= Integer.MAX_VALUE && users.contains(UidRanges.userIdOf((int) q.uid))) {
                out.add(q);
            }
        }
        return out;
    }
}
