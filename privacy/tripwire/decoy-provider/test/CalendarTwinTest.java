package com.android.providers.calendar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Application;
import android.content.ContentProviderOperation;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.UriMatcher;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ProviderInfo;
import android.content.pm.UserInfo;
import android.net.Uri;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Attendees;
import android.provider.CalendarContract.CalendarAlerts;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Colors;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.ExtendedProperties;
import android.provider.CalendarContract.Reminders;

import com.android.providers.calendar.enterprise.CrossProfileCalendarHelper;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.decoy.content.TripwirePersona;
import org.oblivios.decoy.content.TripwirePersonaFactory;
import org.oblivios.decoy.content.country.Packs;
import org.oblivios.decoy.content.surface.CalEvent;
import org.oblivios.tripwire.decoy.ServedApp;
import org.oblivios.tripwire.decoy.TripwireDecoy;
import org.oblivios.tripwire.decoy.Twin;
import org.oblivios.tripwire.decoy.Twin.Answer;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowUserManager;
import org.robolectric.util.ReflectionHelpers;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;

/**
 * The days off of one persona twice: in the real calendar, written by an app into a calendar of the phone itself, and served
 * by the decoy. The same questions to both have to give the same answers, column by column (ADR-524).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = Application.class, shadows = ServedApp.Services.class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class CalendarTwinTest {
    private static final String CALENDAR = "content://com.android.calendar/";
    private static final String APP = "com.android.calendar";
    private static final String NAME = "Agenda";
    private static final String SECRET = "4711";

    /** The calendar of the phone, after the work that it does in a thread when it starts. */
    public static final class Real extends CalendarProvider2 {
        int mWork = UserHandle.USER_NULL;

        @Override protected CalendarDatabaseHelper getDatabaseHelper(Context context) { return new CalendarDatabaseHelper(context); }
        @Override protected void postInitialize() { doUpdateTimezoneDependentFields(); }
        @Override protected String getCallingPackageName() { return getCachedCallingPackage() == null ? APP : super.getCallingPackageName(); }
        @Override protected int getWorkProfileUserId() { return mWork; }
        @Override protected void initCalendarAlarm() {
            mCalendarAlarm = new CalendarAlarmManager(getContext()) {
                @Override void rescheduleMissedAlarms() {}
            };
        }
        @Override protected void initCrossProfileCalendarHelper() {
            mCrossProfileCalendarHelper = new CrossProfileCalendarHelper(getContext()) {
                @Override public boolean isPackageAllowedToAccessCalendar(String packageName, int user) { return true; }
            };
        }
    }

    private Application mContext;
    private Real mProvider;
    private TripwirePersona mPersona;
    private Twin mTwin;
    private long mCalendar;

    @Before public void setUp() throws Exception {
        ServedApp.install(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR);
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Amsterdam"));
        mContext = RuntimeEnvironment.getApplication();
        PackageInfo app = new PackageInfo();
        app.packageName = APP;
        app.applicationInfo = new ApplicationInfo();
        app.applicationInfo.packageName = APP;
        app.applicationInfo.nonLocalizedLabel = NAME;
        shadowOf(mContext.getPackageManager()).installPackage(app);
        mPersona = TripwirePersonaFactory.make(ServedApp.SEED,
                Packs.forDevice("nl", ZoneId.systemDefault(), Locale.getDefault()), Instant.now()).orElseThrow();
        mProvider = new Real();
        ProviderInfo info = new ProviderInfo();
        info.authority = CalendarContract.AUTHORITY;
        mProvider.attachInfo(mContext, info);
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, mProvider);
        mCalendar = calendar(NAME);
        for (CalEvent event : mPersona.events()) event(mCalendar, event.title(), event.start().toEpochMilli(), event.end().toEpochMilli());
        mTwin = new Twin(mProvider, Set.of());
    }

    private static Uri account(Uri uri, String name) {
        return uri.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(Calendars.ACCOUNT_NAME, name)
                .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build();
    }

    /** A calendar without an account, as CalendarWriter of the duress decoy and calendar apps make it. */
    private long calendar(String name) {
        ContentValues values = new ContentValues();
        values.put(Calendars.ACCOUNT_NAME, name);
        values.put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL);
        values.put(Calendars.OWNER_ACCOUNT, name);
        values.put(Calendars.NAME, name);
        values.put(Calendars.CALENDAR_DISPLAY_NAME, name);
        values.put(Calendars.CALENDAR_COLOR, 0xFF2952A3);
        values.put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER);
        values.put(Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().getID());
        values.put(Calendars.SYNC_EVENTS, 1);
        values.put(Calendars.VISIBLE, 1);
        return ContentUris.parseId(mProvider.insert(account(Calendars.CONTENT_URI, name), values));
    }

    private long event(long calendar, String title, long start, long end) {
        ContentValues values = new ContentValues();
        values.put(Events.CALENDAR_ID, calendar);
        values.put(Events.TITLE, title);
        values.put(Events.DTSTART, start);
        values.put(Events.DTEND, end);
        values.put(Events.EVENT_TIMEZONE, "UTC");
        values.put(Events.ALL_DAY, 1);
        return ContentUris.parseId(mProvider.insert(Events.CONTENT_URI, values));
    }

    private Answer ask(boolean served, String path, String... projection) throws Exception {
        return mTwin.ask(served, CALENDAR + path, projection.length == 0 ? null : projection, null, null, null);
    }

    /** The events around the end of this year, where school and public holidays overlap. */
    private CalEvent someEvent() {
        return mPersona.events().stream().filter(e -> e.end().isAfter(Instant.now())).findFirst().orElseThrow();
    }

    private static String day(long millis) {
        return String.valueOf(millis / 86_400_000L + 2_440_588);
    }

    /** Every address that the provider knows, read from its matcher, with real values and with wrong ones. */
    private List<String> addresses() {
        Set<String> known = new LinkedHashSet<>();
        Twin.addresses(ReflectionHelpers.<UriMatcher>getStaticField(CalendarProvider2.class, "sUriMatcher"), "", known);
        assertTrue("only " + known, known.size() >= 38);
        long start = someEvent().start().toEpochMilli();
        List<String> all = new ArrayList<>();
        for (String address : known) {
            // a window of milliseconds and one of days, each asked in both ways
            all.addAll(Twin.filled(Set.of(address), List.of(String.valueOf(start), String.valueOf(start + 40 * 86_400_000L), "x"), List.of("0", "1", "3", "999999")));
            if (address.contains("*")) {
                all.addAll(Twin.filled(Set.of(address), List.of(day(start), day(start + 40 * 86_400_000L), "dag"), List.of("1")));
            }
        }
        for (String more : List.of("", "nothing", "events/x", "events/1/2", "calendars/x", "instances", "instances/when", "instances/when/1", "enterprise")) {
            all.add(CALENDAR + more);
        }
        return all;
    }

    @Test public void everyAddressTheSameAnswer() throws Exception {
        for (String uri : addresses()) {
            mTwin.compare(uri, null, null, null, null);
            mTwin.compare(uri, new String[] {"_id"}, "_id > ?", new String[] {"1"}, "_id DESC");
        }
        assertEquals(TripwireDecoy.CHANNEL_CALENDAR, ServedApp.sChannel);
        mTwin.compared(300);
    }

    @Test public void sameQuestionsSameAnswers() throws Exception {
        long start = someEvent().start().toEpochMilli();
        String title = someEvent().title();
        List<String> windows = new ArrayList<>();
        for (long from : new long[] {start, start - 400 * 86_400_000L, start + 200 * 86_400_000L, 0}) {
            for (int days : new int[] {0, 1, 60, 500}) {
                long to = from + days * 86_400_000L;
                windows.add("instances/when/" + from + "/" + to);
                windows.add("instances/whenbyday/" + day(from) + "/" + day(to));
                windows.add("instances/groupbyday/" + day(from) + "/" + day(to));
                windows.add("instances/search/" + from + "/" + to + "/" + Uri.encode(title));
                windows.add("instances/searchbyday/" + day(from) + "/" + day(to) + "/" + title.charAt(0));
            }
        }
        for (String window : windows) {
            mTwin.compare(CALENDAR + window, null, null, null, null);
            mTwin.compare(CALENDAR + window, new String[] {"title", "begin", "end", "startDay", "endDay", "startMinute", "endMinute", "event_id"},
                    "visible = ? AND selfAttendeeStatus != 2", window.contains("groupby") ? null : new String[] {"1"}, "begin ASC, end DESC, title ASC");
        }
        for (String path : List.of("events", "events?account_name=" + NAME + "&account_type=LOCAL", "events?account_name=x&account_type=LOCAL",
                "events?caller_is_syncadapter=true", "events?limit=1", "events/2", "event_entities", "calendars", "calendars?account_name=" + NAME, "calendars/1",
                "instances/when/" + start + "/" + (start + 86_400_000L))) {
            for (String[] projection : new String[][] {null, {"_id"}, {"_count"}, {"title", "nothing"}, {"COUNT(*)"}, {"*"}, {"_id", "_id AS n"}, {"calendar_displayName"},
                    {"mutators", "dirty", "organizer", "lastDate", "description", "eventLocation", "calendar_color", "ownerAccount"}, {"name"}, {"(SELECT 1)"}}) {
                mTwin.compare(CALENDAR + path, projection, null, null, null);
            }
            for (String where : List.of("deleted = 0", "title = '" + title + "'", "nothing = 1", "1) OR (1", "1=1) --", "", "account_type = 'LOCAL'", "eventLocation IS NULL",
                    "description = ''", "_id IN (SELECT _id FROM Events)", "dtstart > 0 AND dtend IS NOT NULL")) {
                mTwin.compare(CALENDAR + path, null, where, null, "_id LIMIT 3");
            }
            mTwin.compare(CALENDAR + path, null, "title LIKE ?", new String[] {"%dag%"}, "nothing");
            mTwin.compare(CALENDAR + path, null, null, new String[] {"1"}, null);
        }
        mTwin.compared(350);
    }

    /** The app reads the calendar of the phone that it runs on: its zone, and the name of its calendar app. */
    @Test public void calendarIsThatOfThisPhone() throws Exception {
        assertEquals("text Europe/Amsterdam", ask(true, "calendars", "calendar_timezone").rows().get(0).get("calendar_timezone"));
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Lisbon"));
        assertEquals("text Europe/Lisbon", ask(true, "calendars", "calendar_timezone").rows().get(0).get("calendar_timezone"));
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Amsterdam"));
        assertEquals("text " + NAME, ask(true, "calendars", "calendar_displayName").rows().get(0).get("calendar_displayName"));
        ServedApp.decoys().clear();
        shadowOf(mContext.getPackageManager()).removePackage(APP);
        assertEquals(mPersona.events().size(), ask(true, "events", "_id").rows().size());
        assertNotEquals("text ", ask(true, "calendars", "calendar_displayName").rows().get(0).get("calendar_displayName"));
    }

    private Map<String, Answer> served() throws Exception {
        Map<String, Answer> answers = new TreeMap<>();
        for (String uri : addresses()) answers.put(uri, mTwin.ask(true, uri, null, null, null, null));
        return answers;
    }

    /** A calendar of the owner in every table that an app can ask, a home zone, and a work profile. */
    @Test public void calendarOfTheOwnerStaysHidden() throws Exception {
        Map<String, Answer> before = served();
        ServedApp.decoys().clear();  // the numbers of the instances tell what was asked before
        long calendar = calendar(SECRET);
        long start = someEvent().start().toEpochMilli();
        long event = event(calendar, SECRET, start, start + 86_400_000L);
        ContentValues values = new ContentValues();
        values.put(Reminders.EVENT_ID, event);
        values.put(Reminders.MINUTES, 47);
        mProvider.insert(Reminders.CONTENT_URI, new ContentValues(values));
        values.clear();
        values.put(Attendees.EVENT_ID, event);
        values.put(Attendees.ATTENDEE_NAME, SECRET);
        mProvider.insert(Attendees.CONTENT_URI, new ContentValues(values));
        values.clear();
        values.put(ExtendedProperties.EVENT_ID, event);
        values.put(ExtendedProperties.NAME, SECRET);
        values.put(ExtendedProperties.VALUE, SECRET);
        mProvider.insert(account(ExtendedProperties.CONTENT_URI, SECRET), new ContentValues(values));
        values.clear();
        values.put(Colors.COLOR_TYPE, Colors.TYPE_EVENT);
        values.put(Colors.COLOR_KEY, SECRET);
        values.put(Colors.COLOR, 1);
        mProvider.insert(account(Colors.CONTENT_URI, SECRET), new ContentValues(values));
        values.clear();
        values.put(CalendarAlerts.EVENT_ID, event);
        values.put(CalendarAlerts.BEGIN, start);
        values.put(CalendarAlerts.END, start);
        values.put(CalendarAlerts.ALARM_TIME, start);
        values.put(CalendarAlerts.STATE, 0);
        mProvider.insert(CalendarAlerts.CONTENT_URI, new ContentValues(values));
        mProvider.mCalendarCache.writeTimezoneType(CalendarCache.TIMEZONE_TYPE_HOME);
        mProvider.mCalendarCache.writeTimezoneInstances("Pacific/Fiji");
        for (String table : List.of("events", "calendars", "attendees", "extendedproperties", "colors")) {
            assertTrue(table, ask(false, table).toString().contains(SECRET));
        }
        assertTrue(ask(false, "properties").toString().contains("Fiji"));
        assertEquals(1, ask(false, "calendar_alerts").rows().size());
        mProvider.mWork = 10;
        ShadowUserManager users = shadowOf(mContext.getSystemService(UserManager.class));
        users.addUser(10, "work", UserInfo.FLAG_MANAGED_PROFILE);
        users.addProfile(0, 10, "work", UserInfo.FLAG_MANAGED_PROFILE);
        Map<String, Answer> after = served();
        before.forEach((uri, answer) -> mTwin.differ(uri, answer, after.get(uri)));
        assertFalse(after.toString().contains(SECRET));
        mTwin.compared(0);
    }

    /** ADR-470: nothing of the decoy reaches the owner's calendar, and nobody is told or woken by it. */
    @Test public void nothingIsWrittenIntoTheRealDatabase() throws Exception {
        String before = Twin.database(mProvider.getReadableDatabase());
        assertTrue(before.length() > 5_000);
        ShadowContentResolver told = shadowOf(mContext.getContentResolver());
        AlarmManager alarms = mContext.getSystemService(AlarmManager.class);
        while (shadowOf(alarms).getNextScheduledAlarm() != null) { }
        List<Object> outside = List.of(told.getNotifiedUris().size(), shadowOf(mContext).getBroadcastIntents().size(),
                shadowOf(mContext).getRegisteredReceivers().size(), syncs());
        served();
        assertEquals(before, Twin.database(mProvider.getReadableDatabase()));
        assertEquals(outside, List.of(told.getNotifiedUris().size(), shadowOf(mContext).getBroadcastIntents().size(),
                shadowOf(mContext).getRegisteredReceivers().size(), syncs()));
        assertEquals("the phone wakes up for the decoy", null, shadowOf(alarms).peekNextScheduledAlarm());
    }

    private static int syncs() {
        int requests = 0;
        for (android.accounts.Account account : new android.accounts.Account[] {null, new android.accounts.Account(NAME, CalendarContract.ACCOUNT_TYPE_LOCAL)}) {
            ShadowContentResolver.Status status = ShadowContentResolver.getStatus(account, CalendarContract.AUTHORITY);
            requests += status == null ? 0 : status.syncRequests;
        }
        return requests;
    }

    private static ContentValues values(Object... pairs) {
        ContentValues values = new ContentValues();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], String.valueOf(pairs[i + 1]));
        return values;
    }

    /** TW2-REV-49, TW2-REV-50: each write gets the answer of the real provider and is there afterwards, for the app alone. */
    @Test public void sameWrites() throws Exception {
        long start = someEvent().start().toEpochMilli();
        ServedApp.Door app = new ServedApp.Door(mProvider);
        List<ContentValues> rows = List.of(new ContentValues(), values("nothing", 1),
                values("calendar_id", 1, "title", "x", "dtstart", start, "dtend", start + 3_600_000, "eventTimezone", "Europe/Amsterdam"),
                values("calendar_id", 1, "title", "w", "dtstart", start, "duration", "P3600S", "rrule", "FREQ=WEEKLY;COUNT=5", "eventTimezone", "UTC", "hasAlarm", 1),
                values("calendar_id", 9, "title", "x", "dtstart", start, "dtend", start, "eventTimezone", "UTC"), values("title", "new", "originalInstanceTime", start),
                values("event_id", 1, "minutes", 10, "method", 1), values("event_id", 2, "attendeeName", "a", "attendeeEmail", "a@example.org", "attendeeStatus", 1),
                values("event_id", 1, "name", "n", "value", "v"), values("event_id", 1, "begin", start, "end", start, "alarmTime", start, "state", 0, "minutes", 5),
                values("name", "c", "calendar_displayName", "c", "account_name", "a", "account_type", "LOCAL", "ownerAccount", "a", "calendar_access_level", 700),
                values("color", 1, "color_index", "1", "color_type", 1), values("visible", 0), values("value", "UTC"));
        List<String> uris = new ArrayList<>(addresses());
        for (String table : List.of("calendars", "events", "extendedproperties", "colors", "syncstate", "attendees")) {
            uris.add(account(Uri.parse(CALENDAR + table), NAME).toString());
        }
        Map<String, ServedApp.Call<Object>> writes = new LinkedHashMap<>();
        for (String uri : uris) {
            Uri u = Uri.parse(uri);
            for (ContentValues row : rows) {
                writes.put("insert " + uri + " " + row, () -> app.insert(u, new ContentValues(row)));
                writes.put("update " + uri + " " + row, () -> app.update(u, new ContentValues(row), null, null));
                writes.put("update some of " + uri + " " + row, () -> app.update(u, new ContentValues(row), "_id = 2", null));
            }
            writes.put("bulk " + uri, () -> app.bulkInsert(u, new ContentValues[] {new ContentValues(rows.get(2)), new ContentValues(rows.get(0))}));
            writes.put("delete some of " + uri, () -> app.delete(u, "_id = ?", new String[] {"4"}));
        }
        writes.put("batch", () -> app.applyBatch(batch(rows.get(2), 12345)));
        int changed = sameWrites(writes);
        for (String uri : uris) mTwin.compare(uri, null, null, null, null);
        assertTrue(ask(true, "events").rows().size() > 5);
        writes.clear();
        for (String uri : uris) writes.put("delete " + uri, () -> app.delete(Uri.parse(uri), null, null));
        changed += sameWrites(writes);
        assertTrue("only " + changed + " writes changed a row", changed > 30);
        for (String uri : uris) mTwin.compare(uri, null, null, null, null);
        mTwin.compared(0);
    }

    /** Sends the writes to the decoy and then to the real provider, compares the answers, and tells how many changed a row. */
    private int sameWrites(Map<String, ServedApp.Call<Object>> writes) throws Exception {
        AlarmManager alarms = mContext.getSystemService(AlarmManager.class);
        while (shadowOf(alarms).getNextScheduledAlarm() != null) { }
        int syncs = syncs();
        int broadcasts = shadowOf(mContext).getBroadcastIntents().size();
        String before = Twin.database(mProvider.getReadableDatabase());
        Map<String, String> decoy = new LinkedHashMap<>();
        for (String write : writes.keySet()) {
            int told = ServedApp.sTold;
            decoy.put(write, ServedApp.answer(mProvider, true, writes.get(write)));
            assertEquals("the decoy told once of " + write, told + 1, ServedApp.sTold);
        }
        assertEquals("a write of the served app reached the owner", before, Twin.database(mProvider.getReadableDatabase()));
        assertEquals("the phone wakes up for the decoy", null, shadowOf(alarms).peekNextScheduledAlarm());
        assertEquals("a sync or a broadcast of the decoy", List.of(syncs, broadcasts), List.of(syncs(), shadowOf(mContext).getBroadcastIntents().size()));
        int changed = 0;
        String now = before;
        for (String write : writes.keySet()) {
            long rows = Twin.writes(mProvider.getReadableDatabase());
            mTwin.differ(write, ServedApp.answer(mProvider, false, writes.get(write)), decoy.get(write));
            if (rows == Twin.writes(mProvider.getReadableDatabase())) continue;  // to read it all takes most of this test
            String then = now;
            now = Twin.database(mProvider.getReadableDatabase());
            if (!now.equals(then)) changed++;
        }
        return changed;
    }

    /** Fails at its end when this many events are not there. */
    private static ArrayList<ContentProviderOperation> batch(ContentValues event, int expected) {
        return new ArrayList<>(List.of(ContentProviderOperation.newInsert(Events.CONTENT_URI).withValues(event).build(),
                ContentProviderOperation.newDelete(ContentUris.withAppendedId(Events.CONTENT_URI, 1)).build(),
                ContentProviderOperation.newAssertQuery(Events.CONTENT_URI).withExpectedCount(expected).build()));
    }

    /** What an app writes is there for its next question, with its name on it, and it hears of the change. */
    @Test public void writtenEventIsOfTheAppAlone() throws Exception {
        ServedApp.Door app = new ServedApp.Door(mProvider);
        int events = ask(true, "events").rows().size();
        ShadowContentResolver told = shadowOf(mContext.getContentResolver());
        int before = told.getNotifiedUris().size();
        ContentValues event = values("calendar_id", 1, "title", "Nieuw", "dtstart", 5, "dtend", 6, "eventTimezone", "UTC");
        Uri added = ServedApp.as(mProvider, true, () -> app.insert(Events.CONTENT_URI, event));
        List<ShadowContentResolver.NotifiedUri> changes = told.getNotifiedUris().subList(before, told.getNotifiedUris().size());
        assertEquals("told of one change", 1, changes.size());
        assertEquals("no sync", 0, changes.get(0).flags & ContentResolver.NOTIFY_SYNC_TO_NETWORK);
        assertEquals("text " + ServedApp.NAME, ask(true, "events/" + added.getLastPathSegment(), "mutators").rows().get(0).get("mutators"));
        assertEquals(events + 1, ask(true, "events").rows().size());
        assertEquals(events, ask(false, "events").rows().size());
    }

    /** TW2-REV-07: a batch asserts on the rows of the decoy, also of an app with one of the two permissions. */
    private void batchTellsNothing(String denied) throws Exception {
        event(mCalendar, SECRET, 1, 2);  // one more than in the decoy
        shadowOf(mContext).denyPermissions(denied);
        String before = Twin.database(mProvider.getReadableDatabase());
        int events = mPersona.events().size();
        ContentValues event = values("calendar_id", 1, "title", "x", "dtstart", 5, "dtend", 6, "eventTimezone", "UTC");
        ServedApp.Door app = new ServedApp.Door(mProvider);
        String wrong = ServedApp.answer(mProvider, true, () -> app.applyBatch(batch(event, events + 1)));
        assertTrue(wrong, wrong.startsWith("throws OperationApplicationException"));
        assertEquals(3, ServedApp.as(mProvider, true, () -> app.applyBatch(batch(event, events))).length);
        assertEquals(before, Twin.database(mProvider.getReadableDatabase()));
    }

    @Test public void batchOfAReaderTellsNothingReal() throws Exception {
        batchTellsNothing(Manifest.permission.WRITE_CALENDAR);
    }

    @Test public void batchOfAWriterTellsNothingReal() throws Exception {
        batchTellsNothing(Manifest.permission.READ_CALENDAR);
    }

    @Test public void decoyIsInMemoryAndBounded() throws Exception {
        ask(true, "events");
        ServedApp.inMemoryAndBounded(((CalendarProvider2) ServedApp.made().get(0)).getDatabaseHelper());
    }

    /** A decoy that fails is no reason to answer from the real calendar. */
    @Test public void failingDecoyTellsNothingReal() throws Exception {
        assertEquals(null, ask(true, "events").fails());
        ((CalendarProvider2) ServedApp.made().get(0)).getWritableDatabase().execSQL("DROP TABLE Events");
        Answer answer = ask(true, "events");
        assertTrue(answer.toString(), answer.fails() != null && answer.fails().startsWith("throws SQLiteException"));
        assertEquals(mPersona.events().size(), ask(false, "events").rows().size());
    }
}
