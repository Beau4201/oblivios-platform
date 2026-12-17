#!/usr/bin/env python3
"""Text and structure check of the message provider hooks (ADR-470, ADR-474).

Usage: check-messages-decoy.py <TelephonyProvider checkout with the patches applied> [--mutate]
"""
from provider_check import before, method, run

DIR = "src/com/android/providers/telephony/"
SMS = DIR + "SmsProvider.java"
MMS_SMS = DIR + "MmsSmsProvider.java"
MMS = DIR + "MmsProvider.java"
SERVED = DIR + "TripwireMessages.java"
BP = "Android.bp"
TESTS_BP = "tests/Android.bp"

SERVED_HERE = "TripwireMessages.served(this).isPresent()"
DECOY = "Optional<SQLiteDatabase> decoy = TripwireMessages.served(this);"


def check(files):
    sms, mms_sms, mms, served = files[SMS], files[MMS_SMS], files[MMS], files[SERVED]
    problems = []

    def need(ok, what):
        if not ok:
            problems.append(what)

    caller = method(served, "static Optional<SQLiteDatabase> served(ContentProvider provider) {")
    need(before(caller, "if (caller == null) {\n            return Optional.empty();", "TripwireDecoy.forCaller("),
         "a local call is not served")
    need("TripwireDecoy.Kind.MESSAGES," in caller
         and 'Map.of("sms", SMS_COLUMNS, "threads", THREAD_COLUMNS)' in caller
         and "Manifest.permission.READ_SMS" in caller, "the message tables, their columns and the permission of the call")
    need(before(caller, "if (decoy.isPresent()) {", "TripwireDecoy.report(")
         and "TripwireDecoy.CHANNEL_MESSAGES" in caller and served.count("TripwireDecoy.report(") == 1,
         "one hit per served call")

    query = method(served, "static Cursor query(SQLiteDatabase decoy, Uri uri,")
    need(before(query, "SqlQueryChecker.checkQueryParametersForSubqueries(projection, selection, sortOrder);",
                "DecoyRoutes.messages(") and before(query, "SqlQueryChecker.checkSelection(selection);",
                                                    "DecoyRoutes.messages("),
         "a query the real path refuses is refused before it is routed")
    need("DecoyRoutes.messages(uri.getAuthority(), uri.getPathSegments())" in query, "served query routes the URI")
    need("if (route == null) {\n            return new MatrixCursor(" in query,
         "a URI without a route is an empty cursor")
    need("TripwireDecoy.query(decoy, route," in query and "queryInternal(" not in query
         and "mOpenHelper" not in query, "a served query never reads the real tables")

    # the query of each provider asks before the real read, and the real read is only the branch without a decoy
    for name, text, head, served_call in (
            ("sms", sms, "public Cursor query(Uri url, String[] projectionIn, String selection,",
             "TripwireMessages.query(decoy.get(), url, projectionIn, selection, selectionArgs,\n"
             "                            sort)\n                    : queryInternal(url,"),
            ("mms-sms", mms_sms, "public Cursor query(Uri uri, String[] projection,",
             "TripwireMessages.query(decoy.get(), uri, projection, selection, selectionArgs,\n"
             "                            sortOrder)\n                    : queryInternal(uri,"),
            ("mms", mms, "public Cursor query(Uri uri, String[] projection,",
             "TripwireMessages.query(decoy.get(), uri, projection, selection, selectionArgs,\n"
             "                            sortOrder)\n                    : queryInternal(\n")):
        body = method(text, head)
        need(DECOY in body and "cursor = decoy.isPresent()\n                    ? " + served_call in body
             and body.count("queryInternal(") == 1, f"{name} query: the real read is only the branch without a decoy")

    # the writes of a served app change nothing and are told they worked
    writes = (
        (sms, "public Uri insert(Uri url, ContentValues initialValues) {",
         "TripwireMessages.written(url) : insertInternal(url, initialValues)", "sms insert"),
        (sms, "public int delete(Uri url, String where, String[] whereArgs) {",
         "? 1 : deleteInternal(url, where, whereArgs)", "sms delete"),
        (sms, "public int update(Uri url, ContentValues values, String where, String[] whereArgs) {",
         "? 1 : updateInternal(url, values, where, whereArgs)", "sms update"),
        (mms_sms, "public int delete(Uri uri, String selection, String[] selectionArgs) {",
         "? 1 : deleteInternal(uri, selection, selectionArgs)", "mms-sms delete"),
        (mms_sms, "public Uri insert(Uri uri, ContentValues values) {",
         "TripwireMessages.written(uri) : insertInternal(uri, values)", "mms-sms insert"),
        (mms_sms, "public int update(Uri uri, ContentValues values,",
         "? 1 : updateInternal(uri, values, selection, selectionArgs)", "mms-sms update"),
        (mms, "public Uri insert(Uri uri, ContentValues values) {",
         "TripwireMessages.written(uri) : insertInternal(uri, values)", "mms insert"),
        (mms, "public int delete(Uri uri, String selection,",
         "? 1 : deleteInternal(uri, selection, selectionArgs)", "mms delete"),
        (mms, "public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {",
         "? 1 : updateInternal(uri, values, selection, selectionArgs)", "mms update"))
    for text, head, served_branch, name in writes:
        body = method(text, head)
        need(SERVED_HERE + "\n                    " in body and served_branch in body
             and body.count("Internal(") == 1, f"{name} of a served app writes nothing")

    bulk = method(sms, "public int bulkInsert(@NonNull Uri url, @NonNull ContentValues[] values) {")
    need(before(bulk, SERVED_HERE + ") {\n            return values.length;", "insertInner(")
         and bulk.count("insertInner(") == 1, "sms bulkInsert of a served app writes nothing")

    call = method(mms_sms, "public Bundle call(String method, String arg, Bundle extras) {")
    need(before(call, SERVED_HERE + "\n                || ProviderUtil.isAccessRestricted(", "METHOD_IS_RESTORING.equals(")
         and "                getContext(), getCallingPackage(), Binder.getCallingUid())) {\n            return null;" in call,
         "the clean-up call of a served app deletes nothing")

    opened = method(mms, "public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {")
    need(before(opened, SERVED_HERE, "openFileInternal(") and before(opened, SERVED_HERE, "long startTime"),
         "openFile of a served app reads no part")
    need('if (mode.equals("r")) {\n                throw new FileNotFoundException(uri.toString());' in opened
         and '"/dev/null"' in opened, "a served read has no part, a served write goes nowhere")

    # every build that compiles these sources links the library
    need(files[BP].count('"oblivios-tripwire-decoy",') == 2, "both provider apps link the decoy library")
    need(files[TESTS_BP].count('"oblivios-tripwire-decoy",') == 1, "the unit tests, which share the sources, link it")
    return problems


MUTANTS = (
    (SERVED, "if (caller == null) {", "if (false) {"),
    (SERVED, "TripwireDecoy.CHANNEL_MESSAGES", "TripwireDecoy.CHANNEL_CALENDAR"),
    (SERVED, "TripwireDecoy.Kind.MESSAGES,", "TripwireDecoy.Kind.CALLS,"),
    (SERVED, "if (decoy.isPresent()) {", "if (true) {"),
    (SERVED, 'Map.of("sms", SMS_COLUMNS, "threads", THREAD_COLUMNS)', "Map.of()"),
    (SERVED, "Manifest.permission.READ_SMS", "Manifest.permission.READ_CALL_LOG"),
    (SERVED, "SqlQueryChecker.checkSelection(selection);", ""),
    (SERVED, "DecoyRoutes.messages(uri.getAuthority(), uri.getPathSegments())", "DecoyRoutes.calls(uri.getPathSegments())"),
    (SERVED, "return new MatrixCursor(projection != null ? projection : new String[0]);", "return null;"),
    (SMS, DECOY, "Optional<SQLiteDatabase> decoy = Optional.empty();"),
    (MMS_SMS, DECOY, "Optional<SQLiteDatabase> decoy = Optional.empty();"),
    (MMS, DECOY, "Optional<SQLiteDatabase> decoy = Optional.empty();"),
    (SMS, "? TripwireMessages.written(url) : insertInternal(url, initialValues)", "? insertInternal(url, initialValues) : insertInternal(url, initialValues)"),
    (SMS, "? 1 : deleteInternal(url, where, whereArgs)", "? deleteInternal(url, where, whereArgs) : deleteInternal(url, where, whereArgs)"),
    (SMS, "? 1 : updateInternal(url, values, where, whereArgs)", "? updateInternal(url, values, where, whereArgs) : updateInternal(url, values, where, whereArgs)"),
    (SMS, "if (TripwireMessages.served(this).isPresent()) {\n            return values.length;", "if (false) {\n            return values.length;"),
    (MMS_SMS, "? 1 : deleteInternal(uri, selection, selectionArgs)", "? deleteInternal(uri, selection, selectionArgs) : deleteInternal(uri, selection, selectionArgs)"),
    (MMS_SMS, "? TripwireMessages.written(uri) : insertInternal(uri, values)", "? insertInternal(uri, values) : insertInternal(uri, values)"),
    (MMS_SMS, "? 1 : updateInternal(uri, values, selection, selectionArgs)", "? updateInternal(uri, values, selection, selectionArgs) : updateInternal(uri, values, selection, selectionArgs)"),
    (MMS_SMS, "TripwireMessages.served(this).isPresent()\n                || ProviderUtil", "false\n                || ProviderUtil"),
    (MMS, "? TripwireMessages.written(uri) : insertInternal(uri, values)", "? insertInternal(uri, values) : insertInternal(uri, values)"),
    (MMS, "? 1 : deleteInternal(uri, selection, selectionArgs)", "? deleteInternal(uri, selection, selectionArgs) : deleteInternal(uri, selection, selectionArgs)"),
    (MMS, "? 1 : updateInternal(uri, values, selection, selectionArgs)", "? updateInternal(uri, values, selection, selectionArgs) : updateInternal(uri, values, selection, selectionArgs)"),
    (MMS, "if (TripwireMessages.served(this).isPresent()) {\n            if (mode.equals(\"r\")) {", "if (false) {\n            if (mode.equals(\"r\")) {"),
    (MMS, "throw new FileNotFoundException(uri.toString());", "Log.w(TAG, uri.toString());"),
    (MMS, '"/dev/null"', '"/data/local/tmp/part"'),
    (BP, '"oblivios-tripwire-decoy",', ""),
    (TESTS_BP, '"oblivios-tripwire-decoy",', ""),
)


if __name__ == "__main__":
    run("check-messages-decoy", __doc__, check, (SMS, MMS_SMS, MMS, SERVED, BP, TESTS_BP), MUTANTS)
