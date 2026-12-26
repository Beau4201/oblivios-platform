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

import com.android.internal.os.BackgroundThread;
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
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.ShadowUserManager;
import org.robolectric.util.ReflectionHelpers;

import java.lang.ref.WeakReference;
import java.time.Duration;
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
import java.util.concurrent.CountDownLatch;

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
        // the phone did this long ago
        mProvider.mCalendarAlarm.runScheduleNextAlarm(false, mProvider);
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

    private static void idle(Duration time) {
        shadowOf(BackgroundThread.get().getLooper()).idleFor(time);
    }

    /** TW2-REV-55: 5 seconds after a change the phone looks for the next alarm and lists it, and so does the decoy, which sets no alarm. */
    @Test public void sameAlerts() throws Exception {
        Twin twin = new Twin(mProvider, Set.of("creationTime"));
        ServedApp.Door app = new ServedApp.Door(mProvider);
        AlarmManager alarms = mContext.getSystemService(AlarmManager.class);
        long hour = 3_600_000;
        long start = System.currentTimeMillis() + 3 * hour;
        int today = mPersona.events().size() + 1;
        int later = today + 1;
        Uri events = Events.CONTENT_URI;
        Uri event = ContentUris.withAppendedId(events, today);
        Uri reminders = Reminders.CONTENT_URI;
        ContentValues soon = values("calendar_id", 1, "title", "a", "dtstart", start, "dtend", start + hour, "eventTimezone", "UTC");
        ContentValues far = values("calendar_id", 1, "title", "b", "dtstart", start + 100 * hour, "dtend", start + 101 * hour, "eventTimezone", "UTC");
        Map<String, ServedApp.Call<Object>> steps = new LinkedHashMap<>();
        List<Integer> listed = new ArrayList<>();
        steps.put("an event", () -> app.insert(events, new ContentValues(soon)));
        listed.add(0);
        steps.put("a reminder", () -> app.insert(reminders, values("event_id", today, "minutes", 10, "method", 1)));
        listed.add(1);
        steps.put("an event of next week", () -> app.insert(events, new ContentValues(far)));
        listed.add(1);
        steps.put("its reminder", () -> app.insert(reminders, values("event_id", later, "minutes", 10, "method", 1)));
        listed.add(1);
        steps.put("another time", () -> app.update(reminders, values("minutes", 30), "event_id = " + today, null));
        listed.add(1);
        steps.put("a second reminder at the same time", () -> app.insert(reminders, values("event_id", today, "minutes", 30, "method", 1)));
        listed.add(1);
        steps.put("moved by the account", () -> app.update(account(event, NAME), values("dtstart", start + hour, "dtend", start + 2 * hour), null, null));
        listed.add(1);
        steps.put("a hidden calendar", () -> app.update(ContentUris.withAppendedId(Calendars.CONTENT_URI, 1), values("visible", 0), null, null));
        listed.add(0);
        steps.put("a calendar that is shown", () -> app.update(ContentUris.withAppendedId(Calendars.CONTENT_URI, 1), values("visible", 1), null, null));
        listed.add(1);
        steps.put("a mark on the alert", () -> app.update(Uri.parse(CALENDAR + "calendar_alerts"), values("notifyTime", 7), null, null));
        listed.add(1);
        steps.put("all again", () -> app.update(Uri.parse(CALENDAR + "schedule_alarms_remove"), null, null, null)); // without the mark
        listed.add(1);
        steps.put("all again while a check waits", () -> {
            app.update(Uri.parse(CALENDAR + "calendar_alerts"), values("notifyTime", 7), null, null);
            app.update(ContentUris.withAppendedId(Calendars.CONTENT_URI, 1), values("visible", 1), null, null); // asks for the check
            return app.update(Uri.parse(CALENDAR + "schedule_alarms_remove"), null, null, null);
        });
        listed.add(1);
        steps.put("no reminder", () -> app.delete(reminders, "event_id = " + today, null));
        listed.add(1); // the provider keeps the alert until its event goes
        steps.put("a reminder in a batch", () -> app.applyBatch(new ArrayList<>(List.of(
                ContentProviderOperation.newInsert(reminders).withValues(values("event_id", today, "minutes", 5, "method", 1)).build()))));
        listed.add(1);
        steps.put("no event", () -> app.delete(event, null, null));
        listed.add(0);
        List<Integer> rows = new ArrayList<>();
        for (String step : steps.keySet()) {
            int set = shadowOf(alarms).getScheduledAlarms().size();
            String decoy = ServedApp.answer(mProvider, true, steps.get(step));
            idle(Duration.ofMillis(4_900));
            if (step.equals("a reminder")) assertEquals("before the phone looks", 0, ask(true, "calendar_alerts").rows().size());
            idle(Duration.ofSeconds(5));
            assertEquals("an alarm for the decoy after " + step, set, shadowOf(alarms).getScheduledAlarms().size());
            assertEquals(step, ServedApp.answer(mProvider, false, steps.get(step)), decoy);
            // what the alarm, the broadcast and the job of the phone come to
            if (mProvider.mCalendarAlarm.mNextAlarmCheckScheduled.get()) mProvider.mCalendarAlarm.runScheduleNextAlarm(step.startsWith("all again"), mProvider);
            Answer real = twin.ask(false, CALENDAR + "calendar_alerts", null, null, null, null);
            assertEquals("alerts after " + step, real, twin.ask(true, CALENDAR + "calendar_alerts", null, null, null, null));
            rows.add(real.rows().size());
            twin.compare(CALENDAR + "calendar_alerts/by_instance", null, null, null, null);
            twin.compare(CALENDAR + "instances/when/" + (start - 30 * hour) + "/" + (start + 30 * hour), null, null, null, "_id");
        }
        assertEquals(listed, rows);
        twin.compared(2 * steps.size());
    }

    /** An event of the app with an alarm at this time, a minute before it begins. */
    private void alarmAt(ServedApp.Door app, boolean served, String title, long time) throws Exception {
        long start = time + 60_000;
        Uri event = ServedApp.as(mProvider, served, () -> app.insert(Events.CONTENT_URI,
                values("calendar_id", 1, "title", title, "dtstart", start, "dtend", start + 3_600_000, "eventTimezone", "UTC")));
        ServedApp.as(mProvider, served, () -> app.insert(Reminders.CONTENT_URI, values("event_id", event.getLastPathSegment(), "minutes", 1, "method", 1)));
    }

    private void sameAlerts(Twin twin, String when, int listed) throws Exception {
        Answer real = twin.ask(false, CALENDAR + "calendar_alerts", null, null, null, "_id");
        assertEquals("rows on the phone " + when, listed, real.rows().size());
        assertEquals("alerts " + when, real, twin.ask(true, CALENDAR + "calendar_alerts", null, null, null, "_id"));
    }

    /** TW2-REV-59: an alarm that goes off has the phone look for the next one, also when its reminder was taken away; the decoy lists it too. */
    @Test public void nextAlertIsListedWhenOneGoesOff() throws Exception {
        Twin twin = new Twin(mProvider, Set.of("creationTime"));
        ServedApp.Door app = new ServedApp.Door(mProvider);
        long first = System.currentTimeMillis() + 8_000; // of the host, which the provider reads
        for (boolean served : new boolean[] {true, false}) {
            alarmAt(app, served, "a", first);
            alarmAt(app, served, "b", first + 2_000);  // listed with the first
            alarmAt(app, served, "c", first + 61_000); // a minute after the second
            alarmAt(app, served, "d", first + 200_000);
        }
        idle(Duration.ofSeconds(5));
        mProvider.mCalendarAlarm.runScheduleNextAlarm(false, mProvider);
        sameAlerts(twin, "before the first", 2);
        for (boolean served : new boolean[] {true, false}) {
            String event = ServedApp.as(mProvider, served, () -> {
                try (android.database.Cursor row = app.query(Events.CONTENT_URI, new String[] {"_id"}, "title = 'a'", null, null)) {
                    assertTrue(row.moveToFirst());
                    return row.getString(0);
                }
            });
            ServedApp.as(mProvider, served, () -> app.delete(Reminders.CONTENT_URI, "event_id = " + event, null));
        }
        for (int alarm = 0; alarm < 2; alarm++) {
            Thread.sleep(Math.max(0, first + 2_000 * alarm + 200 - System.currentTimeMillis()));
            idle(Duration.ofSeconds(8));
            // a phone that is awake waits for no question: an app can listen for the alert
            assertEquals("listed in time after alarm " + alarm, 1 + alarm, android.database.DatabaseUtils.queryNumEntries(
                    ((CalendarProvider2) ServedApp.made().get(0)).getWritableDatabase(), "CalendarAlerts"));
            mProvider.mCalendarAlarm.runScheduleNextAlarm(false, mProvider);
            // without that of the reminder that was taken away
            sameAlerts(twin, "after alarm " + alarm, 1 + alarm);
        }
    }

    /** When the decoy says that it listed its one alert. */
    private static long created() {
        return android.database.DatabaseUtils.longForQuery(((CalendarProvider2) ServedApp.made().get(0)).getWritableDatabase(),
                "SELECT creationTime FROM CalendarAlerts", null);
    }

    private static void near(String what, long expected, long time) {
        assertTrue(what + ": " + (time - expected) + " ms off", Math.abs(time - expected) < 5_000);
    }

    /** TW2-REV-60: an alarm wakes the phone for the check; an app that asks after a sleep finds in the decoy what it finds there. */
    @Test public void alertIsListedWhileThePhoneSleeps() throws Exception {
        Twin twin = new Twin(mProvider, Set.of("creationTime"));
        ServedApp.Door app = new ServedApp.Door(mProvider);
        long now = System.currentTimeMillis();
        for (boolean served : new boolean[] {true, false}) alarmAt(app, served, "a", now + 10_800_000);
        ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(4));
        sameAlerts(twin, "before the phone looks", 0);
        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(1));
        mProvider.mCalendarAlarm.runScheduleNextAlarm(false, mProvider);
        sameAlerts(twin, "after a sleep", 1);
        near("a check that is late tells so", now - 3_600_000, created());
    }

    /** A check that is late looks at the day after the time when it was due, as the phone did then. */
    @Test public void lateCheckLooksFromItsOwnTime() throws Exception {
        alarmAt(new ServedApp.Door(mProvider), true, "a", System.currentTimeMillis() + 23 * 3_600_000 + 1_800_000);
        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(1));
        assertEquals("a day after the check", 0, ask(true, "calendar_alerts").rows().size());
        idle(Duration.ofHours(6));
        assertEquals("a day from now", 1, ask(true, "calendar_alerts").rows().size());
    }

    /** An alarm in the past goes off at once: the check that follows is one of now, for which an event that is over is no more. */
    @Test public void alarmInThePastGoesOffNow() throws Exception {
        Twin twin = new Twin(mProvider, Set.of("creationTime"));
        ServedApp.Door app = new ServedApp.Door(mProvider);
        long now = System.currentTimeMillis();
        long minute = 60_000;
        for (boolean served : new boolean[] {true, false}) {
            for (long[] event : new long[][] {{-90, 60}, {-80, -30}}) {
                Uri added = ServedApp.as(mProvider, served, () -> app.insert(Events.CONTENT_URI, values("calendar_id", 1, "title", "a",
                        "dtstart", now + event[0] * minute, "dtend", now + event[1] * minute, "eventTimezone", "UTC")));
                ServedApp.as(mProvider, served, () -> app.insert(Reminders.CONTENT_URI, values("event_id", added.getLastPathSegment(), "minutes", 1, "method", 1)));
            }
        }
        idle(Duration.ofSeconds(5));
        for (int check = 0; check < 2; check++) mProvider.mCalendarAlarm.runScheduleNextAlarm(false, mProvider);
        sameAlerts(twin, "that is over", 1);
        near("the alarm in the past", now, created());
    }

    /** TW2-REV-60: the phone looks again when its clock is set, and so does the decoy, which hears it from the real provider. */
    @Test public void alertIsListedAfterTheClockWasSet() throws Exception {
        Twin twin = new Twin(mProvider, Set.of("creationTime"));
        ServedApp.Door app = new ServedApp.Door(mProvider);
        long time = System.currentTimeMillis() + 10_800_000;
        for (boolean served : new boolean[] {true, false}) alarmAt(app, served, "a", time);
        idle(Duration.ofSeconds(5));
        mProvider.mCalendarAlarm.runScheduleNextAlarm(false, mProvider);
        sameAlerts(twin, "before", 1);
        for (CalendarProvider2 one : List.of(mProvider, (CalendarProvider2) ServedApp.made().get(0))) one.getWritableDatabase().execSQL("DELETE FROM CalendarAlerts");
        mContext.sendBroadcast(new android.content.Intent(android.content.Intent.ACTION_TIME_CHANGED));
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue("the phone looks", mProvider.mCalendarAlarm.mNextAlarmCheckScheduled.get());
        sameAlerts(twin, "before the phone looks", 0);
        idle(Duration.ofSeconds(5));
        mProvider.mCalendarAlarm.runScheduleNextAlarm(false, mProvider);
        sameAlerts(twin, "after the clock was set", 1);
    }

    /** An alarm that the clock passes when it is set goes off then; one that waited for the phone to wake up was due at its time. */
    @Test public void clockPassesAnAlarm() throws Exception {
        ServedApp.Door app = new ServedApp.Door(mProvider);
        long now = System.currentTimeMillis();
        long hour = 3_600_000;
        alarmAt(app, true, "a", now + 3 * hour);
        idle(Duration.ofSeconds(5));
        CalendarProvider2 decoy = (CalendarProvider2) ServedApp.made().get(0);
        java.util.TreeSet<Long> alarms = org.robolectric.util.ReflectionHelpers.getField(decoy, "mAlarms");
        long clock = org.robolectric.util.ReflectionHelpers.<Long>getField(decoy, "mClock");
        // the clock was two hours back until now: an alarm of one hour ago was still to come, and one of three hours ago was due
        // the last one is asked for before the provider hears of the clock
        for (long[] alarm : new long[][] {{now - hour, now, 1}, {now - 3 * hour, now - 3 * hour, 1}, {now - hour, now, 0}}) {
            decoy.getWritableDatabase().execSQL("DELETE FROM CalendarAlerts");
            alarms.clear();
            alarms.add(alarm[0]);
            org.robolectric.util.ReflectionHelpers.setField(decoy, "mClock", clock - 2 * hour);
            if (alarm[2] == 1) mContext.sendBroadcast(new android.content.Intent(android.content.Intent.ACTION_TIME_CHANGED));
            shadowOf(android.os.Looper.getMainLooper()).idle();
            assertEquals(1, ask(true, "calendar_alerts").rows().size());
            near("the check of an alarm at " + (alarm[0] - now), alarm[1], created());
        }
        // set back: the alarm waits
        decoy.getWritableDatabase().execSQL("DELETE FROM CalendarAlerts");
        alarms.clear();
        alarms.add(now + hour);
        org.robolectric.util.ReflectionHelpers.setField(decoy, "mClock", clock + 2 * hour);
        mContext.sendBroadcast(new android.content.Intent(android.content.Intent.ACTION_TIME_CHANGED));
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(0, ask(true, "calendar_alerts").rows().size());
        assertEquals(Set.of(now + hour), alarms);
    }

    /** An app can ask for an alarm at every moment of a day: a hundred of them go off in one call, and the thread does the others. */
    @Test public void manyAlarmsHoldNoCall() throws Exception {
        assertEquals(null, ask(true, "events").fails());
        idle(Duration.ofSeconds(5));
        java.util.TreeSet<Long> alarms = org.robolectric.util.ReflectionHelpers.getField(ServedApp.made().get(0), "mAlarms");
        long now = System.currentTimeMillis();
        for (int alarm = 0; alarm < 150; alarm++) alarms.add(now - 10_000 - alarm);
        CountDownLatch asked = new CountDownLatch(1);
        BackgroundThread.getHandler().post(() -> {
            try {
                asked.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            assertEquals(null, ask(true, "events").fails());
            assertEquals("left for the thread", 50, alarms.size());
        } finally {
            asked.countDown();
        }
        idle(Duration.ofSeconds(1));
        assertEquals(0, alarms.size());
    }

    /** The phone also looks every 6 hours, for what came near without a change; the decoy as well, as long as it is there. */
    @Test public void alertsAreListedEverySixHours() throws Exception {
        // the provider reads the clock of the host, which does not move with that of the test: what is listed is removed
        long start = System.currentTimeMillis() + 3 * 3_600_000;
        ServedApp.Door app = new ServedApp.Door(mProvider);
        Uri event = ServedApp.as(mProvider, true, () -> app.insert(Events.CONTENT_URI,
                values("calendar_id", 1, "title", "a", "dtstart", start, "dtend", start + 3_600_000, "eventTimezone", "UTC")));
        // else each question asks the system when the user was unlocked
        assertTrue("a check before the app", ((CalendarProvider2) ServedApp.made().get(0)).mConfidenceChecker.mPrefs.contains("last_check_boot_count"));
        ServedApp.as(mProvider, true, () -> app.insert(Reminders.CONTENT_URI, values("event_id", event.getLastPathSegment(), "minutes", 10, "method", 1)));
        idle(Duration.ofSeconds(5));
        for (int check = 0; check < 3; check++) {
            assertEquals("listed at check " + check, 1, ask(true, "calendar_alerts").rows().size());
            ((CalendarProvider2) ServedApp.made().get(0)).getWritableDatabase().execSQL("DELETE FROM CalendarAlerts");
            // made just after the start of the phone, so the checks are at 6 and at 12 hours
            idle(Duration.ofMinutes(350));
            assertEquals("before check " + (check + 1), 0, ask(true, "calendar_alerts").rows().size());
            idle(Duration.ofMinutes(check == 0 ? 15 : 10));
        }
        WeakReference<Object> decoy = new WeakReference<>(ServedApp.made().get(0));
        ServedApp.drop();
        ShadowContentResolver.reset(); // it keeps the provider of each insert
        for (int i = 0; i < 100 && decoy.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }
        assertEquals("the check keeps a dropped decoy", null, decoy.get());
        idle(Duration.ofHours(6));
    }

    /** The first question after a phone slept for a day comes before the check, which a decoy does not report as a fault. */
    @Test public void sleepIsNoFault() throws Exception {
        assertEquals(null, ask(true, "events").fails());
        CountDownLatch awake = new CountDownLatch(1);
        BackgroundThread.getHandler().post(() -> {
            try {
                awake.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        ShadowSystemClock.advanceBy(Duration.ofHours(25));
        try {
            assertEquals(null, ask(true, "events").fails());
            assertFalse("a late check is reported", ((CalendarProvider2) ServedApp.made().get(0)).mConfidenceChecker.mPrefs.contains("last_wtf_realtime"));
        } finally {
            awake.countDown();
        }
    }

    @org.robolectric.annotation.Implements(UserManager.class)
    public static class UnlockedAtTheStart extends ShadowUserManager {
        @org.robolectric.annotation.Implementation protected long getUserUnlockRealtime() { return 1; }
    }

    /** A decoy that is being filled had no check yet; the provider reports that as a fault on a phone that was unlocked long ago. */
    @Config(shadows = UnlockedAtTheStart.class)
    @Test public void fillingIsNoFault() throws Exception {
        ShadowSystemClock.advanceBy(Duration.ofHours(1));
        assertEquals(null, ask(true, "events").fails());
        CalendarProvider2 decoy = (CalendarProvider2) ServedApp.made().get(0);
        assertEquals("the unlock that the decoy sees", 1, decoy.mConfidenceChecker.getUserUnlockTime());
        assertFalse("a decoy without a check is reported", decoy.mConfidenceChecker.mPrefs.contains("last_wtf_realtime"));
    }

    /** What an app does to its decoy does not end the process, where the calendar of the owner is too. */
    @Test public void brokenDecoyEndsNoProcess() throws Exception {
        assertEquals(null, ask(true, "events").fails());
        ServedApp.as(mProvider, true, () -> new ServedApp.Door(mProvider).delete(ContentUris.withAppendedId(Events.CONTENT_URI, 1), null, null));
        ((CalendarProvider2) ServedApp.made().get(0)).getWritableDatabase().execSQL("DROP TABLE CalendarAlerts");
        idle(Duration.ofSeconds(5));
        idle(Duration.ofHours(12));
        assertTrue("the thread of the process is there", BackgroundThread.get().isAlive());
        assertEquals(mPersona.events().size(), ask(false, "events").rows().size());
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
