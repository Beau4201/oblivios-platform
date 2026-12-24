#!/usr/bin/env python3
"""Text and structure check of the calendar provider hooks (ADR-470, ADR-474).

Usage: check-calendar-decoy.py <CalendarProvider checkout with the patch applied> [--mutate]
"""
from provider_check import before, method, run

DIR = "src/com/android/providers/calendar/"
PROVIDER = DIR + "CalendarProvider2.java"
SERVED = DIR + "TripwireCalendar.java"
BP = "Android.bp"

READ = "TripwireCalendar.served(this, Manifest.permission.READ_CALENDAR)"
WRITE = "TripwireCalendar.served(this, Manifest.permission.WRITE_CALENDAR)"


def check(files):
    provider, served, problems = files[PROVIDER], files[SERVED], []

    def need(ok, what):
        if not ok:
            problems.append(what)

    caller = method(served, "static Optional<SQLiteDatabase> served(ContentProvider provider, String permission) {")
    need(before(caller, "if (caller == null) {\n            return Optional.empty();", "TripwireDecoy.forCaller("),
         "a local call is not served")
    need("TripwireDecoy.Kind.CALENDAR," in caller
         and 'Map.of("calendars", CalendarProvider2.sCalendarsProjectionMap.keySet(),' in caller
         and '"events", CalendarProvider2.sEventsProjectionMap.keySet(),' in caller
         and '"instances", CalendarProvider2.sInstancesProjectionMap.keySet()), permission)' in caller,
         "the calendar tables, their columns and the permission of the call")
    need(before(caller, "if (decoy.isPresent()) {", "TripwireDecoy.report(")
         and "TripwireDecoy.CHANNEL_CALENDAR" in caller and served.count("TripwireDecoy.report(") == 1,
         "one hit per served call")

    query = method(served, "static Cursor query(SQLiteDatabase decoy, Uri uri,")
    need("DecoyRoutes.calendar(uri.getPathSegments())" in query, "served query routes the URI")
    need("if (route == null) {\n            return new MatrixCursor(" in query, "a URI without a route is an empty cursor")
    need("TripwireDecoy.query(decoy, route," in query and "queryInternal(" not in query
         and "mDbHelper" not in query, "a served query never reads the real tables")

    batch = method(served, "static ContentProviderResult[] applied(")
    need("operation.isInsert()" in batch and "written(operation.getUri())" in batch
         and "new ContentProviderResult(1)" in batch, "a served batch is told it worked and writes nothing")

    # the decoy is asked while the Binder caller is known (the provider clears its identity), before the
    # statistics (a failure then leaves no open operation), and the real read is only the branch without one
    read = method(provider, "public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,")
    ask = "final Optional<SQLiteDatabase> decoy =\n                " + READ + ";"
    need(before(read, ask, "clearCallingIdentityInternal()"), "query asks before the calling identity is cleared")
    need(before(read, ask, "mStats.incrementQueryStats("), "query asks before the statistics are opened")
    need("return decoy.isPresent()\n                    ? TripwireCalendar.query(decoy.get(), uri, projection, selection, selectionArgs,\n"
         "                            sortOrder)\n                    : queryInternal(" in read
         and read.count("queryInternal(") == 1, "the real read is only the branch without a decoy")

    # the writes of a served app change nothing and are told they worked; each asks before it clears anything
    for name, head, answer, real in (
            ("bulkInsert", "public int bulkInsert(Uri uri, ContentValues[] values) {", "return values.length;",
             "mCallingUid.set("),
            ("applyBatch", "public ContentProviderResult[] applyBatch(ArrayList<ContentProviderOperation> operations)",
             "return TripwireCalendar.applied(operations);", "super.applyBatch("),
            ("insert", "public Uri insert(Uri uri, ContentValues values) {", "return TripwireCalendar.written(uri);",
             "super.insert("),
            ("update", "public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {",
             "return 1;", "uri.equals(CalendarAlarmManager.SCHEDULE_ALARM_REMOVE_URI)"),
            ("delete", "public int delete(Uri uri, String selection, String[] selectionArgs) {", "return 1;",
             "super.delete(")):
        body = method(provider, head)
        need(before(body, WRITE, real) and (WRITE + ".isPresent()) {\n            " + answer) in body,
             f"{name} of a served app writes nothing")

    # a batch queries under the provider's own identity: a served reader must not get that far (TW2-REV-07)
    batched = method(provider, "public ContentProviderResult[] applyBatch(ArrayList<ContentProviderOperation> operations)")
    need(before(batched, READ, "super.applyBatch("), "applyBatch of a served reader runs nothing")

    need("private static final HashMap<String, String> sInstancesProjectionMap" not in provider,
         "the instances projection map is readable by the decoy")
    need(files[BP].count('"oblivios-tripwire-decoy",') == 1, "the provider app links the decoy library")
    return problems


MUTANTS = (
    (SERVED, "if (caller == null) {", "if (false) {"),
    (SERVED, "TripwireDecoy.CHANNEL_CALENDAR", "TripwireDecoy.CHANNEL_CONTACTS"),
    (SERVED, "TripwireDecoy.Kind.CALENDAR,", "TripwireDecoy.Kind.CALLS,"),
    (SERVED, "if (decoy.isPresent()) {", "if (true) {"),
    (SERVED, '"instances", CalendarProvider2.sInstancesProjectionMap.keySet()), permission)', '"instances", java.util.Set.of()), permission)'),
    (SERVED, "DecoyRoutes.calendar(uri.getPathSegments())", "DecoyRoutes.calls(uri.getPathSegments())"),
    (SERVED, "return new MatrixCursor(projection != null ? projection : new String[0]);", "return null;"),
    (SERVED, "operation.isInsert()", "operation.isDelete()"),
    (SERVED, "new ContentProviderResult(1)", "new ContentProviderResult(0)"),
    (PROVIDER, READ, "TripwireCalendar.served(this, Manifest.permission.WRITE_CALENDAR)"),
    (PROVIDER, "final Optional<SQLiteDatabase> decoy =\n                TripwireCalendar.served(", "final Optional<SQLiteDatabase> decoy = Optional.<SQLiteDatabase>empty(); TripwireCalendar.served("),
    (PROVIDER, "return decoy.isPresent()\n                    ? TripwireCalendar.query(", "return !decoy.isPresent()\n                    ? TripwireCalendar.query("),
    (PROVIDER, "if (TripwireCalendar.served(this, Manifest.permission.WRITE_CALENDAR).isPresent()) {\n            return values.length;",
     "if (false) {\n            return values.length;"),
    (PROVIDER, "return TripwireCalendar.applied(operations);", "return new ContentProviderResult[0];"),
    (PROVIDER, "return TripwireCalendar.written(uri);", "return null;"),
    (PROVIDER, "if (TripwireCalendar.served(this, Manifest.permission.WRITE_CALENDAR).isPresent()) {\n            return 1;\n        }\n        if (uri.equals(",
     "if (false) {\n            return 1;\n        }\n        if (uri.equals("),
    (PROVIDER, "if (TripwireCalendar.served(this, Manifest.permission.WRITE_CALENDAR).isPresent()) {\n            return 1;\n        }\n        if (!applyingBatch()) {\n            mCallingUid.set(Binder.getCallingUid());\n        }\n\n        return super.delete(",
     "if (false) {\n            return 1;\n        }\n        if (!applyingBatch()) {\n            mCallingUid.set(Binder.getCallingUid());\n        }\n\n        return super.delete("),
    (PROVIDER, "    static final HashMap<String, String> sInstancesProjectionMap;",
     "    private static final HashMap<String, String> sInstancesProjectionMap;"),
    (PROVIDER, "if (TripwireCalendar.served(this, Manifest.permission.READ_CALENDAR).isPresent()\n                ||",
     "if (false\n                ||"),
    (BP, '"oblivios-tripwire-decoy",', ""),
)


if __name__ == "__main__":
    run("check-calendar-decoy", __doc__, check, (PROVIDER, SERVED, BP), MUTANTS)
