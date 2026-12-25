// SPDX-License-Identifier: Apache-2.0
// Host test of the persona to row mapping: compiled against android.jar for the contract names (constants are inlined),
// run without it, so any call into the platform would fail here.

import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Instances;
import android.provider.CallLog.Calls;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.oblivios.decoy.content.TripwirePersona;
import org.oblivios.decoy.content.TripwirePersonaFactory;
import org.oblivios.decoy.content.country.Packs;
import org.oblivios.decoy.content.surface.CalEvent;
import org.oblivios.decoy.content.surface.Call;
import org.oblivios.decoy.content.surface.CallType;
import org.oblivios.decoy.content.surface.Contact;
import org.oblivios.tripwire.decoy.DecoyRoutes;
import org.oblivios.tripwire.decoy.DecoyRows;

public final class DecoyRowsTest {
    private static int passed;

    public static void main(String[] args) {
        Instant now = Instant.parse("2026-12-17T12:00:00Z");
        TripwirePersona p = TripwirePersonaFactory.make(42L,
                Packs.forDevice("nl", ZoneId.of("Europe/Amsterdam"), Locale.forLanguageTag("nl-NL")), now).orElseThrow();
        callsCarryTheContactAndTheNewestLast(p);
        calendarCoversEveryEvent(p);
        messagesAreEmptyButQueryable(p);
        nothingNamesTheDecoy(p);
        tableHoldsTheRowsAndTheAskedColumns();
        selectionIsAddedToTheRoute();
        callUrisReachTheirRows(p);
        unsupportedCallUrisAreNotServed();
        noCallIsAVoicemail(p);
        rowsHoldTheColumnsOfTheRealTables(p);
        messageUrisReachTheirTable();
        unsupportedMessageUrisAreNotServed();
        calendarUrisReachTheirRows(p);
        unsupportedCalendarUrisAreNotServed();
        System.out.println("DecoyRowsTest: " + passed + " tests PASSED");
    }

    private static void callsCarryTheContactAndTheNewestLast(TripwirePersona p) {
        List<Map<String, Object>> calls = DecoyRows.calls(p).get("calls");
        check(!p.calls().isEmpty() && calls.size() == p.calls().size(), "one row per call");
        for (int i = 0; i < calls.size(); i++) {
            Call c = p.calls().get(i);
            Map<String, Object> row = calls.get(i);
            Contact who = p.contacts().stream().filter(x -> x.numbers().get(0).e164().equals(c.number())).findFirst()
                    .orElseThrow();
            int type = c.type() == CallType.INCOMING ? Calls.INCOMING_TYPE
                    : c.type() == CallType.OUTGOING ? Calls.OUTGOING_TYPE : Calls.MISSED_TYPE;
            check(row.get(Calls._ID).equals(i + 1L), "call ids");
            check(row.get(Calls.TYPE).equals((long) type), "call type");
            check(row.get(Calls.DATE).equals(c.at().toEpochMilli()), "date in ms");
            check(row.get(Calls.DURATION).equals((long) c.durationSeconds()), "duration in s");
            check(row.get(Calls.NUMBER).equals(c.number()), "number");
            check(row.get(Calls.CACHED_NAME).equals(who.label()), "cached name is the contact");
            check(row.get(Calls.NUMBER_PRESENTATION).equals((long) Calls.PRESENTATION_ALLOWED), "presentation");
        }
        passed++;
    }

    private static void calendarCoversEveryEvent(TripwirePersona p) {
        Map<String, List<Map<String, Object>>> t = DecoyRows.calendar(p);
        check(t.get("calendars").size() == 1, "one calendar");
        check(t.get("events").size() == p.events().size() && t.get("instances").size() == p.events().size(),
                "one event and one instance per persona event");
        Object calendar = t.get("calendars").get(0).get(Calendars._ID);
        for (int i = 0; i < p.events().size(); i++) {
            CalEvent e = p.events().get(i);
            Map<String, Object> event = t.get("events").get(i);
            Map<String, Object> instance = t.get("instances").get(i);
            check(event.get(Events.CALENDAR_ID).equals(calendar), "event belongs to the calendar");
            check(event.get(Events.TITLE).equals(e.title()), "title");
            check(event.get(Events.DTSTART).equals(e.start().toEpochMilli())
                    && event.get(Events.DTEND).equals(e.end().toEpochMilli()), "start and end");
            check(event.get(Events.ALL_DAY).equals(1L) && event.get(Events.EVENT_TIMEZONE).equals("UTC"), "all day in UTC");
            check(instance.get(Instances.EVENT_ID).equals(event.get(Events._ID))
                    && instance.get(Instances.BEGIN).equals(e.start().toEpochMilli())
                    && instance.get(Instances.END).equals(e.end().toEpochMilli()), "instance of the event");
            LocalDate first = LocalDate.ofInstant(e.start(), ZoneOffset.UTC);
            LocalDate last = LocalDate.ofInstant(e.end(), ZoneOffset.UTC).minusDays(1);
            check(instance.get(Instances.START_DAY).equals(first.toEpochDay() + 2440588L)
                    && instance.get(Instances.END_DAY).equals(last.toEpochDay() + 2440588L), "julian days, end inclusive");
        }
        passed++;
    }

    private static void messagesAreEmptyButQueryable(TripwirePersona p) {
        Map<String, List<Map<String, Object>>> t = DecoyRows.messages(p);
        check(p.threads().isEmpty(), "the persona has no threads yet: serve them here when it does");
        check(t.get("sms").isEmpty() && t.get("threads").isEmpty(), "no message is served");
        passed++;
    }

    private static void nothingNamesTheDecoy(TripwirePersona p) {
        for (Map<String, List<Map<String, Object>>> t : List.of(DecoyRows.calls(p), DecoyRows.calendar(p))) {
            String all = t.values().stream().flatMap(List::stream).flatMap(r -> r.values().stream())
                    .map(String::valueOf).collect(Collectors.joining("|")).toLowerCase(Locale.ROOT);
            check(!all.contains("tripwire") && !all.contains("decoy") && !all.contains("oblivios"),
                    "an app must not read what it is served in a value");
        }
        passed++;
    }

    private static void tableHoldsTheRowsAndTheAskedColumns() {
        Map<String, Object> first = new java.util.LinkedHashMap<>();
        first.put("_id", 1L);
        first.put("a", 2L);
        first.put("b", "x");
        check(DecoyRows.createTable("t", List.of(first), List.of("B", "extra", "_ID", "we\"ird")).equals(
                "CREATE TABLE \"t\" (\"_id\" INTEGER PRIMARY KEY, \"a\" INTEGER, \"b\" TEXT, \"extra\", \"we\"\"ird\")"),
                "row values type their columns, asked columns are added once, names are quoted");
        check(DecoyRows.createTable("empty", List.of(), List.of()).equals("CREATE TABLE \"empty\" (\"_id\" INTEGER PRIMARY KEY)"),
                "a table without rows still has an id");
        passed++;
    }

    // Columns the real tables declare NOT NULL with a default (CallLogDatabaseHelper, CalendarDatabaseHelper). Apps filter on them, so a NULL or missing one drops every row or fails the query.
    private static void rowsHoldTheColumnsOfTheRealTables(TripwirePersona p) {
        // the phone app syncs its log by "last_modified > ?": a NULL there drops every call
        for (Map<String, Object> call : DecoyRows.calls(p).get("calls")) {
            check(call.get(Calls.DATE).equals(call.get(Calls.LAST_MODIFIED)),
                    "calls.last_modified is " + call.get(Calls.LAST_MODIFIED) + ", not the time of the call");
        }
        always(DecoyRows.calls(p), "calls", Map.ofEntries(Map.entry("deleted", 0L), Map.entry("dirty", 0L),
                Map.entry("backed_up", 0L), Map.entry("restored", 0L), Map.entry("archived", 0L),
                Map.entry("is_omtp_voicemail", 0L), Map.entry("transcription_state", 0L),
                Map.entry("post_dial_digits", ""), Map.entry("via_number", ""), Map.entry("block_reason", 0L),
                Map.entry("missed_reason", 0L), Map.entry("priority", 0L), Map.entry("phone_account_hidden", 0L),
                Map.entry("photo_id", 0L), Map.entry("add_for_all_users", 1L), Map.entry("is_business_call", 0L),
                Map.entry("is_call_log_phone_account_migration_pending", 0L)));
        // CallLog.java names the column so
        for (Map<String, Object> row : DecoyRows.calls(p).get("calls")) {
            check(!row.containsKey("is_phone_account_migration_pending"), "a column that no real table has");
        }
        Map<String, Object> event = Map.ofEntries(Map.entry("selfAttendeeStatus", 0L), Map.entry("accessLevel", 0L),
                Map.entry("availability", 0L), Map.entry("hasExtendedProperties", 0L),
                Map.entry("hasAttendeeData", 0L), Map.entry("guestsCanModify", 0L),
                Map.entry("guestsCanInviteOthers", 1L), Map.entry("guestsCanSeeGuests", 1L),
                Map.entry("deleted", 0L), Map.entry("hasAlarm", 0L));
        always(DecoyRows.calendar(p), "events", event);
        always(DecoyRows.calendar(p), "instances", event);
        always(DecoyRows.calendar(p), "calendars", Map.of("deleted", 0L, "canOrganizerRespond", 1L,
                "canModifyTimeZone", 1L, "maxReminders", 5L, "allowedReminders", "0,1"));
        passed++;
    }

    private static void always(Map<String, List<Map<String, Object>>> tables, String table,
            Map<String, Object> columns) {
        List<Map<String, Object>> rows = tables.get(table);
        check(!rows.isEmpty(), "there are " + table);
        for (Map<String, Object> row : rows) {
            columns.forEach((name, value) -> check(value.equals(row.get(name)),
                    table + "." + name + " is " + row.get(name) + ", the real table holds " + value));
        }
    }

    private static void selectionIsAddedToTheRoute() {
        check(DecoyRoutes.and("a = ?", "b = ?").equals("(a = ?) AND (b = ?)"), "both in brackets");
        check(DecoyRoutes.and(null, "b = ?").equals("b = ?"), "selection alone");
        check(DecoyRoutes.and("a = ?", null).equals("a = ?") && DecoyRoutes.and("a = ?", "").equals("a = ?"), "route alone");
        check(DecoyRoutes.and(null, null) == null, "neither");
        check(List.of(DecoyRoutes.args(List.of("r"), new String[] {"s"})).equals(List.of("r", "s")), "route arguments first");
        check(List.of(DecoyRoutes.args(List.of("r"), null)).equals(List.of("r")), "no selection arguments");
        passed++;
    }

    private static void callRoute(TripwirePersona p, String path, String where, String... args) {
        DecoyRoutes.Route route = DecoyRoutes.calls(List.of(path.split("/")));
        check(route != null && route.table().equals("calls") && java.util.Objects.equals(route.where(), where)
                && route.args().equals(List.of(args)), path + " -> " + route);
        if (where != null) {
            String column = where.startsWith("substr(") ? where.substring(7, where.indexOf(',')) : where.split(" ")[0];
            check(DecoyRows.calls(p).get("calls").get(0).containsKey(column), path + " selects on " + column);
        }
    }

    private static void callUrisReachTheirRows(TripwirePersona p) {
        callRoute(p, "calls", null);
        callRoute(p, "calls/7", "_id = ?", "7");
        callRoute(p, "calls/filter/+31 20 123 4567", "substr(number, -9) = ?", "201234567");
        callRoute(p, "calls/filter/112", "number = ?", "112");
        passed++;
    }

    private static void unsupportedCallUrisAreNotServed() {
        for (String path : List.of("calls/voip", "calls/x", "calls/filter", "calls/1/2", "call_composer", "other", "")) {
            check(DecoyRoutes.calls(List.of(path.split("/"))) == null, path + " is not served");
        }
        check(DecoyRoutes.calls(List.of()) == null, "no path is not served");
        passed++;
    }

    private static void noCallIsAVoicemail(TripwirePersona p) {
        List<Map<String, Object>> calls = DecoyRows.calls(p).get("calls");
        check(!calls.isEmpty(), "there are calls");
        for (Map<String, Object> call : calls) {
            check((Long) call.get("type") != 4L, "no voicemail row");
        }
        passed++;
    }

    private static void messageRoute(String authority, String path, String table, String where, String... args) {
        DecoyRoutes.Route route = DecoyRoutes.messages(authority, List.of(path.split("/")));
        check(route != null && route.table().equals(table) && java.util.Objects.equals(route.where(), where)
                && route.args().equals(List.of(args)), authority + "/" + path + " -> " + route);
    }

    private static void messageUrisReachTheirTable() {
        check(DecoyRoutes.messages("sms", List.of()).table().equals("sms")
                && DecoyRoutes.messages("sms", List.of()).where() == null, "the whole sms table for no segment");
        messageRoute("sms", "inbox", "sms", "type = ?", "1");
        messageRoute("sms", "sent", "sms", "type = ?", "2");
        messageRoute("sms", "conversations", "threads", null);
        messageRoute("mms-sms", "conversations", "threads", null);
        passed++;
    }

    private static void unsupportedMessageUrisAreNotServed() {
        for (String path : List.of("1", "inbox/1", "sent/1", "draft", "outbox", "failed", "queued", "undelivered",
                "conversations/1", "raw", "attachments", "threadID", "icc", "sim", "status/1", "sr_pending")) {
            check(DecoyRoutes.messages("sms", List.of(path.split("/"))) == null, "sms/" + path + " is not served");
        }
        for (String path : List.of("", "conversations/1", "complete-conversations", "messages", "search",
                "threadID", "draft", "undelivered", "locked", "canonical-address", "pending", "inbox")) {
            check(DecoyRoutes.messages("mms-sms", List.of(path.split("/"))) == null, "mms-sms/" + path + " is not served");
        }
        for (String authority : List.of("mms", "sms-changes", "telephony", "", "SMS", "contacts")) {
            check(DecoyRoutes.messages(authority, List.of()) == null
                    && DecoyRoutes.messages(authority, List.of("conversations")) == null,
                    authority + " is not served");
        }
        check(DecoyRoutes.messages("mms-sms", List.of()) == null, "mms-sms without a path is not served");
        passed++;
    }

    private static void calendarRoute(TripwirePersona p, String path, String table, String where, String... args) {
        DecoyRoutes.Route route = DecoyRoutes.calendar(List.of(path.split("/")));
        check(route != null && route.table().equals(table) && java.util.Objects.equals(route.where(), where)
                && route.args().equals(List.of(args)), path + " -> " + route);
        // every column a route selects on is one the rows of its table have, so the query cannot fail on it
        if (where != null) {
            java.util.regex.Matcher column = java.util.regex.Pattern.compile("([A-Za-z_]+) *(?:<=|>=|=) *\\?").matcher(where);
            while (column.find()) {
                check(DecoyRows.calendar(p).get(table).get(0).containsKey(column.group(1)),
                        path + " selects on " + column.group(1));
            }
        }
    }

    private static void calendarUrisReachTheirRows(TripwirePersona p) {
        check(!p.events().isEmpty(), "there are events");
        calendarRoute(p, "events", "events", null);
        calendarRoute(p, "events/7", "events", "_id = ?", "7");
        calendarRoute(p, "calendars", "calendars", null);
        calendarRoute(p, "calendars/1", "calendars", "_id = ?", "1");
        // the window of the real provider: an instance that overlaps it, by time and by Julian day
        calendarRoute(p, "instances/when/1000/2000", "instances", "begin <= ? AND end >= ?", "2000", "1000");
        calendarRoute(p, "instances/whenbyday/2461000/2461010", "instances", "startDay <= ? AND endDay >= ?",
                "2461010", "2461000");
        calendarRoute(p, "instances/when/-5/2000", "instances", "begin <= ? AND end >= ?", "2000", "-5");
        passed++;
    }

    private static void unsupportedCalendarUrisAreNotServed() {
        for (String path : List.of("events/x", "events/1/2", "calendars/x", "instances", "instances/when",
                "instances/when/1", "instances/when/1/x", "instances/when/x/2", "instances/when/1/2/3",
                "instances/whenbyday/1", "instances/whenbyday/1/x", "instances/search/1/2/q",
                "instances/searchbyday/1/2/q", "instances/groupbyday/1/2", "event_entities", "calendar_entities",
                "attendees", "reminders", "extendedproperties", "calendar_alerts", "colors", "syncstate", "time",
                "properties", "exception/1", "emma", "enterprise/events", "enterprise/instances/when/1/2", "")) {
            check(DecoyRoutes.calendar(List.of(path.split("/"))) == null, path + " is not served");
        }
        check(DecoyRoutes.calendar(List.of()) == null, "no path is not served");
        passed++;
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FAIL: " + what);
        }
    }
}
