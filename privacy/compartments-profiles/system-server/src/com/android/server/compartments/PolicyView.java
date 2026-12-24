// SPDX-License-Identifier: Apache-2.0
package com.android.server.compartments;

import java.util.HashSet;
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
    /** Substituted by their rule; until a table covers them they have a persona without a place. */
    private final Set<Integer> mPending;
    /** The rules are not read: every app is held. */
    private final boolean mHoldsAll;

    /** The view of applied rules: the table and the set that were made from them. */
    PolicyView(PersonaFile persona, Set<Integer> withheld) {
        this(persona, withheld, Set.of(), false);
    }

    private PolicyView(PersonaFile persona, Set<Integer> withheld, Set<Integer> pending, boolean holdsAll) {
        this.persona = persona;
        this.mWithheld = withheld;
        this.mPending = pending;
        this.mHoldsAll = holdsAll;
    }

    /** This view with every app held: before the rules are first read, and when they cannot be read. */
    PolicyView holdingAll() {
        return new PolicyView(persona, mWithheld, mPending, true);
    }

    /**
     * This view with what the rules of {@code s} take away added. It needs the store and the installed apps only, no place data,
     * country or file, so it is published before anything of an apply can fail. Nothing is given back here: the view of the
     * applied rules replaces this one.
     */
    PolicyView holding(PolicyStore s, MirrorPlan.UidResolver r) {
        Set<Integer> withheld = new HashSet<>(mWithheld);
        withheld.addAll(MirrorPlan.uidsOf(MirrorPlan.locationBlockedApps(s, r), r));
        Set<Integer> pending = new HashSet<>(mPending);
        pending.addAll(MirrorPlan.uidsOf(MirrorPlan.locationSubstitutedApps(s, r), r));
        return new PolicyView(persona, withheld, pending, false);
    }

    /** Kept from what names the real place or network: a persona, or no position by its rule. Needs no place data. */
    boolean hidden(int uid) {
        return withheld(uid) || hasPersona(uid);
    }

    /** A persona, with or without a place. */
    boolean hasPersona(int uid) {
        return mHoldsAll || mPending.contains(uid) || persona != null && persona.hasPersona(uid);
    }

    private boolean withheld(int uid) {
        return mHoldsAll || mWithheld.contains(uid);
    }

    /** The place that this app is served from, or null: no persona, no place, or a place that {@code places} does not give. */
    Places.Place place(int uid, Places places) {
        int id = persona == null ? 0 : persona.placeOf(uid);
        return id == 0 || places == null ? null : places.byId(id);
    }

    /** No position at all: by its rule, or a persona for which there is no place to give. */
    boolean positionWithheld(int uid, Places places) {
        return withheld(uid) || hasPersona(uid) && place(uid, places) == null;
    }
}
