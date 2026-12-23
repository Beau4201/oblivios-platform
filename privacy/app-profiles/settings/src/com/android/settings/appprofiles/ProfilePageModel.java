/*
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.settings.appprofiles;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** The decisions of the App profiles pages that need no framework, so a host test can run them. */
final class ProfilePageModel {
    private ProfilePageModel() {}

    /** The other packages that share a slot with {@code own}: in slot order, each once. */
    static List<String> neighbours(List<String> packagesInSlot, String own) {
        Set<String> others = new LinkedHashSet<>(packagesInSlot);
        others.remove(own);
        return new ArrayList<>(others);
    }
}
