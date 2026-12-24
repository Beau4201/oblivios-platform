// SPDX-License-Identifier: Apache-2.0
package org.oblivios.tripwire.decoy;

import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.Telephony.Sms;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Which decoy table and rows answer a URI of a served app (ADR-470). A URI without a route is not served: the provider
 * answers it with no rows and never with the real database.
 */
public final class DecoyRoutes {
    /** {@code where} is null for the whole table; {@code args} fill its place holders. */
    public record Route(String table, String where, List<String> args) {}

    private static final Pattern ID = Pattern.compile("[0-9]+");
    private static final Pattern NUMBER = Pattern.compile("-?[0-9]+");
    // a Dutch fixed number has nine digits after the trunk or country prefix
    private static final int MATCHED_DIGITS = 9;

    private DecoyRoutes() {}

    /** The route of the path segments of a {@code com.android.contacts} URI, or null. */
    public static Route contacts(List<String> path) {
        if (path.isEmpty()) {
            return null;
        }
        return switch (path.get(0)) {
            case "contacts" -> contact(path.subList(1, path.size()));
            case "raw_contacts" -> byId("raw_contacts", path.subList(1, path.size()));
            case "data" -> data(path.subList(1, path.size()));
            case "provider_status" -> path.size() == 1 ? new Route("provider_status", null, List.of()) : null;
            case "phone_lookup" -> path.size() == 2
                    ? byNumber("phone_lookup", "normalized_number", "number", path.get(1)) : null;
            default -> null;
        };
    }

    /** The route of the path segments of a {@code call_log} URI, or null: {@code calls/voip} is not served. */
    public static Route calls(List<String> path) {
        if (path.isEmpty() || !path.get(0).equals("calls")) {
            return null;
        }
        if (path.size() == 3 && path.get(1).equals("filter")) {
            return byNumber("calls", "number", "number", path.get(2));
        }
        return byId("calls", path.subList(1, path.size()));
    }

    /**
     * The route of the path segments of a URI of the message providers, or null. Only the boxes and the thread list are
     * served: anything else (one message, a draft, the raw table, a thread's messages, a search, the {@code mms}
     * authority) is not, so a served app never reaches the real database through a URI that has no decoy.
     */
    public static Route messages(String authority, List<String> path) {
        if (authority.equals("sms")) {
            return sms(path);
        }
        if (authority.equals("mms-sms") && path.equals(List.of("conversations"))) {
            return new Route("threads", null, List.of());
        }
        return null;
    }

    private static Route sms(List<String> path) {
        if (path.isEmpty()) {
            return new Route("sms", null, List.of());
        }
        if (path.size() != 1) {
            return null;
        }
        String box = path.get(0);
        if (box.equals("inbox")) {
            return one("sms", "type = ?", String.valueOf(Sms.MESSAGE_TYPE_INBOX));
        }
        if (box.equals("sent")) {
            return one("sms", "type = ?", String.valueOf(Sms.MESSAGE_TYPE_SENT));
        }
        return box.equals("conversations") ? new Route("threads", null, List.of()) : null;
    }

    /**
     * The route of the path segments of a {@code com.android.calendar} URI, or null: events, calendars and the
     * instances of a window (by time or by Julian day). The windows are the real provider's ({@code begin <= end of the
     * window AND end >= begin of it}); a search, the grouped days, the entities, attendees, reminders, alerts, colours,
     * the sync state and the enterprise URIs are not served.
     */
    public static Route calendar(List<String> path) {
        if (path.isEmpty()) {
            return null;
        }
        List<String> rest = path.subList(1, path.size());
        return switch (path.get(0)) {
            case "events" -> byId("events", rest);
            case "calendars" -> byId("calendars", rest);
            case "instances" -> window(rest);
            default -> null;
        };
    }

    private static Route window(List<String> rest) {
        if (rest.size() != 3 || !NUMBER.matcher(rest.get(1)).matches() || !NUMBER.matcher(rest.get(2)).matches()) {
            return null;
        }
        List<String> args = List.of(rest.get(2), rest.get(1));
        if (rest.get(0).equals("when")) {
            return new Route("instances", "begin <= ? AND end >= ?", args);
        }
        return rest.get(0).equals("whenbyday") ? new Route("instances", "startDay <= ? AND endDay >= ?", args) : null;
    }

    private static Route contact(List<String> rest) {
        boolean data = !rest.isEmpty() && rest.get(rest.size() - 1).equals("data");
        List<String> who = data ? rest.subList(0, rest.size() - 1) : rest;
        if (!who.isEmpty() && who.get(0).equals("lookup")) {
            boolean known = who.size() == 2 || (who.size() == 3 && ID.matcher(who.get(2)).matches());
            return known ? one(data ? "data" : "contacts", "lookup = ?", who.get(1)) : null;
        }
        if (data) {
            return who.size() == 1 && ID.matcher(who.get(0)).matches() ? one("data", "contact_id = ?", who.get(0)) : null;
        }
        return byId("contacts", who);
    }

    private static Route data(List<String> rest) {
        if (!rest.isEmpty() && (rest.get(0).equals("phones") || rest.get(0).equals("emails"))) {
            String type = rest.get(0).equals("phones") ? Phone.CONTENT_ITEM_TYPE : Email.CONTENT_ITEM_TYPE;
            Route id = byId("data", rest.subList(1, rest.size()));
            if (id == null) {
                return null;
            }
            List<String> args = new ArrayList<>(List.of(type));
            args.addAll(id.args());
            return new Route("data", id.where() == null ? "mimetype = ?" : "mimetype = ? AND " + id.where(), args);
        }
        return byId("data", rest);
    }

    /** The whole table for no segment, one row for one number, otherwise none. */
    private static Route byId(String table, List<String> rest) {
        if (rest.isEmpty()) {
            return new Route(table, null, List.of());
        }
        return rest.size() == 1 && ID.matcher(rest.get(0)).matches() ? one(table, "_id = ?", rest.get(0)) : null;
    }

    /** The rows of an asked number: by its last digits, and a short one such as an emergency number exactly. */
    private static Route byNumber(String table, String e164Column, String storedColumn, String asked) {
        String digits = asked.replaceAll("[^0-9]", "");
        if (digits.length() < MATCHED_DIGITS) {
            return one(table, storedColumn + " = ?", asked);
        }
        return one(table, "substr(" + e164Column + ", -" + MATCHED_DIGITS + ") = ?",
                digits.substring(digits.length() - MATCHED_DIGITS));
    }

    private static Route one(String table, String where, String arg) {
        return new Route(table, where, List.of(arg));
    }

    /** The selection of the caller on top of the route's, each in brackets so that neither can widen the other. */
    public static String and(String routeWhere, String selection) {
        if (selection == null || selection.isEmpty()) {
            return routeWhere;
        }
        return routeWhere == null ? selection : "(" + routeWhere + ") AND (" + selection + ")";
    }

    public static String[] args(List<String> routeArgs, String[] selectionArgs) {
        List<String> all = new ArrayList<>(routeArgs);
        if (selectionArgs != null) {
            Collections.addAll(all, selectionArgs);
        }
        return all.toArray(new String[0]);
    }
}
