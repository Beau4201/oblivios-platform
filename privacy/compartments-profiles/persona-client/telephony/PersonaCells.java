// SPDX-License-Identifier: Apache-2.0
package com.android.phone;

import android.os.SystemClock;
import android.telephony.CellConfigLte;
import android.telephony.CellIdentity;
import android.telephony.CellIdentityGsm;
import android.telephony.CellIdentityLte;
import android.telephony.CellInfo;
import android.telephony.CellInfoLte;
import android.telephony.CellSignalStrengthLte;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The cells of the place of an app with a persona (ADR-208): what the Telephony app answers to such an app instead of the
 * serving and neighbouring cells of the real radio. The place comes from the persona file ({@link PersonaReader}), the cells
 * from the read-only data of the image ({@link CellSubset}). Every signal value is one fixed, plausible number, so that nothing
 * of the real radio is in the answer.
 */
final class PersonaCells {
    static final String CELLS_FILE = "/product/etc/compartments/cells.tsv";
    private static final int MAX_FILE_BYTES = 16 * 1024 * 1024;
    private static final int LTE_CI_MASK = 0x0FFFFFFF;
    private static final int LTE_PCI_COUNT = 504;

    private final PersonaReader mReader = new PersonaReader();
    private final Object mLock = new Object();
    private boolean mRead;
    private CellSubset mCells;

    /** The place of the app of this uid, 0 when it has none: no persona, or a persona without a place (see {@link #hasPersona}). */
    int placeOf(int uid) {
        return mReader.placeOf(uid);
    }

    /** Whether the app of this uid has a persona; one without a place is answered with no cells at all. */
    boolean hasPersona(int uid) {
        return mReader.hasPersona(uid);
    }

    private static final int[] LTE_EARFCNS = {1300, 1850, 3100, 6300};

    /** The cells of the place, the first one serving; an empty list for a place without cells. */
    List<CellInfo> infos(int placeId) {
        return infos(0, placeId);
    }

    /**
     * A per-app seeded subset of cells for the place with differentiated serving vs neighbour signal strengths (audit M4);
     * an empty list for a place without cells.
     */
    List<CellInfo> infos(int uid, int placeId) {
        List<CellSubset.Cell> cells = cellsFor(uid, placeId);
        List<CellInfo> out = new ArrayList<>(cells.size());
        long now = SystemClock.elapsedRealtimeNanos();
        long baseSeed = mix(((long) uid << 32) ^ (placeId * 0x9E3779B97F4A7C15L));
        for (int i = 0; i < cells.size(); i++) {
            long h = mix(baseSeed ^ (i * 0xBF58476D1CE4E5B9L));
            CellSignalStrengthLte sig;
            if (i == 0) {
                int rssi = -63 - (int) (Math.floorMod(h, 11));
                int rsrp = -84 - (int) (Math.floorMod(h >>> 8, 15));
                int rsrq = -7 - (int) (Math.floorMod(h >>> 16, 5));
                int rssnr = 8 + (int) (Math.floorMod(h >>> 24, 11));
                int cqi = 9 + (int) (Math.floorMod(h >>> 32, 5));
                int ta = 1 + (int) (Math.floorMod(h >>> 40, 8));
                sig = new CellSignalStrengthLte(rssi, rsrp, rsrq, rssnr, cqi, ta);
            } else {
                int rsrp = -96 - (i * 2) - (int) (Math.floorMod(h, 9));
                int rsrq = -10 - (int) (Math.floorMod(h >>> 8, 7));
                sig = new CellSignalStrengthLte(CellInfo.UNAVAILABLE, rsrp, rsrq,
                        CellInfo.UNAVAILABLE, CellInfo.UNAVAILABLE, CellInfo.UNAVAILABLE);
            }
            out.add(new CellInfoLte(i == 0 ? CellInfo.CONNECTION_PRIMARY_SERVING : CellInfo.CONNECTION_NONE, i == 0, now,
                    identity(cells.get(i)), sig, new CellConfigLte(false)));
        }
        return out;
    }

    /** The identity of the first cell of the place; the empty identity of a phone without service for a place without cells. */
    CellIdentity location(int placeId) {
        return location(0, placeId);
    }

    private volatile java.util.Map<Integer, String> mPlaceCountries;

    /** Lowercase ISO country code for the persona place, or "" when placeless or unknown (audit H6). */
    String countryOf(int placeId) {
        if (placeId <= 0) {
            return "";
        }
        java.util.Map<Integer, String> map = mPlaceCountries;
        if (map == null) {
            java.util.Map<Integer, String> loaded = new java.util.HashMap<>();
            File f = new File("/product/etc/compartments/places.tsv");
            if (f.isFile() && f.length() <= MAX_FILE_BYTES) {
                try {
                    for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                        int t1 = line.indexOf('\t');
                        int t2 = t1 < 0 ? -1 : line.indexOf('\t', t1 + 1);
                        int t3 = t2 < 0 ? -1 : line.indexOf('\t', t2 + 1);
                        if (t1 > 0 && t3 > t2 + 1) {
                            try {
                                int id = Integer.parseInt(line.substring(0, t1));
                                loaded.put(id, line.substring(t2 + 1, t3).toLowerCase(java.util.Locale.ROOT));
                            } catch (NumberFormatException ignored) {
                                // ignore malformed row
                            }
                        }
                    }
                } catch (IOException ignored) {
                    // ObliviOS (ADR-462): no country for this call; the next call reads again
                    return "";
                }
            }
            mPlaceCountries = loaded;
            map = loaded;
        }
        String c = map.get(placeId);
        return c == null ? "" : c;
    }

    /** The identity of the per-app serving cell of the place; empty identity for a place without cells. */
    CellIdentity location(int uid, int placeId) {
        List<CellSubset.Cell> cells = cellsFor(uid, placeId);
        return cells.isEmpty() ? new CellIdentityGsm() : identity(cells.get(0));
    }

    private static CellIdentityLte identity(CellSubset.Cell c) {
        int ci = (int) (c.cid & LTE_CI_MASK);
        int earfcn = LTE_EARFCNS[Math.floorMod(ci, LTE_EARFCNS.length)];
        return new CellIdentityLte(ci, ci % LTE_PCI_COUNT, c.tac, earfcn, new int[0], CellInfo.UNAVAILABLE,
                String.valueOf(c.mcc), c.mncStr, "", "", Collections.<String>emptyList(), null);
    }

    private List<CellSubset.Cell> cellsFor(int uid, int placeId) {
        CellSubset cells;
        synchronized (mLock) {
            if (!mRead) {
                try {
                    mCells = read();
                    mRead = true;
                } catch (IOException e) {
                    // ObliviOS (ADR-462): no cells for this call; the next call reads again
                }
            }
            cells = mCells;
        }
        if (cells == null) {
            return Collections.emptyList();
        }
        List<CellSubset.Cell> all = cells.allCellsFor(placeId);
        if (all.size() <= 1 || uid == 0) {
            return all.size() <= CellSubset.RETURNED ? all : all.subList(0, CellSubset.RETURNED);
        }
        List<CellSubset.Cell> copy = new ArrayList<>(all);
        long seed = mix(((long) uid << 32) ^ (placeId * 0x9E3779B97F4A7C15L));
        int take = Math.min(CellSubset.RETURNED, copy.size());
        for (int i = 0; i < take; i++) {
            seed = mix(seed);
            int j = i + (int) Math.floorMod(seed, (long) (copy.size() - i));
            CellSubset.Cell tmp = copy.get(i);
            copy.set(i, copy.get(j));
            copy.set(j, tmp);
        }
        return copy.subList(0, take);
    }

    private static long mix(long z) {
        z += 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** The cell data of the image; no cells at all when it has none or the file is not exactly a file of the format. */
    private static CellSubset read() throws IOException {
        File f = new File(CELLS_FILE);
        try {
            if (f.isFile() && f.length() <= MAX_FILE_BYTES) {
                return CellSubset.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            }
        } catch (RuntimeException e) {
            // no cell data: the persona then has no cells
        }
        return null;
    }
}
