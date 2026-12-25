#!/usr/bin/env python3
"""Text and structure check of the contacts provider hook (ADR-470, ADR-474).

Usage: check-contacts-decoy.py <ContactsProvider checkout with the patches applied> [--mutate]
"""
from provider_check import before, method, run

CP2 = "src/com/android/providers/contacts/ContactsProvider2.java"
SCOPED = "src/com/android/providers/contacts/ScopedContactsProvider.java"
BP = "Android.bp"

QUERY = "public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,\n            String sortOrder, CancellationSignal cancellationSignal) {"
SERVED = "private Optional<SQLiteDatabase> tripwireDecoy(String... permissions) {"
DECOY_QUERY = "private Cursor queryTripwireDecoy("
DECOY_FILE = "private AssetFileDescriptor openTripwireDecoyFile("


def check(files):
    cp2, problems = files[CP2], []

    def need(ok, what):
        if not ok:
            problems.append(what)

    query = method(cp2, QUERY)
    need(before(query, "tripwireDecoy(READ_PERMISSION)", "queryInternal("), "query asks for the decoy before the real read")
    need("decoy.isPresent()\n                    ? queryTripwireDecoy(" in query
         and ": queryInternal(" in query and query.count("queryInternal(") == 1,
         "the real read is only the branch without a decoy")

    decoy = method(cp2, DECOY_QUERY)
    for call in ("validateProjection(getCallingPackage(), projection)", "validateSql(getCallingPackage(), selection)",
                 "validateSql(getCallingPackage(), sortOrder)"):
        need(before(decoy, call, "TripwireDecoy.query("), "served query: " + call)
    need("DecoyRoutes.contacts(uri.getPathSegments())" in decoy, "served query routes the URI")
    need("Cursor empty = createEmptyCursor(uri, projection, false);\n"
         "            return empty != null ? empty : new MatrixCursor(new String[0]);" in decoy,
         "a URI without a route is an empty cursor")
    need("queryInternal(" not in decoy and "queryLocal(" not in decoy, "a served query never reads the real tables")

    served = method(cp2, SERVED)
    need("TripwireDecoy.forCaller(getContext(), TripwireDecoy.Kind.CONTACTS" in served, "the shared eligibility")
    need("ContactLocaleUtils letters = ContactLocaleUtils.getInstance();" in served
         and "new DecoyRows.Phonebook(letters::getBucketIndex, letters::getBucketLabel, letters)," in served,
         "the decoy people get the buckets of the provider, and the object that files them is their key")
    need(before(served, "if (caller == null) {\n            return Optional.empty();", "TripwireDecoy.forCaller("),
         "a local call of another provider, such as Contact Scopes, is not served")
    need("CONTACT_SCOPES_ENABLED" in served and before(served, "CONTACT_SCOPES_ENABLED", "TripwireDecoy.report("),
         "Contact Scopes wins, before a hit is counted")
    need(cp2.count("TripwireDecoy.report(") == 1 and "TripwireDecoy.CHANNEL_CONTACTS" in served, "one hit per served call")
    for table, mapping in (("contacts", "sContactsProjectionMap"), ("raw_contacts", "sRawContactsProjectionMap"),
                           ("data", "sDataProjectionMap"), ("phone_lookup", "sPhoneLookupProjectionMap")):
        need(f'"{table}", Arrays.asList({mapping}.getColumnNames())' in served, f"columns of {table}")

    insert = method(cp2, "public Uri insert(Uri uri, ContentValues values) {")
    need(before(insert, "tripwireDecoy(WRITE_PERMISSION)", "super.insert(") and before(
        insert, "tripwireDecoy(WRITE_PERMISSION)", "mProfileProvider.insert(")
        and "resultUri = ContentUris.withAppendedId(uri, mTripwireWritten.incrementAndGet());" in insert,
        "insert of a served app writes nothing")
    for name in ("update", "delete"):
        head = {"update": "public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {",
                "delete": "public int delete(Uri uri, String selection, String[] selectionArgs) {"}[name]
        body = method(cp2, head)
        need(before(body, "tripwireDecoy(WRITE_PERMISSION)", f"super.{name}(")
             and before(body, "tripwireDecoy(WRITE_PERMISSION)", f"mProfileProvider.{name}("),
             f"{name} of a served app writes nothing")
        count = name + "s"
        need(f".isPresent()) {{\n                {count} = 1;\n                return {count};\n            }}" in body,
             f"the served branch of {name} returns before the write")
    bulk = method(cp2, "public int bulkInsert(Uri uri, ContentValues[] values) {")
    need(before(bulk, "tripwireDecoy(WRITE_PERMISSION)", "super.bulkInsert(") and "return values.length;" in bulk,
         "bulkInsert of a served app writes nothing")
    call = method(cp2, "public Bundle call(String method, String arg, Bundle extras) {")
    need(before(call, "tripwireDecoy(READ_PERMISSION, WRITE_PERMISSION)", "switchToContactMode()")
         and "return Bundle.EMPTY;" in call, "call of a served app does nothing")
    need(before(call, "DEFAULT_ACCOUNT_STATE_NOT_SET);", "return Bundle.EMPTY;"),
         "the default account query of a served app is answered: the framework throws on an empty bundle")
    need(before(call, "attributes.putLong(Settings.KEY_ACCOUNT_ATTRIBUTES, 0L);", "return Bundle.EMPTY;"),
         "the account attributes query of a served app is answered: the framework throws on an empty bundle")
    asset = method(cp2, "public AssetFileDescriptor openAssetFile(Uri uri, String mode)")
    need(before(asset, 'tripwireDecoy(mode.contains("w") ? WRITE_PERMISSION : READ_PERMISSION)', "openAssetFileLocal(")
         and before(asset, "openTripwireDecoyFile(", "openAssetFileThroughParentProvider("),
         "openAssetFile of a served app reads no real file")
    file_body = method(cp2, DECOY_FILE)
    need('if (!mode.contains("w")) {\n            throw new FileNotFoundException(' in file_body
         and '"/dev/null"' in file_body, "a served read has no file, a served write goes nowhere")

    need("Tripwire" not in files[SCOPED], "Contact Scopes keeps its own path")
    need('"oblivios-tripwire-decoy",' in files[BP], "the library is linked")
    return problems


MUTANTS = (
    (CP2, "account.putInt(DefaultAccount.KEY_DEFAULT_ACCOUNT_STATE,\n                        DefaultAccountAndState.DEFAULT_ACCOUNT_STATE_NOT_SET);",
     "account.clear();"),
    (CP2, "attributes.putLong(Settings.KEY_ACCOUNT_ATTRIBUTES, 0L);", "attributes.clear();"),
    (CP2, "new DecoyRows.Phonebook(letters::getBucketIndex,", "new DecoyRows.Phonebook(name -> 1,"),
    (CP2, "letters::getBucketLabel, letters),", "letters::getBucketLabel, letters.getLabels()),"),
    (CP2, "? queryTripwireDecoy(", "? queryInternal("),
    (CP2, "if (caller == null) {\n            return Optional.empty();", "if (false) {\n            return Optional.empty();"),
    (CP2, "validateSql(getCallingPackage(), selection);\n        mContactsHelper.validateSql(getCallingPackage(), sortOrder);\n        DecoyRoutes",
     "validateSql(getCallingPackage(), sortOrder);\n        DecoyRoutes"),
    (CP2, "return empty != null ? empty : new MatrixCursor(new String[0]);", "return empty;"),
    (CP2, "Cursor empty = createEmptyCursor(uri, projection, false);",
     "Cursor empty = queryInternal(uri, projection, selection, selectionArgs, sortOrder, null);"),
    (CP2, "hasFlag(GosPackageStateFlag.CONTACT_SCOPES_ENABLED)", "hasFlag(GosPackageStateFlag.STORAGE_SCOPES_ENABLED)"),
    (CP2, "TripwireDecoy.CHANNEL_CONTACTS", "TripwireDecoy.CHANNEL_CALL_LOG"),
    (CP2, '"data", Arrays.asList(sDataProjectionMap', '"data", Arrays.asList(sContactsProjectionMap'),
    (CP2, "resultUri = ContentUris.withAppendedId(uri, mTripwireWritten.incrementAndGet());", "resultUri = super.insert(uri, values);"),
    (CP2, "return values.length;", "return super.bulkInsert(uri, values);"),
    (CP2, "return updates;", "updates = 0;"),
    (CP2, "return deletes;", "deletes = 0;"),
    (CP2, "tripwireDecoy(READ_PERMISSION, WRITE_PERMISSION)", "tripwireDecoy(WRITE_PERMISSION)"),
    (CP2, 'throw new FileNotFoundException(', 'Log.w(TAG, '),
    (SCOPED, "class ScopedContactsProvider", "class ScopedContactsProvider /* Tripwire */"),
    (CP2, 'mode.contains("w") ? WRITE_PERMISSION : READ_PERMISSION', 'mode.equals("r") ? READ_PERMISSION : WRITE_PERMISSION'),
    (CP2, 'if (!mode.contains("w")) {\n            throw', 'if (mode.equals("r")) {\n            throw'),
    (BP, '"oblivios-tripwire-decoy",', ""),
)


if __name__ == "__main__":
    run("check-contacts-decoy", __doc__, check, (CP2, SCOPED, BP), MUTANTS)
