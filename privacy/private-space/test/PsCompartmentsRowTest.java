// SPDX-License-Identifier: Apache-2.0
package com.android.settings.privatespace;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.UserHandle;

import androidx.preference.Preference;

import com.android.settings.core.BasePreferenceController;

/** The "Compartments" row of the Private Space settings (PS-11): when it exists and what it opens. */
public final class PsCompartmentsRowTest {
    private static final String ROW = "private_space_compartments";

    private static final class Phone extends Context {
        boolean installed = true;
        Intent asked;
        int askedFlags;
        Intent started;

        @Override
        public PackageManager getPackageManager() {
            return new PackageManager() {
                @Override
                public Object resolveActivity(Intent intent, int flags) {
                    asked = intent;
                    askedFlags = flags;
                    return installed ? new Object() : null;
                }
            };
        }

        @Override
        public void startActivity(Intent intent) {
            started = intent;
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    private static boolean page(Intent i) {
        return i != null && "org.oblivios.exit".equals(i.pkg) && "org.oblivios.exit.ExitAppsActivity".equals(i.cls);
    }

    public static void main(String[] args) {
        Phone phone = new Phone();
        PsCompartmentsPrefController row = new PsCompartmentsPrefController(phone, ROW);

        PrivateSpaceMaintainer.handle = null;
        check(row.getAvailabilityStatus() == BasePreferenceController.UNSUPPORTED_ON_DEVICE, "no row without a space");
        check(row.handlePreferenceTreeClick(new Preference(ROW)) && phone.started == null, "nothing starts without a space");

        PrivateSpaceMaintainer.handle = new UserHandle(11);
        check(row.getAvailabilityStatus() == BasePreferenceController.AVAILABLE, "a row with a space");
        check(page(phone.asked) && phone.askedFlags == PackageManager.MATCH_SYSTEM_ONLY, "asks for the page of the system image");

        phone.installed = false;
        check(row.getAvailabilityStatus() == BasePreferenceController.UNSUPPORTED_ON_DEVICE, "no row without Compartments");
        phone.installed = true;

        check(!row.handlePreferenceTreeClick(new Preference("private_space_hidden")) && phone.started == null,
                "another row is not handled");
        check(row.handlePreferenceTreeClick(new Preference(ROW)) && page(phone.started)
                && Integer.valueOf(11).equals(phone.started.extras.get("org.oblivios.exit.USER_ID")),
                "opens the page of the space");
        System.out.println("private-space compartments row: OK");
    }
}
