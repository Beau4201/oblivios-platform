/*
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.compartments;

import android.content.Intent;
import android.os.Bundle;
import android.system.ErrnoException;
import android.system.Os;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.TimeZone;

/**
 * The persona of this process (ADR-208): the time zone and the network country and operator of the place of an Isolated app.
 * The system server puts the three values in the core settings that it hands to the process when it binds the application;
 * the process reads them once, when it binds, into this class. A later push of the core settings carries no persona and is not
 * read, so the values stay what the process was started with. Every app without a persona has no values and nothing changes
 * for it.
 *
 * @hide
 */
public final class PersonaProcess {
    public static final String KEY_TIME_ZONE = "oblivios_persona_tz";
    public static final String KEY_COUNTRY = "oblivios_persona_country";
    public static final String KEY_OPERATOR = "oblivios_persona_operator";
    public static final String KEY_PLACELESS = "oblivios_persona_placeless";

    /**
     * Apps that schedule by the clock on the wall and so must keep the real time zone of the phone under a persona: an alarm
     * set for 07:00 in the zone of a persona would ring at another real time (A13). Updater and Auditor are not
     * platform-signed either and sit under the Isolated default with them; the persona position, country and operator stay.
     * shortcut: a fixed list of three packages, replace it by a setting when the owner wants to choose such apps.
     */
    static final Set<String> REAL_ZONE_PACKAGES = new HashSet<>(Arrays.asList(
            "com.android.deskclock", "app.seamlessupdate.client", "app.attestation.auditor"));

    private static final Object LOCK = new Object();
    private static boolean sSet;
    private static volatile boolean sHasPersona;
    private static volatile String sTimeZone;
    private static volatile String sCountry;
    private static volatile String sOperator;

    private PersonaProcess() {}

    /** The three keys for the core settings of a process; the system server adds them to a copy of the bundle. */
    public static void putInto(Bundle coreSettings, String timeZone, String country, String operator) {
        coreSettings.putString(KEY_TIME_ZONE, timeZone);
        coreSettings.putString(KEY_COUNTRY, country);
        coreSettings.putString(KEY_OPERATOR, operator);
    }

    /** Marks the process as having a persona without a place (audit H6): hides real radio properties and defaults zone to UTC. */
    public static void putPlacelessInto(Bundle coreSettings) {
        coreSettings.putString(KEY_PLACELESS, "1");
    }

    /**
     * Reads the persona from the core settings of the process, once. Without all three keys (or {@link #KEY_PLACELESS}) the
     * process has no persona. A second call throws: a process is bound once.
     */
    public static void setFrom(Bundle coreSettings) {
        setFrom(coreSettings, null);
    }

    /**
     * As {@link #setFrom(Bundle)}, for the package that the process runs. A package of {@link #REAL_ZONE_PACKAGES} keeps the
     * time zone of the phone and is given the network country and the operator of its persona all the same (A13).
     */
    public static void setFrom(Bundle coreSettings, String packageName) {
        if (coreSettings != null && "1".equals(coreSettings.getString(KEY_PLACELESS))) {
            set("UTC", "", "", packageName);
            return;
        }
        String timeZone = coreSettings == null ? null : coreSettings.getString(KEY_TIME_ZONE);
        String country = coreSettings == null ? null : coreSettings.getString(KEY_COUNTRY);
        String operator = coreSettings == null ? null : coreSettings.getString(KEY_OPERATOR);
        set(timeZone, country, operator, packageName);
    }

    /** One time only; null for all three means no persona. */
    static void set(String timeZone, String country, String operator, String packageName) {
        synchronized (LOCK) {
            if (sSet) {
                throw new IllegalStateException("the persona of a process is set once");
            }
            sSet = true;
            if (timeZone == null || country == null || operator == null) {
                return;
            }
            sHasPersona = true;
            sTimeZone = REAL_ZONE_PACKAGES.contains(packageName) ? null : timeZone;
            sCountry = country;
            sOperator = operator;
        }
    }

    /** Whether this process has a persona (with or without a place). */
    public static boolean hasPersona() {
        return sHasPersona;
    }

    /** The time zone id of the persona, or null. */
    public static String timeZone() {
        return sTimeZone;
    }

    /** The network country of the persona, a lower-case ISO 3166-1 alpha-2 code, "" when placeless, or null when no persona. */
    public static String country() {
        return sCountry;
    }

    /** The numeric operator of the persona (mcc and mnc), "" when its place has no cell, or null when there is no persona. */
    public static String operator() {
        return sOperator;
    }

    /**
     * The value of a system property that an app with a persona reads in its own place, or null when the property is not one of
     * those or the process has no persona (P7): the network operator properties of the telephony stack and the time zone. The
     * hook in {@code SystemProperties.get} calls this on every read, so a process without a persona costs one volatile read.
     */
    public static String property(String key) {
        return property(key, null);
    }

    /**
     * As {@link #property(String)}, also taking the real {@code gsm.sim.operator.iso-country} value so {@code gsm.operator.isroaming}
     * reports {@code "true"} whenever a real SIM country is present and differs from the persona's network country (audit M4).
     */
    public static String property(String key, String simCountry) {
        if (!sHasPersona || key == null) {
            return null;
        }
        switch (key) {
            case "persist.sys.timezone":
                return sTimeZone;  // null for a package that keeps the real zone: the read goes on to the real property
            case "gsm.operator.numeric":
                return sOperator;
            case "gsm.operator.iso-country":
                return sCountry;
            case "gsm.operator.alpha":
                return "";
            case "gsm.operator.isroaming":
                return isRoamingFor(sCountry, simCountry) ? "true" : "false";
            default:
                return null;
        }
    }

    private static boolean isRoamingFor(String netCountry, String simCountry) {
        if (netCountry == null || netCountry.isEmpty() || simCountry == null || simCountry.isEmpty()) {
            return false;
        }
        boolean anySim = false;
        int start = 0;
        while (start <= simCountry.length()) {
            int comma = simCountry.indexOf(',', start);
            String part = (comma < 0 ? simCountry.substring(start) : simCountry.substring(start, comma)).trim();
            if (!part.isEmpty()) {
                anySim = true;
                if (part.equalsIgnoreCase(netCountry)) {
                    return false;
                }
            }
            if (comma < 0) {
                break;
            }
            start = comma + 1;
        }
        return anySim;
    }

    /**
     * A TIMEZONE_CHANGED broadcast reports the real time zone of the phone in its extra (P7); an app with a persona is told the
     * zone of its persona instead. Called on the copy of the intent that this process received, before the receiver sees it.
     */
    public static void timeZoneChanged(Intent intent) {
        String zone = sTimeZone;
        if (zone != null && intent != null && Intent.ACTION_TIMEZONE_CHANGED.equals(intent.getAction())) {
            intent.putExtra(Intent.EXTRA_TIMEZONE, zone);
        }
    }

    /**
     * Makes the default time zone of the process the one of the persona, when there is one and it is a time zone that this
     * system knows; otherwise the default is left as it is. Also sets {@code user.timezone} and native {@code TZ} (audit H1)
     * so bionic, WebView/V8, Flutter and native libraries observe the persona time zone instead of {@code persist.sys.timezone}.
     */
    public static void applyTimeZone() {
        String id = sTimeZone;
        if (id == null) {
            return;
        }
        Set<String> known = new HashSet<>(Arrays.asList(TimeZone.getAvailableIDs()));
        if (known.contains(id)) {
            TimeZone.setDefault(TimeZone.getTimeZone(id));
            System.setProperty("user.timezone", id);
            try {
                Os.setenv("TZ", id, true);
            } catch (ErrnoException ignored) {
                // best effort on host or restricted environment
            }
        }
    }
}
