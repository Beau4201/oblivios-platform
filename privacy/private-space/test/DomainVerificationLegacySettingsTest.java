package com.android.server.pm.verify.domain;

import android.content.pm.IntentFilterVerificationInfo;
import android.util.SparseIntArray;

import com.android.server.pm.SettingsXml;

/**
 * Host test of the removal methods of DomainVerificationLegacySettings (PS-13, patch 0003). Reads what
 * would be written to packages.xml through the SettingsXml stub, so it covers the file the leak was found in.
 */
public class DomainVerificationLegacySettingsTest {
    private static final int ALWAYS = 2;
    private static final int USER_0 = 0;
    private static final int SPACE = 10;
    private static final int OTHER = 11;

    public static void main(String[] args) throws Exception {
        removeUserDropsOnlyThatUserAndEmptyEntries();
        removeUserKeepsInfoThatIsStillPending();
        removeUserDropsEntryWhoseInfoWasAttached();
        removePackageDropsEverythingOfThePackage();
        removePackageForUserKeepsOtherUsers();
        removePackageForUserOnUnknownPackageIsANoOp();
        writeSkipsEntryWithEmptyUserStates();
        System.out.println("DomainVerificationLegacySettingsTest: OK");
    }

    private static String written(DomainVerificationLegacySettings s) throws Exception {
        SettingsXml.OUT.setLength(0);
        s.writeSettings(null);
        return SettingsXml.OUT.toString();
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    /** The removed Private Space: its user id must vanish from the written file, user 0 stays. */
    private static void removeUserDropsOnlyThatUserAndEmptyEntries() throws Exception {
        DomainVerificationLegacySettings s = new DomainVerificationLegacySettings();
        s.add("both", USER_0, ALWAYS);
        s.add("both", SPACE, ALWAYS);
        s.add("spaceonly", SPACE, ALWAYS);
        s.add("other", OTHER, ALWAYS);

        s.removeUser(SPACE);

        String out = written(s);
        check(!out.contains("userId=" + SPACE), "user 10 still written: " + out);
        check(!out.contains("spaceonly"), "entry of a space-only package still written: " + out);
        check(s.getUserStates("spaceonly") == null, "space-only entry still in memory");
        check(out.contains("packageName=both") && out.contains("userId=" + USER_0), "user 0 lost: " + out);
        check(out.contains("packageName=other") && out.contains("userId=" + OTHER), "other user lost: " + out);
        check(s.getUserState("both", USER_0) == ALWAYS, "state of user 0 changed");
    }

    /** Info that was never attached to an installed package is still waiting to migrate: keep it. */
    private static void removeUserKeepsInfoThatIsStillPending() throws Exception {
        DomainVerificationLegacySettings s = new DomainVerificationLegacySettings();
        IntentFilterVerificationInfo info = new IntentFilterVerificationInfo();
        s.add("pending", info);
        s.add("pending", SPACE, ALWAYS);

        s.removeUser(SPACE);

        check(s.remove("pending") == info, "pending info lost by removeUser");
    }

    /** Info that was handed out is spent: once no user state is left, the entry goes. */
    private static void removeUserDropsEntryWhoseInfoWasAttached() throws Exception {
        DomainVerificationLegacySettings s = new DomainVerificationLegacySettings();
        s.add("spent", new IntentFilterVerificationInfo());
        s.add("spent", SPACE, ALWAYS);
        check(s.remove("spent") != null, "set-up: info was not handed out");

        s.removeUser(SPACE);

        check(s.getUserStates("spent") == null, "spent entry still in memory");
    }

    /** Package removal for all users: the package leaves with its pending info too. */
    private static void removePackageDropsEverythingOfThePackage() throws Exception {
        DomainVerificationLegacySettings s = new DomainVerificationLegacySettings();
        s.add("gone", new IntentFilterVerificationInfo());
        s.add("gone", USER_0, ALWAYS);
        s.add("gone", SPACE, ALWAYS);
        s.add("stays", SPACE, ALWAYS);

        s.removePackage("gone");

        check(s.remove("gone") == null, "info of removed package still handed out");
        check(s.getUserStates("gone") == null, "removed package still in memory");
        String out = written(s);
        check(!out.contains("packageName=gone"), "removed package still written: " + out);
        check(out.contains("packageName=stays"), "other package lost: " + out);
    }

    /** Package removal for one user: the other users of the package keep their state. */
    private static void removePackageForUserKeepsOtherUsers() throws Exception {
        DomainVerificationLegacySettings s = new DomainVerificationLegacySettings();
        s.add("app", USER_0, ALWAYS);
        s.add("app", SPACE, ALWAYS);

        s.removePackageForUser("app", SPACE);

        SparseIntArray left = s.getUserStates("app");
        check(left != null && left.size() == 1 && left.keyAt(0) == USER_0, "wrong users left");
        s.removePackageForUser("app", USER_0);
        check(s.getUserStates("app") == null, "empty entry kept after the last user went");
    }

    private static void removePackageForUserOnUnknownPackageIsANoOp() throws Exception {
        DomainVerificationLegacySettings s = new DomainVerificationLegacySettings();
        s.removePackageForUser("never-added", SPACE);
        s.removePackage("never-added");
        s.removeUser(SPACE);
        check(written(s).contains("domain-verifications-legacy"), "nothing written for an empty store");
    }

    /** Pending info with no user state left is kept, but writes no empty user-states section. */
    private static void writeSkipsEntryWithEmptyUserStates() throws Exception {
        DomainVerificationLegacySettings s = new DomainVerificationLegacySettings();
        s.add("pending", new IntentFilterVerificationInfo());
        s.add("pending", SPACE, ALWAYS);
        s.removeUser(SPACE);

        String out = written(s);
        check(!out.contains("pending"), "empty user-states section written: " + out);
    }
}
