#!/usr/bin/env python3
"""Text and structure check of the call log hooks (ADR-470, ADR-474).

Usage: check-calllog-decoy.py <ContactsProvider checkout with the patches applied> [--mutate]
"""
from provider_check import before, method, run

DIR = "src/com/android/providers/contacts/"
LOG = DIR + "CallLogProvider.java"
LOCATIONS = DIR + "CallComposerLocationProvider.java"
SERVED = DIR + "TripwireCallLog.java"

READ = "TripwireCallLog.served(this, Manifest.permission.READ_CALL_LOG)"
WRITE = "TripwireCallLog.served(this, Manifest.permission.WRITE_CALL_LOG)"


def check(files):
    log, locations, served, problems = files[LOG], files[LOCATIONS], files[SERVED], []

    def need(ok, what):
        if not ok:
            problems.append(what)

    caller = method(served, "static Optional<SQLiteDatabase> served(ContentProvider provider, String permission) {")
    need(before(caller, "if (caller == null) {\n            return Optional.empty();", "TripwireDecoy.forCaller("),
         "a local call is not served")
    need('TripwireDecoy.Kind.CALLS,\n                Map.of("calls", CallLogProvider.sCallsProjectionMap.keySet()), permission)'
         in caller, "the call log columns and the permission of the call")
    need(before(caller, "if (decoy.isPresent()) {", "TripwireDecoy.report(")
         and "TripwireDecoy.CHANNEL_CALL_LOG" in caller and served.count("TripwireDecoy.report(") == 1,
         "one hit per served call")

    query = method(log, "public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,")
    need(before(query, READ, "queryInternal("), "query asks for the decoy before the real read")
    need("decoy.isPresent()\n                    ? queryTripwireDecoy(" in query
         and ": queryInternal(" in query and query.count("queryInternal(") == 1,
         "the real read is only the branch without a decoy")
    decoy = method(log, "private Cursor queryTripwireDecoy(")
    need("DecoyRoutes.calls(uri.getPathSegments())" in decoy, "served query routes the URI")
    need("if (route == null) {\n            return new MatrixCursor(" in decoy, "a URI without a route is an empty cursor")
    need("TripwireDecoy.query(" in decoy and "queryInternal(" not in decoy and "mDbHelper" not in decoy,
         "a served query never reads the real tables")
    need("Calls.LIMIT_PARAM_KEY" in decoy and "Calls.OFFSET_PARAM_KEY" in decoy, "limit and offset")

    for name, head, real in (
            ("insert", "public Uri insert(Uri uri, ContentValues values) {", "insertInternal("),
            ("update", "public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {",
             "updateInternal("),
            ("delete", "public int delete(Uri uri, String selection, String[] selectionArgs) {", "deleteInternal("),
            ("bulkInsert", "public int bulkInsert(Uri uri, ContentValues[] values) {", "super.bulkInsert(")):
        need(before(method(log, head), WRITE, real), f"{name} of a served app writes nothing")
    for head in ("public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {",
                 "public int delete(Uri uri, String selection, String[] selectionArgs) {"):
        need(".isPresent()) {\n                return 1;\n            }" in method(log, head),
             "the served branch returns before the write")
    need("return TripwireCallLog.written(uri);" in method(log, "public Uri insert(Uri uri, ContentValues values) {"),
         "insert reports success")
    need("return values.length;" in method(log, "public int bulkInsert(Uri uri, ContentValues[] values) {"),
         "bulkInsert reports success")

    opened = method(log, "public ParcelFileDescriptor openFile(")
    need(before(opened, "TripwireCallLog.served(", "getCallComposerPictureDirectory("),
         "openFile of a served app reads no picture")
    need('if (mode.equals("r")) {\n                throw new FileNotFoundException(' in opened and '"/dev/null"' in opened,
         "a served read has no picture, a served write goes nowhere")
    # inside the try the provider turns a FileNotFoundException into a RuntimeException
    need(before(opened, "TripwireCallLog.served(", "\n        try {\n            Path callComposerDir"),
         "the refusal is outside the try block")

    found = method(locations, "public Cursor query(")
    need(before(found, "enforceAccessRestrictions();", READ) and before(found, READ, "mOpenHelper.getReadableDatabase()")
         and "return new MatrixCursor(" in found, "a served app reads no call location")
    for name, head in (("insert", "public Uri insert("), ("delete", "public int delete(")):
        body = method(locations, head)
        need(before(body, "enforceAccessRestrictions();", WRITE) and before(body, WRITE, "mOpenHelper.getWritableDatabase()"),
             f"location {name} of a served app writes nothing")
    return problems


MUTANTS = (
    (SERVED, "if (caller == null) {", "if (false) {"),
    (SERVED, "TripwireDecoy.CHANNEL_CALL_LOG", "TripwireDecoy.CHANNEL_CONTACTS"),
    (SERVED, "if (decoy.isPresent()) {\n", "if (true) {\n"),
    (SERVED, "CallLogProvider.sCallsProjectionMap.keySet()), permission)", "List.of()), permission)"),
    (LOG, "? queryTripwireDecoy(", "? queryInternal("),
    (LOG, "DecoyRoutes.calls(uri.getPathSegments())", "DecoyRoutes.contacts(uri.getPathSegments())"),
    (LOG, "return TripwireCallLog.written(uri);", "return insertInternal(uri, values);"),
    (LOG, "return values.length;", "return super.bulkInsert(uri, values);"),
    (LOG, "return 1;", "return updateInternal(uri, values, selection, selectionArgs);"),
    (LOG, "throw new FileNotFoundException(uri.toString());", "Log.w(TAG, uri.toString());"),
    (LOCATIONS, "return new MatrixCursor(", "Log.w(TAG, "),
    (LOCATIONS, WRITE, "Optional.empty()"),
)


if __name__ == "__main__":
    run("check-calllog-decoy", __doc__, check, (LOG, LOCATIONS, SERVED), MUTANTS)
