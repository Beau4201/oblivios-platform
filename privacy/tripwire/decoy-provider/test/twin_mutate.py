#!/usr/bin/env python3
"""Mutation check of the decoy people (ADR-533) and of what the real providers tell of a row (ADR-530): each mutant changes
one place of a patched provider, and a test of twin.py has to fail on it. It needs what twin.py needs.

  twin_mutate.py            every mutant
  twin_mutate.py messages   those of one provider
  twin_mutate.py <words>    those whose description holds these words
"""
import shutil
import sys
from concurrent.futures import ThreadPoolExecutor

import twin
from twin import real

PACKAGE = "com/android/providers/contacts/"
CONTACTS = PACKAGE + "ContactsProvider2.java"
PEOPLE = PACKAGE + "TripwirePeople.java"
OLD_API = PACKAGE + "LegacyApiSupport.java"
DIRECTORIES = PACKAGE + "ContactDirectoryManager.java"
INDEX = PACKAGE + "SearchIndexManager.java"
MMS = "com/android/providers/telephony/MmsProvider.java"
#: an absolute path: the library is no part of the provider
LIBRARY = str(real.DECOY / "src/org/oblivios/tripwire/decoy/TripwireDecoy.java")

JOBS = 5  # each holds up to 1 GB

TYPES = ".*Types?.*|nobody.*"
SAME = "everyAddress.*|sameQuestions.*"

#: provider, file, the tests that see it, what it breaks, the text, the text of the mutant
MUTANTS = [
    ("people", CONTACTS, TYPES, "a served app is told the real row", "if (decoy.isPresent()) {\n                    return decoy",
     "if (false) {\n                    return decoy"),
    ("people", CONTACTS, TYPES, "a served app is told the real row by the old way",
     "&& tripwireDecoy(READ_PERMISSION).isPresent()) {\n                    return null;",
     "&& false) {\n                    return null;"),
    ("people", CONTACTS, TYPES, "nobody is told a row by the old way", "if (LegacyApiSupport.isTypeOfRow(uri)\n"
     "                        && tripwireDecoy(READ_PERMISSION).isPresent()) {", "if (LegacyApiSupport.isTypeOfRow(uri)) {"),
    ("people", CONTACTS, TYPES, "a served app is told no type by the old way", "if (LegacyApiSupport.isTypeOfRow(uri)\n"
     "                        && tripwireDecoy", "if (tripwireDecoy"),
    ("people", CONTACTS, TYPES, "an unnamed caller is told the row", "sUriMatcher.match(uri) == DATA_ID || LegacyApiSupport",
     "LegacyApiSupport"),
    ("people", CONTACTS, TYPES, "an unnamed caller is told the row by the old way",
     "sUriMatcher.match(uri) == DATA_ID || LegacyApiSupport.isTypeOfRow(uri)", "sUriMatcher.match(uri) == DATA_ID"),
    ("people", CONTACTS, TYPES, "an unnamed caller is told no type at all", "? null : super.getTypeAnonymous(uri)",
     "? null : null"),
    ("people", OLD_API, TYPES, "contact_methods/# is no row", "match == CONTACTMETHODS_ID || match", "match"),
    ("people", OLD_API, TYPES, "people/#/contact_methods/# is no row", " || match == PEOPLE_CONTACTMETHODS_ID;", ";"),

    ("people", CONTACTS, "profile.*", "the profile of the owner answers",
     "if (decoy != null) {\n            switchToTripwire(decoy.profile()", "if (false) {\n            switchToTripwire(decoy.profile()"),
    ("people", CONTACTS, "people.*", "the people of the owner answer",
     "if (decoy != null) {\n            switchToTripwire(decoy.contacts", "if (false) {\n            switchToTripwire(decoy.contacts"),
    ("people", CONTACTS, "people.*", "the owner's people are suggested", "mAggregator.set(mode.aggregator());",
     "mAggregator.set(mContactAggregator);"),
    ("people", CONTACTS, "failing.*|letters.*", "the thread stays with the decoy", "mTripwirePeople.remove();", ""),
    ("people", CONTACTS, "failing.*|letters.*", "the thread keeps the database of the decoy",
     "mTripwirePeople.remove();\n            switchToContactMode();", "mTripwirePeople.remove();"),
    ("people", CONTACTS, "work.*", "the work profile is asked", "mTripwirePeople.get() != null ? -1 :", "false ? -1 :"),
    ("people", CONTACTS, "parent.*", "the parent is asked", "return mTripwirePeople.get() == null &&", "return true &&"),
    ("people", CONTACTS, "directory.*", "a directory of the owner is asked",
     "if (mTripwirePeople.get() != null) {\n            // ObliviOS (ADR-533): the decoy has no directory",
     "if (false) {\n            // ObliviOS (ADR-533): the decoy has no directory"),
    ("people", CONTACTS, "status.*", "the state of the real people is told",
     "if (mTripwirePeople.get() != null) {\n                    // ObliviOS (ADR-533): the state",
     "if (false) {\n                    // ObliviOS (ADR-533): the state"),
    ("people", CONTACTS, "people.*", "the old way answers from the owner", "(decoy == null ? mLegacyApiSupport : decoy.legacy)",
     "(true ? mLegacyApiSupport : decoy.legacy)"),
    ("people", CONTACTS, "letters.*", "the letters are those of another list",
     "if (mTripwirePeople.get() != null) {\n            // ObliviOS (ADR-533): the cache",
     "if (false) {\n            // ObliviOS (ADR-533): the cache"),
    ("people", CONTACTS, "sameQuestions.*", "an order without letters is answered",
     "((AbstractCursor) cursor).setExtras(FastScrollingIndexCache.buildExtraBundle(\n"
     "                    bundle.getStringArray(Contacts.EXTRA_ADDRESS_BOOK_INDEX_TITLES),\n"
     "                    bundle.getIntArray(Contacts.EXTRA_ADDRESS_BOOK_INDEX_COUNTS)));\n            return;",
     "((AbstractCursor) cursor).setExtras(bundle);\n            return;"),
    ("people", CONTACTS, "sameAnswers.*", "a decoy keeps the letters of another language",
     "List.of(ContactLocaleUtils.getInstance(),", "List.of(\"\","),
    ("people", CONTACTS, "newRule.*", "a decoy keeps an old rule for numbers",
     "mContactsHelper.getUseStrictPhoneNumberComparisonParameter()),\n                persona", "\"\"),\n                persona"),

    ("people", DIRECTORIES, SAME, "no default directory", "db) {\n        insertDefaultDirectory(db);\n        insertLocalInv",
     "db) {\n        insertLocalInv"),
    ("people", DIRECTORIES, SAME, "no directory for hidden people",
     "db) {\n        insertDefaultDirectory(db);\n        insertLocalInvisibleDirectory(db);\n    }\n\n    private",
     "db) {\n        insertDefaultDirectory(db);\n    }\n\n    private"),
    ("people", INDEX, SAME, "the index of the owner is written", "mDbHelper = dbHelper;",
     "mDbHelper = (ContactsDatabaseHelper) contactsProvider.getDatabaseHelper();"),

    ("people", PEOPLE, "people.*", "the old API reads the owner", "new LegacyApiSupport(context, helper,",
     "new LegacyApiSupport(context, real,"),
    ("people", PEOPLE, "people.*|nothing.*", "the aggregator reads the owner", "new ContactAggregator2(provider, helper,",
     "new ContactAggregator2(provider, real,"),
    ("people", PEOPLE, SAME, "an account", "AccountWithDataSet.LOCAL", "new AccountWithDataSet(\"a\", \"b\", null)"),
    ("people", PEOPLE, "numbers.*", "a number of the country where the phone is",
     "phone.put(Phone.NORMALIZED_NUMBER, person.numbers().get(0).e164());", ""),
    ("people", PEOPLE, SAME, "a number without a type", "phone.put(Phone.TYPE, Phone.TYPE_HOME);", ""),
    ("people", PEOPLE, "sameNames.*", "no contact of its own before it is joined", "contacts.aggregator.onRawContactInsert(transaction, db, id);", ""),
    ("people", PEOPLE, SAME, "nothing to sync", "SET dirty = 1, version = version + 1 WHERE", "SET dirty = 0 WHERE"),
    ("people", PEOPLE, SAME, "one version", "SET dirty = 1, version = version + 1 WHERE", "SET dirty = 1 WHERE"),
    ("people", PEOPLE, "sameNames.*", "no aggregation",
     "contacts.aggregator.aggregateInTransaction(transaction, db);", ""),
    ("people", PEOPLE, SAME, "changed when the app asked", "changed.add(person.changed().toEpochMilli());",
     "changed.add(person.changed().toEpochMilli()); if (true) continue;"),
    ("people", PEOPLE, "sameNames.*", "a contact of the same name changed when the app asked",
     "WHERE contact_last_updated_timestamp NOT IN (\"\n                        + TextUtils.join(\",\", changed) + \")\",",
     "WHERE _id = (SELECT contact_id FROM raw_contacts WHERE _id = \" + id + \")\","),
    ("people", PEOPLE, SAME, "nobody is found by a name",
     "new SearchIndexManager(mProvider, helper).updateIndexForRawContacts(-1);", ""),
    ("people", PEOPLE, "nothing.*", "a broadcast for the decoy", "protected void postOnCreate() {}",
     "protected void postOnCreate() { super.postOnCreate(); }"),
    ("people", PEOPLE, "sameQuestions.*", "a database made when the app asked", "String.valueOf(mCreated)",
     "String.valueOf(System.currentTimeMillis())"),
    ("people", PEOPLE, "nothing.*", "a listener that keeps the decoy", "protected void startListeningToDeviceConfigUpdates() {}",
     "protected void startListeningToDeviceConfigUpdates() { super.startListeningToDeviceConfigUpdates(); }"),
    ("people", PEOPLE, "newRule.*", "another rule for numbers", "            super.updateUseStrictPhoneNumberComparison();\n", ""),
    ("people", PEOPLE, "numbers.*", "a country of its own", "return mReal.getCurrentCountryIso();",
     "return super.getCurrentCountryIso();"),

    ("people", LIBRARY, "another.*", "one decoy for every app", "Arrays.asList(source, seed, ", "Arrays.asList(source, "),
    ("people", LIBRARY, "sameAnswers.*|newRule.*", "one decoy for every source", "Arrays.asList(source, seed, ",
     "Arrays.asList(seed, "),
    ("people", LIBRARY, "another.*", "decoys without end", "sDecoys.clear();", ""),
    ("people", LIBRARY, "another.*", "a new decoy for every question", "sDecoys.put(key, decoy);", ""),

    ("messages", MMS, TYPES, "a served app is told the real part", "if (TripwireMessages.served(this).isPresent()) {\n"
     "                    return \"*/*\";", "if (false) {\n                    return \"*/*\";"),
    ("messages", MMS, TYPES, "nobody is told a part", "if (TripwireMessages.served(this).isPresent()) {\n"
     "                    return \"*/*\";", "if (true) {\n                    return \"*/*\";"),
    ("messages", MMS, TYPES, "an unnamed caller is told the part", "sURLMatcher.match(uri) == MMS_PART_ID ? \"*/*\" : super",
     "super"),
    ("messages", MMS, TYPES, "an unnamed caller is told no type at all", "\"*/*\" : super.getTypeAnonymous(uri)",
     "\"*/*\" : \"*/*\""),
]


def run_mutant(numbered):
    """None when a test failed on it, else what went wrong; a mutant that does not compile proves nothing."""
    number, provider, file, tests, what, old, new = numbered
    text = (provider.source / file).read_text(encoding="utf-8")
    if text.count(old) != 1:
        return f"ERROR {what}: expected 1 match, found {text.count(old)}"
    folder = provider.work / "mutants" / str(number)
    folder.mkdir(parents=True)
    changed = folder / file.rsplit("/", 1)[1]
    changed.write_text(text.replace(old, new), encoding="utf-8")
    try:
        provider.compile(folder / "classes", [changed], [provider.work / "provider"])
    except SystemExit as e:
        return f"ERROR {what}: {e}"
    lines, _ = provider.run(tests, [folder / "classes"], f"tmp-m{number}")
    failed = [line for line in lines if line.startswith("FAILED")]
    if not failed:
        print(f"SURVIVED: {what}", flush=True)
        return f"SURVIVED: {what}; {lines[-1][-200:]}"
    print(f"killed: {what} | {failed[0][:200]}", flush=True)
    shutil.rmtree(provider.work / f"tmp-m{number}", ignore_errors=True)  # the work folder may be memory
    return None


def main():
    words = sys.argv[1:]
    which = [word for word in words if word in twin.PROVIDERS]
    text = " ".join(word for word in words if word not in which)
    chosen = [mutant for mutant in MUTANTS if (not which or mutant[0] in which) and text in mutant[3]]
    real.build()
    providers = {name: twin.Provider(name) for name in {mutant[0] for mutant in chosen}}
    with ThreadPoolExecutor(JOBS) as pool:
        list(pool.map(twin.Provider.build, providers.values()))
        wrong = [result for result in pool.map(run_mutant, [(number, providers[name], *rest)
                                                           for number, (name, *rest) in enumerate(chosen)]) if result]
    for result in wrong:
        print(result)
    print(f"mutation check of the providers: {len(chosen) - len(wrong)}/{len(chosen)} mutants killed")
    sys.exit(1 if wrong or not chosen else 0)


if __name__ == "__main__":
    main()
