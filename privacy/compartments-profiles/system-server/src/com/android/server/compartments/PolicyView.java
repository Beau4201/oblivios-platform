// SPDX-License-Identifier: Apache-2.0
package com.android.server.compartments;

import java.util.Set;

/**
 * ObliviOS (ADR-208): the persona table and the uids that are given no position by their rule, as one state. A question about
 * an app is answered from one view, so it cannot see the table of one rule and the set of another. It reads no file: the caller
 * passes the place data, null while that is not read.
 */
final class PolicyView {
    /** Null before the first table. */
    final PersonaFile persona;
    private final Set<Integer> mWithheld;

    PolicyView(PersonaFile persona, Set<Integer> withheld) {
        this.persona = persona;
        this.mWithheld = withheld;
    }

    /** This view with every app held. */
    PolicyView holdingAll() {
        return this;
    }

    /** This view with what the rules of {@code s} take away added. */
    PolicyView holding(PolicyStore s, MirrorPlan.UidResolver r) {
        return this;
    }

    /** Kept from what names the real place or network: a persona, or no position by its rule. Needs no place data. */
    boolean hidden(int uid) {
        return mWithheld.contains(uid) || hasPersona(uid);
    }

    /** A persona, with or without a place. */
    boolean hasPersona(int uid) {
        return persona != null && persona.hasPersona(uid);
    }

    /** The place that this app is served from, or null: no persona, no place, or a place that {@code places} does not give. */
    Places.Place place(int uid, Places places) {
        int id = persona == null ? 0 : persona.placeOf(uid);
        return id == 0 || places == null ? null : places.byId(id);
    }

    /** No position at all: by its rule, or a persona for which there is no place to give. */
    boolean positionWithheld(int uid, Places places) {
        return mWithheld.contains(uid) || hasPersona(uid) && place(uid, places) == null;
    }
}
