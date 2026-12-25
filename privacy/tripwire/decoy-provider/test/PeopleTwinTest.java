package com.android.providers.contacts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;

import android.Manifest;
import android.accounts.Account;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.pm.GosPackageState;
import android.content.pm.ProviderInfo;
import android.content.pm.UserProperties;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.Contacts;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.RawContacts;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.decoy.content.TripwirePersona;
import org.oblivios.decoy.content.TripwirePersonaFactory;
import org.oblivios.decoy.content.country.Packs;
import org.oblivios.decoy.content.surface.Contact;
import org.oblivios.tripwire.decoy.ServedApp;
import org.oblivios.tripwire.decoy.TripwireDecoy;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.shadows.ShadowApplicationPackageManager;
import org.robolectric.shadows.ShadowUserManager;
import org.robolectric.util.ReflectionHelpers;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The same people twice: written by an app into the real contacts provider, and served by the decoy. The same questions
 * to both have to give the same answers, column by column (ADR-524).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = android.app.Application.class,
        shadows = {PeopleTwinTest.Packages.class, PeopleTwinTest.Users.class, PeopleTwinTest.Scopes.class,
                ServedApp.Services.class})
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class PeopleTwinTest {
    @Implements(className = "android.app.ApplicationPackageManager")
    public static class Packages extends ShadowApplicationPackageManager {
        @Implementation
        protected List<ProviderInfo> queryContentProviders(String process, int uid, int flags, String key) { return List.of(); }
    }

    @Implements(UserManager.class)
    public static class Users extends ShadowUserManager {
        @Implementation protected UserProperties getUserProperties(UserHandle user) { return new UserProperties.Builder().build(); }
    }

    @Implements(GosPackageState.class)
    public static class Scopes {
        @Implementation protected static GosPackageState get(String name, UserHandle user) { return GosPackageState.DEFAULT; }
    }

    public static final class Real extends SynchronousContactsProvider2 {
        @Override protected Locale getLocale() { return Locale.getDefault(); }

        /** No account, as the people below: the old way to ask sees the people of the default account only. */
        @Override protected Account getDefaultAccount() { return null; }
    }

    /** Values that the provider makes up for each row; both have to have one, and the same one in each table. */
    private static final Set<String> MADE = Set.of("_id", "contact_id", "raw_contact_id", "name_raw_contact_id", "lookup",
            "data_id", "contact_last_updated_timestamp", "database_creation_timestamp");

    private Real mProvider;
    private TripwirePersona mPersona;
    private final TreeMap<String, String> mDifferent = new TreeMap<>();
    private int mAsked;
    private int mRows;

    @Before public void setUp() throws Exception {
        ServedApp.install(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS);
        mProvider = new Real();
        ProviderInfo info = new ProviderInfo();
        info.authority = "contacts;" + ContactsContract.AUTHORITY;
        mProvider.attachInfoForTesting(RuntimeEnvironment.getApplication(), info);
        mProvider.wipeData();  // its database is one for all tests of a run
        mPersona = TripwirePersonaFactory.make(ServedApp.SEED, Packs.forDevice("nl", ZoneId.systemDefault(), Locale.getDefault()),
                Instant.now()).orElseThrow();
        for (Contact contact : mPersona.contacts()) {
            long raw = ContentUris.parseId(mProvider.insert(RawContacts.CONTENT_URI, new ContentValues()));
            ContentValues name = new ContentValues();
            name.put(Data.RAW_CONTACT_ID, raw);
            name.put(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE);
            name.put(StructuredName.DISPLAY_NAME, contact.label());
            mProvider.insert(Data.CONTENT_URI, name);
            ContentValues phone = new ContentValues();
            phone.put(Data.RAW_CONTACT_ID, raw);
            phone.put(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE);
            phone.put(Phone.NUMBER, contact.numbers().get(0).stored());
            phone.put(Phone.TYPE, Phone.TYPE_HOME);
            mProvider.insert(Data.CONTENT_URI, phone);
        }
    }

    /** One answer, as an app gets it: the columns, and the rows in the words of their columns. */
    private record Answer(String fails, List<String> columns, List<Map<String, String>> rows, String extras) {}

    private Answer ask(boolean served, String path, String[] projection, String selection, String[] args, String order) throws Exception {
        return ServedApp.as(mProvider, served, () -> {
            try (Cursor c = mProvider.query(Uri.parse("content://com.android.contacts/" + path), projection, selection, args, order)) {
                if (c == null) return new Answer("no cursor", List.of(), List.of(), "");
                List<Map<String, String>> rows = new ArrayList<>();
                while (c.moveToNext()) {
                    Map<String, String> row = new LinkedHashMap<>();
                    for (int i = 0; i < c.getColumnCount(); i++) {
                        String type = switch (c.getType(i)) {
                            case Cursor.FIELD_TYPE_NULL -> "";
                            case Cursor.FIELD_TYPE_INTEGER -> "int ";
                            case Cursor.FIELD_TYPE_STRING -> "text ";
                            default -> "other ";
                        };
                        row.put(c.getColumnName(i), type.isEmpty() ? "null" : MADE.contains(c.getColumnName(i)) ? type + "made" : type + c.getString(i));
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
                return new Answer("throws " + e.getClass().getSimpleName() + " " + e.getMessage(), List.of(), List.of(), "");
            }
        });
    }

    private void differ(String what, Object real, Object decoy) {
        if (!Objects.equals(real, decoy)) mDifferent.putIfAbsent(what, ("real " + real + " | decoy " + decoy).replace("\n", ""));
    }

    /** The same question to both; label names it without the ids, which differ. */
    private void compare(String label, String realPath, String decoyPath, String[] projection, String selection, String[] args, String order)
            throws Exception {
        int told = ServedApp.sTold;
        Answer real = ask(false, realPath, projection, selection, args, order);
        Answer decoy = ask(true, decoyPath, projection, selection, args, order);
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

    private String value(boolean served, String path, String column, String name) throws Exception {
        return ServedApp.as(mProvider, served, () -> {
            try (Cursor c = mProvider.query(Uri.parse("content://com.android.contacts/" + path), new String[] {column},
                    "display_name = ?", new String[] {name}, null)) {
                if (!c.moveToFirst()) throw new AssertionError(name + " is not in " + path + ", served " + served);
                return c.getString(0);
            }
        });
    }

    private static String[] all(String map) {
        return ReflectionHelpers.callInstanceMethod((Object) ReflectionHelpers.getStaticField(ContactsProvider2.class, map), "getColumnNames");
    }

    private static final String ROW = "content://com.android.contacts/data/";
    private static final String OLD_ROW = "content://contacts/contact_methods/";

    /** The type of each data row, as a query gives it. */
    private Map<Long, String> rows(boolean served) throws Exception {
        return ServedApp.as(mProvider, served, () -> {
            Map<Long, String> rows = new TreeMap<>();
            try (Cursor c = mProvider.query(Data.CONTENT_URI, new String[] {Data._ID, Data.MIMETYPE}, null, null, null)) {
                while (c.moveToNext()) rows.put(c.getLong(0), c.getString(1));
            }
            return rows;
        });
    }

    private String type(boolean served, String uri) throws Exception {
        return ServedApp.as(mProvider, served, () -> mProvider.getType(Uri.parse(uri)));
    }

    /** An address of a person of the owner; the old way to ask knows no phone numbers here. */
    private long addEmail() throws Exception {
        ContentValues email = new ContentValues();
        email.put(Data.RAW_CONTACT_ID, value(false, "raw_contacts", "_id", mPersona.contacts().get(0).label()));
        email.put(Data.MIMETYPE, Email.CONTENT_ITEM_TYPE);
        email.put(Email.ADDRESS, "a@example.org");
        return ContentUris.parseId(mProvider.insert(Data.CONTENT_URI, email));
    }

    @Test public void otherAppIsToldTheTypeOfARow() throws Exception {
        long email = addEmail();
        String person = value(false, "raw_contacts", "_id", mPersona.contacts().get(0).label());
        assertEquals(Email.CONTENT_ITEM_TYPE, type(false, ROW + email));
        assertEquals("vnd.android.cursor.item/email", type(false, OLD_ROW + email));
        assertEquals("vnd.android.cursor.item/email", type(false, "content://contacts/people/" + person + "/contact_methods/" + email));
    }

    /** TW2-REV-36: the type of a row is read from the row. */
    @Test public void servedAppIsToldTheTypesOfTheDecoy() throws Exception {
        addEmail();
        Map<Long, String> real = rows(false);
        Map<Long, String> decoy = rows(true);
        TreeSet<Long> ids = new TreeSet<>(real.keySet());
        ids.addAll(decoy.keySet());
        ids.add(ids.last() + 1);
        List<String> wrong = new ArrayList<>();
        int told = ServedApp.sTold;
        for (long id : ids) {
            assertEquals("another app", real.get(id), type(false, ROW + id));
            String type = type(true, ROW + id);
            if (!Objects.equals(decoy.get(id), type)) wrong.add("data/" + id + " " + type);
            type = type(true, OLD_ROW + id);
            if (type != null) wrong.add("contact_methods/" + id + " " + type);
        }
        assertEquals(List.of(), wrong);
        assertEquals("the decoy told of each", told + 2 * ids.size(), ServedApp.sTold);
        assertEquals("known from the address", "vnd.android.cursor.item/person", type(true, "content://contacts/people/1"));
    }

    /** The words of the answer to an app that opens a row as this type; without the id, which differs. */
    private String opened(boolean served, long id, String filter) throws Exception {
        return ServedApp.as(mProvider, served, () -> {
            try {
                return "file " + mProvider.openTypedAssetFile(Uri.parse(ROW + id), filter, null);
            } catch (Exception e) {
                return (e.getClass().getSimpleName() + " " + e.getMessage()).replace(ROW + id, "row");
            }
        });
    }

    /** Attacks on TW2-REV-36: the type by an open that asks for one, and by an address with parameters. */
    @Test public void servedAppFindsNoTypeInOtherWays() throws Exception {
        long email = addEmail();
        long unused = email + 1;
        for (String filter : List.of(Email.CONTENT_ITEM_TYPE, "vnd.android.cursor.item/*", Phone.CONTENT_ITEM_TYPE, "*/*")) {
            assertEquals(filter, opened(true, unused, filter), opened(true, email, filter));
        }
        assertNotEquals("another app", opened(false, unused, Email.CONTENT_ITEM_TYPE), opened(false, email, Email.CONTENT_ITEM_TYPE));
        long decoy = Long.parseLong(value(true, "data/phones", "_id", mPersona.contacts().get(0).label()));
        for (String more : List.of("", "?limit=0", "?directory=0", "?limit=x")) {
            assertEquals(more, Email.CONTENT_ITEM_TYPE, type(false, ROW + email + more));
            assertEquals(more, null, type(true, ROW + email + more));
            assertEquals(more, Phone.CONTENT_ITEM_TYPE, type(true, ROW + decoy + more));
        }
    }

    /** The provider itself, which the framework asks for a share screen, and an app after Tripwire was turned off. */
    @Test public void othersKeepTheTypeWhileAnAppIsServed() throws Exception {
        long email = addEmail();
        assertEquals(null, type(true, ROW + email));
        assertEquals(Email.CONTENT_ITEM_TYPE, mProvider.getType(Uri.parse(ROW + email)));
        assertEquals("vnd.android.cursor.item/email", mProvider.getType(Uri.parse(OLD_ROW + email)));
        assertEquals(Email.CONTENT_ITEM_TYPE, type(false, ROW + email));
    }

    /** A decoy that fails is no reason to answer from the real rows. */
    @Test public void failingDecoyTellsNoRealType() throws Exception {
        long email = addEmail();
        type(true, ROW + email);
        Map<?, SQLiteDatabase> decoys = ReflectionHelpers.getStaticField(TripwireDecoy.class, "sDatabases");
        decoys.values().forEach(SQLiteDatabase::close);
        try {
            assertThrows(IllegalStateException.class, () -> type(true, ROW + email));
        } finally {
            decoys.clear();
        }
    }

    /** ADR-530: nor is it told when the activity manager asks, which names nobody. */
    @Test public void nobodyIsToldTheTypeOfARow() throws Exception {
        long email = addEmail();
        String person = value(false, "raw_contacts", "_id", mPersona.contacts().get(0).label());
        List<String> wrong = new ArrayList<>();
        for (String uri : List.of(ROW + email, OLD_ROW + email, "content://contacts/people/" + person + "/contact_methods/" + email)) {
            String type = ServedApp.typeForNobody(mProvider, uri);
            if (type != null) wrong.add(uri + " " + type);
        }
        assertEquals(List.of(), wrong);
        assertEquals(Contacts.CONTENT_TYPE, ServedApp.typeForNobody(mProvider, "content://com.android.contacts/contacts"));
        assertEquals(Contacts.CONTENT_ITEM_TYPE, ServedApp.typeForNobody(mProvider, "content://com.android.contacts/contacts/1"));
        assertEquals("vnd.android.cursor.item/person", ServedApp.typeForNobody(mProvider, "content://contacts/people/1"));
    }

    @Test public void sameQuestionsSameAnswers() throws Exception {
        String[] contacts = all("sContactsProjectionMap");
        String[] raw = all("sRawContactsProjectionMap");
        String[] data = all("sDataProjectionMap");
        String[] lookup = all("sPhoneLookupProjectionMap");
        Contact who = mPersona.contacts().get(3);
        String name = who.label();
        String[] id = {value(false, "contacts", "_id", name), value(true, "contacts", "_id", name)};
        String[] key = {value(false, "contacts", "lookup", name), value(true, "contacts", "lookup", name)};
        String[] rawId = {value(false, "raw_contacts", "_id", name), value(true, "raw_contacts", "_id", name)};
        String[] dataId = {value(false, "data/phones", "_id", name), value(true, "data/phones", "_id", name)};

        for (String[] projection : new String[][] {null, contacts}) {
            String as = projection == null ? " default" : "";
            compare("contacts" + as, "contacts", "contacts", projection, null, null, "display_name");
            compare("contacts/#" + as, "contacts/" + id[0], "contacts/" + id[1], projection, null, null, null);
            compare("contacts/lookup/*" + as, "contacts/lookup/" + key[0], "contacts/lookup/" + key[1], projection, null, null, null);
            compare("contacts/lookup/*/#" + as, "contacts/lookup/" + key[0] + "/" + id[0], "contacts/lookup/" + key[1] + "/" + id[1], projection, null, null, null);
        }
        for (String[] projection : new String[][] {null, data}) {
            String as = projection == null ? " default" : "";
            compare("contacts/#/data" + as, "contacts/" + id[0] + "/data", "contacts/" + id[1] + "/data", projection, null, null, "mimetype");
            compare("contacts/lookup/*/data" + as, "contacts/lookup/" + key[0] + "/data", "contacts/lookup/" + key[1] + "/data", projection, null, null, "mimetype");
            compare("contacts/lookup/*/#/data" + as, "contacts/lookup/" + key[0] + "/" + id[0] + "/data", "contacts/lookup/" + key[1] + "/" + id[1] + "/data", projection, null, null, "mimetype");
            compare("data" + as, "data", "data", projection, null, null, "display_name, mimetype");
            compare("data/#" + as, "data/" + dataId[0], "data/" + dataId[1], projection, null, null, null);
            compare("data/phones" + as, "data/phones", "data/phones", projection, null, null, "display_name");
            compare("data/phones/#" + as, "data/phones/" + dataId[0], "data/phones/" + dataId[1], projection, null, null, null);
            compare("data/emails" + as, "data/emails", "data/emails", projection, null, null, null);
        }
        for (String[] projection : new String[][] {null, raw}) {
            String as = projection == null ? " default" : "";
            compare("raw_contacts" + as, "raw_contacts", "raw_contacts", projection, null, null, "display_name");
            compare("raw_contacts/#" + as, "raw_contacts/" + rawId[0], "raw_contacts/" + rawId[1], projection, null, null, null);
        }
        for (String[] projection : new String[][] {null, lookup}) {
            String as = projection == null ? " default" : "";
            for (String number : List.of(who.numbers().get(0).stored(), who.numbers().get(0).e164(), "0201234567", "112", "", "x")) {
                compare("phone_lookup/" + number.length() + as, "phone_lookup/" + Uri.encode(number), "phone_lookup/" + Uri.encode(number), projection, null, null, null);
            }
        }
        compare("provider_status", "provider_status", "provider_status", null, null, null, null);
        for (String order : List.of("sort_key", "sort_key_alt", "display_name COLLATE LOCALIZED ASC", "display_name COLLATE NOCASE DESC", "phonebook_bucket, sort_key")) {
            compare("order " + order, "contacts", "contacts", new String[] {"display_name"}, null, null, order);
        }
        for (String more : List.of("limit=2", "directory=0", "directory=1", "directory=7", "address_book_index_extras=true",
                "account_name=me&account_type=org.example", "distinct=true", "has_phone_number=1", "caller_is_syncadapter=true", "strequent_phone_only=true",
                "visible_contacts_only=true", "remove_duplicate_entries=true")) {
            for (String table : List.of("contacts", "raw_contacts", "data", "data/phones")) {
                compare(table + "?" + more, table + "?" + more, table + "?" + more, new String[] {"display_name"}, null, null, "display_name");
            }
        }
        compare("count", "contacts", "contacts", new String[] {"_count"}, null, null, null);
        compare("unknown column", "contacts", "contacts", new String[] {"nothing"}, null, null, null);
        compare("missing", "contacts/999999", "contacts/999999", null, null, null, null);
        System.out.println("PROBE " + mAsked + " questions, " + mRows + " real rows, " + mDifferent.size() + " differences");
        mDifferent.forEach((what, how) -> System.out.println("PROBE " + what + ": " + how));
        if (!mDifferent.isEmpty()) throw new AssertionError(mDifferent.size() + " differences");
    }
}
