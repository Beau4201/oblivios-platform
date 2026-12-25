// SPDX-License-Identifier: Apache-2.0
// Host test of the persona to row mapping: compiled against android.jar for the contract names (constants are inlined),
// run without it, so any call into the platform would fail here.

import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Instances;
import android.provider.CallLog.Calls;
import android.provider.ContactsContract.Contacts;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.PhoneLookup;
import android.provider.ContactsContract.RawContacts;
import java.text.Normalizer;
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
    // A device whose first language has another script: the letter A is not in the first bucket, and a label is no letter.
    private static final DecoyRows.Phonebook PHONEBOOK =
            new DecoyRows.Phonebook(key -> key.codePointAt(0), bucket -> "label " + bucket, List::of);

    private static int passed;

    public static void main(String[] args) {
        Instant now = Instant.parse("2026-12-17T12:00:00Z");
        TripwirePersona p = TripwirePersonaFactory.make(42L,
                Packs.forDevice("nl", ZoneId.of("Europe/Amsterdam"), Locale.forLanguageTag("nl-NL")), now).orElseThrow();
        contactsAgreeAcrossTables(p);
        callsCarryTheContactAndTheNewestLast(p);
        calendarCoversEveryEvent(p);
        messagesAreEmptyButQueryable(p);
        nothingNamesTheDecoy(p);
        tableHoldsTheRowsAndTheAskedColumns();
        contactsUrisReachTheirTable(p);
        unsupportedContactsUrisAreNotServed();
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

    private static void contactsAgreeAcrossTables(TripwirePersona p) {
        Map<String, List<Map<String, Object>>> t = DecoyRows.contacts(p, PHONEBOOK);
        List<Map<String, Object>> contacts = t.get("contacts");
        check(contacts.size() == p.contacts().size(), "one contacts row per contact");
        check(t.get("raw_contacts").size() == contacts.size(), "one raw contact per contact");
        check(t.get("data").size() == 2 * contacts.size(), "a name row and a number row per contact");
        check(t.get("phone_lookup").size() == contacts.size(), "one lookup row per contact");
        for (int i = 0; i < contacts.size(); i++) {
            Contact c = p.contacts().get(i);
            long id = i + 1;
            Map<String, Object> row = contacts.get(i);
            check(row.get(Contacts._ID).equals(id), "contact ids count from 1");
            check(row.get(Contacts.DISPLAY_NAME).equals(c.label()), "display name is the label");
            check(row.get(Contacts.HAS_PHONE_NUMBER).equals(1L), "has a number");
            check(t.get("raw_contacts").get(i).get(RawContacts.CONTACT_ID).equals(id), "raw contact points back");
            Map<String, Object> name = t.get("data").get(2 * i);
            Map<String, Object> phone = t.get("data").get(2 * i + 1);
            check(name.get(Data.MIMETYPE).equals("vnd.android.cursor.item/name") && name.get(Data.DATA1).equals(c.label()),
                    "name data row");
            check(phone.get(Data.MIMETYPE).equals("vnd.android.cursor.item/phone_v2"), "phone data row");
            check(phone.get(Data.DATA1).equals(c.numbers().get(0).stored()), "stored number");
            check(phone.get(Data.DATA4).equals(c.numbers().get(0).e164()), "normalized number");
            check(phone.get(Data.CONTACT_ID).equals(id) && phone.get(Data.RAW_CONTACT_ID).equals(id), "data points back");
            check(phone.get(Data.LOOKUP_KEY).equals(row.get(Contacts.LOOKUP_KEY)), "one lookup key per contact");
            for (Map<String, Object> joined : List.of(row, name, phone)) {
                check(Long.valueOf(id).equals(joined.get("name_raw_contact_id"))
                        && c.label().equals(joined.get("display_name_alt")) && c.label().equals(joined.get("sort_key"))
                        && c.label().equals(joined.get("sort_key_alt"))
                        && Long.valueOf(1).equals(joined.get("in_default_directory"))
                        && Long.valueOf(c.changed().toEpochMilli()).equals(joined.get("contact_last_updated_timestamp")),
                        "columns of the contacts view");
            }
            check(t.get("phone_lookup").get(i).get(PhoneLookup.NUMBER).equals(c.numbers().get(0).stored())
                    && t.get("phone_lookup").get(i).get(PhoneLookup.NORMALIZED_NUMBER).equals(c.numbers().get(0).e164())
                    && t.get("phone_lookup").get(i).get(PhoneLookup.DISPLAY_NAME).equals(c.label()), "lookup row");
            Map<String, Object> found = t.get("phone_lookup").get(i);
            check(Long.valueOf(40).equals(found.get("display_name_source"))
                    && c.label().equals(found.get("display_name_alt")) && c.label().equals(found.get("sort_key"))
                    && c.label().equals(found.get("sort_key_alt"))
                    && Long.valueOf(1).equals(found.get("in_default_directory"))
                    && Long.valueOf(1).equals(found.get("in_visible_group"))
                    && Long.valueOf(0).equals(found.get("starred")), "lookup columns of the contacts view");
            // a filter as send_to_voicemail=0 drops a row with a NULL
            check(Long.valueOf(2 * id).equals(found.get("data_id"))
                    && Long.valueOf(1).equals(found.get("has_phone_number"))
                    && Long.valueOf(0).equals(found.get("send_to_voicemail"))
                    && Long.valueOf(0).equals(found.get("times_contacted"))
                    && Long.valueOf(0).equals(found.get("last_time_contacted"))
                    && Long.valueOf(0).equals(found.get("phonetic_name_style")), "lookup counters and data id");
            Map<String, Object> rawRow = t.get("raw_contacts").get(i);
            check(c.label().equals(rawRow.get("display_name_alt")) && c.label().equals(rawRow.get("sort_key"))
                    && c.label().equals(rawRow.get("sort_key_alt")), "names of the raw contact");
            String first = Normalizer.normalize(c.label(), Normalizer.Form.NFD).substring(0, 1)
                    .toUpperCase(Locale.ROOT);
            check(first.matches("[A-Z]"), "the test persona has a Latin name: " + c.label());
            long bucket = first.charAt(0) - 'A' + 1;
            for (Map<String, Object> joined : List.of(row, name, phone, rawRow)) {
                check(Long.valueOf(0).equals(joined.get("phonetic_name_style"))
                        && first.equals(joined.get("phonebook_label"))
                        && first.equals(joined.get("phonebook_label_alt"))
                        && Long.valueOf(bucket).equals(joined.get("phonebook_bucket"))
                        && Long.valueOf(bucket).equals(joined.get("phonebook_bucket_alt")),
                        "phonebook values of " + c.label());
            }
        }
        check(t.get("data").stream().map(r -> r.get(Data._ID)).distinct().count() == t.get("data").size(), "data ids differ");
        passed++;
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
        for (Map<String, List<Map<String, Object>>> t
                : List.of(DecoyRows.contacts(p, PHONEBOOK), DecoyRows.calls(p), DecoyRows.calendar(p))) {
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

    // Columns the real tables declare NOT NULL with a default (CallLogDatabaseHelper, CalendarDatabaseHelper,
    // ContactsDatabaseHelper). Apps filter on them, so a NULL or missing one drops every row or fails the query.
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
        // CallLog.java names the column so, and the contacts provider projects no such column for a data row
        for (List<Map<String, Object>> rows : List.of(DecoyRows.calls(p).get("calls"), DecoyRows.contacts(p, PHONEBOOK).get("data"))) {
            for (Map<String, Object> row : rows) {
                check(!row.containsKey("is_phone_account_migration_pending"), "a column that no real table has");
            }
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
        Map<String, Object> person = Map.of("send_to_voicemail", 0L, "times_contacted", 0L, "pinned", 0L,
                "starred", 0L);
        always(DecoyRows.contacts(p, PHONEBOOK), "contacts", person);
        always(DecoyRows.contacts(p, PHONEBOOK), "raw_contacts", person);
        always(DecoyRows.contacts(p, PHONEBOOK), "raw_contacts", Map.of("deleted", 0L, "dirty", 0L, "version", 1L,
                "aggregation_mode", 0L, "raw_contact_is_read_only", 0L));
        // 40 is DisplayNameSources.STRUCTURED_NAME: the decoy names come from a structured name row
        always(DecoyRows.contacts(p, PHONEBOOK), "raw_contacts", Map.of("metadata_dirty", 0L, "display_name_source", 40L));
        always(DecoyRows.contacts(p, PHONEBOOK), "contacts", Map.of("display_name_source", 40L));
        always(DecoyRows.contacts(p, PHONEBOOK), "data", person);
        always(DecoyRows.contacts(p, PHONEBOOK), "data", Map.of("is_read_only", 0L, "data_version", 0L,
                "carrier_presence", 0L));
        // a data query gives these from the raw contact of the row, never NULL
        always(DecoyRows.contacts(p, PHONEBOOK), "data", Map.of("display_name_source", 40L, "version", 1L, "dirty", 0L));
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

    private static void route(TripwirePersona p, String path, String table, String where, String... args) {
        DecoyRoutes.Route route = DecoyRoutes.contacts(List.of(path.split("/")));
        check(route != null && route.table().equals(table) && java.util.Objects.equals(route.where(), where)
                && route.args().equals(List.of(args)), path + " -> " + route);
        // every column a route selects on is one the rows of its table have, so the query cannot fail on it
        if (where != null) {
            java.util.regex.Matcher column = java.util.regex.Pattern.compile("([a-z_0-9]+)(?:, -9\\))? = \\?").matcher(where);
            while (column.find()) {
                String name = column.group(1);
                check(DecoyRows.contacts(p, PHONEBOOK).get(table).get(0).containsKey(name), path + " selects on " + name);
            }
        }
    }

    private static void contactsUrisReachTheirTable(TripwirePersona p) {
        String phone = "mimetype = ?";
        String phoneType = "vnd.android.cursor.item/phone_v2";
        route(p, "contacts", "contacts", null);
        route(p, "contacts/7", "contacts", "_id = ?", "7");
        route(p, "contacts/lookup/0r1-AB", "contacts", "lookup = ?", "0r1-AB");
        route(p, "contacts/lookup/0r1-AB/3", "contacts", "lookup = ?", "0r1-AB");
        route(p, "contacts/7/data", "data", "contact_id = ?", "7");
        route(p, "contacts/lookup/0r1-AB/data", "data", "lookup = ?", "0r1-AB");
        route(p, "contacts/lookup/0r1-AB/3/data", "data", "lookup = ?", "0r1-AB");
        route(p, "raw_contacts", "raw_contacts", null);
        route(p, "raw_contacts/2", "raw_contacts", "_id = ?", "2");
        route(p, "data", "data", null);
        route(p, "data/3", "data", "_id = ?", "3");
        route(p, "data/phones", "data", phone, phoneType);
        route(p, "data/phones/4", "data", phone + " AND _id = ?", phoneType, "4");
        route(p, "data/emails", "data", phone, "vnd.android.cursor.item/email_v2");
        route(p, "phone_lookup/+31 20 123 4567", "phone_lookup", "substr(normalized_number, -9) = ?", "201234567");
        route(p, "phone_lookup/020-1234567", "phone_lookup", "substr(normalized_number, -9) = ?", "201234567");
        route(p, "phone_lookup/112", "phone_lookup", "number = ?", "112");
        // a contacts app shows its list only when the provider says it is ready
        route(p, "provider_status", "provider_status", null);
        always(DecoyRows.contacts(p, PHONEBOOK), "provider_status", Map.of("status", 0L));
        check(DecoyRows.contacts(p, PHONEBOOK).get("provider_status").size() == 1
                && DecoyRows.contacts(p, PHONEBOOK).get("provider_status").get(0).containsKey("database_creation_timestamp"),
                "one status row with the columns of the real one");
        passed++;
    }

    private static void unsupportedContactsUrisAreNotServed() {
        for (String path : List.of("contacts/filter/a", "contacts/strequent", "contacts/frequent", "contacts/7/photo",
                "contacts/lookup/x/photo", "contacts/x", "contacts/lookup", "raw_contacts/x", "raw_contacts/2/data",
                "data/phones/filter/a", "data/callables", "profile", "groups", "settings", "directories",
                "deleted_contacts", "phone_lookup", "provider_status/1", "")) {
            check(DecoyRoutes.contacts(List.of(path.split("/"))) == null, path + " is not served");
        }
        check(DecoyRoutes.contacts(List.of()) == null, "no path is not served");
        passed++;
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
