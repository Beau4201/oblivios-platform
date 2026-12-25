package com.android.providers.contacts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.accounts.Account;
import android.content.ContentProvider;
import android.content.ContentProviderOperation;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.UriMatcher;
import android.content.pm.GosPackageState;
import android.content.pm.ProviderInfo;
import android.content.pm.UserInfo;
import android.content.pm.UserProperties;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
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
import android.provider.ContactsContract.Directory;
import android.provider.ContactsContract.Profile;
import android.provider.ContactsContract.RawContacts;
import android.provider.DeviceConfig;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.decoy.content.TripwirePersona;
import org.oblivios.decoy.content.TripwirePersonaFactory;
import org.oblivios.decoy.content.country.Packs;
import org.oblivios.decoy.content.surface.Contact;
import org.oblivios.tripwire.decoy.ServedApp;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.shadows.ShadowApplicationPackageManager;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowUserManager;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
        @Implementation protected boolean isPackageStopped(String name) { return false; }
    }

    /** The owner, with a work profile or as a profile that reads the people of its parent when a test says so. */
    @Implements(UserManager.class)
    public static class Users extends ShadowUserManager {
        static boolean sWork;
        static boolean sParent;

        @Implementation protected UserProperties getUserProperties(UserHandle user) {
            return new UserProperties.Builder().setUseParentsContacts(sParent).build();
        }
        @Implementation protected List<UserInfo> getUsers() {
            UserInfo owner = new UserInfo(0, "owner", UserInfo.FLAG_ADMIN);
            return sWork ? List.of(owner, new UserInfo(WORK, "work", null, UserInfo.FLAG_MANAGED_PROFILE | UserInfo.FLAG_PROFILE,
                    UserManager.USER_TYPE_PROFILE_MANAGED)) : List.of(owner);
        }
        @Implementation protected UserInfo getProfileParent(int user) {
            return user == WORK ? new UserInfo(0, "owner", UserInfo.FLAG_ADMIN) : null;
        }
    }

    @Implements(GosPackageState.class)
    public static class Scopes {
        @Implementation protected static GosPackageState get(String name, UserHandle user) { return GosPackageState.DEFAULT; }
    }

    /** Databases of its own for each test, filled as on a new phone: the first person has the first id, as in the decoy. */
    public static final class Real extends SynchronousContactsProvider2 {
        boolean mBroken;
        String mCountry = "NL";

        /** The last step of making a decoy asks this one, for its search index. */
        @Override public DataRowHandler getDataRowHandler(String type) {
            if (mBroken) throw new IllegalStateException("broken");
            return super.getDataRowHandler(type);
        }

        @Override protected Locale getLocale() { return Locale.getDefault(); }

        /** No account, as the people below: the old way to ask sees the people of the default account only. */
        @Override protected Account getDefaultAccount() { return null; }

        @Override public ContactsDatabaseHelper newDatabaseHelper(Context context) {
            return new ContactsDatabaseHelper(context, null, true, false) {
                @Override public String getCurrentCountryIso() { return mCountry; }
            };
        }

        @Override public ProfileProvider newProfileProvider() {
            return new ProfileProvider(this) {
                @Override protected ProfileDatabaseHelper newDatabaseHelper(Context context) {
                    return ProfileDatabaseHelper.getNewInstanceForTest(context, null);
                }
            };
        }

        @Override public void wipeData() {}

        @Override protected boolean isAppAllowedToUseParentUsersContacts(String name) { return true; }
    }

    /** Another provider that the real one asks: a directory of the owner, or the contacts of the work profile. */
    public static final class Other extends ContentProvider {
        static int sAsked;

        @Override public boolean onCreate() { return true; }
        @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
            sAsked++;
            MatrixCursor rows = new MatrixCursor(projection == null ? new String[] {"_id", "contact_id", "lookup", "photo_id", "display_name"} : projection);
            Object[] row = new Object[rows.getColumnCount()];
            Arrays.fill(row, SECRET);
            rows.addRow(row);
            return rows;
        }
        @Override public String getType(Uri uri) { return null; }
        @Override public Uri insert(Uri uri, ContentValues values) { return null; }
        @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
        @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
    }

    /** Differs by the moment of writing; both have to have one. */
    private static final Set<String> TIMES = Set.of("database_creation_timestamp");
    private static final int WORK = 10;
    private static final String SECRET = "4711";
    private static final String NEW = "content://com.android.contacts/";
    private static final String LETTERS = Contacts.EXTRA_ADDRESS_BOOK_INDEX + "=true";

    private Real mProvider;
    private TripwirePersona mPersona;
    private final TreeMap<String, String> mDifferent = new TreeMap<>();
    private int mAsked;
    private int mRows;

    @Before public void setUp() throws Exception {
        Users.sWork = false;
        Users.sParent = false;
        ServedApp.install(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS);
        mProvider = new Real();
        ProviderInfo info = new ProviderInfo();
        info.authority = "contacts;" + ContactsContract.AUTHORITY;
        mProvider.attachInfoForTesting(RuntimeEnvironment.getApplication(), info);
        mProvider.getContactDirectoryManagerForTest().scanAllPackages(true);
        FastScrollingIndexCache.getInstance(RuntimeEnvironment.getApplication()).invalidate();  // one for all tests of a run
        mPersona = TripwirePersonaFactory.make(ServedApp.SEED, Packs.forDevice("nl", ZoneId.systemDefault(), Locale.getDefault()),
                Instant.now()).orElseThrow();
        for (Contact contact : mPersona.contacts()) add(contact);
    }

    /** One person of the persona, written on the day that it names and not on that of this test. */
    private void add(Contact contact) throws Exception {
        long before = System.currentTimeMillis();
        add(contact.label(), contact.numbers().get(0).stored());
        mProvider.getDatabaseHelper().getWritableDatabase().execSQL("UPDATE contacts SET contact_last_updated_timestamp = ?"
                + " WHERE contact_last_updated_timestamp >= ?", new Object[] {contact.changed().toEpochMilli(), before});
    }

    /** One person, as the contacts app writes one: in one batch. */
    private void add(String name, String number) throws Exception {
        ArrayList<ContentProviderOperation> batch = new ArrayList<>();
        batch.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI).withValues(new ContentValues()).build());
        batch.add(ContentProviderOperation.newInsert(Data.CONTENT_URI).withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE).withValue(StructuredName.DISPLAY_NAME, name).build());
        batch.add(ContentProviderOperation.newInsert(Data.CONTENT_URI).withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE).withValue(Phone.NUMBER, number)
                .withValue(Phone.TYPE, Phone.TYPE_HOME).build());
        mProvider.applyBatch(batch);
    }

    /** One answer, as an app gets it: the columns, and the rows in the words of their columns. */
    private record Answer(String fails, List<String> columns, List<Map<String, String>> rows, String extras) {}

    private Answer ask(boolean served, String uri, String[] projection, String selection, String[] args, String order) throws Exception {
        return ServedApp.as(mProvider, served, () -> {
            try (Cursor c = mProvider.query(Uri.parse(uri), projection, selection, args, order)) {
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
                        row.put(c.getColumnName(i), type.isEmpty() ? "null" : TIMES.contains(c.getColumnName(i)) ? type + "time"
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

    private void differ(String what, Object real, Object decoy) {
        if (!Objects.equals(real, decoy)) mDifferent.putIfAbsent(what, ("real " + real + " | decoy " + decoy).replace("\n", ""));
    }

    /** The same question to both. */
    private void compare(String uri, String[] projection, String selection, String[] args, String order) throws Exception {
        String label = uri + (projection == null ? "" : " " + projection.length + projection[0]) + (order == null ? "" : " by " + order);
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

    private void compared(int questions) {
        System.out.println("PROBE " + mAsked + " questions, " + mRows + " real rows, " + mDifferent.size() + " differences");
        mDifferent.forEach((what, how) -> System.out.println("PROBE " + what + ": " + how));
        if (!mDifferent.isEmpty()) throw new AssertionError(mDifferent.size() + " differences");
        assertTrue("only " + mAsked + " questions", mAsked >= questions);
    }

    private String value(boolean served, String path, String column, String name) throws Exception {
        return ServedApp.as(mProvider, served, () -> {
            try (Cursor c = mProvider.query(Uri.parse(NEW + path), new String[] {column},
                    "display_name = ?", new String[] {name}, null)) {
                if (!c.moveToFirst()) throw new AssertionError(name + " is not in " + path + ", served " + served);
                return c.getString(0);
            }
        });
    }

    private static String[] all(String map) {
        return ReflectionHelpers.callInstanceMethod((Object) ReflectionHelpers.getStaticField(ContactsProvider2.class, map), "getColumnNames");
    }

    private static final String ROW = NEW + "data/";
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

    /** The database that the decoy answers from; the first question makes it. */
    private ContactsDatabaseHelper helper() throws Exception {
        ask(true, NEW + "contacts", null, null, null, null);
        return helper(ServedApp.decoys().values().iterator().next());
    }

    /** By reflection, as the test also runs on the code before ADR-533, which has no TripwirePeople. */
    private static ContactsDatabaseHelper helper(Object people) {
        return ReflectionHelpers.getField(ReflectionHelpers.getField(people, "contacts"), "helper");
    }

    private SQLiteDatabase decoy() throws Exception {
        return helper().getWritableDatabase();
    }

    /** A decoy that fails is no reason to answer from the real rows, and the next app gets the real ones. */
    @Test public void failingDecoyTellsNothingReal() throws Exception {
        long email = addEmail();
        SQLiteDatabase decoy = decoy();
        decoy.execSQL("DROP VIEW view_contacts");
        decoy.execSQL("DROP VIEW view_data");
        decoy.execSQL("DROP TABLE data");
        for (String path : List.of("contacts", "contacts/1", "data", "data/phones", "contacts/strequent")) {
            Answer answer = ask(true, NEW + path, null, null, null, null);
            assertTrue(path + " " + answer, answer.fails != null && answer.fails.startsWith("throws SQLiteException"));
            contactsMode();
        }
        assertThrows(SQLiteException.class, () -> type(true, ROW + email));
        contactsMode();
        assertEquals(mPersona.contacts().size(), ask(false, NEW + "contacts", null, null, null, null).rows.size());
    }

    /** A decoy that cannot be made is no reason either; the next question tries again. */
    @Test public void unfinishedDecoyTellsNothingReal() throws Exception {
        mProvider.mBroken = true;
        Answer answer = ask(true, NEW + "contacts", null, null, null, null);
        assertEquals("throws IllegalStateException broken", answer.fails);
        contactsMode();
        assertEquals(0, ServedApp.decoys().size());
        assertEquals(mPersona.contacts().size(), ask(false, NEW + "contacts", null, null, null, null).rows.size());
        mProvider.mBroken = false;
        assertEquals(mPersona.contacts().size(), ask(true, NEW + "contacts", null, null, null, null).rows.size());
    }

    /** The thread of a served call is one of the real provider again. */
    private void contactsMode() {
        ThreadLocal<?> helper = ReflectionHelpers.getField(mProvider, "mDbHelper");
        assertSame(mProvider.getDatabaseHelper(), helper.get());
        assertEquals(false, mProvider.inProfileMode());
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
        assertEquals(Contacts.CONTENT_TYPE, ServedApp.typeForNobody(mProvider, NEW + "contacts"));
        assertEquals(Contacts.CONTENT_ITEM_TYPE, ServedApp.typeForNobody(mProvider, NEW + "contacts/1"));
        assertEquals("vnd.android.cursor.item/person", ServedApp.typeForNobody(mProvider, "content://contacts/people/1"));
    }

    private static void addresses(UriMatcher node, String path, Set<String> found) {
        String text = ReflectionHelpers.getField(node, "mText");
        String here = text == null ? "" : path.isEmpty() ? text : path + "/" + text;
        if (!here.isEmpty() && (int) ReflectionHelpers.getField(node, "mCode") != UriMatcher.NO_MATCH) found.add(here);
        for (UriMatcher child : ReflectionHelpers.<List<UriMatcher>>getField(node, "mChildren")) addresses(child, here, found);
    }

    /** Every address that the provider and its old API know, read from their matchers, with real values and with wrong ones. */
    private List<String> addresses() throws Exception {
        Set<String> known = new LinkedHashSet<>();
        addresses(ReflectionHelpers.getStaticField(ContactsProvider2.class, "sUriMatcher"), "", known);
        addresses(ReflectionHelpers.getStaticField(LegacyApiSupport.class, "sUriMatcher"), "", known);
        assertTrue("only " + known.size() + " addresses", known.size() > 160);
        Contact who = mPersona.contacts().get(1);
        List<String> texts = List.of(value(false, "contacts", "lookup", who.label()), who.label().substring(0, 3),
                Uri.encode(who.numbers().get(0).stored()), "x", "profile", "");
        List<String> ids = List.of("2", "4", "999999", String.valueOf(Profile.MIN_ID + 1));
        List<String> all = new ArrayList<>();
        for (String address : known) {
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

    @Test public void everyAddressTheSameAnswer() throws Exception {
        for (String uri : addresses()) {
            compare(uri, null, null, null, null);
            compare(uri, new String[] {"_id"}, "_id > ?", new String[] {"1"}, "_id DESC");
        }
        compared(1000);
    }

    @Test public void sameQuestionsSameAnswers() throws Exception {
        Contact who = mPersona.contacts().get(3);
        String key = value(false, "contacts", "lookup", who.label());
        Map<String, List<String>> maps = Map.of(
                "sContactsProjectionMap", List.of("contacts", "contacts/4", "contacts/lookup/" + key, "contacts/lookup/" + key + "/4"),
                "sDataProjectionMap", List.of("contacts/4/data", "contacts/lookup/" + key + "/data", "contacts/lookup/" + key + "/4/data",
                        "data", "data/8", "data/phones", "data/phones/8", "data/emails"),
                "sRawContactsProjectionMap", List.of("raw_contacts", "raw_contacts/4"),
                "sEntityProjectionMap", List.of("contacts/4/entities", "contacts/lookup/" + key + "/entities"),
                "sRawEntityProjectionMap", List.of("raw_contact_entities", "raw_contacts/4/entity"),
                "sPhoneLookupProjectionMap", List.of("phone_lookup/" + Uri.encode(who.numbers().get(0).stored()),
                        "phone_lookup/" + Uri.encode(who.numbers().get(0).e164()), "phone_lookup/0201234567", "phone_lookup/112",
                        "phone_lookup/", "phone_lookup/x", "phone_lookup_enterprise/" + Uri.encode(who.numbers().get(0).e164())));
        for (String map : maps.keySet()) {
            for (String path : maps.get(map)) compare(NEW + path, all(map), null, null, null);
        }
        for (String order : List.of("sort_key", "sort_key_alt", "display_name COLLATE LOCALIZED ASC", "display_name COLLATE NOCASE DESC", "phonebook_bucket, sort_key")) {
            compare(NEW + "contacts", new String[] {"display_name"}, null, null, order);
        }
        for (String more : List.of("limit=2", "limit=x", "directory=0", "directory=1", "directory=7", "directory=x", "directory=1000000000",
                LETTERS, "account_name=me&account_type=org.example", "account_name=me", "distinct=true", "type=call", "no_photo=true",
                "caller_is_syncadapter=true", "strequent_phone_only=true", "visible_contacts_only=true", "remove_duplicate_entries=true",
                "deferred_snippeting=true&snippet_args=[,],..,2", "snippet_args=[,],..,2", "search_phone_number=false", "search_display_name=false",
                "requested_mimetypes=vnd.android.cursor.item/name", "sip=1", "filter=J", "name_for_primary_account=me&type_for_primary_account=x")) {
            for (String table : List.of("contacts", "raw_contacts", "data", "data/phones", "contacts/filter/" + who.label().substring(0, 2),
                    "data/phones/filter/06", "data/callables", "contacts/strequent", "phone_lookup/" + Uri.encode(who.numbers().get(0).stored()))) {
                compare(NEW + table + "?" + more, new String[] {"display_name"}, null, null, "display_name");
                compare(NEW + table + "?" + more, null, null, null, null);
            }
        }
        for (String parts : List.of("data1=Jan%20van%20Dijk", "data2=Jan&data3=Dijk", "")) {
            compare(NEW + "complete_name?" + parts, null, null, null, null);
            compare(NEW + "complete_name?" + parts, new String[] {"data1", "data2", "data3", "data5"}, null, null, null);
        }
        compare(NEW + "contacts", new String[] {"_count"}, null, null, null);
        compare(NEW + "contacts", new String[] {"nothing"}, null, null, null);
        compare(NEW + "contacts", new String[] {"_id"}, "nothing = 1", null, null);
        compare(NEW + "contacts", new String[] {"_id"}, "1) OR (1", null, null);
        compare(NEW + "contacts", new String[] {"_id"}, null, null, "nothing");
        compare(NEW + "nothing", null, null, null, null);
        compared(300);
        // the time that the comparison leaves out: no contact is older than the database
        long oldest = mPersona.contacts().stream().mapToLong(c -> c.changed().toEpochMilli()).min().orElseThrow();
        assertEquals(oldest, ServedApp.as(mProvider, true, () -> {
            try (Cursor c = mProvider.query(Uri.parse(NEW + "provider_status"), new String[] {"database_creation_timestamp"}, null, null, null)) {
                c.moveToFirst();
                return c.getLong(0);
            }
        }).longValue());
    }

    /** TW2-REV-35: after a change of the languages both are filed again, also of a second one, which is not in the locale. */
    @Test public void sameAnswersInOtherLanguages() throws Exception {
        Answer dutch = ask(true, NEW + "contacts", null, null, null, "sort_key");
        for (String language : List.of("el-GR", "ja-JP", "ar-EG", "nl-NL and cs-CZ")) {
            Locale[] locales = Arrays.stream(language.split(" and ")).map(Locale::forLanguageTag).toArray(Locale[]::new);
            Locale.setDefault(locales[0]);
            ContactLocaleUtils.setLocaleForTest(locales);
            mProvider.getDatabaseHelper().setLocale(LocaleSet.newForTest(locales));
            mProvider.updateSearchIndexInBackground();
            FastScrollingIndexCache.getInstance(RuntimeEnvironment.getApplication()).invalidate();
            for (String uri : List.of("contacts", "raw_contacts", "data", "contacts?" + LETTERS, "contacts/strequent")) {
                compare(NEW + uri, null, null, null, uri.equals("contacts/strequent") ? null : "sort_key");
                compare(NEW + uri, null, null, null, null);
            }
            // Czech has no letter that these names begin with
            if (locales.length == 1) assertNotEquals(language, dutch, ask(true, NEW + "contacts", null, null, null, "sort_key"));
        }
        // TW2-REV-39, open: a real person keeps the key of the language in which the row was written
        assertTrue(mDifferent.keySet().removeIf(what -> what.endsWith(" .lookup")));
        compared(40);
        assertEquals("one decoy for each list of languages", 5, ServedApp.decoys().size());
    }

    private static int people(Answer letters) {
        String counts = letters.extras.replaceAll(".*COUNTS=\\[([^]]*)].*", "$1");
        return Arrays.stream(counts.split(", ")).mapToInt(Integer::parseInt).sum();
    }

    /** The letters of the list are kept for the next question: never those of the owner for a served app, nor the other way. */
    @Test public void lettersAreThoseOfTheOwnPeople() throws Exception {
        add("Zz Owner", "0612345678");
        int real = mPersona.contacts().size() + 1;
        for (boolean first : new boolean[] {false, true}) {
            String uri = NEW + "contacts?" + LETTERS + "&first=" + first;
            for (boolean served : new boolean[] {first, !first, first, !first}) {
                Answer letters = ask(served, uri, null, null, null, null);
                assertEquals(uri + " " + served, served ? real - 1 : real, letters.rows.size());
                assertEquals(uri + " " + served, letters.rows.size(), people(letters));
            }
        }
    }

    private static void other(String authority) {
        Other other = new Other();
        ProviderInfo info = new ProviderInfo();
        info.authority = authority;
        other.attachInfo(RuntimeEnvironment.getApplication(), info);
        ShadowContentResolver.registerProviderInternal(authority, other);
    }

    /** A directory that the owner has, asked for its number first by a served app: that may not hide it from the others. */
    @Test public void directoryOfTheOwnerStaysHidden() throws Exception {
        List<Answer> before = List.of(ask(true, NEW + "directories", null, null, null, null), ask(true, NEW + "directories/7", null, null, null, null),
                ask(true, NEW + "directories_enterprise", null, null, null, null));
        other("org.example.directory");
        mProvider.getDatabaseHelper().getWritableDatabase().execSQL(
                "INSERT INTO directories (_id, packageName, authority, displayName) VALUES (7, ?, 'org.example.directory', 'mine')",
                new Object[] {RuntimeEnvironment.getApplication().getPackageName()});
        mProvider.resetDirectoryCache();
        for (String path : List.of("contacts/filter/Jan", "phone_lookup/0201234567", "data/phones/filter/06")) {
            String uri = NEW + path + "?directory=7";
            for (boolean served : new boolean[] {true, false, true}) {
                int asked = Other.sAsked;
                Answer answer = ask(served, uri, new String[] {"display_name"}, null, null, null);
                assertEquals(path + " asks the directory", served ? asked : asked + 1, Other.sAsked);
                if (served) assertEquals("no cursor", answer.fails);
            }
        }
        assertEquals(before, List.of(ask(true, NEW + "directories", null, null, null, null), ask(true, NEW + "directories/7", null, null, null, null),
                ask(true, NEW + "directories_enterprise", null, null, null, null)));
    }

    /** What a served app gets on every address, also through a directory of the work profile. */
    private Map<String, Answer> served() throws Exception {
        Map<String, Answer> answers = new TreeMap<>();
        for (String uri : addresses()) {
            answers.put(uri, ask(true, uri, null, null, null, null));
            String work = uri + "?directory=" + (Directory.ENTERPRISE_DIRECTORY_ID_BASE);
            answers.put(work, ask(true, work, null, null, null, null));
        }
        return answers;
    }

    /** The owner changed something, and a served app gets the same. */
    private void servedAsBefore(Map<String, Answer> before) throws Exception {
        int asked = Other.sAsked;
        Map<String, Answer> after = served();
        assertEquals("another provider is asked", asked, Other.sAsked);
        before.forEach((uri, answer) -> differ(uri, answer, after.get(uri)));
        compared(0);
    }

    /** The addresses on which another app is told what the served one may not know. */
    private List<String> secrets() throws Exception {
        List<String> found = new ArrayList<>();
        for (String uri : addresses()) {
            for (String more : List.of("", "?directory=" + Directory.ENTERPRISE_DIRECTORY_ID_BASE)) {
                if (ask(false, uri + more, null, null, null, null).rows.toString().contains(SECRET)) found.add(uri + more);
            }
        }
        return found;
    }

    @Test public void workProfileStaysHidden() throws Exception {
        Map<String, Answer> before = served();
        other(WORK + "@" + ContactsContract.AUTHORITY);
        assertEquals(List.of(), secrets());
        Users.sWork = true;
        List<String> real = secrets();
        assertTrue("the work profile answers on " + real, real.size() > 5);
        servedAsBefore(before);
    }

    @Test public void peopleOfTheOwnerStayHidden() throws Exception {
        Map<String, Answer> before = served();
        add(SECRET, "+31" + SECRET + "11111");
        add(SECRET, mPersona.contacts().get(1).numbers().get(0).stored());  // the same person, so the provider suggests
        List<String> real = secrets();
        assertTrue("the owner answers on " + real, real.size() > 10 && real.contains("content://contacts/people")
                && real.contains(NEW + "contacts/2/suggestions"));
        servedAsBefore(before);
    }

    /** Matched by the rule for numbers that the provider has now. */
    @Test public void newRuleForNumbersGivesANewDecoy() throws Exception {
        ContactsDatabaseHelper real = mProvider.getDatabaseHelper();
        decoy();
        String key = ReflectionHelpers.getStaticField(ContactsDatabaseHelper.class, "USE_STRICT_PHONE_NUMBER_COMPARISON_KEY");
        DeviceConfig.setProperty(DeviceConfig.NAMESPACE_CONTACTS_PROVIDER, key, "true", false);
        real.updateUseStrictPhoneNumberComparison();
        assertEquals("1", real.getUseStrictPhoneNumberComparisonParameter());
        ask(true, NEW + "contacts", null, null, null, null);
        Set<String> rules = new TreeSet<>();
        for (Object people : ServedApp.decoys().values()) {
            ContactsDatabaseHelper decoy = helper(people);
            rules.add(decoy.getUseStrictPhoneNumberComparisonParameter() + " " + decoy.getMinMatchParameter());
        }
        assertEquals(Set.of("0 " + real.getMinMatchParameter(), "1 " + real.getMinMatchParameter()), rules);
    }

    private static Contact named(String label, Contact like) {
        return new Contact(like.id() + label, label, like.numbers(), like.emails(), like.company(), like.title(), like.note(), like.starred(),
                like.group(), like.birthday(), like.ringtone(), like.created(), like.changed(), like.origin());
    }

    /** The names of a persona are drawn, so two people can have the same one: the provider then touches the first of them too. */
    @Test public void sameNamesSameAnswers() throws Exception {
        List<Contact> people = new ArrayList<>(mPersona.contacts());
        for (Contact more : List.of(named(people.get(1).label(), people.get(2)), named("Zz Last", people.get(3)))) {
            people.add(more);
            add(more);
        }
        decoy();
        Map.Entry<Object, Object> made = ((Map<Object, Object>) ServedApp.decoys()).entrySet().iterator().next();
        made.setValue(ReflectionHelpers.callConstructor(made.getValue().getClass(), ClassParameter.from(ContactsProvider2.class, mProvider),
                ClassParameter.from(ContactsDatabaseHelper.class, mProvider.getDatabaseHelper()),
                ClassParameter.from(GlobalSearchSupport.class, ReflectionHelpers.getField(mProvider, "mGlobalSearchSupport")),
                ClassParameter.from(TripwirePersona.class, new TripwirePersona(people, List.of(), List.of(), List.of()))));
        for (String uri : addresses()) compare(uri, null, null, null, null);
        compared(700);
    }

    /** The people were met at home, also when the phone is abroad at the first question. */
    @Test public void numbersAreOfTheCountryOfThePeople() throws Exception {
        mProvider.mCountry = "FR";
        List<String> wanted = mPersona.contacts().stream().map(c -> "text " + c.numbers().get(0).e164()).toList();
        assertEquals(wanted, ask(true, NEW + "data/phones", new String[] {"data4"}, null, null, "_id").rows.stream().map(row -> row.get("data4")).toList());
        assertEquals("the country of the phone, not one that it follows itself", "FR", helper().getCurrentCountryIso());
    }

    @Test public void profileOfTheOwnerStaysHidden() throws Exception {
        Map<String, Answer> before = served();
        long raw = ContentUris.parseId(mProvider.insert(Profile.CONTENT_RAW_CONTACTS_URI, new ContentValues()));
        ContentValues name = new ContentValues();
        name.put(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE);
        name.put(StructuredName.DISPLAY_NAME, SECRET);
        mProvider.insert(Uri.parse(NEW + "profile/raw_contacts/" + raw + "/data"), name);
        List<String> real = secrets();
        assertTrue("the profile answers on " + real, real.size() > 5);
        servedAsBefore(before);
        contactsMode();
    }

    /** A profile of the phone that reads the people of its parent: the decoy answers, and the parent is not asked. */
    @Test public void parentIsNotAskedForAServedApp() throws Exception {
        Answer before = ask(true, NEW + "contacts", null, null, null, null);
        Users.sParent = true;
        assertEquals(0, ask(false, NEW + "contacts", null, null, null, null).rows.size());
        assertEquals(before, ask(true, NEW + "contacts", null, null, null, null));
    }

    /** An owner without people: the real status says so, and the served app has people. */
    @Test public void statusIsThatOfAListWithPeople() throws Exception {
        String uri = NEW + "provider_status";
        Answer full = ask(true, uri, null, null, null, null);
        mProvider.setProviderStatus(ReflectionHelpers.getStaticField(ContactsProvider2.class, "STATUS_NO_ACCOUNTS_NO_CONTACTS"));
        assertNotEquals(full, ask(false, uri, null, null, null, null));
        assertEquals(full, ask(true, uri, null, null, null, null));
    }

    private String database() {
        StringBuilder all = new StringBuilder();
        SQLiteDatabase db = mProvider.getDatabaseHelper().getReadableDatabase();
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

    /** ADR-470: the decoy is written by the code of the provider, and nothing of it reaches the database of the owner. */
    @Test public void nothingIsWrittenIntoTheRealDatabase() throws Exception {
        String before = database();
        assertTrue(before.length() > 10_000);
        ShadowContentResolver told = shadowOf(RuntimeEnvironment.getApplication().getContentResolver());
        int changes = told.getNotifiedUris().size();
        int broadcasts = shadowOf(RuntimeEnvironment.getApplication()).getBroadcastIntents().size();
        Map<?, ?> listeners = ReflectionHelpers.getStaticField(DeviceConfig.class, "sListeners");
        int listening = listeners.size();
        served();
        assertEquals("a listener keeps the decoy", listening, listeners.size());
        assertEquals(before, database());
        assertEquals("told of a change", changes, told.getNotifiedUris().size());
        assertEquals("told of a new database", broadcasts, shadowOf(RuntimeEnvironment.getApplication()).getBroadcastIntents().size());
    }

    @Test public void anotherAppHasOtherPeople() throws Exception {
        Answer first = ask(true, NEW + "contacts", null, null, null, null);
        ServedApp.sSeed++;
        assertNotEquals(first, ask(true, NEW + "contacts", null, null, null, null));
        ServedApp.sSeed--;
        assertEquals(first, ask(true, NEW + "contacts", null, null, null, null));
        assertEquals("one decoy for each", 2, ServedApp.decoys().size());
        for (int app = 0; app < 40; app++) {
            ServedApp.sSeed++;
            ask(true, NEW + "contacts", null, null, null, null);
            assertTrue("no more than 32 are kept", ServedApp.decoys().size() <= 32);
        }
    }
}
