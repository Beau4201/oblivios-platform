#!/usr/bin/env python3
"""Text and structure check of the contacts provider hook (ADR-470, ADR-474). What a served app is told is the work of
decoy-provider/test/twin.py, which asks the provider itself.

Usage: check-contacts-decoy.py <ContactsProvider checkout with the patches applied> [--mutate]
"""
from provider_check import before, method, run

CP2 = "src/com/android/providers/contacts/ContactsProvider2.java"
SCOPED = "src/com/android/providers/contacts/ScopedContactsProvider.java"
BP = "Android.bp"

QUERY = "public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,\n            String sortOrder, CancellationSignal cancellationSignal) {"
SERVED = "private Optional<TripwirePeople> tripwireDecoy(String... permissions) {"
DECOY_FILE = "private AssetFileDescriptor openTripwireDecoyFile("


def check(files):
    cp2, problems = files[CP2], []

    def need(ok, what):
        if not ok:
            problems.append(what)

    query = method(cp2, QUERY)
    need(before(query, "tripwireDecoy(READ_PERMISSION)", "queryInternal("), "query asks for the decoy before the real read")
    need("decoy.isPresent()\n                    ? queryTripwirePeople(decoy.get(), () -> queryInternal(" in query
         and ": queryInternal(" in query and query.count("queryInternal(") == 2,
         "a served query runs on the decoy people, and the real read is only the branch without a decoy")

    served = method(cp2, SERVED)
    need("TripwireDecoy.forCaller(getContext()," in served, "the shared eligibility")
    need(before(served, "if (caller == null) {\n            return Optional.empty();", "TripwireDecoy.forCaller("),
         "a local call of another provider, such as Contact Scopes, is not served")
    need("CONTACT_SCOPES_ENABLED" in served and before(served, "CONTACT_SCOPES_ENABLED", "TripwireDecoy.report("),
         "Contact Scopes wins, before a hit is counted")
    need(cp2.count("TripwireDecoy.report(") == 1 and "TripwireDecoy.CHANNEL_CONTACTS" in served, "one hit per served call")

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
    (CP2, "? queryTripwirePeople(decoy.get(), () -> queryInternal(", "? queryInternal("),
    (CP2, "if (caller == null) {\n            return Optional.empty();", "if (false) {\n            return Optional.empty();"),
    (CP2, "hasFlag(GosPackageStateFlag.CONTACT_SCOPES_ENABLED)", "hasFlag(GosPackageStateFlag.STORAGE_SCOPES_ENABLED)"),
    (CP2, "TripwireDecoy.CHANNEL_CONTACTS", "TripwireDecoy.CHANNEL_CALL_LOG"),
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
