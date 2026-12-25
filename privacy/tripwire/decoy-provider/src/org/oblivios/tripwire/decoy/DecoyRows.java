// SPDX-License-Identifier: Apache-2.0
package org.oblivios.tripwire.decoy;

import android.provider.CalendarContract;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Instances;
import android.provider.CallLog.Calls;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.Contacts;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.PhoneLookup;
import android.provider.ContactsContract.ProviderStatus;
import android.provider.ContactsContract.RawContacts;
import java.text.Normalizer;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import org.oblivios.decoy.content.TripwirePersona;
import org.oblivios.decoy.content.surface.CalEvent;
import org.oblivios.decoy.content.surface.Call;
import org.oblivios.decoy.content.surface.Contact;
import org.oblivios.decoy.content.surface.ContactNumber;

/**
 * The persona as the rows of the public provider contracts (ADR-470), and the SQL of the tables that hold them. Only
 * contract constants of the platform are used, which the compiler inlines, so a host test runs this without a device.
 * A value is a Long or a String; a column without a value is left out. No value may name what is served.
 */
public final class DecoyRows {
    private static final long JULIAN_EPOCH_DAY = 2440588L;
    private static final long CALENDAR_ID = 1L;
    private static final String UTC = "UTC";
    // DisplayNameSources.STRUCTURED_NAME, not in the SDK
    private static final long STRUCTURED_NAME_SOURCE = 40L;

    // Columns that the real tables declare NOT NULL with a default (CallLogDatabaseHelper, CalendarDatabaseHelper,
    // ContactsDatabaseHelper): apps filter on them, so a NULL or missing one drops every row or fails the query.
    private static final String[] PERSON_ZEROS = {"send_to_voicemail", "times_contacted", "pinned", "starred"};

    /**
     * How the contacts provider files a name in the list of people: the bucket of a sort key, the label of a bucket, and
     * all labels, which change with the languages of the device.
     */
    public record Phonebook(ToIntFunction<String> bucket, IntFunction<String> label, Supplier<List<String>> labels) {}

    private DecoyRows() {}

    private static void zero(Map<String, Object> row, String... columns) {
        for (String column : columns) {
            row.putIfAbsent(column, 0L);
        }
    }

    public static Map<String, List<Map<String, Object>>> contacts(TripwirePersona persona, Phonebook phonebook) {
        List<Map<String, Object>> contacts = new ArrayList<>();
        List<Map<String, Object>> raw = new ArrayList<>();
        List<Map<String, Object>> data = new ArrayList<>();
        List<Map<String, Object>> lookup = new ArrayList<>();
        for (int i = 0; i < persona.contacts().size(); i++) {
            Contact contact = persona.contacts().get(i);
            ContactNumber number = contact.numbers().get(0);
            long id = i + 1L;
            String key = "0r" + id + "-" + Integer.toHexString(contact.label().hashCode()).toUpperCase(Locale.ROOT);

            Map<String, Object> row = new LinkedHashMap<>();
            row.put(Contacts._ID, id);
            row.put(Contacts.LOOKUP_KEY, key);
            row.put(Contacts.DISPLAY_NAME, contact.label());
            row.put(Contacts.DISPLAY_NAME_ALTERNATIVE, contact.label());
            row.put(Contacts.SORT_KEY_PRIMARY, contact.label());
            row.put(Contacts.HAS_PHONE_NUMBER, 1L);
            row.put(Contacts.STARRED, 0L);
            row.put(Contacts.IN_VISIBLE_GROUP, 1L);
            row.put(Contacts.CONTACT_LAST_UPDATED_TIMESTAMP, contact.changed().toEpochMilli());
            zero(row, PERSON_ZEROS);
            row.put("display_name_source", STRUCTURED_NAME_SOURCE);
            viewColumns(row, id, contact);
            contacts.add(row);

            Map<String, Object> rawRow = new LinkedHashMap<>();
            rawRow.put(RawContacts._ID, id);
            rawRow.put(RawContacts.CONTACT_ID, id);
            rawRow.put(RawContacts.DISPLAY_NAME_PRIMARY, contact.label());
            rawRow.put("display_name_alt", contact.label());
            rawRow.put("sort_key", contact.label());
            rawRow.put("sort_key_alt", contact.label());
            phonebook(rawRow, contact.label());
            rawRow.put(RawContacts.DELETED, 0L);
            zero(rawRow, PERSON_ZEROS);
            zero(rawRow, "dirty", "aggregation_mode", "raw_contact_is_read_only", "metadata_dirty");
            rawRow.put("display_name_source", STRUCTURED_NAME_SOURCE);
            rawRow.put("version", 1L);
            raw.add(rawRow);

            Map<String, Object> name = dataRow(id, key, contact.label(), StructuredName.CONTENT_ITEM_TYPE);
            name.put(Data._ID, 2 * id - 1);
            name.put(Data.DATA1, contact.label());
            viewColumns(name, id, contact);
            data.add(name);

            Map<String, Object> phone = dataRow(id, key, contact.label(), Phone.CONTENT_ITEM_TYPE);
            phone.put(Data._ID, 2 * id);
            phone.put(Data.DATA1, number.stored());
            phone.put(Data.DATA2, (long) Phone.TYPE_HOME);
            phone.put(Data.DATA4, number.e164());
            viewColumns(phone, id, contact);
            data.add(phone);

            Map<String, Object> found = new LinkedHashMap<>();
            found.put(PhoneLookup._ID, id);
            found.put(Data.CONTACT_ID, id);
            found.put(PhoneLookup.LOOKUP_KEY, key);
            found.put(PhoneLookup.DISPLAY_NAME, contact.label());
            found.put(PhoneLookup.NUMBER, number.stored());
            found.put(PhoneLookup.NORMALIZED_NUMBER, number.e164());
            found.put(PhoneLookup.TYPE, (long) Phone.TYPE_HOME);
            // PhoneLookup maps these from the contacts view (ContactsProvider2)
            found.put("display_name_source", STRUCTURED_NAME_SOURCE);
            found.put("display_name_alt", contact.label());
            found.put("sort_key", contact.label());
            found.put("sort_key_alt", contact.label());
            found.put("in_default_directory", 1L);
            found.put("in_visible_group", 1L);
            found.put("starred", 0L);
            found.put("data_id", 2 * id);
            found.put("has_phone_number", 1L);
            zero(found, "send_to_voicemail", "times_contacted", "last_time_contacted", "phonetic_name_style");
            lookup.add(found);
        }
        // a contacts app hides its list until the provider says it is ready; the second column is the hidden one of
        // the real status row
        Map<String, Object> status = new LinkedHashMap<>();
        status.put(ProviderStatus.STATUS, (long) ProviderStatus.STATUS_NORMAL);
        status.put("database_creation_timestamp",
                persona.contacts().stream().mapToLong(c -> c.changed().toEpochMilli()).min().orElse(0L));
        return Map.of("contacts", contacts, "raw_contacts", raw, "data", data, "phone_lookup", lookup,
                "provider_status", List.of(status));
    }

    // Columns that the contacts view fills for every person and the data view joins (ContactsDatabaseHelper): a row
    // without them is not a real one. The raw contact that gives the name has the contact's id.
    private static void viewColumns(Map<String, Object> row, long id, Contact contact) {
        row.put("name_raw_contact_id", id);
        row.put("display_name_alt", contact.label());
        row.put("sort_key", contact.label());
        row.put("sort_key_alt", contact.label());
        row.put("in_default_directory", 1L);
        row.put("contact_last_updated_timestamp", contact.changed().toEpochMilli());
        phonebook(row, contact.label());
    }

    // The phonetic and phonebook columns of the real views. Only a Latin first letter gets a label: the buckets of the
    // other scripts depend on the locale (ContactLocaleUtils), and no label is better than a wrong one.
    private static void phonebook(Map<String, Object> row, String label) {
        row.put("phonetic_name_style", 0L);
        String first = Normalizer.normalize(label, Normalizer.Form.NFD).substring(0, 1).toUpperCase(Locale.ROOT);
        if (!first.matches("[A-Z]")) {
            return;
        }
        long bucket = first.charAt(0) - 'A' + 1;
        row.put("phonebook_label", first);
        row.put("phonebook_label_alt", first);
        row.put("phonebook_bucket", bucket);
        row.put("phonebook_bucket_alt", bucket);
    }

    private static Map<String, Object> dataRow(long contactId, String key, String label, String mimeType) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put(Data.RAW_CONTACT_ID, contactId);
        row.put(Data.CONTACT_ID, contactId);
        row.put(Data.LOOKUP_KEY, key);
        row.put(Data.DISPLAY_NAME, label);
        row.put(Data.MIMETYPE, mimeType);
        row.put(Data.HAS_PHONE_NUMBER, 1L);
        row.put(Data.STARRED, 0L);
        row.put(Data.IS_PRIMARY, 0L);
        row.put(Data.IS_SUPER_PRIMARY, 0L);
        row.put(Data.IN_VISIBLE_GROUP, 1L);
        zero(row, PERSON_ZEROS);
        zero(row, "is_read_only", "data_version", "carrier_presence", "dirty");
        // the data view joins the raw contact, so a real data row always has these two
        row.put("display_name_source", STRUCTURED_NAME_SOURCE);
        row.put("version", 1L);
        return row;
    }

    public static Map<String, List<Map<String, Object>>> calls(TripwirePersona persona) {
        Map<String, String> names = new HashMap<>();
        for (Contact contact : persona.contacts()) {
            names.putIfAbsent(contact.numbers().get(0).e164(), contact.label());
        }
        List<Map<String, Object>> calls = new ArrayList<>();
        for (int i = 0; i < persona.calls().size(); i++) {
            Call call = persona.calls().get(i);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put(Calls._ID, i + 1L);
            row.put(Calls.NUMBER, call.number());
            row.put(Calls.TYPE, (long) switch (call.type()) {
                case INCOMING -> Calls.INCOMING_TYPE;
                case OUTGOING -> Calls.OUTGOING_TYPE;
                case MISSED -> Calls.MISSED_TYPE;
                case REJECTED -> Calls.REJECTED_TYPE;
                case BLOCKED -> Calls.BLOCKED_TYPE;
                case VOICEMAIL -> Calls.VOICEMAIL_TYPE;
            });
            row.put(Calls.DATE, call.at().toEpochMilli());
            row.put(Calls.LAST_MODIFIED, call.at().toEpochMilli());
            row.put(Calls.DURATION, (long) call.durationSeconds());
            row.put(Calls.NUMBER_PRESENTATION, (long) Calls.PRESENTATION_ALLOWED);
            if (names.containsKey(call.number())) {
                row.put(Calls.CACHED_NAME, names.get(call.number()));
                row.put(Calls.CACHED_NUMBER_TYPE, (long) Phone.TYPE_HOME);
            }
            row.put(Calls.NEW, 0L);
            row.put(Calls.IS_READ, 1L);
            row.put(Calls.FEATURES, 0L);
            // the call table is the voicemail table too: the phone app asks for rows that are not deleted
            zero(row, "deleted", "dirty", "backed_up", "restored", "archived", "is_omtp_voicemail",
                    "transcription_state", "block_reason", "missed_reason", "priority", "phone_account_hidden",
                    "photo_id", "is_business_call", "is_call_log_phone_account_migration_pending");
            row.put("post_dial_digits", "");
            row.put("via_number", "");
            row.put("add_for_all_users", 1L);
            calls.add(row);
        }
        return Map.of("calls", calls);
    }

    /** The factory makes no thread (no message text has a source without a world), so both tables stay empty. */
    public static Map<String, List<Map<String, Object>>> messages(TripwirePersona persona) {
        return Map.of("sms", List.of(), "threads", List.of());
    }

    public static Map<String, List<Map<String, Object>>> calendar(TripwirePersona persona) {
        Map<String, Object> calendar = new LinkedHashMap<>();
        calendar.put(Calendars._ID, CALENDAR_ID);
        calendar.put(Calendars.ACCOUNT_NAME, "local");
        calendar.put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL);
        calendar.put(Calendars.OWNER_ACCOUNT, "local");
        calendar.put(Calendars.CALENDAR_DISPLAY_NAME, "");
        calendar.put(Calendars.CALENDAR_ACCESS_LEVEL, (long) Calendars.CAL_ACCESS_OWNER);
        calendar.put(Calendars.CALENDAR_TIME_ZONE, UTC);
        calendar.put(Calendars.VISIBLE, 1L);
        calendar.put(Calendars.SYNC_EVENTS, 1L);
        zero(calendar, "deleted");
        calendar.put("canOrganizerRespond", 1L);
        calendar.put("canModifyTimeZone", 1L);
        calendar.put("maxReminders", 5L);
        calendar.put("allowedReminders", "0,1");

        List<Map<String, Object>> events = new ArrayList<>();
        List<Map<String, Object>> instances = new ArrayList<>();
        for (int i = 0; i < persona.events().size(); i++) {
            CalEvent event = persona.events().get(i);
            long id = i + 1L;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put(Events._ID, id);
            row.put(Events.CALENDAR_ID, CALENDAR_ID);
            row.put(Events.TITLE, event.title());
            row.put(Events.DTSTART, event.start().toEpochMilli());
            row.put(Events.DTEND, event.end().toEpochMilli());
            row.put(Events.ALL_DAY, event.allDay() ? 1L : 0L);
            row.put(Events.EVENT_TIMEZONE, UTC);
            row.put(Events.EVENT_LOCATION, event.place());
            row.put(Events.DESCRIPTION, event.description());
            row.put(Events.DELETED, 0L);
            row.put(Events.HAS_ALARM, 0L);
            row.put(Calendars.VISIBLE, 1L);
            // calendar apps hide declined events with selfAttendeeStatus != 2
            zero(row, "selfAttendeeStatus", "accessLevel", "availability", "hasExtendedProperties", "hasAttendeeData",
                    "guestsCanModify");
            row.put("guestsCanInviteOthers", 1L);
            row.put("guestsCanSeeGuests", 1L);
            events.add(row);

            Map<String, Object> instance = new LinkedHashMap<>(row);
            instance.put(Instances.EVENT_ID, id);
            instance.put(Instances.BEGIN, event.start().toEpochMilli());
            instance.put(Instances.END, event.end().toEpochMilli());
            instance.put(Instances.START_DAY, julianDay(event.start()));
            // the end is exclusive: the last day is the one that holds the instant before it
            instance.put(Instances.END_DAY, julianDay(event.end().minusMillis(1)));
            instance.put(Instances.START_MINUTE, 0L);
            instance.put(Instances.END_MINUTE, 1440L);
            instances.add(instance);
        }
        return Map.of("calendars", List.of(calendar), "events", events, "instances", instances);
    }

    private static long julianDay(Instant at) {
        return at.atZone(ZoneOffset.UTC).toLocalDate().toEpochDay() + JULIAN_EPOCH_DAY;
    }

    /**
     * The CREATE TABLE of the rows plus every column a provider may be asked for, so that a valid projection reads NULL
     * and not an error. A column with values gets their type, so that a selection argument compares as in the real table.
     */
    public static String createTable(String table, List<Map<String, Object>> rows, Collection<String> asked) {
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("_id", "INTEGER PRIMARY KEY");
        for (Map<String, Object> row : rows) {
            row.forEach((name, value) -> columns.putIfAbsent(name, value instanceof Long ? "INTEGER" : "TEXT"));
        }
        // SQLite column names ignore case
        Map<String, String> seen = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        seen.putAll(columns);
        for (String name : asked) {
            if (seen.put(name, "") == null) {
                columns.putIfAbsent(name, "");
            }
        }
        StringJoiner sql = new StringJoiner(", ", "CREATE TABLE " + quote(table) + " (", ")");
        columns.forEach((name, type) -> sql.add(type.isEmpty() ? quote(name) : quote(name) + " " + type));
        return sql.toString();
    }

    private static String quote(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }
}
