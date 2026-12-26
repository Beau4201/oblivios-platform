package com.android.providers.telephony;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.AppOpsManager;
import android.app.Application;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentProviderOperation;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.UriMatcher;
import android.content.pm.ProviderInfo;
import android.content.res.Resources;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.UserHandle;
import android.telephony.MessageUpgradeController;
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
import java.util.Collections;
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
                MessagesTwinTest.Waiting.class})
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class MessagesTwinTest {
    private static final String SECRET = "4711";
    private static final String PERSON = "+31201234567";

    /** The messages that the owner keeps on the SIM card. */
    @Implements(SmsManager.class)
    public static class SimCard extends ShadowSmsManager {
        static List<SmsMessage> sMessages = List.of();

        static int sWritten;

        @Implementation protected List<SmsMessage> getMessagesFromIcc() { return sMessages; }
        @Implementation protected boolean copyMessageToIcc(byte[] center, byte[] pdu, int status) { return ++sWritten > 0; }
        @Implementation protected boolean deleteMessageFromIcc(int index) { return ++sWritten > 0; }
        @Implementation protected int getSmsCapacityOnIcc() { return 3; }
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

        /** The one of the owner, which is told of what another app writes. */
        @Implementation protected static ComponentName getDefaultExternalTelephonyProviderChangedApplication(Context context, boolean update) {
            return new ComponentName("org.example.messages", "Receiver");
        }
    }

    /** Sends what waits for the result of a message that the app for messages took over; the phone finds that by the number of the message alone. */
    @Implements(MessageUpgradeController.class)
    public static class Waiting {
        static final List<String> sSent = new ArrayList<>();

        @Implementation protected static void dispatchSmsPendingIntentsIfUpgraded(Context context, int user, Uri message, ContentValues values) {
            sSent.add(message.toString());
        }
        @Implementation protected static void dispatchMmsPendingIntentsIfUpgraded(Context context, int user, Uri message, ContentValues values) {
            sSent.add(message.toString());
        }
    }

    private Application mContext;
    private final Map<String, ContentProvider> mProviders = new LinkedHashMap<>();
    private final Map<String, Twin> mTwins = new LinkedHashMap<>();

    @Before public void setUp() {
        SimCard.sMessages = List.of();
        SimCard.sWritten = 0;
        Waiting.sSent.clear();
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
            ShadowContentResolver.registerProviderInternal(info.authority, provider);
            // a thread has the second in which an app asked for its number, and the file of a part that of its making
            mTwins.put(info.authority, new Twin(provider, Set.of("date", "_data")));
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
            Bundle answer = app("mms-sms").call(method, arg, null);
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

    private ServedApp.Door app(String authority) {
        return new ServedApp.Door(mProviders.get(authority));
    }

    private static ContentValues values(Object... pairs) {
        ContentValues values = new ContentValues();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], String.valueOf(pairs[i + 1]));
        return values;
    }

    /** TW2-REV-49, TW2-REV-50: each write gets the answer of the real provider and is there afterwards, for the app alone. */
    private void sameWrites(boolean first) throws Exception {
        appForMessages(first);
        List<ContentValues> rows = List.of(new ContentValues(), values("nothing", 1), values("address", PERSON, "body", "hallo a", "date", 5, "type", 1),
                values("address", "0612345678", "body", "x", "type", 3, "thread_id", 1), values("read", 1, "seen", 1), values("thread_id", 2, "m_type", 132, "msg_box", 1),
                values("address", PERSON, "type", 137, "charset", 106), values("ct", "text/plain", "text", "hallo b", "seq", 0), values("ct", "image/jpeg", "cl", "a.jpg"),
                values("archived", 1), values("status", 5, "_id", 1));
        Map<String, String> uris = new LinkedHashMap<>();
        for (String authority : mProviders.keySet()) {
            for (String uri : addresses(authority)) {
                if (!uri.matches("content://sms/(icc|sim).*")) uris.put(uri, authority);  // see simCardOfTheOwnerIsNotWritten
            }
        }
        Map<String, ServedApp.Call<Object>> writes = new LinkedHashMap<>();
        uris.forEach((uri, authority) -> {
            Uri u = Uri.parse(uri);
            for (ContentValues row : rows) {
                writes.put("insert " + uri + " " + row, () -> app(authority).insert(u, new ContentValues(row)));
                writes.put("update " + uri + " " + row, () -> app(authority).update(u, new ContentValues(row), null, null));
                writes.put("update some of " + uri + " " + row, () -> app(authority).update(u, new ContentValues(row), "_id = 2", null));
            }
            writes.put("bulk " + uri, () -> app(authority).bulkInsert(u, new ContentValues[] {new ContentValues(rows.get(2)), new ContentValues(rows.get(0))}));
            writes.put("delete some of " + uri, () -> app(authority).delete(u, "_id = ?", new String[] {"4"}));
        });
        int changed = sameWrites(writes);
        // an MMS is shown by the second in which it was written, and the two sides were not written in the same one
        SQLiteDatabase decoy = ((TripwireMessages) ServedApp.made().get(0)).mms.mOpenHelper.getWritableDatabase();
        for (SQLiteDatabase db : List.of(real(), decoy)) db.execSQL("UPDATE pdu SET date = 5");
        for (boolean messages : List.of(false, true)) {  // every row is there for the app for messages only
            appForMessages(messages);
            for (Map.Entry<String, String> uri : uris.entrySet()) mTwins.get(uri.getValue()).compare(uri.getKey(), null, null, null, null);
        }
        List<Integer> kept = new ArrayList<>();
        for (String uri : List.of("content://sms", "content://mms", "content://mms/part")) kept.add(ask(true, uri, "_id").rows().size());
        assertTrue("rows kept: " + kept, Collections.min(kept) > 1);
        appForMessages(first);
        writes.clear();
        uris.forEach((uri, authority) -> writes.put("delete " + uri, () -> app(authority).delete(Uri.parse(uri), null, null)));
        changed += sameWrites(writes);
        assertTrue("only " + changed + " writes changed a row", changed > 30);
        for (Map.Entry<String, String> uri : uris.entrySet()) mTwins.get(uri.getValue()).compare(uri.getKey(), null, null, null, null);
        for (Twin each : mTwins.values()) each.compared(0);
    }

    /** Sends the writes to the decoy and then to the real provider, compares the answers, and tells how many changed a row. */
    private int sameWrites(Map<String, ServedApp.Call<Object>> writes) throws Exception {
        String before = Twin.database(real());
        int broadcasts = shadowOf(mContext).getBroadcastIntents().size();
        Map<String, String> decoy = new LinkedHashMap<>();
        for (String write : writes.keySet()) {
            int told = ServedApp.sTold;
            decoy.put(write, ServedApp.answer(provider(write), true, writes.get(write)));
            mTwins.get("sms").differ("times that the decoy told of " + write, "1", String.valueOf(ServedApp.sTold - told));
        }
        assertEquals("a write of the served app reached the owner", before, Twin.database(real()));
        assertEquals("a broadcast of the decoy", broadcasts, shadowOf(mContext).getBroadcastIntents().size());
        int changed = 0;
        String now = before;
        for (String write : writes.keySet()) {
            long rows = Twin.writes(real());
            mTwins.get("sms").differ(write, ServedApp.answer(provider(write), false, writes.get(write)), decoy.get(write));
            if (rows == Twin.writes(real())) continue;  // to read it all takes most of this test
            String then = now;
            now = Twin.database(real());
            if (!now.equals(then)) changed++;
        }
        mTwins.get("sms").compared(0);
        return changed;
    }

    private ContentProvider provider(String write) {
        return mProviders.get(write.replaceFirst(".*?content://([^/? ]*).*", "$1"));
    }

    @Test public void sameWrites() throws Exception {
        sameWrites(false);
    }

    @Test public void appForMessagesWritesTheSame() throws Exception {
        sameWrites(true);
    }

    /** An app keeps its own message with a picture, and the clean-up of the decoy knows it; the owner's stay. */
    @Test public void messageOfTheAppIsItsOwn() throws Exception {
        appForMessages(true);
        File file = owner();
        String before = Twin.database(real());
        ShadowContentResolver told = shadowOf(mContext.getContentResolver());
        int changes = told.getNotifiedUris().size();
        ContentProvider mms = mProviders.get("mms");
        Uri message = ServedApp.as(mms, true, () -> app("mms").insert(Uri.parse("content://mms/inbox"), values("thread_id", 1, "m_type", 132)));
        Uri part = ServedApp.as(mms, true, () -> app("mms").insert(Uri.parse("content://mms/" + ContentUris.parseId(message) + "/part"), values("ct", "image/jpeg", "cl", "a.jpg")));
        ServedApp.as(mms, true, () -> {
            try (var out = new ParcelFileDescriptor.AutoCloseOutputStream(app("mms").openFile(part, "w"))) {
                out.write(7);
            }
            try (var in = new ParcelFileDescriptor.AutoCloseInputStream(app("mms").openFile(part, "r"))) {
                assertEquals(7, in.read());
            }
            return null;
        });
        assertEquals("image/jpeg", ServedApp.as(mms, true, () -> app("mms").getType(Uri.parse("content://mms/part/" + ContentUris.parseId(part)))));
        assertEquals("deleted_count=0 part_file_count=1 part_table_entry_count=1 ", call(true, "garbage_collect", "delete"));
        assertTrue(told.getNotifiedUris().size() > changes);
        for (var change : told.getNotifiedUris().subList(changes, told.getNotifiedUris().size())) {
            assertEquals("no sync", 0, change.flags & ContentResolver.NOTIFY_SYNC_TO_NETWORK);
        }
        ServedApp.as(mms, true, () -> app("mms").delete(message, null, null));
        assertEquals("deleted_count=0 part_file_count=0 part_table_entry_count=0 ", call(true, "garbage_collect", null));
        assertEquals(SECRET, Files.readString(file.toPath()));
        assertEquals(before, Twin.database(real()));
    }

    /** TW2-REV-62: the picture of a message is kept as on a phone while the decoy is dropped by the call of another app, and is gone with that call. */
    @Test public void pictureOnADroppedDecoyIsKeptForTheCall() throws Exception {
        appForMessages(true);
        ContentProvider mms = mProviders.get("mms");
        Map<Boolean, List<String>> answers = new LinkedHashMap<>();
        for (boolean served : new boolean[] {true, false}) {
            Uri message = ServedApp.as(mms, served, () -> app("mms").insert(Uri.parse("content://mms/inbox"), values("thread_id", 1, "m_type", 132)));
            Uri parts = Uri.parse("content://mms/" + ContentUris.parseId(message) + "/part");
            ArrayList<ContentProviderOperation> two = new ArrayList<>();
            for (String name : List.of("a.jpg", "b.jpg")) two.add(ContentProviderOperation.newInsert(parts).withValues(values("ct", "image/jpeg", "cl", name)).build());
            if (served) ServedApp.sWhenTold = ServedApp::drop;
            answers.put(served, List.of(ServedApp.answer(mms, served, () -> app("mms").applyBatch(two)).replaceAll("\\d+", "n")));
        }
        assertEquals(answers.get(false), answers.get(true));
        assertTrue(answers.toString(), answers.get(false).get(0).contains("content://mms/part/n"));
        assertEquals("its files are gone", List.of(), ServedApp.folders());
    }

    /**
     * TW2-REV-52: the app for messages of which the owner took the permission back still writes, for its role allows that and the providers
     * have no permission for a write. It reads no more, but for an item that somebody lets it read, and that is the real one (ADR-475).
     */
    @Test public void appForMessagesWithoutThePermissionWritesItsDecoy() throws Exception {
        appForMessages(true);
        shadowOf(mContext).denyPermissions(Manifest.permission.READ_SMS);
        File file = owner();
        String before = Twin.database(real());
        for (String uri : List.of("content://sms", "content://sms/1", "content://sms/icc_subId/1", "content://mms", "content://mms/1", "content://mms/part/1",
                "content://mms-sms/conversations", "content://mms-sms/conversations/1")) {
            Uri u = Uri.parse(uri);
            ContentProvider provider = mProviders.get(u.getAuthority());
            ServedApp.Door app = app(u.getAuthority());
            ContentValues row = values("read", 1, "address", PERSON);
            Map<String, ServedApp.Call<Object>> writes = new LinkedHashMap<>();
            writes.put("insert", () -> app.insert(u, new ContentValues(row)));
            writes.put("bulkInsert", () -> app.bulkInsert(u, new ContentValues[] {new ContentValues(row)}));
            writes.put("update", () -> app.update(u, new ContentValues(row), null, null));
            for (String mode : List.of("w", "rw", "rwt")) {
                writes.put("openFile " + mode, () -> app.openFile(u, mode));
                writes.put("openAssetFile " + mode, () -> app.openAssetFile(u, mode));
            }
            writes.put("applyBatch", () -> app.applyBatch(new ArrayList<>(List.of(ContentProviderOperation.newDelete(u).build()))));
            writes.put("delete", () -> app.delete(u, null, null));
            for (Map.Entry<String, ServedApp.Call<Object>> write : writes.entrySet()) {
                int told = ServedApp.sTold;
                ServedApp.answer(provider, true, write.getValue());
                String what = write.getKey() + " " + uri;
                assertEquals("a write of the served app reached the owner: " + what, before, Twin.database(real()));
                assertEquals("a file of the owner: " + what, SECRET, Files.readString(file.toPath()));
                assertEquals("the SIM card of the owner: " + what, 0, SimCard.sWritten);
                assertEquals(what, told + 1, ServedApp.sTold);
            }
        }
        File left = new File(mContext.getDir("parts", 0), "PART_2");
        Files.writeString(left.toPath(), SECRET);
        assertTrue(call(true, "garbage_collect", "delete").startsWith("deleted_count=0 part_file_count=0 "));
        assertTrue("a file of the owner", left.exists());
        ServedApp.answer(mProviders.get("mms-sms"), true, () -> app("mms-sms").applyBatch(new ArrayList<>(List.of(
                ContentProviderOperation.newCall(Uri.parse("content://mms-sms"), "garbage_collect", "delete").build()))));
        assertTrue("a file of the owner, by a batch", left.exists());
        assertEquals("a file", opened(true, "content://mms/part/1", "r"));

        appForMessages(false);
        int told = ServedApp.sTold;
        assertEquals("nothing", call(true, "garbage_collect", "delete"));
        assertEquals("Tripwire is not asked about an app that neither reads nor writes", told, ServedApp.sTold);
        assertTrue(left.exists());
    }

    /** TW2-REV-53: a message of the decoy can have the number of one of the owner that waits for its result. */
    @Test public void resultOfAMessageOfTheOwnerStaysItsOwn() throws Exception {
        appForMessages(true);
        owner();
        List<ContentValues> rows = List.of(values("_id", 1, "address", PERSON, "body", "x", "type", 1), values("_id", 1, "thread_id", 1, "m_type", 132));
        List<String> updates = List.of("content://sms/1", "content://sms", "content://sms/inbox", "content://mms/1", "content://mms", "content://mms/inbox");
        assertEquals("content://sms/1", ServedApp.answer(mProviders.get("sms"), true,
                () -> app("sms").insert(Uri.parse("content://sms"), new ContentValues(rows.get(0)))));
        assertEquals("content://mms/1", ServedApp.answer(mProviders.get("mms"), true,
                () -> app("mms").insert(Uri.parse("content://mms/inbox"), new ContentValues(rows.get(1)))));
        for (boolean served : new boolean[] {true, false}) {
            for (String uri : updates) {
                Uri u = Uri.parse(uri);
                String changed = ServedApp.answer(mProviders.get(u.getAuthority()), served, () -> app(u.getAuthority()).update(u, values("read", 1), null, null));
                assertEquals(served + " " + uri, "1", changed);
            }
            assertEquals(served ? "the decoy sent what waits for a message of the owner" : "the real providers send it", served ? List.of() : updates, Waiting.sSent);
        }
    }

    /** The SIM card of the owner is no part of the decoy: it is empty, and takes no message. */
    @Test public void simCardOfTheOwnerIsNotWritten() throws Exception {
        owner();
        appForMessages(true);
        ContentProvider sms = mProviders.get("sms");
        Uri card = Uri.parse("content://sms/icc_subId/1");
        ContentValues message = values("address", PERSON, "body", "x", "type", 1, "date", 5, "read", 1, "service_center", "");
        assertEquals("a full card", "null", ServedApp.answer(sms, true, () -> app("sms").insert(card, message)));
        List<ServedApp.Call<Object>> deletes = List.of(() -> app("sms").delete(Uri.withAppendedPath(card, "1"), null, null), () -> app("sms").delete(card, null, null));
        List<String> served = new ArrayList<>();
        for (ServedApp.Call<Object> delete : deletes) served.add(ServedApp.answer(sms, true, delete));
        assertEquals("the card of the owner was written", 0, SimCard.sWritten);
        for (int i = 0; i < 2; i++) assertEquals(ServedApp.answer(sms, false, deletes.get(i)), served.get(i));
        assertTrue(SimCard.sWritten > 1);
    }

    /** ADR-535: an app that keeps writing gets the error of a phone without room; its decoy still answers, and so do the owner's messages. */
    @Test public void fullDecoyIsAFullPhone() throws Exception {
        appForMessages(true);  // any other app is not shown a message of an app, also by the real provider
        owner();
        ContentProvider sms = mProviders.get("sms");
        ContentValues large = values("address", PERSON, "body", "x".repeat(1 << 20), "type", 1, "date", 5,
                "sub_id", -1 /* a message of no SIM: the phone of this test has none to show it for */);
        int written = 0;
        String answer;
        do {
            answer = ServedApp.answer(sms, true, () -> app("sms").insert(Uri.parse("content://sms"), new ContentValues(large)));
        } while (answer.startsWith("content://") && ++written < 40);
        assertTrue(written + " " + answer, written > 3 && answer.equals("null"));  // what SQLiteDatabase.insert makes of any error
        ServedApp.inMemoryAndBounded(((TripwireMessages) ServedApp.made().get(0)).sms.mCeOpenHelper);
        Answer rows = ask(true, "content://sms", "_id");
        assertEquals(rows.toString(), written, rows.rows().size());
        assertEquals("1", ServedApp.answer(sms, true, () -> app("sms").delete(Uri.parse("content://sms/1"), null, null)));
        assertEquals(1, ask(false, "content://sms").rows().size());
        assertTrue(ServedApp.answer(sms, false, () -> app("sms").insert(Uri.parse("content://sms"), new ContentValues(large))).startsWith("content://"));
    }

    /** ADR-535: what the decoys of an earlier process left is removed when a provider starts, and one in use stays. */
    @Test public void folderOfAnEarlierProcessIsRemoved() throws Exception {
        ask(true, "content://mms/part");
        List<String> used = ServedApp.folders();
        assertEquals(1, used.size());
        File left = new File(mContext.getNoBackupFilesDir(), "store/left/app_parts");
        assertTrue(left.mkdirs());
        Files.writeString(new File(left, "PART_1").toPath(), SECRET);
        assertEquals(2, ServedApp.folders().size());
        new SmsProvider().attachInfo(mContext, null);
        assertEquals(used, ServedApp.folders());
    }

    private String opened(boolean served, String uri, String mode) throws Exception {
        String authority = Uri.parse(uri).getAuthority();
        return ServedApp.as(mProviders.get(authority), served, () -> {
            try (ParcelFileDescriptor file = app(authority).openFile(Uri.parse(uri), mode)) {
                return file == null ? "nothing" : "a file";
            } catch (Exception e) {
                return e.getClass().getSimpleName() + " " + e.getMessage();
            }
        });
    }

    /** What a phone without that MMS says. */
    @Test public void fileOfAMessageIsNotThere() throws Exception {
        for (String uri : List.of("content://mms/part/1", "content://mms/part", "content://mms/1", "content://mms", "content://sms/1", "content://mms-sms/1")) {
            for (String mode : List.of("r", "w", "rw", "rwt", "x")) assertEquals(uri, opened(false, uri, mode), opened(true, uri, mode));
        }
        String gone = opened(true, "content://mms/part/1", "r");
        owner();
        assertEquals("a file", opened(false, "content://mms/part/1", "r"));
        for (String mode : List.of("r", "w")) assertEquals(gone, opened(true, "content://mms/part/1", mode));
    }

    /** A decoy that fails is no reason to answer from the real messages. */
    @Test public void failingDecoyTellsNothingReal() throws Exception {
        owner();
        assertEquals(null, ask(true, "content://sms").fails());
        ((TripwireMessages) ServedApp.made().get(0)).sms.mCeOpenHelper.getWritableDatabase().execSQL("DROP VIEW sms_restricted");
        Answer answer = ask(true, "content://sms");
        assertTrue(answer.toString(), answer.fails() != null && answer.fails().startsWith("throws SQLiteException"));
        assertEquals(1, ask(false, "content://sms").rows().size());
    }
}
