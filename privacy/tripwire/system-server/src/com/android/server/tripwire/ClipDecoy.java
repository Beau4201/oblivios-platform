// SPDX-License-Identifier: Apache-2.0
package com.android.server.tripwire;

import java.util.Locale;

/** What the clipboard decoy says (ADR-471): one sourced place name of the device's country, or nothing. */
final class ClipDecoy {
    private ClipDecoy() {}

    /**
     * The country of the device: the first SIM country of the system property (it holds one entry per SIM, comma
     * separated), else the country of the locale. Upper case; empty when neither is known.
     */
    static String country(String simCountries, String localeCountry) {
        if (simCountries != null) {
            for (String sim : simCountries.split(",")) {
                if (!sim.isBlank()) {
                    return sim.trim().toUpperCase(Locale.ROOT);
                }
            }
        }
        return localeCountry == null ? "" : localeCountry.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * One place name of {@code country}, the same for one seed, or null when the country has no places: the real
     * answer then stays nothing. A negative seed is as good as a positive one.
     */
    static String text(String country, long seed) {
        String[] places = ClipDecoyPlaces.of(country);
        return places == null || places.length == 0 ? null : places[(int) Math.floorMod(seed, (long) places.length)];
    }
}
