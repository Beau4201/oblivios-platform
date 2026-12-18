// SPDX-License-Identifier: Apache-2.0
package com.android.server.compartments;

import com.android.server.compartments.Places.Place;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Host test of Places, CellSubset and PersonaFile (the data of the persona): java -ea, no framework. */
public final class PlacesTest {
    private static int checks = 0;

    private static void check(boolean cond, String what) {
        checks++;
        if (!cond) {
            throw new AssertionError(what);
        }
    }

    private static boolean throwsIllegal(Runnable r) {
        try {
            r.run();
            return false;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private static String ln(Object... fields) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < fields.length; i++) {
            b.append(i == 0 ? "" : "\t").append(fields[i]);
        }
        return b.append('\n').toString();
    }

    /** id, name, country, lat, lon, time zone, mcc */
    private static final String FIXTURE =
            ln(1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214)
            + ln(2, "Madridejos", "ES", "39.4667", "-3.5333", "Europe/Madrid", 214)
            + ln(3, "Barcelona", "ES", "41.3851", "2.1734", "Europe/Madrid", 214)
            + ln(4, "Amsterdam", "NL", "52.3676", "4.9041", "Europe/Amsterdam", 204)
            + ln(5, "Rotterdam", "NL", "51.9244", "4.4777", "Europe/Amsterdam", 204)
            + ln(6, "New York", "US", "40.7128", "-74.0060", "America/New_York", 310)
            + ln(7, "Los Angeles", "US", "34.0522", "-118.2437", "America/Los_Angeles", 310)
            + ln(8, "Auckland", "NZ", "-36.8485", "174.7633", "Pacific/Auckland", 530)
            + ln(9, "Smadrid Plaza", "ES", "40.0000", "-4.0000", "Europe/Madrid", 214);

    public static void main(String[] args) {
        places();
        automatic();
        cells();
        personaFile();
        System.out.println("ok " + checks + " checks");
    }

    private static void places() {
        Places p = Places.parse(FIXTURE);
        check(p.size() == 9, "nine places");
        Place madrid = p.byId(1);
        check(madrid != null && madrid.id == 1 && madrid.name.equals("Madrid") && madrid.country.equals("ES")
                && madrid.lat == 40.4168 && madrid.lon == -3.7038 && madrid.timeZone.equals("Europe/Madrid") && madrid.mcc == 214,
                "the fields of a place");
        check(p.byId(0) == null && p.byId(99) == null && p.byId(-1) == null, "an unknown id is null");
        check(p.byId(9).name.equals("Smadrid Plaza"), "the last place");
        // the limits themselves are valid
        check(Places.parse(ln(1, "Pole", "AQ", "80", "180", "Antarctica/Troll", 799)).size() == 1, "latitude 80, longitude 180, mcc 799");
        check(Places.parse(ln(1, "Pole", "AQ", "-80", "-180", "Etc/GMT+12", 200)).size() == 1, "latitude -80, longitude -180, mcc 200, plus sign");
        check(Places.parse(ln(1, "A", "AA", "0", "0", "UTC", 214) + ln(3, "B", "AA", "1", "1", "UTC", 214)).byId(3) != null, "ids may have gaps");
        // B1: a place whose time zone the image does not know is left out, the others keep their ids
        Places zoned = Places.parse(ln(1, "A", "AA", "0", "0", "UTC", 214) + ln(2, "B", "AA", "1", "1", "Europe/Nowhere", 214)
                + ln(3, "C", "AA", "2", "2", "Europe/Paris", 214), java.util.Set.of("UTC", "Europe/Paris"));
        check(zoned.size() == 2 && zoned.byId(1) != null && zoned.byId(2) == null && zoned.byId(3) != null, "a place with an unknown zone is left out");
        check(Places.parse(ln(1, "A", "AA", "0", "0", "UTC", 214), java.util.Set.of()).size() == 0, "no known zone, no place");
        check(Places.parse(ln(1, "A", "AA", "0", "0", "Anywhere/Else", 214), null).size() == 1, "null zones keep every place");
        try {
            Places.parse(ln(1, "A", "AA", "0", "0", "bad zone!", 214), java.util.Set.of("bad zone!"));
            check(false, "a malformed zone is refused even when listed");
        } catch (IllegalArgumentException e) {
            check(true, "malformed zone refused");
        }

        // search: names that start with the query first, then by name, then by id; case does not matter
        List<Place> s = p.search("mad", 5);
        check(s.size() == 3 && s.get(0).id == 1 && s.get(1).id == 2 && s.get(2).id == 9, "search mad: " + s.size());
        check(p.search("MAD", 5).size() == 3, "search is case-insensitive");
        check(p.search("mad", 2).size() == 2 && p.search("mad", 2).get(1).id == 2, "search honours the limit");
        check(p.search("mad", 0).isEmpty() && p.search("mad", -1).isEmpty(), "limit 0 or less");
        check(p.search("", 5).isEmpty() && p.search(null, 5).isEmpty(), "an empty query finds nothing");
        check(p.search("zzz", 5).isEmpty(), "no match");
        check(p.search("a", 100).size() == 8, "contains: " + p.search("a", 100).size());
        List<Place> tie = Places.parse(ln(1, "Aa", "AA", "1", "1", "UTC", 214) + ln(2, "Aa", "AB", "2", "2", "UTC", 214)).search("aa", 5);
        check(tie.get(0).id == 1 && tie.get(1).id == 2, "equal names by id");

        // names order the results; the id only breaks a tie
        Places byName = Places.parse(ln(1, "Zeta", "AA", "1", "1", "UTC", 214) + ln(2, "Alpha", "AA", "1", "1", "UTC", 214)
                + ln(3, "Beta", "AA", "1", "1", "UTC", 214) + ln(4, "Gamma Alpha", "AA", "1", "1", "UTC", 214)
                + ln(5, "Epsilon", "AA", "1", "1", "UTC", 214) + ln(6, "Abel", "AA", "1", "1", "UTC", 214)
                + ln(7, "Aaron", "AA", "1", "1", "UTC", 214));
        List<Place> a = byName.search("a", 10);
        check(a.size() == 6 && a.get(0).name.equals("Aaron") && a.get(1).name.equals("Abel") && a.get(2).name.equals("Alpha")
                && a.get(3).name.equals("Beta") && a.get(4).name.equals("Gamma Alpha") && a.get(5).name.equals("Zeta"),
                "a: the names that start with it first, then by name");
        List<Place> e = byName.search("e", 10);
        check(e.size() == 4 && e.get(0).name.equals("Epsilon") && e.get(1).name.equals("Abel") && e.get(2).name.equals("Beta")
                && e.get(3).name.equals("Zeta"), "e: starts first, then by name and not by id");
        check(Places.mix(0) == 0xE220A8397B1DCDAFL && Places.mix(1) == 0x910A2DEC89025CC1L && Places.mix(0x0123456789ABCDEFL) == 0x157A3807A48FAA9DL
                && Places.mix(-1L) == 0xE4D971771B652C20L, "mix is splitmix64, the function of SensorModeTable::mix");

        // strictness
        String ok = ln(1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214);
        check(throwsIllegal(() -> Places.parse(ln("01", "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214))), "id with a leading zero");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", "0214"))), "mcc with a leading zero");
        check(throwsIllegal(() -> Places.parse(ln("١", "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214))), "id in another script");
        check(!throwsIllegal(() -> Places.parse(ok)), "the fixture line is valid");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid"))), "6 fields");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214, "x"))), "8 fields");
        check(throwsIllegal(() -> Places.parse(ok + ok)), "a repeated id");
        check(throwsIllegal(() -> Places.parse(ln(2, "A", "AA", "1", "1", "UTC", 214) + ln(1, "B", "AA", "1", "1", "UTC", 214))), "ids that descend");
        check(throwsIllegal(() -> Places.parse(ln(0, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214))), "id 0");
        check(throwsIllegal(() -> Places.parse(ln(-1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214))), "id -1");
        check(throwsIllegal(() -> Places.parse(ln("+1", "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214))), "id with a plus sign");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "80.5", "-3.7038", "Europe/Madrid", 214))), "latitude 80.5");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "-80.5", "-3.7038", "Europe/Madrid", 214))), "latitude -80.5");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "40.4168", "181", "Europe/Madrid", 214))), "longitude 181");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "40.4168", "-181", "Europe/Madrid", 214))), "longitude -181");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "NaN", "-3.7038", "Europe/Madrid", 214))), "latitude NaN");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "40.4168", "1e2", "Europe/Madrid", 214))), "longitude with an exponent");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "40.4168", "", "Europe/Madrid", 214))), "empty longitude");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "es", "40.4168", "-3.7038", "Europe/Madrid", 214))), "lower-case country");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ESP", "40.4168", "-3.7038", "Europe/Madrid", 214))), "three-letter country");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "E1", "40.4168", "-3.7038", "Europe/Madrid", 214))), "country with a digit");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Mad rid", 214))), "time zone with a space");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "40.4168", "-3.7038", "", 214))), "empty time zone");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 199))), "mcc 199");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 800))), "mcc 800");
        check(throwsIllegal(() -> Places.parse(ln(1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", "21x"))), "mcc not a number");
        check(throwsIllegal(() -> Places.parse(ln(1, "Mad\u0001rid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214))), "control character in a name");
        check(throwsIllegal(() -> Places.parse(ln(1, "Mad\u007frid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214))), "delete in a name");
        check(throwsIllegal(() -> Places.parse(ln(1, "", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214))), "empty name");
        check(throwsIllegal(() -> Places.parse(ln(1, "x".repeat(101), "ES", "40.4168", "-3.7038", "Europe/Madrid", 214))), "name of 101 characters");
        check(!throwsIllegal(() -> Places.parse(ln(1, "x".repeat(100), "ES", "40.4168", "-3.7038", "Europe/Madrid", 214))), "name of 100 characters");
        check(!throwsIllegal(() -> Places.parse(ln(1, "São Paulo", "BR", "-23.55", "-46.63", "America/Sao_Paulo", 724))), "a name with a letter beyond ASCII");
        // the coordinate is computed by one division and must equal Double.parseDouble for every accepted text
        java.util.Random rnd = new java.util.Random(1);
        boolean same = true;
        for (int n = 0; n < 5000 && same; n++) {
            int decimals = rnd.nextInt(8);
            StringBuilder lat = new StringBuilder(rnd.nextBoolean() ? "-" : "").append(rnd.nextInt(80));
            StringBuilder lon = new StringBuilder(rnd.nextBoolean() ? "-" : "").append(rnd.nextInt(180));
            for (int d = 0; d < decimals; d++) {
                lat.append(rnd.nextInt(10));
                lon.append(rnd.nextInt(10));
            }
            if (decimals > 0) {
                lat.insert(lat.length() - decimals, '.');
                lon.insert(lon.length() - decimals, '.');
            }
            Place q = Places.parse(ln(1, "A", "AA", lat, lon, "UTC", 214)).byId(1);
            same = q.lat == Double.parseDouble(lat.toString()) && q.lon == Double.parseDouble(lon.toString())
                    && Double.doubleToRawLongBits(q.lat) == Double.doubleToRawLongBits(Double.parseDouble(lat.toString()));
        }
        check(same, "the coordinates equal Double.parseDouble");
        // the grammar edges of every field, held by a character loop and not by a regex (the parse must stay fast on the phone)
        check(!throwsIllegal(() -> Places.parse(ln("999999999", "A", "AA", "1", "1", "UTC", 214))), "id of 9 digits");
        check(throwsIllegal(() -> Places.parse(ln("1000000000", "A", "AA", "1", "1", "UTC", 214))), "id of 10 digits");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "1", "UTC", 214, "x", "y", "z"))), "10 fields");
        check(throwsIllegal(() -> Places.parse(ln("", "A", "AA", "1", "1", "UTC", 214))), "empty id");
        check(throwsIllegal(() -> Places.parse(ln("1 ", "A", "AA", "1", "1", "UTC", 214))), "id with a space");
        check(!throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "40.1234567", "-3.1234567", "UTC", 214))), "7 decimals");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "40.12345678", "1", "UTC", 214))), "8 decimals in the latitude");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "3.12345678", "UTC", 214))), "8 decimals in the longitude");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "40.", "1", "UTC", 214))), "latitude with a dot and no decimals");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", ".5", "1", "UTC", 214))), "latitude without an integer part");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "-", "1", "UTC", 214))), "latitude of only a sign");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "+5", "1", "UTC", 214))), "latitude with a plus sign");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "100", "1", "UTC", 214))), "latitude of 3 integer digits");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "1000", "UTC", 214))), "longitude of 4 integer digits");
        // within range, so only the grammar can refuse them
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "012", "1", "UTC", 214))), "latitude 012");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "0100", "UTC", 214))), "longitude 0100");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1x", "1", "UTC", 214))), "latitude 1x");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "5e", "UTC", 214))), "longitude 5e");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "1.2.3", "UTC", 214))), "longitude with two dots");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "٤٠", "1", "UTC", 214))), "latitude in another script");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "--1", "UTC", 214))), "longitude with two signs");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "180.0000001", "UTC", 214))), "longitude just beyond 180");
        check(!throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "-0", "-0.0", "UTC", 214))), "negative zero");
        check(!throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "1", "Z".repeat(64), 214))), "zone of 64 characters");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "1", "Z".repeat(65), 214))), "zone of 65 characters");
        check(!throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "1", "Etc/GMT-1_a+b", 214))), "zone with _ + - and /");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "1", "Europe/Zürich", 214))), "zone with a letter beyond ASCII");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "1", "Europe\\Paris", 214))), "zone with a backslash");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "ÉS", "1", "1", "UTC", 214))), "country with a letter beyond ASCII");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "ＡA", "1", "1", "UTC", 214))), "country with a full-width letter");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "A", "1", "1", "UTC", 214))), "country of one letter");
        check(throwsIllegal(() -> Places.parse(ln(1, "A", "AA", "1", "1", "UTC", ""))), "empty mcc");
        check(throwsIllegal(() -> Places.parse(ok.substring(0, ok.length() - 1))), "no final newline");
        check(throwsIllegal(() -> Places.parse("")), "an empty file");
        check(throwsIllegal(() -> Places.parse(ok.replace("\n", "\r\n"))), "CRLF");
        check(throwsIllegal(() -> Places.parse(ok + "\n")), "an empty line");
        check(throwsIllegal(() -> Places.parse(null)), "null");
        StringBuilder many = new StringBuilder();
        for (int i = 1; i <= 100000; i++) {
            many.append(i).append("\tA\tAA\t1\t1\tUTC\t214\n");
        }
        check(Places.parse(many.toString()).size() == 100000, "100000 lines");
        many.append(100001).append("\tA\tAA\t1\t1\tUTC\t214\n");
        check(throwsIllegal(() -> Places.parse(many.toString())), "100001 lines");
    }

    private static void automatic() {
        Places p = Places.parse(FIXTURE);
        // from Amsterdam: every Spanish place is at least 150 km away
        Set<Integer> seen = new HashSet<>();
        for (long seed = 1; seed <= 50; seed++) {
            int id = p.automaticFor("ES", 52.37, 4.90, seed);
            check(id == 1 || id == 2 || id == 3 || id == 9, "a place of ES: " + id);
            check(id == p.automaticFor("ES", 52.37, 4.90, seed), "the same arguments give the same place");
            check(Geo.distanceM(52.37, 4.90, p.byId(id).lat, p.byId(id).lon) >= 150000, "far enough");
            seen.add(id);
        }
        check(seen.size() > 1, "the seed changes the choice: " + seen);
        // 150 km is the limit and not any larger distance: from Madrid, Valencia (300 km), Seville (390 km) and Barcelona (505 km)
        // are all far enough, Madridejos (106 km) is not, and the three far places are all chosen for some seed
        Places spain = Places.parse(ln(1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214)
                + ln(2, "Madridejos", "ES", "39.4667", "-3.5333", "Europe/Madrid", 214)
                + ln(3, "Valencia", "ES", "39.4699", "-0.3763", "Europe/Madrid", 214)
                + ln(4, "Sevilla", "ES", "37.3891", "-5.9845", "Europe/Madrid", 214)
                + ln(5, "Barcelona", "ES", "41.3851", "2.1734", "Europe/Madrid", 214));
        Set<Integer> far = new HashSet<>();
        for (long seed = 1; seed <= 200; seed++) {
            far.add(spain.automaticFor("ES", 40.4168, -3.7038, seed));
        }
        check(far.equals(new HashSet<>(java.util.Arrays.asList(3, 4, 5))), "the places 150 km or more away: " + far);
        // from Madrid: Madrid, Madridejos and the place at 40.0/-4.0 are within 150 km, Barcelona is not
        for (long seed = 1; seed <= 20; seed++) {
            check(p.automaticFor("ES", 40.42, -3.70, seed) == 3, "only Barcelona is far enough from Madrid");
        }
        check(p.automaticFor("NL", 40.42, -3.70, 7) != 0 && p.byId(p.automaticFor("NL", 40.42, -3.70, 7)).country.equals("NL"), "a place of NL");
        // no place far enough: the farthest of the country
        Places two = Places.parse(ln(1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214)
                + ln(2, "Madridejos", "ES", "39.4667", "-3.5333", "Europe/Madrid", 214));
        check(two.automaticFor("ES", 40.4168, -3.7038, 1) == 2, "the farthest when none is far enough");
        check(two.automaticFor("ES", 39.4667, -3.5333, 1) == 1, "the farthest, the other way");
        // no place of the country at all
        check(p.automaticFor("FR", 0, 0, 1) == 0, "no place of FR");
        check(p.automaticFor(null, 0, 0, 1) == 0 && p.automaticFor("es", 0, 0, 1) == 0 && p.automaticFor("", 0, 0, 1) == 0, "an invalid country");
        // a fix that is not finite or out of range gives no distance: the choice must still be a place of the country
        check(p.byId(p.automaticFor("ES", Double.NaN, 0, 1)).country.equals("ES"), "a NaN position still gives a place");

        // a place with cells is preferred: from Madrid the far places are Valencia (3), Sevilla (4) and Barcelona (5)
        for (long seed = 1; seed <= 50; seed++) {
            check(spain.preferring(new HashSet<>(java.util.Arrays.asList(5))).automaticFor("ES", 40.4168, -3.7038, seed) == 5,
                    "the only far place with cells");
        }
        Set<Integer> pair = new HashSet<>();
        for (long seed = 1; seed <= 200; seed++) {
            pair.add(spain.preferring(new HashSet<>(java.util.Arrays.asList(1, 3, 4))).automaticFor("ES", 40.4168, -3.7038, seed));
        }
        check(pair.equals(new HashSet<>(java.util.Arrays.asList(3, 4))), "the far places with cells, not Madrid itself: " + pair);
        // no far place has cells: the farthest place with cells, however near
        for (long seed = 1; seed <= 20; seed++) {
            check(spain.preferring(new HashSet<>(java.util.Arrays.asList(1, 2))).automaticFor("ES", 40.4168, -3.7038, seed) == 2,
                    "the farthest place with cells when none is far enough");
        }
        // no place of the country has cells, or the ids are those of no place: as without a preference
        Set<Integer> same = new HashSet<>();
        for (long seed = 1; seed <= 200; seed++) {
            same.add(spain.preferring(new HashSet<>(java.util.Arrays.asList(99, 100))).automaticFor("ES", 40.4168, -3.7038, seed));
        }
        check(same.equals(new HashSet<>(java.util.Arrays.asList(3, 4, 5))), "a preference without a place of the country changes nothing: " + same);
        check(spain.preferring(java.util.Collections.<Integer>emptySet()).automaticFor("ES", 40.4168, -3.7038, 1)
                == spain.automaticFor("ES", 40.4168, -3.7038, 1), "an empty preference changes nothing");
        // a position that is not finite counts every place as far; the preference still holds
        check(spain.preferring(new HashSet<>(java.util.Arrays.asList(4))).automaticFor("ES", Double.NaN, 0, 1) == 4, "NaN position, one place with cells");
        // another country is not touched by the places with cells of this one
        Places mixed = Places.parse(ln(1, "Madrid", "ES", "40.4168", "-3.7038", "Europe/Madrid", 214)
                + ln(2, "Valencia", "ES", "39.4699", "-0.3763", "Europe/Madrid", 214)
                + ln(3, "Paris", "FR", "48.8566", "2.3522", "Europe/Paris", 208));
        check(mixed.preferring(new HashSet<>(java.util.Arrays.asList(3))).automaticFor("ES", 52.37, 4.90, 1) != 3, "no place of another country");
        check(mixed.preferring(new HashSet<>(java.util.Arrays.asList(3))).automaticFor("FR", 52.37, 4.90, 1) == 3, "the place of its own country");
        check(spain.preferring(new HashSet<>(java.util.Arrays.asList(5))).byId(2).name.equals("Madridejos")
                && spain.preferring(new HashSet<>(java.util.Arrays.asList(5))).size() == 5, "the places themselves do not change");
        Set<Integer> source = new HashSet<>(java.util.Arrays.asList(5));
        Places pref = spain.preferring(source);
        source.clear();
        source.add(3);
        check(pref.automaticFor("ES", 40.4168, -3.7038, 1) == 5, "the preference is a copy");

        // M5: small country (~180 km across): 75 km floor keeps nearby cities out while spreading across >= 75 km cities
        Places nl = Places.parse(ln(1, "Utrecht", "NL", "52.0907", "5.1214", "Europe/Amsterdam", 204)
                + ln(2, "Amersfoort", "NL", "52.1561", "5.3878", "Europe/Amsterdam", 204)    // ~20 km
                + ln(3, "Rotterdam", "NL", "51.9244", "4.4777", "Europe/Amsterdam", 204)     // ~48 km
                + ln(4, "Eindhoven", "NL", "51.4416", "5.4697", "Europe/Amsterdam", 204)     // ~76 km
                + ln(5, "Maastricht", "NL", "50.8514", "5.6910", "Europe/Amsterdam", 204)    // ~143 km
                + ln(6, "Groningen", "NL", "53.2194", "6.5665", "Europe/Amsterdam", 204));   // ~158 km
        Set<Integer> nlPicked = new HashSet<>();
        for (long seed = 1; seed <= 200; seed++) {
            int id = nl.automaticFor("NL", 52.0907, 5.1214, seed);
            check(Geo.distanceM(52.0907, 5.1214, nl.byId(id).lat, nl.byId(id).lon) >= 75000.0,
                    "M5 small-country 75 km floor respected: " + id);
            nlPicked.add(id);
        }
        check(nlPicked.equals(new HashSet<>(java.util.Arrays.asList(4, 5, 6))), "M5 small country spreads across >=75 km cities: " + nlPicked);

        // M5: in a large country the radius stops at 150 km, and a position that is not finite counts every place
        Places wide = Places.parse(ln(1, "Home", "ES", "40.1000", "0.0000", "Europe/Madrid", 214)   // ~11 km
                + ln(2, "Mid", "ES", "41.5000", "0.0000", "Europe/Madrid", 214)                      // ~167 km
                + ln(3, "Far", "ES", "49.0000", "0.0000", "Europe/Madrid", 214));                    // ~1000 km
        Set<Integer> capped = new HashSet<>();
        Set<Integer> unknown = new HashSet<>();
        for (long seed = 1; seed <= 100; seed++) {
            capped.add(wide.automaticFor("ES", 40.0, 0.0, seed));
            unknown.add(wide.automaticFor("ES", Double.NaN, 0.0, seed));
        }
        check(capped.equals(new HashSet<>(java.util.Arrays.asList(2, 3))), "M5 radius capped at 150 km: " + capped);
        check(unknown.equals(new HashSet<>(java.util.Arrays.asList(1, 2, 3))), "M5 an unknown position takes every place: " + unknown);
        check(throwsIllegal(() -> CellSubset.parse("1\t214\t0001\t1\t1\n")), "an mnc of four digits refused");

        // M5: single >= 75 km city is never diluted by closer cities
        Places sparse = Places.parse(ln(1, "Center", "NL", "52.0000", "5.0000", "Europe/Amsterdam", 204)
                + ln(2, "NearA", "NL", "52.1000", "5.0000", "Europe/Amsterdam", 204)         // ~11 km
                + ln(3, "NearB", "NL", "52.2000", "5.0000", "Europe/Amsterdam", 204)         // ~22 km
                + ln(4, "Far", "NL", "52.7500", "5.0000", "Europe/Amsterdam", 204));         // ~83 km
        for (long seed = 1; seed <= 50; seed++) {
            check(sparse.automaticFor("NL", 52.0, 5.0, seed) == 4, "M5 never dilutes a >= 75 km candidate");
        }

        // M5: tiny country (< 75 km across): fallback picks only from the farthest places (>= 80% maxD), never a 10 km neighbour
        Places lu = Places.parse(ln(1, "LuxCity", "LU", "49.6116", "6.1319", "Europe/Luxembourg", 270)
                + ln(2, "Close", "LU", "49.7016", "6.1319", "Europe/Luxembourg", 270)        // ~10 km
                + ln(3, "Mid", "LU", "49.8500", "6.1319", "Europe/Luxembourg", 270)          // ~26 km
                + ln(4, "NorthA", "LU", "50.0300", "6.0200", "Europe/Luxembourg", 270)       // ~47 km
                + ln(5, "NorthB", "LU", "50.0800", "6.0100", "Europe/Luxembourg", 270));     // ~53 km
        Set<Integer> luPicked = new HashSet<>();
        for (long seed = 1; seed <= 200; seed++) {
            int id = lu.automaticFor("LU", 49.6116, 6.1319, seed);
            luPicked.add(id);
        }
        check(luPicked.equals(new HashSet<>(java.util.Arrays.asList(4, 5))), "M5 tiny-country fallback picks farthest only: " + luPicked);
    }

    private static String cellLines(int place, int count) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < count; i++) {
            b.append(ln(place, 214, 1 + (i % 3), 100 + i, 1000 + i));
        }
        return b.toString();
    }

    private static void cells() {
        CellSubset c = CellSubset.parse(cellLines(1, 9) + ln(4, 204, 4, 200, 4294967295L) + ln(7, 310, 260, 65535, 0));
        List<CellSubset.Cell> one = c.cellsFor(1);
        check(one.size() == 8, "at most 8 cells: " + one.size());
        for (int i = 0; i < 8; i++) {
            check(one.get(i).cid == 1000 + i && one.get(i).tac == 100 + i && one.get(i).mcc == 214 && one.get(i).mnc == 1 + (i % 3), "file order " + i);
        }
        check(c.cellsFor(4).size() == 1 && c.cellsFor(4).get(0).cid == 4294967295L && c.cellsFor(4).get(0).mnc == 4, "the largest cid");
        check(c.cellsFor(7).get(0).tac == 65535 && c.cellsFor(7).get(0).mnc == 260 && c.cellsFor(7).get(0).cid == 0, "the largest tac, cid 0");
        check(c.cellsFor(2).isEmpty() && c.cellsFor(0).isEmpty() && c.cellsFor(-3).isEmpty(), "an unknown place has no cells");
        check(c.placeIds().equals(new HashSet<>(java.util.Arrays.asList(1, 4, 7))), "the places that have cells");
        check(CellSubset.parse(ln(9, 214, 1, 1, 1)).placeIds().size() == 1, "one place with cells");
        CellSubset ops = CellSubset.parse(ln(1, 214, 7, 1, 1) + ln(1, 310, 260, 1, 2) + ln(2, 262, 99, 1, 3) + ln(3, 505, 100, 1, 4) + ln(4, 214, 0, 1, 5));
        check(ops.operatorFor(1).equals("21407"), "the operator is mcc and a two-digit mnc of the FIRST cell");
        check(ops.operatorFor(2).equals("26299"), "mnc 99 has two digits");
        check(ops.operatorFor(3).equals("505100"), "mnc 100 has three digits");
        check(ops.operatorFor(4).equals("21400"), "mnc 0 is padded to two digits");
        check(ops.operatorFor(9).isEmpty() && ops.operatorFor(0).isEmpty(), "no cell, no operator");
        // M4: 3-digit MNC MCCs (e.g. US 310, CA 302) preserve 3-digit width even for unpadded or leading-zero rows
        CellSubset m4 = CellSubset.parse(
                ln(10, 310, "010", 1, 1) + ln(11, 310, 20, 1, 2) + ln(12, 310, 0, 1, 3) + ln(13, 302, 1, 1, 4)
                        + ln(14, 204, 4, 1, 5));
        check(m4.operatorFor(10).equals("310010"), "M4 US 010 keeps 3 digits: " + m4.operatorFor(10));
        check(m4.operatorFor(11).equals("310020"), "M4 US 20 pads to 020: " + m4.operatorFor(11));
        check(m4.operatorFor(12).equals("310000"), "M4 US 0 pads to 000: " + m4.operatorFor(12));
        check(m4.operatorFor(13).equals("302001"), "M4 CA 1 pads to 001: " + m4.operatorFor(13));
        check(m4.operatorFor(14).equals("20404"), "M4 NL 4 stays 2 digits: " + m4.operatorFor(14));
        check(m4.cellsFor(11).get(0).mncStr.equals("020"), "M4 Cell.mncStr carries padded 3-digit width");
        java.util.Locale saved = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG-u-nu-arab"));
            check(ops.operatorFor(4).equals("21400") && ops.operatorFor(1).equals("21407"), "the digits do not follow the locale");
        } finally {
            java.util.Locale.setDefault(saved);
        }
        check(CellSubset.parse(cellLines(5, 64)).cellsFor(5).size() == 8, "64 lines of one place");
        check(throwsIllegal(() -> CellSubset.parse(cellLines(5, 65))), "65 lines of one place");
        check(CellSubset.parse(cellLines(5, 64) + cellLines(6, 64)).cellsFor(6).size() == 8, "the limit is per place");
        check(CellSubset.parse(cellLines(1, 3) + cellLines(2, 3) + cellLines(1, 3)).cellsFor(1).size() == 6, "lines of one place need not be adjacent");
        String ok = ln(1, 214, 1, 100, 5);
        check(!throwsIllegal(() -> CellSubset.parse(ok)), "a valid line");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100))), "4 fields");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, 5, 6))), "6 fields");
        check(throwsIllegal(() -> CellSubset.parse(ln("01", 214, 1, 100, 5))), "place with a leading zero");
        check(throwsIllegal(() -> CellSubset.parse(ln(0, 214, 1, 100, 5))), "place 0");
        check(throwsIllegal(() -> CellSubset.parse(ln(-1, 214, 1, 100, 5))), "place -1");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 199, 1, 100, 5))), "mcc 199");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 800, 1, 100, 5))), "mcc 800");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, -1, 100, 5))), "mnc -1");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1000, 100, 5))), "mnc 1000");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 65536, 5))), "tac 65536");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, -1, 5))), "tac -1");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, 4294967296L))), "cid 2^32");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, -1))), "cid -1");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, "+5"))), "cid with a plus sign");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, "0x5"))), "cid in hex");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, "٥"))), "cid in another script");
        // the grammar edges of every field, held by a character loop and not by a regex (the parse must stay fast on the phone)
        check(!throwsIllegal(() -> CellSubset.parse(ln(1, 200, 0, 0, 0))), "the lowest valid values");
        check(!throwsIllegal(() -> CellSubset.parse(ln(2147483647, 799, 999, 65535, 4294967295L))), "the highest valid values");
        check(throwsIllegal(() -> CellSubset.parse(ln(2147483648L, 214, 1, 100, 5))), "place beyond int");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, "10000000000"))), "cid of 11 digits");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, "99999999999999999999"))), "cid beyond a long");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, "0000000005"))), "cid of 10 digits with leading zeros");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, "00"))), "cid 00");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, 5, 1, 214, 1, 100, 5))), "two lines joined by a tab");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, "18446744073709551616"))), "cid of 2^64 would wrap to 0");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, 100, ""))), "empty cid");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, "", 1, 100, 5))), "empty mcc");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, " 1", 100, 5))), "mnc with a space");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, "1_0", 5))), "tac with an underscore");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, 1, "1.0", 5))), "tac with a dot");
        check(throwsIllegal(() -> CellSubset.parse(ln(1, 214, "١", 100, 5))), "mnc in another script");
        check(throwsIllegal(() -> CellSubset.parse(ok + "\n")), "an empty line");
        check(throwsIllegal(() -> CellSubset.parse(ok.substring(0, ok.length() - 1))), "no final newline");
        check(throwsIllegal(() -> CellSubset.parse(ok.replace("\n", "\r\n"))), "CRLF");
        check(throwsIllegal(() -> CellSubset.parse("")), "an empty file");
        check(throwsIllegal(() -> CellSubset.parse(null)), "null");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 1000000; i++) {
            many.append(i / 64 + 1).append("\t214\t1\t1\t").append(i % 64).append('\n');
        }
        check(CellSubset.parse(many.toString()).cellsFor(1).size() == 8, "a million lines");
        many.append("20000\t214\t1\t1\t1\n");
        check(throwsIllegal(() -> CellSubset.parse(many.toString())), "more than a million lines");
    }

    private static Map<Integer, Integer> map(int... pairs) {
        Map<Integer, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            m.put(pairs[i], pairs[i + 1]);
        }
        return m;
    }

    private static void personaFile() {
        String text = PersonaFile.format(5, map(10200, 3, 10100, 7));
        check(text.equals("v 1\np 10100 7\np 10200 3\n"), "the format: " + text.replace("\n", "|"));
        PersonaFile f = PersonaFile.parse(text);
        check(f.placeOf(10100) == 7 && f.placeOf(10200) == 3, "the places of two apps");
        check(f.placeOf(110100) == 0, "user 0 line does not match another user");
        check(f.placeOf(20100) == 7, "the SDK sandbox of an app in the same user");
        check(f.placeOf(120100) == 0, "user 0 line does not match sandbox in another user");
        PersonaFile multiUser = PersonaFile.parse(PersonaFile.format(5, map(10100, 7, 1110100, 9)));
        check(multiUser.placeOf(10100) == 7 && multiUser.placeOf(20100) == 7, "user 0 and its sandbox");
        check(multiUser.placeOf(1110100) == 9 && multiUser.placeOf(1120100) == 9, "slot 11 and its sandbox");
        check(multiUser.placeOf(110100) == 0 && multiUser.placeOf(101000) == 0, "other user and system uid have no place");
        check(f.placeOf(10300) == 0 && f.placeOf(1000) == 0 && f.placeOf(90001) == 0 && f.placeOf(-1) == 0 && f.placeOf(0) == 0, "no place");
        check(f.placeOf(19999) == 0 && f.placeOf(29999) == 0, "the last app id without a line");
        check(PersonaFile.format(0L, map()).equals("v 1\n"), "header only for empty map");
        check(PersonaFile.parse(PersonaFile.format(0, map(10000, 1, 19999, 2147483647))).placeOf(19999) == 2147483647, "the limits of an app id and a place");
        check(PersonaFile.parse(PersonaFile.format(1, map(10000, 1))).placeOf(20000) == 1, "the first sandbox answers to the first app");
        check(PersonaFile.parse(PersonaFile.format(1, map(19999, 1))).placeOf(29999) == 1, "the last sandbox answers to the last app");

        // an app with a persona but no place: a line n
        String withNone = PersonaFile.format(5, map(10100, 7), new java.util.LinkedHashSet<>(java.util.List.of(10300, 10200)));
        check(withNone.equals("v 1\np 10100 7\nn 10200\nn 10300\n"), "the format with n lines: " + withNone.replace("\n", "|"));
        PersonaFile n = PersonaFile.parse(withNone);
        check(n.hasPersona(10100) && n.hasPersona(10200) && n.hasPersona(10300), "a place and an n line both give a persona");
        check(n.placeOf(10200) == 0 && n.placeOf(10300) == 0 && n.placeOf(10100) == 7, "an n line gives no place");
        check(!n.hasPersona(110200) && n.hasPersona(20200) && !n.hasPersona(120200), "user 0 n line matches its sandbox only, not another user");
        PersonaFile nMulti = PersonaFile.parse(PersonaFile.format(5, map(), new java.util.TreeSet<>(java.util.List.of(10200, 1110200))));
        check(nMulti.hasPersona(1110200) && nMulti.hasPersona(1120200) && !nMulti.hasPersona(110200), "slot 11 n line and its sandbox");
        check(throwsIllegal(() -> PersonaFile.parse("v 1\np 101000 7\n")), "system uid in user 1 refused");
        check(throwsIllegal(() -> PersonaFile.parse("v 1\ns 0000000000000005\np 10100 7\n")), "a salt line refused (audit L1)");
        check(throwsIllegal(() -> PersonaFile.parse("v 1\np 1120100 7\n")), "sandbox uid in user 11 refused");
        check(throwsIllegal(() -> PersonaFile.parse("v 1\nn 101000\n")), "n system uid in user 1 refused");
        check(throwsIllegal(() -> PersonaFile.parse("v 1\np 109999 7\n")), "appId 9999 in user 1 refused");
        check(throwsIllegal(() -> PersonaFile.parse("v 1\np 2147483648 7\n")), "uid beyond int refused");
        check(throwsIllegal(() -> PersonaFile.parse("v 1\np 2147510100 7\n")), "uid beyond int with valid mod refused");
        check(!n.hasPersona(10400) && !n.hasPersona(1000) && !n.hasPersona(-1) && !n.hasPersona(0) && !n.hasPersona(19999), "no line, no persona");
        check(!f.hasPersona(10300) && f.hasPersona(10100), "a file without n lines: a place is a persona, nothing else is");
        check(PersonaFile.format(5, map(10100, 7)).equals(PersonaFile.format(5, map(10100, 7), new java.util.TreeSet<>())), "no n lines by default");
        check(PersonaFile.parse(PersonaFile.format(0, map(), new java.util.TreeSet<>(java.util.List.of(10000, 19999)))).hasPersona(29999), "the limits of an app id");
        check(throwsIllegal(() -> PersonaFile.format(1, map(10100, 7), new java.util.TreeSet<>(java.util.List.of(10100)))), "format: an app id with a place and an n line");
        check(throwsIllegal(() -> PersonaFile.format(1, map(), new java.util.TreeSet<>(java.util.List.of(9999)))), "format: n app id 9999");
        check(throwsIllegal(() -> PersonaFile.format(1, map(), new java.util.TreeSet<>(java.util.List.of(20000)))), "format: n app id 20000");
        check(throwsIllegal(() -> PersonaFile.format(1, map(), null)), "format: null set");
        java.util.Set<Integer> many = new java.util.TreeSet<>();
        for (int i = 0; i < 8191; i++) {
            many.add(10000 + i);
        }
        check(!throwsIllegal(() -> PersonaFile.format(1, map(), many)), "format: as many n lines as fit");
        many.add(18191);
        check(throwsIllegal(() -> PersonaFile.format(1, map(), many)), "format: one n line too many");
        check(throwsIllegal(() -> PersonaFile.format(1, map(10000, 1), new java.util.TreeSet<>(java.util.List.of(10001)))) == false
                && PersonaFile.format(1, map(10000, 1), new java.util.TreeSet<>(java.util.List.of(10001))).split("\n").length == 3, "format: one of each");
        String sn = "v 1\n";
        check(!throwsIllegal(() -> PersonaFile.parse(sn + "n 10100\n")), "an n line alone");
        check(!throwsIllegal(() -> PersonaFile.parse(sn + "n 10100\np 10200 7\n")), "an n line before a place line is read");
        check(throwsIllegal(() -> PersonaFile.parse(sn + "n 10100\nn 10100\n")), "an n app id repeated");
        check(throwsIllegal(() -> PersonaFile.parse(sn + "p 10100 7\nn 10100\n")), "a place line and then an n line for one app id");
        check(throwsIllegal(() -> PersonaFile.parse(sn + "n 10100\np 10100 7\n")), "an n line and then a place line for one app id");
        check(throwsIllegal(() -> PersonaFile.parse(sn + "n 9999\n")), "n app id 9999");
        check(throwsIllegal(() -> PersonaFile.parse(sn + "n 20000\n")), "n app id 20000");
        check(throwsIllegal(() -> PersonaFile.parse(sn + "n 10100 7\n")), "an n line with a place");
        check(throwsIllegal(() -> PersonaFile.parse(sn + "n x\n")), "an n line without a number");
        check(throwsIllegal(() -> PersonaFile.parse(sn + "n 010100\n")), "an n line with a leading zero");
        check(throwsIllegal(() -> PersonaFile.parse(sn + "n -10100\n")), "a negative n app id");
        check(throwsIllegal(() -> PersonaFile.parse(sn + "n 10100")), "an n line without its newline");
        check(throwsIllegal(() -> PersonaFile.parse(sn + "N 10100\n")), "an upper case n");
        check(throwsIllegal(() -> PersonaFile.parse(sn + "q 10100\n")), "another line type");

        check(throwsIllegal(() -> PersonaFile.format(1, map(9999, 1))), "format: app id 9999");
        check(throwsIllegal(() -> PersonaFile.format(1, map(20000, 1))), "format: app id 20000");
        check(throwsIllegal(() -> PersonaFile.format(1, map(10100, 0))), "format: place 0");
        check(throwsIllegal(() -> PersonaFile.format(1, map(10100, -1))), "format: place -1");
        check(throwsIllegal(() -> PersonaFile.format(1, null)), "format: null");

        String s = "v 1\n";
        check(!throwsIllegal(() -> PersonaFile.parse(s)), "a file with only the header");
        check(throwsIllegal(() -> PersonaFile.parse("s 0000000000000005\n")), "old salt header rejected (L1)");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p 10100 7\np 10100 8\n")), "a repeated app id");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p 9999 7\n")), "app id 9999");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p 20000 7\n")), "app id 20000");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p 10100 0\n")), "place 0");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p 10100 -3\n")), "a negative place");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p 10100 2147483648\n")), "a place beyond int");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p 10100 +3\n")), "a place with a plus sign");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p 10100 ٣\n")), "a place in another script");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p 010100 3\n")), "an app id with a leading zero");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p 10100 03\n")), "a place with a leading zero");
        check(throwsIllegal(() -> PersonaFile.parse(s + "x 10100 3\n")), "another line type");
        check(throwsIllegal(() -> PersonaFile.parse(s + "v 1\n")), "a second header line");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p 10100\n")), "a line with too few fields");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p 10100 3 4\n")), "a line with too many fields");
        check(throwsIllegal(() -> PersonaFile.parse(s + "p  10100 3\n")), "two spaces");
        check(throwsIllegal(() -> PersonaFile.parse("p 10100 3\n" + s)), "the header is not first");
        check(throwsIllegal(() -> PersonaFile.parse("p 10100 3\n")), "no header");
        check(throwsIllegal(() -> PersonaFile.parse("")), "an empty file");
        check(throwsIllegal(() -> PersonaFile.parse("v 2\n")), "unknown version");
        check(throwsIllegal(() -> PersonaFile.parse(s.substring(0, s.length() - 1))), "no final newline");
        check(throwsIllegal(() -> PersonaFile.parse(s.replace("\n", "\r\n"))), "CRLF");
        check(throwsIllegal(() -> PersonaFile.parse(s + "\n")), "an empty line");
        check(throwsIllegal(() -> PersonaFile.parse(null)), "null");
        StringBuilder b = new StringBuilder(s);
        for (int i = 0; i < 8191; i++) {
            b.append("p ").append(10000 + i).append(" 1\n");
        }
        check(PersonaFile.parse(b.toString()).placeOf(10000 + 8190) == 1, "8192 lines");
        b.append("p 18191 1\n");
        check(throwsIllegal(() -> PersonaFile.parse(b.toString())), "8193 lines");
        Map<Integer, Integer> big = new LinkedHashMap<>();
        for (int i = 0; i < 8192; i++) {
            big.put(10000 + i, 1);
        }
        check(throwsIllegal(() -> PersonaFile.format(1, big)), "format: more entries than the reader accepts");
    }
}
