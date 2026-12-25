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
import android.content.ContentProviderResult;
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
        @Override protected String getCallingPackageName() { return APP; }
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

    /** ADR-474: a served app is told that each write went well, and nothing has changed. */
    @Test public void writesGoNowhere() throws Exception {
        String before = Twin.database(mProvider.getReadableDatabase());
        Answer served = ask(true, "events");
        ContentValues values = new ContentValues();
        values.put(Events.CALENDAR_ID, mCalendar);
        values.put(Events.TITLE, SECRET);
        values.put(Events.DTSTART, 1L);
        values.put(Events.DTEND, 2L);
        values.put(Events.EVENT_TIMEZONE, "UTC");
        ServedApp.as(mProvider, true, () -> {
            long last = mPersona.events().size();
            for (int i = 0; i < 2; i++) {
                Uri uri = mProvider.insert(Events.CONTENT_URI, values);
                assertTrue(uri + " after " + last, ContentUris.parseId(uri) > last);
                last = ContentUris.parseId(uri);
            }
            assertEquals(1, mProvider.update(Events.CONTENT_URI, values, null, null));
            assertEquals(1, mProvider.delete(Events.CONTENT_URI, null, null));
            int told = ServedApp.sTold;
            assertEquals(2, mProvider.bulkInsert(Events.CONTENT_URI, new ContentValues[] {values, values}));
            assertEquals("one call of the app is told once", told + 1, ServedApp.sTold);
            ArrayList<ContentProviderOperation> batch = new ArrayList<>(List.of(ContentProviderOperation.newInsert(Events.CONTENT_URI).withValues(values).build(),
                    ContentProviderOperation.newDelete(Events.CONTENT_URI).build(),
                    ContentProviderOperation.newAssertQuery(Events.CONTENT_URI).withExpectedCount(12345).build()));
            ContentProviderResult[] results = mProvider.applyBatch(batch);
            assertEquals(3, results.length);
            assertTrue(ContentUris.parseId(results[0].uri) > last);
            assertEquals(1, (int) results[1].count);
            return null;
        });
        assertEquals(before, Twin.database(mProvider.getReadableDatabase()));
        assertEquals(served, ask(true, "events"));
        // the same call of the phone itself does change it
        ServedApp.as(mProvider, false, () -> mProvider.delete(account(Events.CONTENT_URI, NAME), "_id > 0", null));
        assertEquals(0, ask(false, "events").rows().size());
    }

    /** What a batch of an app with this one permission gets: whether an assert on the real rows holds (TW2-REV-07). */
    private void batchTellsNothing(String denied) throws Exception {
        shadowOf(mContext).denyPermissions(denied);
        String before = Twin.database(mProvider.getReadableDatabase());
        ArrayList<ContentProviderOperation> batch = new ArrayList<>(List.of(
                ContentProviderOperation.newAssertQuery(Events.CONTENT_URI).withExpectedCount(12345).build(),
                ContentProviderOperation.newDelete(ContentUris.withAppendedId(Events.CONTENT_URI, 1)).build()));
        assertEquals(2, ServedApp.as(mProvider, true, () -> mProvider.applyBatch(batch)).length);
        assertEquals(before, Twin.database(mProvider.getReadableDatabase()));
    }

    @Test public void readerRunsNoBatch() throws Exception {
        batchTellsNothing(Manifest.permission.WRITE_CALENDAR);
    }

    @Test public void writerRunsNoBatch() throws Exception {
        batchTellsNothing(Manifest.permission.READ_CALENDAR);
    }

    /** A decoy that fails is no reason to answer from the real calendar. */
    @Test public void failingDecoyTellsNothingReal() throws Exception {
        assertEquals(null, ask(true, "events").fails());
        Object decoy = ServedApp.decoys().values().iterator().next();
        android.database.sqlite.SQLiteDatabase db = decoy instanceof CalendarProvider2 provider ? provider.getWritableDatabase()
                : (android.database.sqlite.SQLiteDatabase) decoy;
        db.execSQL("DROP TABLE Events");
        Answer answer = ask(true, "events");
        assertTrue(answer.toString(), answer.fails() != null && answer.fails().startsWith("throws SQLiteException"));
        assertEquals(mPersona.events().size(), ask(false, "events").rows().size());
    }
}
