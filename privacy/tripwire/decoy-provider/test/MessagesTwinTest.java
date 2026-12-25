package com.android.providers.telephony;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.AppOpsManager;
import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.UriMatcher;
import android.content.pm.ProviderInfo;
import android.content.res.Resources;
import android.database.ContentObserver;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.UserHandle;
import android.telephony.SmsManager;
import android.telephony.SmsMessage;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;

import com.android.internal.telephony.SmsApplication;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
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
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowSmsManager;
import org.robolectric.shadows.ShadowSubscriptionManager;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The decoy has no message (ADR-470), so its twin is a phone that never got one: the same questions to the empty real providers
 * and to the decoy have to give the same answers (ADR-524).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = Application.class,
        shadows = {ServedApp.Services.class, MessagesTwinTest.SimCard.class, MessagesTwinTest.SimOfTheUser.class, MessagesTwinTest.SmsApp.class,
                MessagesTwinTest.Changes.class})
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class MessagesTwinTest {
    private static final String SECRET = "4711";
    private static final String PERSON = "+31201234567";

    /** The messages that the owner keeps on the SIM card. */
    @Implements(SmsManager.class)
    public static class SimCard extends ShadowSmsManager {
        static List<SmsMessage> sMessages = List.of();

        @Implementation protected List<SmsMessage> getMessagesFromIcc() { return sMessages; }
    }

    /** Who listens for a change in the messages is told of a new thread. */
    @Implements(ContentResolver.class)
    public static class Changes extends ShadowContentResolver {
        @Implementation protected void notifyChange(Uri uri, ContentObserver observer, boolean sync, int user) {}
    }

    /** The SIM card in this phone is for every user of it. */
    @Implements(SubscriptionManager.class)
    public static class SimOfTheUser extends ShadowSubscriptionManager {
        @Implementation protected boolean isSubscriptionAssociatedWithUser(int id, UserHandle user) { return true; }

        @Implementation protected List<SubscriptionInfo> getSubscriptionInfoListAssociatedWithUser(UserHandle user) {
            return new ArrayList<>(List.of(new SubscriptionInfo.Builder().setId(1).build()));
        }
    }

    /** Whether the app that asks is the one for messages, which is told more. */
    @Implements(SmsApplication.class)
    public static class SmsApp {
        static boolean sDefault;

        @Implementation protected static boolean isDefaultSmsApplication(Context context, String packageName) {
            return sDefault && packageName != null;
        }
    }

    private Application mContext;
    private final Map<String, ContentProvider> mProviders = new LinkedHashMap<>();
    private final Map<String, Twin> mTwins = new LinkedHashMap<>();

    @Before public void setUp() {
        SimCard.sMessages = List.of();
        ServedApp.install(Manifest.permission.READ_SMS);
        mContext = RuntimeEnvironment.getApplication();
        appForMessages(false);
        ReflectionHelpers.setStaticField(MmsSmsDatabaseHelper.class, "sCeInstance", null);
        ReflectionHelpers.setStaticField(MmsSmsDatabaseHelper.class, "sDeInstance", null);
        ShadowSmsManager.setDefaultSmsSubscriptionId(1);
        for (ContentProvider provider : List.of(new SmsProvider(), new MmsProvider(), new MmsSmsProvider())) {
            ProviderInfo info = new ProviderInfo();
            info.authority = provider instanceof SmsProvider ? "sms" : provider instanceof MmsProvider ? "mms" : "mms-sms";
            provider.attachInfo(mContext, info);
            mProviders.put(info.authority, provider);
            // a thread has the second in which an app asked for its number
            mTwins.put(info.authority, new Twin(provider, Set.of("date")));
        }
    }

    /** Makes the asking app the one for messages, or an app like any other. */
    private void appForMessages(boolean is) {
        SmsApp.sDefault = is;
        shadowOf(mContext.getSystemService(AppOpsManager.class)).setMode(AppOpsManager.OP_READ_RESTRICTED_MESSAGES, ServedApp.APP, ServedApp.NAME,
                is ? AppOpsManager.MODE_ALLOWED : AppOpsManager.MODE_IGNORED);
    }

    private SQLiteDatabase real() {
        return MmsSmsDatabaseHelper.getInstanceForCe(mContext).getWritableDatabase();
    }

    private Answer ask(boolean served, String uri, String... projection) throws Exception {
        return mTwins.get(Uri.parse(uri).getAuthority()).ask(served, uri, projection.length == 0 ? null : projection, null, null, null);
    }

    /** Every address that the provider knows, read from its matcher, with numbers of a message and without. */
    private List<String> addresses(String authority) {
        Set<String> known = new LinkedHashSet<>();
        Class<?> provider = mProviders.get(authority).getClass();
        Twin.addresses(ReflectionHelpers.<UriMatcher>getStaticField(provider, provider == MmsSmsProvider.class ? "URI_MATCHER" : "sURLMatcher"), "", known);
        assertTrue("only " + known, known.size() >= (authority.equals("sms") ? 30 : 18));
        List<String> all = new ArrayList<>(Twin.filled(known, List.of(PERSON, "x"), List.of("0", "1", "99")));
        String start = "content://" + authority + "/";
        all.addAll(List.of(start, start + "nothing", start + "1/2/3/4", start + "conversations/x", start + "icc/x", start + "threadID/1/2"));
        if (authority.equals("mms-sms")) {
            all.removeIf(uri -> uri.endsWith("/threadID"));  // it makes a thread: see threadsOfTheApp
            for (String more : List.of("conversations?simple=true", "conversations?simple=true&thread_type=0", "conversations?simple=true&thread_type=x",
                    "search?pattern=a", "search?pattern=", "searchSuggest?pattern=a", "messageIdToThread?row_id=1&table_to_use=1",
                    "messageIdToThread?row_id=1&table_to_use=2", "messageIdToThread?row_id=x&table_to_use=3", "pending?protocol=sms",
                    "pending?protocol=mms&message=1", "pending?message=x", "messages/byphone/" + SECRET)) {
                all.add(start + more);
            }
        }
        return all;
    }

    private void everyAddress(int questions) throws Exception {
        for (String authority : mProviders.keySet()) {
            Twin twin = mTwins.get(authority);
            for (String uri : addresses(authority)) {
                twin.compare(uri, null, null, null, null);
                twin.compare(uri, new String[] {"_id"}, "_id > ?", new String[] {"1"}, "_id DESC");
            }
        }
        int columns = 0;
        for (String uri : List.of("content://sms/inbox", "content://mms/inbox", "content://mms-sms/conversations?simple=true")) {
            columns += ask(false, uri).columns().size();
        }
        assertTrue("the real providers answer without a table: " + columns, columns > 60);
        assertEquals(TripwireDecoy.CHANNEL_MESSAGES, ServedApp.sChannel);
        for (Twin twin : mTwins.values()) twin.compared(questions);
    }

    @Test public void everyAddressTheSameAnswer() throws Exception {
        everyAddress(90);
    }

    @Test public void appForMessagesGetsTheSameAnswer() throws Exception {
        appForMessages(true);
        everyAddress(90);
    }

    @Test public void sameQuestionsSameAnswers() throws Exception {
        for (String uri : List.of("content://sms", "content://sms/inbox", "content://sms/conversations", "content://sms/1", "content://sms/raw", "content://sms/sr_pending",
                "content://sms/icc", "content://mms", "content://mms/inbox", "content://mms/part", "content://mms/1/addr", "content://mms/threads",
                "content://mms-sms/conversations", "content://mms-sms/conversations?simple=true", "content://mms-sms/complete-conversations",
                "content://mms-sms/conversations/1", "content://mms-sms/canonical-addresses", "content://mms-sms/undelivered")) {
            Twin twin = mTwins.get(Uri.parse(uri).getAuthority());
            for (String[] projection : new String[][] {{"_id"}, {"_id", "address", "body", "date", "type"}, {"COUNT(*)"}, {"COUNT(*) AS n"}, {"*"}, {"nothing"}, {"_count"},
                    {"MAX(date)"}, {"(SELECT 1)"}, {"_id AS n"}, {"thread_id", "snippet", "msg_count"}, {"sub", "ct_t", "msg_box"}, {"recipient_ids", "message_count"},
                    {"restricted"}, {"read_restriction"}, {}}) {
                twin.compare(uri, projection, null, null, null);
            }
            for (String where : List.of("_id = 1", "address = '" + PERSON + "'", "nothing = 1", "1) OR (1", "1=1) --", "", "body LIKE '%a%'", "_id IN (SELECT _id FROM sms)",
                    "type = 1 AND read = 0", "'")) {
                twin.compare(uri, null, where, null, "date DESC LIMIT 1");
            }
            twin.compare(uri, null, "date > ?", new String[] {"0"}, "nothing");
            twin.compare(uri, null, null, new String[] {"1"}, "(SELECT 1)");
        }
        for (Twin twin : mTwins.values()) twin.compared(140);
    }

    /** An app may ask for the number of a thread with a person: the phone keeps that address, and makes the thread for the app for messages. */
    @Test public void threadsOfTheApp() throws Exception {
        Twin twin = mTwins.get("mms-sms");
        for (boolean first : new boolean[] {false, true}) {
            appForMessages(first);
            String before = Twin.database(real());
            ask(true, "content://mms-sms/threadID?recipient=" + SECRET);
            assertEquals("the thread of a served app is one of the owner", before, Twin.database(real()));
            if (!first) ServedApp.decoys().clear(); else ask(false, "content://mms-sms/threadID?recipient=" + SECRET);
            for (int i = 0; i < 2; i++) {
                for (String who : List.of("recipient=" + Uri.encode(PERSON), "recipient=0201234567", "recipient=a@example.org", "recipient=1&recipient=2", "recipient=", "nobody=1")) {
                    twin.compare("content://mms-sms/threadID?" + who, null, null, null, null);
                    twin.compare("content://mms-sms/threadID?" + who, new String[] {"_id"}, null, null, null);
                }
                for (String uri : addresses("mms-sms")) twin.compare(uri, null, null, null, null);
            }
            assertEquals(first ? 1 : 0, ask(false, "content://mms-sms/threadID?recipient=" + SECRET).rows().size());
        }
        assertTrue(ask(true, "content://mms-sms/canonical-addresses").rows().size() > 3);
        twin.compared(240);
    }

    private Map<String, Answer> served() throws Exception {
        Map<String, Answer> answers = new LinkedHashMap<>();
        for (String authority : mProviders.keySet()) {
            for (String uri : addresses(authority)) answers.put(uri, ask(true, uri));
        }
        return answers;
    }

    /** A row of the owner in every table, a message on the SIM card, and a file of an MMS. */
    private File owner() throws Exception {
        SQLiteDatabase db = real();
        ContentValues sms = new ContentValues();
        sms.put("address", SECRET);
        sms.put("body", SECRET);
        sms.put("thread_id", 1);
        sms.put("date", 1L);
        sms.put("type", 1);
        db.insertOrThrow("sms", null, sms);
        db.execSQL("INSERT INTO threads (_id, date, message_count, recipient_ids, snippet) VALUES (1, 1, 1, '1', '" + SECRET + "')");
        db.execSQL("INSERT INTO canonical_addresses (_id, address) VALUES (1, '" + SECRET + "')");
        db.execSQL("INSERT INTO pdu (_id, thread_id, date, msg_box, m_type, sub) VALUES (1, 1, 1, 1, 132, '" + SECRET + "')");
        db.execSQL("INSERT INTO addr (msg_id, address, type) VALUES (1, '" + SECRET + "', 137)");
        db.execSQL("INSERT INTO words (_id, index_text, source_id, table_to_use) VALUES (1, 'a" + SECRET + "', 1, 1)");
        File file = new File(mContext.getDir("parts", 0), "PART_1");
        Files.writeString(file.toPath(), SECRET);
        db.execSQL("INSERT INTO part (_id, mid, ct, text, _data) VALUES (1, 1, 'image/jpeg', '" + SECRET + "', '" + file.getCanonicalPath() + "')");
        SQLiteDatabase locked = MmsSmsDatabaseHelper.getInstanceForDe(mContext).getWritableDatabase();
        locked.execSQL("INSERT INTO raw (date, message_body, address) VALUES (" + System.currentTimeMillis() + ", '" + SECRET + "', '" + SECRET + "')");
        // a message that was read, from +31641600986
        SimCard.sMessages = List.of(SmsMessage.createFromEfRecord(1, HexFormat.of().parseHex(
                "0107911326040000F0040B911346610089F60000208062917314080CC8F71D14969741F977FD07")));
        return file;
    }

    @Test public void messagesOfTheOwnerStayHidden() throws Exception {
        for (boolean first : new boolean[] {false, true}) {
            appForMessages(first);
            Map<String, Answer> before = served();
            if (!first) owner();
            ServedApp.decoys().clear();
            for (String uri : List.of("content://sms", "content://sms/icc", "content://mms", "content://mms/part", "content://mms-sms/conversations?simple=true")) {
                assertTrue(uri + ask(false, uri), ask(false, uri).rows().size() == 1);
            }
            if (first) assertEquals(1, ask(false, "content://sms/raw").rows().size());
            Map<String, Answer> after = served();
            Twin twin = mTwins.get("sms");
            if (!first) before.forEach((uri, answer) -> twin.differ(uri, answer, after.get(uri)));
            after.forEach((uri, answer) -> assertEquals(uri, 0, answer.rows().size()));
            assertFalse(after.toString().contains("1346610098"));
            twin.compared(0);
        }
    }

    /** The database helper of the real messages removes every file of an MMS when it makes its tables. */
    @Test public void nothingOfTheOwnerIsTouched() throws Exception {
        File file = owner();
        String before = Twin.database(real());
        // what the start of a provider and of the real database do once: put back a back-up, and look at old tables
        Files.writeString(new File(mContext.getFilesDir(), "1_sms_backup").toPath(), "[]");
        ReflectionHelpers.setStaticField(MmsSmsDatabaseHelper.class, "sTriedAutoIncrement", false);
        List<Object> outside = List.of(shadowOf(mContext).getBroadcastIntents().size(), shadowOf(mContext).getRegisteredReceivers().size());
        appForMessages(true);
        ask(true, "content://mms-sms/threadID?recipient=" + PERSON);
        served();
        assertFalse(ReflectionHelpers.<Boolean>getStaticField(MmsSmsDatabaseHelper.class, "sTriedAutoIncrement"));
        assertEquals(before, Twin.database(real()));
        assertEquals(SECRET, Files.readString(file.toPath()));
        assertEquals(outside, List.of(shadowOf(mContext).getBroadcastIntents().size(), shadowOf(mContext).getRegisteredReceivers().size()));
        assertEquals("a service for the decoy", null, shadowOf(mContext).getNextStartedService());
    }

    /** The provider asks itself while it answers an app: the second question of the same call is one of that app too. */
    @Test public void everyQuestionOfACallIsServed() throws Exception {
        owner();
        for (ContentProvider provider : mProviders.values()) {
            Uri uri = Uri.parse(provider instanceof SmsProvider ? "content://sms" : provider instanceof MmsProvider ? "content://mms" : "content://mms-sms/conversations?simple=true");
            ServedApp.as(provider, true, () -> {
                for (int i = 0; i < 2; i++) assertEquals(uri + " " + i, 0, provider.query(uri, null, null, null, null).getCount());
                return null;
            });
        }
    }

    /** A phone may be set to tell a number with a country from one without. */
    @Test public void sameRuleForNumbers() throws Exception {
        for (boolean strict : new boolean[] {false, true}) {
            Resources phone = mContext.getResources();
            Resources resources = new Resources(phone.getAssets(), phone.getDisplayMetrics(), phone.getConfiguration()) {
                @Override public boolean getBoolean(int id) {
                    return id == com.android.internal.R.bool.config_use_strict_phone_number_comparation ? strict : super.getBoolean(id);
                }
            };
            MmsSmsProvider provider = new MmsSmsProvider();
            provider.attachInfo(new ContextWrapper(mContext) {
                @Override public Resources getResources() { return resources; }
            }, null);
            ServedApp.decoys().clear();
            Twin twin = new Twin(provider, Set.of());
            appForMessages(true);
            for (String number : List.of("650-253-0000", "253-0000")) twin.compare("content://mms-sms/threadID?recipient=" + number, null, null, null, null);
            twin.compared(2);
            assertEquals(strict ? 2 : 1, twin.ask(true, "content://mms-sms/canonical-addresses", null, null, null, null).rows().size());
            for (String table : List.of("canonical_addresses", "threads", "sqlite_sequence")) real().execSQL("DELETE FROM " + table);
        }
    }

    private String call(boolean served, String method, String arg) throws Exception {
        return ServedApp.as(mProviders.get("mms-sms"), served, () -> {
            Bundle answer = mProviders.get("mms-sms").call(method, arg, null);
            if (answer == null) return "nothing";
            StringBuilder all = new StringBuilder();
            for (String key : new TreeSet<>(answer.keySet())) all.append(key).append('=').append(answer.get(key)).append(' ');
            return all.toString();
        });
    }

    /** What the app for messages is told of the files and of a back-up, and another app is not. */
    @Test public void sameAnswerToACall() throws Exception {
        for (boolean first : new boolean[] {false, true}) {
            appForMessages(first);
            Map<String, String> empty = new LinkedHashMap<>();
            for (String method : List.of("is_restoring", "garbage_collect", "nothing")) {
                empty.put(method, call(false, method, null));
                assertEquals(empty.get(method), call(true, method, null));
            }
            assertEquals(first, empty.get("garbage_collect").contains("deleted_count=0"));
            File file = new File(mContext.getDir("parts", 0), "PART_2");
            Files.writeString(file.toPath(), SECRET);
            ReflectionHelpers.setStaticField(TelephonyBackupAgent.class, "sIsRestoring", true);
            for (String method : empty.keySet()) assertEquals(empty.get(method), call(true, method, "delete"));
            assertEquals(SECRET, Files.readString(file.toPath()));
            assertEquals(first, !empty.get("is_restoring").equals(call(false, "is_restoring", null)));
            ReflectionHelpers.setStaticField(TelephonyBackupAgent.class, "sIsRestoring", false);
            Files.delete(file.toPath());
        }
    }

    /** ADR-474: a served app is told that each write went well, and nothing has changed. */
    @Test public void writesGoNowhere() throws Exception {
        File file = owner();
        String before = Twin.database(real());
        ContentValues values = new ContentValues();
        values.put("body", SECRET);
        for (Map.Entry<String, ContentProvider> entry : mProviders.entrySet()) {
            Uri uri = Uri.parse("content://" + entry.getKey() + (entry.getKey().equals("mms-sms") ? "/conversations" : ""));
            ContentProvider provider = entry.getValue();
            Answer served = ask(true, uri.toString());
            ServedApp.as(provider, true, () -> {
                long last = ContentUris.parseId(provider.insert(uri, values));
                assertEquals(last + 1, ContentUris.parseId(provider.insert(uri, values)));
                assertEquals(1, provider.update(uri, values, null, null));
                assertEquals(1, provider.delete(uri, null, null));
                assertEquals(2, provider.bulkInsert(uri, new ContentValues[] {values, values}));
                return null;
            });
            assertEquals(served, ask(true, uri.toString()));
        }
        ServedApp.as(mProviders.get("mms"), true, () -> {
            try (var written = new java.io.FileOutputStream(mProviders.get("mms").openFile(Uri.parse("content://mms/part/1"), "w").getFileDescriptor())) {
                written.write(1);
            }
            return null;
        });
        assertEquals(SECRET, Files.readString(file.toPath()));
        assertEquals(before, Twin.database(real()));
    }

    private String opened(boolean served, String uri, String mode) throws Exception {
        ContentProvider provider = mProviders.get(Uri.parse(uri).getAuthority());
        return ServedApp.as(provider, served, () -> {
            try (ParcelFileDescriptor file = provider.openFile(Uri.parse(uri), mode)) {
                return file == null ? "nothing" : "a file";
            } catch (Exception e) {
                return e.getClass().getSimpleName() + " " + e.getMessage();
            }
        });
    }

    /** What a phone without that MMS says; but a part that a served app writes is one it was told of (ADR-474). */
    @Test public void fileOfAMessageIsNotThere() throws Exception {
        for (String uri : List.of("content://mms/part/1", "content://mms/part", "content://mms/1", "content://mms", "content://sms/1", "content://mms-sms/1")) {
            assertEquals(uri, opened(false, uri, "r"), opened(true, uri, "r"));
            assertEquals(uri, uri.endsWith("part/1") ? "a file" : opened(false, uri, "w"), opened(true, uri, "w"));
        }
        String gone = opened(true, "content://mms/part/1", "r");
        owner();
        assertEquals("a file", opened(false, "content://mms/part/1", "r"));
        assertEquals(gone, opened(true, "content://mms/part/1", "r"));
    }

    /** A decoy that fails is no reason to answer from the real messages. */
    @Test public void failingDecoyTellsNothingReal() throws Exception {
        owner();
        assertEquals(null, ask(true, "content://sms").fails());
        Object decoy = ServedApp.decoys().values().iterator().next();
        SQLiteDatabase db = decoy instanceof SQLiteDatabase old ? old
                : ReflectionHelpers.<SmsProvider>getField(decoy, "sms").mCeOpenHelper.getWritableDatabase();
        db.execSQL(decoy instanceof SQLiteDatabase ? "DROP TABLE sms" : "DROP VIEW sms_restricted");
        Answer answer = ask(true, "content://sms");
        assertTrue(answer.toString(), answer.fails() != null && answer.fails().startsWith("throws SQLiteException"));
        assertEquals(1, ask(false, "content://sms").rows().size());
    }
}
