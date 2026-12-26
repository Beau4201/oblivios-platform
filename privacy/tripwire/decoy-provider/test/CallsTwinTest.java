package com.android.providers.contacts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.CallLog;
import android.provider.CallLog.Calls;
import android.provider.ContactsContract;
import android.provider.ContactsContract.Contacts;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telephony.SubscriptionManager;

import com.android.dialer.app.calllog.CallLogNotificationsQueryHelper;
import com.android.dialer.oem.MotorolaUtils;
import com.android.dialer.phonenumbercache.CallLogQuery;
import com.android.dialer.phonenumbercache.ContactInfo;
import com.android.dialer.phonenumbercache.ContactInfoHelper;
import com.android.server.telecom.util.CallLogUtils;
import com.android.server.telecom.util.CallerInfo;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.decoy.content.TripwirePersona;
import org.oblivios.decoy.content.surface.Call;
import org.oblivios.decoy.content.surface.CallType;
import org.oblivios.decoy.content.surface.Contact;
import org.oblivios.tripwire.decoy.ServedApp;
import org.oblivios.tripwire.decoy.TripwireDecoy;
import org.oblivios.tripwire.decoy.Twin;
import org.oblivios.tripwire.decoy.Twin.Answer;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.shadows.ShadowStatFs;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowSubscriptionManager;
import org.robolectric.shadows.ShadowUserManager.UserState;
import org.robolectric.util.ReflectionHelpers;

import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The calls of one persona twice: written by Telecom into the real call log and completed by the phone app when it shows
 * them, and served by the decoy. The same questions to both have to give the same answers, column by column (ADR-524).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = Application.class,
        shadows = {PeopleTwinTest.Packages.class, PeopleTwinTest.Users.class, PeopleTwinTest.Scopes.class, ServedApp.Services.class})
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class CallsTwinTest {
    private static final ComponentName TELEPHONY = ComponentName.unflattenFromString(
            "com.android.phone/com.android.services.telephony.TelephonyConnectionService");
    private static final String CALLS = "content://call_log/calls";
    private static final String SECRET = "4711";
    private static final int SIM = 3;

    /** The call log of the phone, in memory. */
    public static final class Real extends CallLogProvider {
        @Override protected CallLogDatabaseHelper getDatabaseHelper(Context context) {
            return new CallLogDatabaseHelper(context, null);
        }
    }

    /** The same call log under the address with a user, as Telecom writes it; the framework takes the user off before the provider sees it. */
    public static final class OfUser extends ContentProvider {
        ContentProvider mReal;

        @Override public boolean onCreate() { return true; }
        @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
            return mReal.query(getUriWithoutUserId(uri), projection, selection, args, order);
        }
        @Override public String getType(Uri uri) { return mReal.getType(getUriWithoutUserId(uri)); }
        @Override public Uri insert(Uri uri, ContentValues values) { return mReal.insert(getUriWithoutUserId(uri), values); }
        @Override public int delete(Uri uri, String selection, String[] args) { return mReal.delete(getUriWithoutUserId(uri), selection, args); }
        @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
            return mReal.update(getUriWithoutUserId(uri), values, selection, args);
        }
    }

    private Application mContext;
    private Real mProvider;
    private PeopleTwinTest.Real mPeople;
    private TripwirePersona mPersona;
    private Twin mTwin;

    @Before public void setUp() throws Exception {
        ServedApp.install(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG, Manifest.permission.READ_CONTACTS,
                Manifest.permission.CALL_PHONE);
        ShadowSubscriptionManager.setDefaultVoiceSubscriptionId(SIM);
        ShadowSubscriptionManager.setDefaultSubscriptionId(SIM);
        mContext = RuntimeEnvironment.getApplication();
        // else Telecom logs into the shadow provider of a locked phone
        shadowOf(mContext.getSystemService(UserManager.class)).setUserState(UserHandle.SYSTEM, UserState.STATE_RUNNING_UNLOCKED);
        mPersona = PeopleTwinTest.persona();
        mPeople = PeopleTwinTest.people(mPersona);
        mProvider = new Real();
        ProviderInfo info = new ProviderInfo();
        info.authority = CallLog.AUTHORITY;
        mProvider.attachInfo(mContext, info);
        OfUser owner = new OfUser();
        owner.mReal = mProvider;
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, mPeople);
        ShadowContentResolver.registerProviderInternal(CallLog.AUTHORITY, mProvider);
        ShadowContentResolver.registerProviderInternal("0@" + CallLog.AUTHORITY, owner);
        sim("");
        // the log of this phone has dropped as many old calls as that of the persona
        mProvider.getCallLogDatabaseHelperForTest().getWritableDatabase().execSQL("INSERT INTO sqlite_sequence (name, seq) VALUES ('calls', ?)",
                new Object[] {mPersona.callsBefore()});
        for (Call call : mPersona.calls()) add(call);
        shown();
        mTwin = new Twin(mProvider, Set.of(Calls.LAST_MODIFIED));
    }

    /** The account that a SIM gives, with the number that it says is its own; most say none. */
    private void sim(String number) {
        mContext.getSystemService(TelecomManager.class).registerPhoneAccount(PhoneAccount.builder(account(), "SIM")
                .setCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION | PhoneAccount.CAPABILITY_MULTI_USER)
                .setSubscriptionAddress(Uri.fromParts(PhoneAccount.SCHEME_TEL, number, null)).build());
    }

    private static PhoneAccountHandle account() {
        return new PhoneAccountHandle(TELEPHONY, String.valueOf(SIM), UserHandle.SYSTEM);
    }

    private void add(Call call) {
        String name = mPersona.contacts().stream().filter(c -> c.numbers().get(0).e164().equals(call.number())).findFirst()
                .map(Contact::label).orElse(null);
        add(call.number(), name, call.type(), call.at().toEpochMilli(), call.durationSeconds());
    }

    /** As Telecom logs a call that ended. */
    private void add(String number, String name, CallType type, long at, int seconds) {
        CallerInfo caller = new CallerInfo();
        caller.setName(name);
        boolean missed = type == CallType.MISSED;
        Uri uri = CallLogUtils.addCall(caller, mContext, number, "", "", TelecomManager.PRESENTATION_ALLOWED,
                missed ? Calls.MISSED_TYPE : type == CallType.INCOMING ? Calls.INCOMING_TYPE : Calls.OUTGOING_TYPE, 0, account(), at, seconds,
                null, true, null, missed ? Calls.USER_MISSED_NO_ANSWER : Calls.MISSED_REASON_NOT_MISSED, 0);
        assertNotEquals("logged", null, uri);
    }

    /** As the phone app completes the rows that it shows, and marks the missed ones as seen. */
    private void shown() {
        MotorolaUtils.setDisablePhoneNumberFormattingForTest(false);  // what its resource says, but for two countries in America
        ContactInfoHelper helper = new ContactInfoHelper(mContext, "NL");
        Map<String, ContactInfo> logged = new TreeMap<>();
        try (Cursor c = mProvider.query(Calls.CONTENT_URI, CallLogQuery.getProjection(), null, null, null)) {
            while (c.moveToNext()) logged.putIfAbsent(c.getString(CallLogQuery.NUMBER), ContactInfoHelper.getContactInfo(c));
        }
        logged.forEach((number, info) -> helper.updateCallLogContactInfo(number, "NL", helper.lookupNumber(number, "NL"), info));
        CallLogNotificationsQueryHelper.markAllMissedCallsInCallLogAsRead(mContext);
    }

    private Answer ask(boolean served, String uri, String... projection) throws Exception {
        return mTwin.ask(served, uri, projection.length == 0 ? null : projection, null, null, null);
    }

    /** Every address that the provider knows, read from its matcher, with real values and with wrong ones. */
    private List<String> addresses() {
        Set<String> known = new LinkedHashSet<>();
        Twin.addresses(ReflectionHelpers.getStaticField(CallLogProvider.class, "sURIMatcher"), "", known);
        assertTrue("only " + known, known.size() >= 9);
        known.removeIf(address -> address.startsWith("call_log_shadow"));  // this provider has one authority
        Contact who = mPersona.contacts().get(1);
        String number = who.numbers().get(0).e164();
        List<String> all = Twin.filled(known, List.of(Uri.encode(number), Uri.encode(who.numbers().get(0).stored()), number.substring(5), "112", "x", "",
                Uri.encode("1) OR (1"), "SELECT", Uri.encode("' OR '1"), "0"), List.of("0", "2", String.valueOf(mPersona.callsBefore() + 2), "999999"));
        for (String more : List.of("content://call_log/", "content://call_log/nothing", CALLS + "/filter", CALLS + "/x", CALLS + "/2/x")) all.add(more);
        return all;
    }

    @Test public void everyAddressTheSameAnswer() throws Exception {
        for (String uri : addresses()) {
            mTwin.compare(uri, null, null, null, null);
            mTwin.compare(uri, new String[] {"_id"}, "type = ?", new String[] {"3"}, "_id DESC");
        }
        assertEquals(TripwireDecoy.CHANNEL_CALL_LOG, ServedApp.sChannel);
        mTwin.compared(40);
    }

    @Test public void sameQuestionsSameAnswers() throws Exception {
        String[] all = CallLogProvider.sCallsProjectionMap.keySet().toArray(new String[0]);
        for (String more : List.of("", "?limit=2", "?limit=2&offset=1", "?offset=1", "?limit=x", "?limit=2&offset=x", "?limit=-1", "?allow_voicemails=true",
                "?include_voip_calls=true", "?query_for_testing=true", "?nothing=1")) {
            mTwin.compare(CALLS + more, null, null, null, null);
            mTwin.compare(CALLS + more, all, null, null, "date DESC");
        }
        for (String order : List.of("date", "date DESC", "date DESC LIMIT 3", "number COLLATE NOCASE", "duration DESC, _id", "nothing", "random() * 0",
                "(SELECT 1)", "type LIMIT 1 OFFSET 1")) {
            mTwin.compare(CALLS, new String[] {"number", "date"}, null, null, order);
        }
        for (String where : List.of("type = 3", "type != 4", "new = 1", "is_read = 0", "is_read IS NULL", "name IS NOT NULL", "deleted = 0",
                "phone_account_hidden = 0", "features = 0", "nothing = 1", "1) OR (1", "1=1) --", "_id IN (SELECT _id FROM calls)", "", "sub_id = -1",
                "subscription_id = 3", "transcription IS NULL", "source_package IS NULL", "date > 0 GROUP BY number", "EXISTS (SELECT 1)")) {
            mTwin.compare(CALLS, null, where, null, null);
        }
        mTwin.compare(CALLS, null, "number = ?", new String[] {mPersona.calls().get(0).number()}, null);
        mTwin.compare(CALLS, null, "number = ?", null, null);
        mTwin.compare(CALLS, null, null, new String[] {"1"}, null);
        for (String column : List.of("_count", "COUNT(*)", "count(*) AS n", "nothing", "*", "max(date)", "DISTINCT number", "number AS n", "deleted", "_data",
                "source_package", "mime_type", "sub_id", "lookup_uri", "(SELECT 1)", "NULL")) {
            mTwin.compare(CALLS, new String[] {column}, null, null, null);
        }
        mTwin.compared(60);
    }

    /** TW2-REV-39: a call that was logged stays as it is when the languages of the phone change. */
    @Test public void sameAnswersInOtherLanguages() throws Exception {
        // the SIM of this phone names no country, so the region does
        for (String language : List.of("el-NL", "ja-NL", "ar-NL", "fr-NL")) {
            Locale.setDefault(Locale.forLanguageTag(language));
            mTwin.compare(CALLS, null, null, null, null);
        }
        mTwin.compared(4);
        assertEquals("one decoy for each language", 4, ServedApp.decoys().size());
    }

    /** The time that the comparison leaves out: written when the call was over, and not in the future. */
    @Test public void changedWhenTheCallWasOver() throws Exception {
        for (boolean served : new boolean[] {false, true}) {
            ServedApp.as(mProvider, served, () -> {
                try (Cursor c = new ServedApp.Door(mProvider).query(Calls.CONTENT_URI, new String[] {"date", "duration", "last_modified"}, null, null, null)) {
                    assertEquals(mPersona.calls().size(), c.getCount());
                    while (c.moveToNext()) {
                        long over = c.getLong(0) + 1000 * c.getLong(1);
                        assertTrue(served + " " + over + " " + c.getLong(2), c.getLong(2) >= over && c.getLong(2) <= System.currentTimeMillis());
                    }
                }
                return null;
            });
        }
    }

    /** An app that also may read the contacts finds the person of a call there. */
    @Test public void callLeadsToThePersonOfTheDecoy() throws Exception {
        for (boolean served : new boolean[] {false, true}) {
            Map<String, String> found = new TreeMap<>();
            for (Map<String, String> call : ask(served, CALLS, "name", "lookup_uri").rows()) found.put(call.get("name"), call.get("lookup_uri"));
            assertTrue(served + " " + found, found.size() > 2);
            for (String name : found.keySet()) {
                Uri uri = Uri.parse(found.get(name).substring("text ".length()));
                assertEquals(served + " " + uri, name, ServedApp.as(mPeople, served, () -> {
                    try (Cursor c = new ServedApp.Door(mPeople).query(uri, new String[] {Contacts.DISPLAY_NAME}, null, null, null)) {
                        return c.moveToFirst() ? "text " + c.getString(0) : "nobody";
                    }
                }));
            }
        }
    }

    private Map<String, Answer> served() throws Exception {
        Map<String, Answer> answers = new TreeMap<>();
        for (String uri : addresses()) {
            for (String more : List.of("", "?allow_voicemails=true", "?include_voip_calls=true")) answers.put(uri + more, ask(true, uri + more));
        }
        return answers;
    }

    /** Calls and a number of the owner; the SIM of this owner says its number. */
    @Test public void callsOfTheOwnerStayHidden() throws Exception {
        Map<String, Answer> before = served();
        sim("+31" + SECRET + "22222");
        add("+31" + SECRET + "11111", SECRET, CallType.INCOMING, System.currentTimeMillis(), 10);
        add(mPersona.calls().get(0).number(), SECRET, CallType.MISSED, System.currentTimeMillis(), 0);
        assertTrue(ask(false, CALLS).rows().toString().contains(SECRET + "22222"));
        Map<String, Answer> after = served();
        before.forEach((uri, answer) -> mTwin.differ(uri, answer, after.get(uri)));
        mTwin.compared(0);
    }

    /** ADR-470: nothing of the decoy reaches the databases of the owner, and nobody is told of a change. */
    @Test public void nothingIsWrittenIntoTheRealDatabase() throws Exception {
        SQLiteDatabase calls = mProvider.getCallLogDatabaseHelperForTest().getReadableDatabase();
        SQLiteDatabase people = mPeople.getDatabaseHelper().getReadableDatabase();
        String before = Twin.database(calls) + Twin.database(people);
        assertTrue(before.length() > 10_000);
        ShadowContentResolver told = shadowOf(mContext.getContentResolver());
        int changes = told.getNotifiedUris().size();
        int broadcasts = shadowOf(mContext).getBroadcastIntents().size();
        served();
        assertEquals(before, Twin.database(calls) + Twin.database(people));
        assertEquals("told of a change", changes, told.getNotifiedUris().size());
        assertEquals("told of a new row", broadcasts, shadowOf(mContext).getBroadcastIntents().size());
    }

    /** A decoy that fails is no reason to answer from the real calls. */
    @Test public void failingDecoyTellsNothingReal() throws Exception {
        assertEquals(null, ask(true, CALLS).fails());
        decoy().getWritableDatabase().execSQL("DROP TABLE calls");
        Answer answer = ask(true, CALLS);
        assertTrue(answer.toString(), answer.fails() != null && answer.fails().startsWith("throws SQLiteException"));
        assertEquals(mPersona.calls().size(), ask(false, CALLS).rows().size());
    }

    @Test public void decoyIsInMemoryAndBounded() throws Exception {
        ask(true, CALLS);
        CallComposerLocationProvider places = ((TripwireCallLog) ServedApp.made().get(0)).places;
        ServedApp.inMemoryAndBounded(ReflectionHelpers.<SQLiteOpenHelper>getField(decoy(), "mOpenHelper"), ReflectionHelpers.<SQLiteOpenHelper>getField(places, "mOpenHelper"));
    }

    private static CallLogDatabaseHelper decoy() {
        return ((TripwireCallLog) ServedApp.made().get(0)).calls.getCallLogDatabaseHelperForTest();
    }

    /** Another SIM for calls, as the app can ask the system: the calls are of that one. */
    @Test public void callsAreOfTheSimInThePhone() throws Exception {
        for (int sim : new int[] {SIM, 5}) {
            ShadowSubscriptionManager.setDefaultSubscriptionId(sim);
            Answer answer = ask(true, CALLS, "subscription_id");
            assertEquals(Set.of("text " + sim), answer.rows().stream().map(row -> row.get("subscription_id")).collect(Collectors.toSet()));
        }
        ShadowSubscriptionManager.setDefaultSubscriptionId(SubscriptionManager.INVALID_SUBSCRIPTION_ID);
        assertEquals("text 1", ask(true, CALLS, "subscription_id").rows().get(0).get("subscription_id"));
    }

    private String real() {
        return Twin.database(mProvider.getCallLogDatabaseHelperForTest().getReadableDatabase());
    }

    private static ContentValues values(Object... pairs) {
        ContentValues values = new ContentValues();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], String.valueOf(pairs[i + 1]));
        return values;
    }

    /** TW2-REV-49, TW2-REV-50: each write gets the answer of the real provider and is there afterwards, for the app alone. */
    @Test public void sameWrites() throws Exception {
        ServedApp.Door app = new ServedApp.Door(mProvider);
        List<ContentValues> rows = List.of(new ContentValues(), values("nothing", 1), values("number", "0612345678", "date", 5, "type", 1, "new", 1),
                values("number", SECRET, "type", 4), values("is_read", 1), values("_id", 3));
        String before = real();
        List<String> uris = addresses();
        int changed = 0;
        for (String uri : uris) {
            Uri u = Uri.parse(uri);
            List<ServedApp.Call<Object>> writes = new ArrayList<>();
            for (ContentValues row : rows) {
                writes.add(() -> app.insert(u, new ContentValues(row)));
                writes.add(() -> app.update(u, new ContentValues(row), null, null));
                writes.add(() -> app.update(u, new ContentValues(row), "date = 5", null));
            }
            writes.add(() -> app.bulkInsert(u, new ContentValues[] {new ContentValues(rows.get(2)), new ContentValues(rows.get(0))}));
            writes.add(() -> app.update(u, new ContentValues(rows.get(4)), "nothing = 1", null));
            writes.add(() -> app.delete(u, "1) OR (1", null));
            writes.add(() -> app.delete(u, "date = 5", null));
            if (uri.matches(".*\\d")) writes.add(() -> app.delete(u, null, null));
            for (int i = 0; i < writes.size(); i++) {
                String decoy = ServedApp.answer(mProvider, true, writes.get(i));
                assertEquals("a write of the served app reached the owner: " + uri + " " + i, before, real());
                mTwin.differ("write " + i + " " + uri, ServedApp.answer(mProvider, false, writes.get(i)), decoy);
                String now = real();
                if (!now.equals(before)) changed++;
                before = now;
            }
        }
        assertTrue("only " + changed + " writes changed a row", changed > 10);
        for (String uri : uris) mTwin.compare(uri, null, null, null, null);
        mTwin.compared(30);
    }

    /** A picture that the app adds to a call is there for it, and not in the folder of the owner. */
    @Test public void pictureOfTheAppIsItsOwn() throws Exception {
        ShadowStatFs.registerStats("/", 1 << 20, 1 << 20, 1 << 20);
        ServedApp.Door app = new ServedApp.Door(mProvider);
        Uri[] picture = new Uri[1];
        for (boolean served : new boolean[] {true, false}) {
            picture[0] = ServedApp.as(mProvider, served, () -> app.insert(CallLog.CALL_COMPOSER_PICTURE_URI, new ContentValues()));
            ServedApp.as(mProvider, served, () -> {
                try (FileOutputStream file = new ParcelFileDescriptor.AutoCloseOutputStream(app.openFile(picture[0], "w"))) {
                    file.write(1);
                }
                return null;
            });
            String name = picture[0].getLastPathSegment();
            assertTrue(opened(served, name), opened(served, name).startsWith("file "));
            assertEquals(opened(served, "none"), opened(!served, name));
        }
    }

    private String opened(boolean served, String name) throws Exception {
        return ServedApp.as(mProvider, served, () -> {
            try {
                return "file " + new ServedApp.Door(mProvider).openFile(Uri.withAppendedPath(CallLog.CALL_COMPOSER_PICTURE_URI, name), "r");
            } catch (Exception e) {
                return e.toString().replace(name, "name");
            }
        });
    }

    /** A picture of a call is answered as one that does not exist. */
    @Test public void pictureOfACallIsNotThere() throws Exception {
        Path folder = Files.createDirectories(mContext.getFilesDir().toPath().resolve("call_composer_pics"));
        Files.write(folder.resolve("mine"), new byte[] {1});
        assertTrue(opened(false, "mine"), opened(false, "mine").startsWith("file "));
        assertEquals(opened(false, "none"), opened(true, "none"));
        assertEquals(opened(false, "none"), opened(true, "mine"));
    }

    /** The places of the calls, which only the phone app may ask: the decoy has none. */
    @Test public void placeOfACallIsNotThere() throws Exception {
        shadowOf(mContext.getSystemService(TelecomManager.class)).setDefaultDialerPackage("org.example.app");
        CallComposerLocationProvider places = new CallComposerLocationProvider();
        ProviderInfo info = new ProviderInfo();
        info.authority = CallLog.Locations.AUTHORITY;
        places.attachInfo(mContext, info);
        ContentValues place = new ContentValues();
        place.put("latitude", 47.11);
        place.put("longitude", 5.5);
        long id = ContentUris.parseId(places.insert(CallLog.Locations.CONTENT_URI, place));
        Twin twin = new Twin(places, Set.of());
        assertEquals(1, twin.ask(false, CallLog.Locations.CONTENT_URI + "/" + id, null, null, null, null).rows().size());
        for (String uri : List.of("", "/" + id, "/999", "/x")) {
            for (String[] projection : new String[][] {null, {"_id"}, {"nothing"}}) {
                // the real one is asked for a place that it does not have; an error names the number
                Answer real = twin.ask(false, CallLog.Locations.CONTENT_URI + uri.replace("/" + id, "/999"), projection, null, null, "_id");
                Answer decoy = twin.ask(true, CallLog.Locations.CONTENT_URI + uri, projection, null, null, "_id");
                twin.differ(uri + Arrays.toString(projection), real.toString().replaceAll("_id = \\d+", ""), decoy.toString().replaceAll("_id = \\d+", ""));
            }
        }
        twin.compared(0);
        // TW2-REV-49: a place that the served app adds is there for it, and only for it
        ServedApp.Door app = new ServedApp.Door(places);
        Uri added = ServedApp.as(places, true, () -> app.insert(CallLog.Locations.CONTENT_URI, place));
        assertEquals("the first of the decoy", 1, ContentUris.parseId(added));
        assertEquals(1, twin.ask(true, added.toString(), null, null, null, null).rows().size());
        assertEquals(1, ServedApp.as(places, true, () -> app.delete(added, null, null)).intValue());
        assertEquals(1, twin.ask(false, CallLog.Locations.CONTENT_URI + "/" + id, null, null, null, null).rows().size());
        assertEquals(id + 1, ContentUris.parseId(places.insert(CallLog.Locations.CONTENT_URI, place)));
    }
}
