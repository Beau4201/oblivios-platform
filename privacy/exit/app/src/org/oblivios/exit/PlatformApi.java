// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the controller needs from the Android framework; one implementation on a device, a fake on the host. */
public interface PlatformApi {
    /** The ids of every Android user on the device. */
    int[] users();

    /** Every installed package of every user with its uid. */
    List<Policy.App> installedApps();

    /** Whether a VPN is the default network (F04). */
    boolean vpnActive();

    /** Whether the default network has strict Private DNS (the masked tier is limited there, MSK-008). */
    boolean privateDnsStrict();

    /** Registers the Tor network over the tun interface and returns its network id. */
    long registerTorNetwork(String iface) throws IOException;

    /** Removes the Tor network; safe when there is none. */
    void unregisterTorNetwork();

    /**
     * Whether the registered Tor network still exists. The platform takes it down on its own when it no longer serves a
     * request (for example while a new network preference replaces the old one) and tells the agent it is unwanted; the
     * controller then registers it again.
     */
    boolean torNetworkLive();

    /** Sets the network preference of the given packages (package to preference); an empty map removes every preference. */
    void setOemPreferences(Map<String, Integer> prefs) throws IOException;

    /**
     * The country of the persona place of each of {@code torApps} (the keys of {@link Choices#torApps()}), as
     * "userId/package" to two capital letters. An app without a persona or without a known country is not in it. Null when
     * the service cannot be read: nothing is sent or removed then.
     */
    default Map<String, String> placeCountries(Set<String> torApps) {
        return java.util.Collections.emptyMap();
    }

    /** The country the user is in now (two capital letters), or an empty string when the phone does not know it. */
    default String ownCountry() {
        return "";
    }

    /** The ladder says an app has trouble with a company's hosts: tell the user once (the caller already deduplicates). */
    void notifyFailure(long uid, int company);

    /** The speed guard passes a company on to an app (ADR-188): tell the user once, with the action "Hide again". */
    void notifyPromotion(long uid, int company);

    /** A table limit was exceeded (the warning says which) or cleared (null), audit M7: post or cancel a user-visible notification. */
    default void notifyTableLimit(Policy.Warning warning) {}

    /** The state for the screens and the status line. */
    void publish(Status status);
}
