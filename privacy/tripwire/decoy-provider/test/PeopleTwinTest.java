package com.android.providers.contacts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentProviderOperation;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.SyncAdapterType;
import android.content.pm.GosPackageState;
import android.content.pm.GosPackageStateFlag;
import android.content.pm.ProviderInfo;
import android.content.pm.UserInfo;
import android.content.pm.UserProperties;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.location.Country;
import android.location.CountryDetector;
import android.location.ICountryDetector;
import android.net.Uri;
import android.os.Bundle;
import android.os.LocaleList;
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
import android.util.ArrayMap;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.decoy.content.TripwirePersona;
import org.oblivios.decoy.content.TripwirePersonaFactory;
import org.oblivios.decoy.content.country.Packs;
import org.oblivios.decoy.content.surface.Contact;
import org.oblivios.tripwire.decoy.ServedApp;
import org.oblivios.tripwire.decoy.TripwireDecoy;
import org.oblivios.tripwire.decoy.Twin;
import org.oblivios.tripwire.decoy.Twin.Answer;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.shadows.ShadowAccountManager;
import org.robolectric.shadows.ShadowApplication;
import org.robolectric.shadows.ShadowApplicationPackageManager;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowPausedAsyncTask;
import org.robolectric.shadows.ShadowUserManager;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.io.File;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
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
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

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
        static boolean sOn;

        @Implementation protected static GosPackageState get(String name, UserHandle user) {
            return sOn ? new GosPackageState(1L << GosPackageStateFlag.CONTACT_SCOPES_ENABLED, 0, null, null) : GosPackageState.DEFAULT;
        }
    }

    /** Databases of its own for each test, filled as on a new phone: the first person has the first id, as in the decoy. */
    public static final class Real extends SynchronousContactsProvider2 {
        boolean mBroken;
        String mCountry = "NL";
        /** What waits for the start of the provider, or null when each task runs at once. */
        List<Integer> mWaiting;

        /** The size of a phone, and not the one that upstream tests with. */
        @Override public int getMaxDisplayPhotoDim() {
            return PhotoProcessor.getMaxDisplayPhotoSize();
        }

        @Override public int getMaxThumbnailDim() {
            return PhotoProcessor.getMaxThumbnailSize();
        }

        @Override protected void scheduleBackgroundTask(int task) {
            if (mWaiting == null) super.scheduleBackgroundTask(task);
            else mWaiting.add(task);
        }

        /** The thread of the background tasks gets its turn. */
        void start() {
            List<Integer> tasks = mWaiting;
            mWaiting = null;
            tasks.forEach(this::scheduleBackgroundTask);
        }

        @Override protected Locale getLocale() { return Locale.getDefault(); }

        /** No account, as the people below: the old way to ask sees the people of the default account only. */
        @Override protected Account getDefaultAccount() { return null; }

        @Override public ContactsDatabaseHelper newDatabaseHelper(Context context) {
            return new ContactsDatabaseHelper(context, null, true, false) {
                /** Making a decoy asks this one. */
                @Override public String getCurrentCountryIso() {
                    if (mBroken) {
                        mBroken = false;  // once: the start of the decoy fails, and what comes after it would not
                        throw new IllegalStateException("broken");
                    }
                    return mCountry;
                }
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
    private Twin mTwin;
    private final List<Runnable> mPipes = new ArrayList<>();

    @Before public void setUp() throws Exception {
        ServedApp.install(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS);
        LocaleList.setDefault(new LocaleList(Locale.getDefault()));
        mPersona = persona();
        mProvider = people(mPersona);
        mTwin = new Twin(mProvider, TIMES);
    }

    static TripwirePersona persona() {
        return TripwirePersonaFactory.make(ServedApp.SEED, Packs.forDevice("nl", ZoneId.systemDefault(), Locale.getDefault()),
                Instant.now()).orElseThrow();
    }

    /** The real provider with the people of the persona. */
    static Real people(TripwirePersona persona) throws Exception {
        Users.sWork = false;
        Users.sParent = false;
        Scopes.sOn = false;
        Real provider = new Real();
        ProviderInfo info = new ProviderInfo();
        info.authority = "contacts;" + ContactsContract.AUTHORITY;
        provider.attachInfoForTesting(RuntimeEnvironment.getApplication(), info);
        provider.getContactDirectoryManagerForTest().scanAllPackages(true);
        FastScrollingIndexCache.getInstance(RuntimeEnvironment.getApplication()).invalidate();  // one for all tests of a run
        for (Contact contact : persona.contacts()) add(provider, contact);
        return provider;
    }

    /** One person of the persona, written on the day that it names and not on that of this test. */
    private static void add(Real provider, Contact contact) throws Exception {
        long before = System.currentTimeMillis();
        add(provider, contact.label(), contact.numbers().get(0).stored());
        provider.getDatabaseHelper().getWritableDatabase().execSQL("UPDATE contacts SET contact_last_updated_timestamp = ?"
                + " WHERE contact_last_updated_timestamp >= ?", new Object[] {contact.changed().toEpochMilli(), before});
    }

    /** One person, as the contacts app writes one: in one batch. */
    private static void add(Real provider, String name, String number) throws Exception {
        ArrayList<ContentProviderOperation> batch = new ArrayList<>();
        batch.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI).withValues(new ContentValues()).build());
        batch.add(ContentProviderOperation.newInsert(Data.CONTENT_URI).withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE).withValue(StructuredName.DISPLAY_NAME, name).build());
        batch.add(ContentProviderOperation.newInsert(Data.CONTENT_URI).withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE).withValue(Phone.NUMBER, number)
                .withValue(Phone.TYPE, Phone.TYPE_HOME).build());
        provider.applyBatch(batch);
    }

    /** The provider as an app calls it. */
    private ServedApp.Door app() {
        return new ServedApp.Door(mProvider);
    }

    private Answer ask(boolean served, String uri, String[] projection, String selection, String[] args, String order) throws Exception {
        return mTwin.ask(served, uri, projection, selection, args, order);
    }

    private void compare(String uri, String[] projection, String selection, String[] args, String order) throws Exception {
        mTwin.compare(uri, projection, selection, args, order);
    }

    private String value(boolean served, String path, String column, String name) throws Exception {
        return ServedApp.as(mProvider, served, () -> {
            try (Cursor c = app().query(Uri.parse(NEW + path), new String[] {column},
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
            try (Cursor c = app().query(Data.CONTENT_URI, new String[] {Data._ID, Data.MIMETYPE}, null, null, null)) {
                while (c.moveToNext()) rows.put(c.getLong(0), c.getString(1));
            }
            return rows;
        });
    }

    private String type(boolean served, String uri) throws Exception {
        return ServedApp.as(mProvider, served, () -> app().getType(Uri.parse(uri)));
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
                return "file " + app().openTypedAssetFile(Uri.parse(ROW + id), filter, null);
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

    /** TW2-REV-38: the system asks for an intent of any app, which sees what is started; before, while and after one is served. */
    @Test public void systemIsToldNoTypeOfARow() throws Exception {
        long email = addEmail();
        String person = value(false, "raw_contacts", "_id", mPersona.contacts().get(0).label());
        List<String> wrong = new ArrayList<>();
        for (boolean served : new boolean[] {false, true, false}) {
            assertEquals(served ? null : Email.CONTENT_ITEM_TYPE, type(served, ROW + email));
            for (String uri : List.of(ROW + email, OLD_ROW + email, "content://contacts/people/" + person + "/contact_methods/" + email)) {
                String type = ServedApp.typeForSystem(mProvider, uri);
                if (type != null) wrong.add(uri + " " + type);
            }
        }
        assertEquals(List.of(), wrong);
        assertEquals(Contacts.CONTENT_ITEM_TYPE, ServedApp.typeForSystem(mProvider, NEW + "contacts/1"));
        assertEquals("vnd.android.cursor.item/person", ServedApp.typeForSystem(mProvider, "content://contacts/people/1"));
    }

    @Test public void neighbourKeepsTheTypeOfARow() throws Exception {
        long email = addEmail();
        assertEquals(Email.CONTENT_ITEM_TYPE, ServedApp.asNeighbour(mProvider, () -> app().getType(Uri.parse(ROW + email))));
    }

    /** The database that the decoy answers from; the first question makes it. */
    private ContactsDatabaseHelper helper() throws Exception {
        ask(true, NEW + "contacts", null, null, null, null);
        return ((ContactsProvider2) ServedApp.made().get(0)).getDatabaseHelper();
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
            assertTrue(path + " " + answer, answer.fails() != null && answer.fails().startsWith("throws SQLiteException"));
            contactsMode();
        }
        assertThrows(SQLiteException.class, () -> type(true, ROW + email));
        contactsMode();
        assertEquals(mPersona.contacts().size(), ask(false, NEW + "contacts", null, null, null, null).rows().size());
    }

    /** A decoy that cannot be made is no reason either; the next question tries again. */
    @Test public void unfinishedDecoyTellsNothingReal() throws Exception {
        mProvider.mBroken = true;
        failsOnce();
    }

    /** The same for a start that fails, which a provider of the phone survives. */
    @Test public void unstartedDecoyTellsNothingReal() throws Exception {
        boolean[] broken = {true};
        ReflectionHelpers.setField(ContentProvider.class, mProvider, "mContext", new ContextWrapper(RuntimeEnvironment.getApplication()) {
            /** The letters of the decoy ask this; what is made before initialize() does too, and fails in another way. */
            @Override public SharedPreferences getSharedPreferences(File file, int mode) {
                if (broken[0] && Arrays.stream(new Throwable().getStackTrace()).anyMatch(call -> call.getMethodName().equals("initialize"))) {
                    broken[0] = false;
                    throw new IllegalStateException("broken");
                }
                return super.getSharedPreferences(file, mode);
            }
        });
        failsOnce();
    }

    private void failsOnce() throws Exception {
        Answer answer = ask(true, NEW + "contacts", null, null, null, null);
        assertEquals("throws IllegalStateException broken", answer.fails());
        contactsMode();
        assertEquals(List.of(), ServedApp.made());
        assertEquals("its folder is gone", List.of(), ServedApp.folders());
        assertEquals(mPersona.contacts().size(), ask(false, NEW + "contacts", null, null, null, null).rows().size());
        assertEquals(mPersona.contacts().size(), ask(true, NEW + "contacts", null, null, null, null).rows().size());
    }

    /** TW2-REV-45: a question that comes before the provider is ready waits, as that of any other app does. */
    @Test public void firstQuestionOfANewProcess() throws Exception {
        List<Object> ready = List.of(ask(true, NEW + "contacts", null, null, null, null), type(true, ROW + 1), opened(true, 1, "*/*"));
        for (int question = 0; question < ready.size(); question++) {
            int which = question;
            ServedApp.decoys().clear();
            mProvider = new Real();
            mTwin = new Twin(mProvider, TIMES);
            mProvider.mWaiting = new ArrayList<>();
            ProviderInfo info = new ProviderInfo();
            info.authority = "contacts;" + ContactsContract.AUTHORITY;
            mProvider.attachInfoForTesting(RuntimeEnvironment.getApplication(), info);
            FutureTask<Object> answer = new FutureTask<>(() -> switch (which) {
                case 0 -> ask(true, NEW + "contacts", null, null, null, null);
                case 1 -> type(true, ROW + 1);
                default -> opened(true, 1, "*/*");
            });
            Thread app = new Thread(answer);
            app.start();
            for (int i = 0; i < 1000 && !answer.isDone() && app.getState() != Thread.State.WAITING; i++) Thread.sleep(10);
            assertTrue("question " + which + " does not wait", !answer.isDone());
            mProvider.start();
            assertEquals("question " + which, ready.get(which), answer.get(20, TimeUnit.SECONDS));
        }
    }

    /** TW2-REV-45: during a change of the languages the provider has no handler of a row for a moment. */
    @Test public void decoyOfAChangeOfTheLanguagesCanBeSearched() throws Exception {
        ReflectionHelpers.setField(ContactsProvider2.class, mProvider, "mDataRowHandlers", new ArrayMap<>());
        ask(true, NEW + "contacts", null, null, null, null);
        for (Contact who : mPersona.contacts()) {
            for (String path : List.of("contacts/filter/" + Uri.encode(who.label()), "data/phones/filter/" + Uri.encode(who.numbers().get(0).stored()))) {
                compare(NEW + path, null, null, null, null);
                assertNotEquals(path, 0, ask(true, NEW + path, null, null, null, null).rows().size());
            }
        }
        mTwin.compared(10);
    }

    /** What an app reads from this address, or how the open fails. */
    private String file(boolean served, String uri, String mode) throws Exception {
        return ServedApp.as(mProvider, served, () -> {
            try (AssetFileDescriptor file = app().openAssetFile(Uri.parse(uri), mode)) {
                if (file == null) return "no file";
                if (mode.contains("w")) {
                    mPipes.clear();  // or this host makes a picture of nothing, and the person has one from then on
                    return "to write " + file.getLength();
                }
                pipes();
                return file.getLength() + " " + new String(file.createInputStream().readAllBytes(), StandardCharsets.UTF_8);
            } catch (Exception e) {
                return "throws " + e.getClass().getSimpleName() + " " + e.getMessage();
            }
        });
    }

    /** What fills and reads the pipes gets its turn: a pipe of this host is a file, whose reader does not wait. */
    private void pipes() {
        mPipes.forEach(Runnable::run);
        mPipes.clear();
    }

    private void openFiles() {
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, mProvider);
        ShadowPausedAsyncTask.overrideExecutor(mPipes::add);
    }

    /** TW2-REV-46: a person opens as a vCard, and every other address answers an open as the real one does. */
    @Test public void sameFiles() throws Exception {
        openFiles();
        List<String> keys = new ArrayList<>();
        for (Contact who : mPersona.contacts()) keys.add(value(false, "contacts", "lookup", who.label()));
        List<String> uris = new ArrayList<>(addresses());
        for (String key : keys) uris.add(NEW + "contacts/as_vcard/" + key);
        uris.add(NEW + "contacts/as_vcard/" + keys.get(0) + "?no_photo=true");
        uris.add(NEW + "contacts/as_multi_vcard/" + Uri.encode(keys.get(0) + ":" + keys.get(2) + ":none"));
        for (String more : List.of("0", "1", "7", "x", "1000000000", "1000000007")) {
            for (String path : List.of("contacts/2/photo", "contacts/as_vcard/" + keys.get(1), "directory_file_enterprise/a")) uris.add(NEW + path + "?directory=" + more);
        }
        Map<String, String> real = new LinkedHashMap<>();
        for (String uri : uris) {
            for (String mode : uris.indexOf(uri) % 5 == 0 || uri.contains("photo") || uri.contains("vcard") ? List.of("r", "w", "rw", "rwt", "wa", "x") : List.of("r")) {
                real.put(mode + " " + uri, file(false, uri, mode));
            }
        }
        long cards = real.values().stream().filter(file -> file.contains("BEGIN:VCARD")).count();
        assertTrue("only " + cards + " cards", cards >= keys.size() + 2);
        pipes();
        String before = database();
        for (String question : real.keySet()) {
            int told = ServedApp.sTold;
            String[] parts = question.split(" ", 2);
            mTwin.differ(question, real.get(question), file(true, parts[1], parts[0]));
            assertEquals("the decoy told once of " + question, told + 1, ServedApp.sTold);
        }
        pipes();
        contactsMode();
        assertEquals(before, database());
        mTwin.compared(0);
    }

    /** Attacks on TW2-REV-46: a person of the owner under the number of a decoy one, a picture that is written, the work profile. */
    @Test public void filesOfTheOwnerStayHidden() throws Exception {
        openFiles();
        SQLiteDatabase real = mProvider.getDatabaseHelper().getWritableDatabase();
        real.execSQL("UPDATE data SET data1 = '" + SECRET + "', data2 = '" + SECRET + "'");
        String key = value(true, "contacts", "lookup", mPersona.contacts().get(0).label());
        for (String path : List.of("contacts/as_vcard/" + key, "contacts/as_multi_vcard/" + key)) {
            String card = file(true, NEW + path, "r");
            assertTrue(card, card.contains("BEGIN:VCARD") && card.replaceAll("\\D", "")
                    .contains(mPersona.contacts().get(0).numbers().get(0).stored().replaceAll("\\D", "")));
            assertTrue(card, !card.contains(SECRET));
            assertTrue("another app", file(false, NEW + path, "r").contains(SECRET));
        }
        String before = database();
        for (boolean served : new boolean[] {true, false}) {
            ServedApp.as(mProvider, served, () -> {
                try (AssetFileDescriptor photo = app().openAssetFile(Uri.parse(NEW + "raw_contacts/1/display_photo"), "w");
                        OutputStream out = photo.createOutputStream()) {
                    out.write(1);
                }
                return null;
            });
            pipes();
            assertEquals("the picture is in the database of the owner", !served, !before.equals(database()));
        }
        // This host refuses an address of the other user at its door, which is another answer than that nobody is there.
        other(WORK + "@" + ContactsContract.AUTHORITY);
        for (String path : List.of("contacts_corp/2/photo", "contacts_corp/2/display_photo", "directory_file_enterprise/a?directory=1000000007")) {
            Users.sWork = false;
            String alone = file(true, NEW + path, "r");
            assertEquals(path, alone, file(false, NEW + path, "r"));
            Users.sWork = true;
            assertEquals(path, alone, file(true, NEW + path, "r"));
            assertNotEquals(path, alone, file(false, NEW + path, "r"));
        }
    }

    /** Every method of call(), read from the constants of its API, and one that nobody knows. */
    private static List<String> methods() throws Exception {
        List<String> methods = new ArrayList<>(List.of("nothing", ""));
        List<Class<?>> classes = new ArrayList<>(List.of(ContactsContract.class));
        for (int i = 0; i < classes.size(); i++) {
            classes.addAll(List.of(classes.get(i).getDeclaredClasses()));
            for (Field field : classes.get(i).getDeclaredFields()) {
                if (field.getName().endsWith("_METHOD")) methods.add((String) field.get(null));
            }
        }
        assertTrue("only " + methods, methods.size() > 15);
        return methods;
    }

    private static Bundle bundle(Object... pairs) {
        Bundle all = new Bundle();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] instanceof Integer n) all.putInt((String) pairs[i], n);
            else if (pairs[i + 1] instanceof Long n) all.putLong((String) pairs[i], n);
            else if (pairs[i + 1] instanceof Uri uri) all.putParcelable((String) pairs[i], uri);
            else all.putString((String) pairs[i], (String) pairs[i + 1]);
        }
        return all;
    }

    /** What an app gets of call(): the keys with their values, null, or how it fails. */
    private String call(boolean served, String method, String arg, Bundle extras) throws Exception {
        return ServedApp.as(mProvider, served, () -> {
            try {
                Bundle answer = app().call(method, arg, extras == null ? null : new Bundle(extras));
                if (answer == null) return "null";
                Map<String, String> all = new TreeMap<>();
                for (String key : answer.keySet()) {
                    all.put(key, String.valueOf(answer.get(key)).replaceAll("(perm_token=)-?\\d+", "$1token"));
                }
                return all.toString();
            } catch (Exception e) {
                return "throws " + e.getClass().getSimpleName() + " " + String.valueOf(e.getMessage()).replaceAll("because \".*\" is null", "on null");
            }
        });
    }

    private static final String SIM = "org.example.sim";

    private static Bundle sim(String name, int slot, int kind) {
        return bundle("key_sim_account_name", name, "key_sim_account_type", SIM, "key_sim_slot_index", slot, "key_sim_ef_type", kind);
    }

    /** Accounts of the phone: one of a type that the app itself provides, and one of the owner. */
    private void accounts() {
        ShadowAccountManager accounts = shadowOf(AccountManager.get(RuntimeEnvironment.getApplication()));
        accounts.addAuthenticator(new AuthenticatorDescription("org.example.own", ServedApp.NAME, 0, 0, 0, 0));
        accounts.addAuthenticator(new AuthenticatorDescription("com.google", "com.google.android.gms", 0, 0, 0, 0));
        accounts.addAccount(new Account("me", "org.example.own"));
    }

    private static final String[] PERMISSIONS = {Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS,
            "android.permission.SET_DEFAULT_ACCOUNT_FOR_CONTACTS", "android.contacts.permission.MANAGE_SIM_ACCOUNTS"};

    /** TW2-REV-47: each method answers a served app as the real provider does, with each set of permissions. */
    @Test public void sameCalls() throws Exception {
        accounts();
        String name = "account_name";
        String type = "account_type";
        String state = "key_default_account_state";
        List<Bundle> extras = new ArrayList<>(Arrays.asList(null, new Bundle(), bundle(name, "me", type, "org.example.own"), bundle(name, "me"),
                bundle(name, "none", type, "org.example.none"), bundle(name, "me", type, "org.example.own", "data_set", "x"),
                bundle(name, "me", type, "org.example.own", "key_account_attributes", 1L << 2),
                bundle(name, "me", type, "org.example.own", "key_account_attributes", -1L),
                bundle("uri_to_authorize", Contacts.CONTENT_URI), bundle("uri_to_authorize", Profile.CONTENT_URI),
                sim("sim", 0, 1), sim("sim", 0, 9), sim("sim", -1, 1), sim("", 0, 1), bundle("key_sim_slot_index", 1), bundle(name, "sim", type, SIM)));
        for (int i = 0; i < 6; i++) {
            extras.add(bundle(state, i));
            extras.add(bundle(state, i, name, "me", type, "org.example.own"));
            extras.add(bundle(state, i, name, "sim", type, SIM));
        }
        ShadowApplication app = shadowOf((Application) RuntimeEnvironment.getApplication());
        int asked = 0;
        // Without a permission to read or write an app is not served.
        for (int held : new int[] {1, 2, 3, 5, 7, 9, 15}) {
            app.denyPermissions(PERMISSIONS);
            for (int i = 0; i < PERMISSIONS.length; i++) if ((held & 1 << i) != 0) app.grantPermissions(PERMISSIONS[i]);
            for (String method : methods()) {
                for (String arg : Arrays.asList(null, "1", "x")) {
                    for (Bundle more : arg == null ? extras : extras.subList(0, 2)) {
                        String question = held + " " + method + " " + arg + " " + (more == null ? null : more.toString());
                        int told = ServedApp.sTold;
                        String real = call(false, method, arg, more);
                        assertEquals("another app", told, ServedApp.sTold);
                        mTwin.differ(question, real, call(true, method, arg, more));
                        assertEquals("the decoy told once of " + question, told + 1, ServedApp.sTold);
                        asked++;
                    }
                }
            }
        }
        System.out.println("PROBE " + asked + " calls");
        contactsMode();
        mTwin.compared(0);
    }

    /** Attacks on TW2-REV-47: accounts, SIM cards and choices of the owner, and what a served app changes. */
    @Test public void accountsOfTheOwnerStayHidden() throws Exception {
        accounts();
        ShadowApplication app = shadowOf((Application) RuntimeEnvironment.getApplication());
        app.grantPermissions(PERMISSIONS);
        List<String> questions = List.of("queryDefaultAccount", "queryDefaultAccountForNewContacts", "queryEligibleDefaultAccounts", "querySimAccounts",
                "getNumberOfMovableLocalContacts", "getNumberOfMovableSimContacts", "getAccountAttributes", "setAccountAttributes",
                "resetAccountAttributes", "setDefaultAccount", "setDefaultAccountForNewContacts", "moveLocalContactsToCloudDefaultAccount",
                "moveSimContactsToCloudDefaultAccount");
        assertTrue(questions.toString(), methods().containsAll(questions));
        List<Bundle> guesses = List.of(bundle("account_name", SECRET, "account_type", "com.google"),
                bundle("account_name", SECRET, "account_type", "com.google", "key_default_account_state", 3), bundle("account_name", SECRET, "account_type", SIM));
        List<String> before = new ArrayList<>();
        for (String method : questions) for (Bundle guess : guesses) before.add(method + " " + call(true, method, null, guess));
        String empty = database();
        assertEquals("{}", call(true, "addSimAccount", null, sim("x", 1, 1)));
        assertEquals("{}", call(true, "removeSimAccount", null, bundle("key_sim_slot_index", 1)));
        assertEquals("null", call(true, "undemote", "1", null));
        call(true, "authorize", null, bundle("uri_to_authorize", Contacts.CONTENT_URI));
        call(true, "setDefaultAccountForNewContacts", null, bundle("key_default_account_state", 2));
        call(true, "setDefaultAccountForNewContacts", null, bundle("key_default_account_state", 1));
        assertEquals("a served app changes nothing of the owner", empty, database());
        assertEquals("told of a SIM card", List.of(), shadowOf(RuntimeEnvironment.getApplication()).getBroadcastIntents().stream()
                .filter(intent -> ContactsContract.SimContacts.ACTION_SIM_ACCOUNTS_CHANGED.equals(intent.getAction())).toList());

        shadowOf(AccountManager.get(RuntimeEnvironment.getApplication())).addAccount(new Account(SECRET, "com.google"));
        assertEquals("{}", call(false, "addSimAccount", null, sim(SECRET, 0, 1)));
        assertEquals("{}", call(false, "setDefaultAccount", null, guesses.get(0)));
        assertTrue("another app", call(false, "queryDefaultAccount", null, null).contains(SECRET));
        List<String> after = new ArrayList<>();
        for (String method : questions) for (Bundle guess : guesses) after.add(method + " " + call(true, method, null, guess));
        assertEquals(before, after);
    }

    private static ContentValues values(String... pairs) {
        ContentValues values = new ContentValues();
        for (int i = 0; i < pairs.length; i += 2) values.put(pairs[i], pairs[i + 1]);
        return values;
    }

    /** A person in one batch, which fails at its end when this many are not there. */
    private ArrayList<ContentProviderOperation> batch(int expected) {
        ArrayList<ContentProviderOperation> batch = new ArrayList<>();
        batch.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI).withValues(new ContentValues()).build());
        batch.add(ContentProviderOperation.newInsert(Data.CONTENT_URI).withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE).withValue(StructuredName.DISPLAY_NAME, "Nieuw").build());
        batch.add(ContentProviderOperation.newAssertQuery(RawContacts.CONTENT_URI).withExpectedCount(expected).build());
        return batch;
    }

    /** The time of a write differs between the two. */
    private static final Set<String> WRITTEN = Set.of("database_creation_timestamp", "contact_last_updated_timestamp", "contact_deleted_timestamp");

    /** TW2-REV-48, TW2-REV-49: each write gets the answer of the real provider, and is there afterwards for the app alone. */
    @Test public void sameWrites() throws Exception {
        String note = "vnd.android.cursor.item/note";
        List<ContentValues> rows = List.of(new ContentValues(), values("nothing", "1"), values("raw_contact_id", "1", "mimetype", note, "data1", "n"),
                values("title", "g"), values("starred", "1"), values("account_name", "a"), values("display_name", "x"), values("mimetype", "x/y"));
        Set<String> known = new LinkedHashSet<>();
        Twin.addresses(ReflectionHelpers.getStaticField(ContactsProvider2.class, "sUriMatcher"), "", known);
        List<String> uris = Twin.filled(known, List.of("x"), List.of("1", "999999"));
        Map<String, ServedApp.Call<Object>> writes = new LinkedHashMap<>();
        for (String uri : uris) {
            Uri u = Uri.parse(uri);
            for (ContentValues row : rows) {
                writes.put("insert " + uri + " " + row, () -> app().insert(u, new ContentValues(row)));
                writes.put("update " + uri + " " + row, () -> app().update(u, new ContentValues(row), null, null));
            }
            writes.put("bulk " + uri, () -> app().bulkInsert(u, new ContentValues[] {values("raw_contact_id", "2", "mimetype", note), new ContentValues()}));
            writes.put("update some of " + uri, () -> app().update(u, values("starred", "0"), "nothing = 1", null));
            writes.put("delete some of " + uri, () -> app().delete(u, "_id = 5", null));
        }
        writes.put("batch", () -> app().applyBatch(batch(12345)));
        for (String uri : uris) if (uri.matches(".*(/1|999999).*")) writes.put("delete " + uri, () -> app().delete(Uri.parse(uri), null, null));
        writes.put("batch after deletes", () -> app().applyBatch(batch(-1)));
        String before = database();
        Map<String, String> decoy = new LinkedHashMap<>();
        Twin after = new Twin(mProvider, WRITTEN);
        for (String write : writes.keySet()) {
            int told = ServedApp.sTold;
            decoy.put(write, ServedApp.answer(mProvider, true, writes.get(write)));
            after.differ("times that the decoy told of " + write, "1", String.valueOf(ServedApp.sTold - told));
        }
        assertEquals("a write of the served app reached the owner", before, database());
        contactsMode();
        for (String write : writes.keySet()) after.differ(write, ServedApp.answer(mProvider, false, writes.get(write)), decoy.get(write));
        assertNotEquals(before, database());
        for (String uri : uris) after.compare(uri, null, null, null, null);
        for (String table : List.of("raw_contacts", "data", "groups", "settings", "aggregation_exceptions", "deleted_contacts", "profile/data")) {
            after.compare(NEW + table, null, null, null, null);
        }
        after.compared(150);
    }

    /** What an app writes stays for its own next question, and another app with another seed does not see it. */
    @Test public void writtenPersonIsOfTheAppAlone() throws Exception {
        ask(true, NEW + "contacts", null, null, null, null);
        ShadowContentResolver told = shadowOf(RuntimeEnvironment.getApplication().getContentResolver());
        int before = told.getNotifiedUris().size();
        ServedApp.as(mProvider, true, () -> app().applyBatch(new ArrayList<>(batch(0).subList(0, 2))));
        List<ShadowContentResolver.NotifiedUri> changes = told.getNotifiedUris().subList(before, told.getNotifiedUris().size());
        assertTrue("an app hears of its own change", changes.size() > 0);
        for (ShadowContentResolver.NotifiedUri change : changes) assertEquals("no sync", 0, change.flags & ContentResolver.NOTIFY_SYNC_TO_NETWORK);
        int people = mPersona.contacts().size();
        assertEquals(people + 1, ask(true, NEW + "contacts", null, null, null, null).rows().size());
        assertEquals(people, ask(false, NEW + "contacts", null, null, null, null).rows().size());
        ServedApp.sSeed++;
        assertTrue(!ask(true, NEW + "contacts", null, null, null, null).toString().contains("Nieuw"));
        ServedApp.sSeed--;
        assertTrue(ask(true, NEW + "contacts", null, null, null, null).toString().contains("Nieuw"));
    }

    /** TW2-REV-54: a group of the decoy can be one of an account that the phone has; a change of it starts no sync of that account. */
    @Test public void groupOfTheAppStartsNoSync() throws Exception {
        accounts();
        Account[] accounts = {new Account("me", "org.example.own"), new Account("you", "org.example.own")};
        shadowOf(AccountManager.get(RuntimeEnvironment.getApplication())).addAccount(accounts[1]);
        ShadowContentResolver.setSyncAdapterTypes(new SyncAdapterType[0]);
        Uri groups = ContactsContract.Groups.CONTENT_URI;
        Uri adapter = groups.buildUpon().appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter("account_name", "me").appendQueryParameter("account_type", "org.example.own").build();
        ContentValues sync = values("should_sync", "1");
        ContentValues moved = values("should_sync", "1", "account_name", "you", "account_type", "org.example.own");
        List<ServedApp.Call<Object>> changes = List.of(() -> app().update(groups, new ContentValues(sync), "title = 'g'", null),
                () -> app().update(adapter, new ContentValues(sync), "title = 'g'", null),
                () -> app().applyBatch(new ArrayList<>(List.of(ContentProviderOperation.newUpdate(groups).withValues(sync).withSelection("title = 'g'", null).build()))),
                () -> app().update(groups, new ContentValues(moved), "title = 'g'", null));
        List<String> decoy = new ArrayList<>();
        for (boolean served : new boolean[] {true, false}) {
            ServedApp.as(mProvider, served, () -> app().insert(groups, values("title", "g", "account_name", "me", "account_type", "org.example.own")));
            int before = syncs(accounts);
            List<String> answers = new ArrayList<>();
            for (ServedApp.Call<Object> change : changes) answers.add(ServedApp.answer(mProvider, served, change));
            assertEquals(served ? "a sync for the decoy" : "each of them starts one", served ? 0 : changes.size(), syncs(accounts) - before);
            if (served) decoy.addAll(answers); else assertEquals(answers, decoy);
        }
        assertEquals("1", decoy.get(0));
    }

    /** TW2-REV-56: a number in the profile of a decoy gets the country of the phone, and nothing of the decoy waits for the next country. */
    @Test public void nothingOfTheDecoyWaitsForACountry() throws Exception {
        List<Object> waiting = new ArrayList<>();
        ICountryDetector phone = (ICountryDetector) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {ICountryDetector.class}, (proxy, method, args) -> {
            if (method.getName().equals("addCountryListener")) waiting.add(args[0]);
            return method.getName().equals("detectCountry") ? new Country("NL", Country.COUNTRY_SOURCE_SIM) : null;
        });
        shadowOf((Application) RuntimeEnvironment.getApplication()).setSystemService(Context.COUNTRY_DETECTOR, new CountryDetector(phone));
        Uri raw = Profile.CONTENT_RAW_CONTACTS_URI;
        ContentValues number = values("mimetype", Phone.CONTENT_ITEM_TYPE, "data1", "020 123 4567", "data2", "1");
        List<List<Object>> numbers = new ArrayList<>();
        for (boolean served : new boolean[] {true, false}) {
            Uri person = ServedApp.as(mProvider, served, () -> app().insert(raw, new ContentValues()));
            Uri data = Uri.withAppendedPath(person, "data");
            ServedApp.as(mProvider, served, () -> app().insert(data, new ContentValues(number)));
            ServedApp.as(mProvider, served, () -> app().update(data, values("data1", "020 123 4568"), "mimetype = '" + Phone.CONTENT_ITEM_TYPE + "'", null));
            ServedApp.as(mProvider, served, () -> app().applyBatch(new ArrayList<>(List.of(ContentProviderOperation.newInsert(data).withValues(number).build()))));
            numbers.add(ask(served, NEW + "profile/data", new String[] {"data4"}, null, null, "_id").rows().stream().map(row -> (Object) row.get("data4")).toList());
            assertEquals(served ? "a listener keeps the decoy" : "the real profile follows the country", served ? 0 : 1, waiting.size());
        }
        assertEquals(numbers.get(1), numbers.get(0));
        assertEquals(List.of("text +31201234568", "text +31201234567"), numbers.get(0));
    }

    private static int syncs(Account... accounts) {
        return Arrays.stream(accounts).mapToInt(account -> ShadowContentResolver.getStatus(account, ContactsContract.AUTHORITY, true).syncRequests).sum();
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

    /** Every address that the provider and its old API know, read from their matchers, with real values and with wrong ones. */
    private List<String> addresses() throws Exception {
        Set<String> known = new LinkedHashSet<>();
        Twin.addresses(ReflectionHelpers.getStaticField(ContactsProvider2.class, "sUriMatcher"), "", known);
        Twin.addresses(ReflectionHelpers.getStaticField(LegacyApiSupport.class, "sUriMatcher"), "", known);
        assertTrue("only " + known.size() + " addresses", known.size() > 160);
        Contact who = mPersona.contacts().get(1);
        return Twin.filled(known, List.of(value(false, "contacts", "lookup", who.label()), who.label().substring(0, 3),
                Uri.encode(who.numbers().get(0).stored()), "x", "profile", ""), List.of("2", "4", "999999", String.valueOf(Profile.MIN_ID + 1)));
    }

    @Test public void everyAddressTheSameAnswer() throws Exception {
        for (String uri : addresses()) {
            compare(uri, null, null, null, null);
            compare(uri, new String[] {"_id"}, "_id > ?", new String[] {"1"}, "_id DESC");
        }
        assertEquals(TripwireDecoy.CHANNEL_CONTACTS, ServedApp.sChannel);
        mTwin.compared(1000);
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
        mTwin.compared(300);
        // the time that the comparison leaves out: no contact is older than the database
        long oldest = mPersona.contacts().stream().mapToLong(c -> c.changed().toEpochMilli()).min().orElseThrow();
        assertEquals(oldest, ServedApp.as(mProvider, true, () -> {
            try (Cursor c = app().query(Uri.parse(NEW + "provider_status"), new String[] {"database_creation_timestamp"}, null, null, null)) {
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
            LocaleList.setDefault(new LocaleList(locales));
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
        // TW2-REV-39: also the lookup keys, which a real person keeps from the language in which the row was written
        mTwin.compared(40);
        assertEquals("one decoy for each list of languages", 5, ServedApp.decoys().size());
    }

    private static int people(Answer letters) {
        String counts = letters.extras().replaceAll(".*COUNTS=\\[([^]]*)].*", "$1");
        return Arrays.stream(counts.split(", ")).mapToInt(Integer::parseInt).sum();
    }

    /** The letters of the list are kept for the next question: never those of the owner for a served app, nor the other way. */
    @Test public void lettersAreThoseOfTheOwnPeople() throws Exception {
        add(mProvider, "Zz Owner", "0612345678");
        int real = mPersona.contacts().size() + 1;
        for (boolean first : new boolean[] {false, true}) {
            String uri = NEW + "contacts?" + LETTERS + "&first=" + first;
            for (boolean served : new boolean[] {first, !first, first, !first}) {
                Answer letters = ask(served, uri, null, null, null, null);
                assertEquals(uri + " " + served, served ? real - 1 : real, letters.rows().size());
                assertEquals(uri + " " + served, letters.rows().size(), people(letters));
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
                if (served) assertEquals("no cursor", answer.fails());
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
        before.forEach((uri, answer) -> mTwin.differ(uri, answer, after.get(uri)));
        mTwin.compared(0);
    }

    /** The addresses on which another app is told what the served one may not know. */
    private List<String> secrets() throws Exception {
        List<String> found = new ArrayList<>();
        for (String uri : addresses()) {
            for (String more : List.of("", "?directory=" + Directory.ENTERPRISE_DIRECTORY_ID_BASE)) {
                if (ask(false, uri + more, null, null, null, null).rows().toString().contains(SECRET)) found.add(uri + more);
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
        add(mProvider, SECRET, "+31" + SECRET + "11111");
        add(mProvider, SECRET, mPersona.contacts().get(1).numbers().get(0).stored());  // the same person, so the provider suggests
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
        for (Object people : ServedApp.made()) {
            ContactsDatabaseHelper decoy = ((ContactsProvider2) people).getDatabaseHelper();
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
            add(mProvider, more);
        }
        serve("NL", people);
        for (String uri : addresses()) compare(uri, null, null, null, null);
        mTwin.compared(700);
    }

    /** Puts a decoy of these people in the place of the one that the app has. */
    private void serve(String country, List<Contact> people) throws Exception {
        decoy();
        ServedApp.replace((context, persona) -> new TripwirePeople(context, mProvider.getDatabaseHelper(),
                new TripwirePersona(country, people, List.of(), 0, List.of(), List.of())));
    }

    /** TW2-REV-39: on a phone in another language the key is that of a row which was written in the language of the people. */
    @Test public void lookupKeyIsOfTheLanguageOfThePeople() throws Exception {
        String name = "\u00c5sa \u00d6berg";
        Contact person = named(name, mPersona.contacts().get(0));
        Locale phone = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("sv-SE"));
        add(mProvider, person);
        Locale.setDefault(phone);
        serve("SE", List.of(person));
        String real = value(false, "contacts", "lookup", name);
        String swedish = real.substring(real.indexOf('-'));
        assertNotEquals("Swedish has letters of its own", swedish, "-" + NameNormalizer.normalize(name));
        assertEquals(swedish, value(true, "contacts", "lookup", name).replaceFirst("^[^-]*", ""));
    }

    /** The people were met at home, also when the phone is abroad at the first question. */
    @Test public void numbersAreOfTheCountryOfThePeople() throws Exception {
        mProvider.mCountry = "FR";
        List<String> wanted = mPersona.contacts().stream().map(c -> "text " + c.numbers().get(0).e164()).toList();
        assertEquals(wanted, ask(true, NEW + "data/phones", new String[] {"data4"}, null, null, "_id").rows().stream().map(row -> row.get("data4")).toList());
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
        assertEquals(0, ask(false, NEW + "contacts", null, null, null, null).rows().size());
        assertEquals(before, ask(true, NEW + "contacts", null, null, null, null));
        assertTrue(mProvider.isContactSharingEnabledForCloneProfile());
        assertTrue(!((ContactsProvider2) ServedApp.made().get(0)).isContactSharingEnabledForCloneProfile());
        ServedApp.decoys().clear();
        assertEquals("a decoy that is made in such a profile", before, ask(true, NEW + "contacts", null, null, null, null));
        ServedApp.Call<Object> write = () -> app().insert(RawContacts.CONTENT_URI, new ContentValues());
        assertEquals("a write is refused", ServedApp.answer(mProvider, false, write), ServedApp.answer(mProvider, true, write));
        assertEquals(before, ask(true, NEW + "contacts", null, null, null, null));
        assertEquals(mPersona.contacts().size(), ask(true, NEW + "raw_contacts", null, null, null, null).rows().size());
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
        return Twin.database(mProvider.getDatabaseHelper().getReadableDatabase());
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

    @Test public void decoyIsInMemoryAndBounded() throws Exception {
        ask(true, NEW + "contacts", null, null, null, null);
        ContactsProvider2 decoy = (ContactsProvider2) ServedApp.made().get(0);
        ServedApp.inMemoryAndBounded(decoy.getDatabaseHelper(), decoy.getProfileProviderForTest().getDatabaseHelper());
    }

    /** The people of the persona have keys of their language; one that the app writes has a key of this phone, as a real one. */
    @Test public void writtenPersonHasAKeyOfThisPhone() throws Exception {
        String name = "\u00c5sa \u00d6berg";
        serve("SE", List.of(mPersona.contacts().get(0)));
        ArrayList<ContentProviderOperation> batch = new ArrayList<>(batch(0).subList(0, 1));
        batch.add(ContentProviderOperation.newInsert(Data.CONTENT_URI).withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE).withValue(StructuredName.DISPLAY_NAME, name).build());
        for (boolean served : new boolean[] {true, false}) {
            ServedApp.as(mProvider, served, () -> app().applyBatch(batch));
            assertEquals("-" + NameNormalizer.normalize(name), value(served, "contacts", "lookup", name).replaceFirst("^[^-]*", ""));
        }
    }

    /** ADR-470, point 4: the owner chose the people that this app sees, and that choice wins. */
    @Test public void scopesOfTheOwnerWin() throws Exception {
        Scopes.sOn = true;
        int told = ServedApp.sTold;
        assertEquals(ask(false, NEW + "contacts", null, null, null, null), ask(true, NEW + "contacts", null, null, null, null));
        assertEquals(told, ServedApp.sTold);
        assertEquals(0, ServedApp.decoys().size());
    }

    @Test public void anotherAppHasOtherPeople() throws Exception {
        int folders = ServedApp.folders().size();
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
        assertEquals("the folder of a dropped decoy is gone", folders + 32, ServedApp.folders().size());
        ServedApp.sSeed = ServedApp.SEED;
        int made = ServedApp.decoys().size();
        assertEquals("the same people after it was dropped", first, ask(true, NEW + "contacts", null, null, null, null));
        assertEquals(made, ServedApp.decoys().size());
    }
}
