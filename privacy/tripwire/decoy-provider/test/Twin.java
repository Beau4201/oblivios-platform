package org.oblivios.tripwire.decoy;

import android.content.ContentProvider;
import android.content.UriMatcher;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** The same questions to a real provider twice, answered from its real rows and as to a served app, and what differs (ADR-524). */
public final class Twin {
    /** One answer, as an app gets it: the columns, and the rows in the words of their columns. */
    public record Answer(String fails, List<String> columns, List<Map<String, String>> rows, String extras) {}

    private final ContentProvider mProvider;
    /** Columns that differ by the moment of writing; both have to have a value. */
    private final Set<String> mTimes;
    public final TreeMap<String, String> different = new TreeMap<>();
    private int mAsked;
    private int mRows;

    public Twin(ContentProvider provider, Set<String> times) {
        mProvider = provider;
        mTimes = times;
    }

    public Answer ask(boolean served, String uri, String[] projection, String selection, String[] args, String order) throws Exception {
        return ServedApp.as(mProvider, served, () -> {
            try (Cursor c = new ServedApp.Door(mProvider).query(Uri.parse(uri), projection, selection, args, order)) {
                if (c == null) return new Answer("no cursor", List.of(), List.of(), "");
                List<Map<String, String>> rows = new ArrayList<>();
                while (c.moveToNext()) {
                    Map<String, String> row = new LinkedHashMap<>();
                    for (int i = 0; i < c.getColumnCount(); i++) {
                        String type = switch (c.getType(i)) {
                            case Cursor.FIELD_TYPE_NULL -> "";
                            case Cursor.FIELD_TYPE_INTEGER -> "int ";
                            case Cursor.FIELD_TYPE_STRING -> "text ";
                            case Cursor.FIELD_TYPE_BLOB -> "blob ";
                            default -> "other ";
                        };
                        row.put(c.getColumnName(i), type.isEmpty() ? "null" : mTimes.contains(c.getColumnName(i)) ? type + "time"
                                : type + (type.equals("blob ") ? Arrays.toString(c.getBlob(i)) : String.valueOf(c.getString(i)).replaceAll("^vcards_[0-9_]+", "vcards_now")));
                    }
                    rows.add(row);
                }
                Bundle extras = c.getExtras();
                StringBuilder all = new StringBuilder();
                for (String key : new TreeSet<>(extras.keySet())) {
                    Object value = extras.get(key);
                    all.append(key).append('=').append(value instanceof Object[] a ? Arrays.toString(a) : value instanceof int[] n ? Arrays.toString(n) : value).append(' ');
                }
                return new Answer(null, List.of(c.getColumnNames()), rows, all.toString());
            } catch (RuntimeException e) {
                // the runtime of this host names the variable too, that of the phone does not
                String message = String.valueOf(e.getMessage()).replaceAll("because \".*\" is null", "on null");
                return new Answer("throws " + e.getClass().getSimpleName() + " " + message, List.of(), List.of(), "");
            }
        });
    }

    public void differ(String what, Object real, Object decoy) {
        if (!Objects.equals(real, decoy)) different.putIfAbsent(what, ("real " + real + " | decoy " + decoy).replace("\n", ""));
    }

    /** The same question to both. */
    public void compare(String uri, String[] projection, String selection, String[] args, String order) throws Exception {
        String label = uri + (projection == null ? "" : " " + projection.length + (projection.length == 0 ? "" : projection[0])) + (selection == null ? "" : " where " + selection)
                + (order == null ? "" : " by " + order);
        int told = ServedApp.sTold;
        Answer real = ask(false, uri, projection, selection, args, order);
        Answer decoy = ask(true, uri, projection, selection, args, order);
        if (ServedApp.sTold != told + 1) throw new AssertionError("the decoy answered " + (ServedApp.sTold - told) + " times: " + label);
        mAsked++;
        mRows += real.rows.size();
        differ(label + " fails", real.fails, decoy.fails);
        differ(label + " columns", new TreeSet<>(real.columns), new TreeSet<>(decoy.columns));
        differ(label + " column order", real.columns, decoy.columns);
        differ(label + " extras", real.extras, decoy.extras);
        differ(label + " rows", real.rows.size(), decoy.rows.size());
        for (int i = 0; i < Math.min(real.rows.size(), decoy.rows.size()); i++) {
            for (String column : real.rows.get(i).keySet()) {
                if (decoy.rows.get(i).containsKey(column)) {
                    differ(label + " ." + column, real.rows.get(i).get(column), decoy.rows.get(i).get(column));
                }
            }
        }
    }

    /** The end of a test: it fails on a difference, and on fewer questions than it was written with. */
    public void compared(int questions) {
        System.out.println("PROBE " + mAsked + " questions, " + mRows + " real rows, " + different.size() + " differences");
        different.forEach((what, how) -> System.out.println("PROBE " + what + ": " + how));
        if (!different.isEmpty()) throw new AssertionError(different.size() + " differences");
        if (mAsked < questions) throw new AssertionError("only " + mAsked + " questions");
    }

    /** Every address that a matcher knows, read from it. */
    public static void addresses(UriMatcher node, String path, Set<String> found) {
        String text = ReflectionHelpers.getField(node, "mText");
        String here = text == null ? "" : path.isEmpty() ? text : path + "/" + text;
        if (!here.isEmpty() && (int) ReflectionHelpers.getField(node, "mCode") != UriMatcher.NO_MATCH) found.add(here);
        for (UriMatcher child : ReflectionHelpers.<List<UriMatcher>>getField(node, "mChildren")) addresses(child, here, found);
    }

    /** These addresses with each of the texts for a star and each of the numbers for a hash. */
    public static List<String> filled(Set<String> addresses, List<String> texts, List<String> ids) {
        List<String> all = new ArrayList<>();
        for (String address : addresses) {
            List<String> filled = List.of("content:/");
            for (String part : address.split("/")) {
                List<String> longer = new ArrayList<>();
                for (String start : filled) {
                    for (String value : part.equals("*") ? texts : part.equals("#") ? ids : List.of(part)) longer.add(start + "/" + value);
                }
                filled = longer;
            }
            all.addAll(filled);
        }
        return all;
    }

    /** The rows that were ever written into this database: as long as it is the same, {@link #database} is too. */
    public static long writes(android.database.sqlite.SQLiteDatabase db) {
        return android.database.DatabaseUtils.longForQuery(db, "SELECT total_changes()", null);
    }

    /** Each table of a database with its rows, to see that nothing was written. */
    public static String database(android.database.sqlite.SQLiteDatabase db) {
        StringBuilder all = new StringBuilder();
        List<String> tables = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name", null)) {
            while (c.moveToNext()) tables.add(c.getString(0));
        }
        for (String table : tables) {
            try (Cursor c = db.rawQuery("SELECT * FROM " + table, null)) {
                while (c.moveToNext()) {
                    all.append(table);
                    for (int i = 0; i < c.getColumnCount(); i++) {
                        all.append('|').append(c.getType(i) == Cursor.FIELD_TYPE_BLOB ? Arrays.toString(c.getBlob(i)) : c.getString(i));
                    }
                    all.append('\n');
                }
            }
        }
        return all.toString();
    }
}
