#!/usr/bin/env python3
"""Mutation check of the decoy people, calls, calendar and messages (ADR-533) and of what the real providers tell of a row
(ADR-530): each mutant changes one place of a patched provider, and a test of twin.py has to fail on it. It needs what twin.py needs.

  twin_mutate.py            every mutant
  twin_mutate.py messages   those of one word of twin.py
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
LOG = PACKAGE + "CallLogProvider.java"
PLACES = PACKAGE + "CallComposerLocationProvider.java"
CALLS = PACKAGE + "TripwireCallLog.java"
CALENDARS = "com/android/providers/calendar/CalendarProvider2.java"
CALENDAR = "com/android/providers/calendar/TripwireCalendar.java"
SMS, MMS, THREADS, DATABASE, MESSAGES = (f"com/android/providers/telephony/{name}.java" for name in (
    "SmsProvider", "MmsProvider", "MmsSmsProvider", "MmsSmsDatabaseHelper", "TripwireMessages"))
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
    ("people", CONTACTS, TYPES, "the system is told the row", "(match == DATA_ID || LegacyApiSupport.isTypeOfRow(uri))",
     "LegacyApiSupport.isTypeOfRow(uri)"),
    ("people", CONTACTS, TYPES, "the system is told the row by the old way", "(match == DATA_ID || LegacyApiSupport.isTypeOfRow(uri))",
     "match == DATA_ID"),
    ("people", CONTACTS, TYPES, "the system is told no type at all",
     "getCallingPackage() == null && (match == DATA_ID || LegacyApiSupport.isTypeOfRow(uri))", "getCallingPackage() == null"),
    ("people", CONTACTS, TYPES, "a neighbour is told no row", "getCallingPackage() == null && (match",
     "TripwireDecoy.callingPackage(this) == null && (match"),
    ("people", CONTACTS, TYPES, "no app is told a row", "getCallingPackage() == null && (match == DATA_ID", "(match == DATA_ID"),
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
    ("people", PEOPLE, "sameAnswersInOther.*", "a lookup key of the language of the phone",
     "keepLanguage(sb, displayName, persona.country());", ""),
    ("calls", CALLS, "sameAnswersInOther.*", "a lookup key of the language of the phone in a call",
     "TripwirePeople.keepLanguage(key, person.label(), country);", ""),
    ("people", PEOPLE, "lookupKey.*", "a lookup key of any language", "new ULocale(\"und_\" + country)", "new ULocale(\"und\")"),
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

    ("calls", LOG, "callsOfTheOwner.*", "the calls of the owner answer", "decoy.isPresent() ? decoy.get() : mDbHelper", "mDbHelper"),
    ("calls", LOG, "written.*", "a call of a served app is written",
     "if (decoy.isPresent()) {\n                return decoy.get().written(uri);", "if (false) {\n                return decoy.get().written(uri);"),
    ("calls", LOG, "writes.*", "each of many written calls is told", "isPresent()) {\n                return values.length;",
     "isPresent() && false) {\n                return values.length;"),
    ("calls", LOG, "writes.*", "a served app changes a call", "isPresent()) {\n                return 1;\n            }\n            return updateInternal",
     "isPresent() && false) {\n                return 1;\n            }\n            return updateInternal"),
    ("calls", LOG, "writes.*", "a served app removes a call", "isPresent()) {\n                return 1;\n            }\n            return deleteInternal",
     "isPresent() && false) {\n                return 1;\n            }\n            return deleteInternal"),
    ("calls", LOG, "writes.*", "a picture of a served app is kept", "if (served && mode.equals(\"w\")) {", "if (false) {"),
    ("calls", LOG, "picture.*", "a picture of the owner is shown", "if (served || Files.notExists", "if (Files.notExists"),
    ("calls", PLACES, "place.*", "a place of the owner is told", "(served ? mDecoyHelper : mOpenHelper)", "(mOpenHelper)"),
    ("calls", PLACES, "place.*", "the places of the owner are those of the decoy", "null /* in memory */", "DB_NAME"),
    ("calls", PLACES, "place.*", "a served app writes a place", "if (decoy.isPresent()) {", "if (false) {"),
    ("calls", PLACES, "place.*", "a served app removes the places",
     "if (TripwireCallLog.served(this, Manifest.permission.WRITE_CALL_LOG).isPresent()) {", "if (false) {"),
    ("calls", CALLS, "written.*", "a new call has an old number", "mLast + sWritten", "sWritten"),
    ("calls", CALLS, "callsAre.*", "one decoy for every SIM", "List.of(TripwireCallLog.class, subscription)", "TripwireCallLog.class"),
    ("calls", CALLS, "callsAre.*", "a phone without a SIM", "SubscriptionManager.isValidSubscriptionId(id) ? id : 1", "id"),
    ("calls", CALLS, SAME, "nobody is told of a served call", "if (decoy.isPresent()) {", "if (false) {"),
    ("calls", CALLS, SAME, "the calls are counted from today", "persona.callsBefore() + i + 1", "i + 1"),
    ("calls", CALLS, "callLeads.*", "a call leads to somebody else", "person(context, persona.country(), i + 1,", "person(context, persona.country(), i + 2,"),
    ("calls", CALLS, "changed.*", "a call was changed before it was over", "date + call.durationSeconds() * 1000L", "date"),
    *(("calls", CALLS, SAME, f"without {what}", line, "") for what, line in (
        ("a country", "values.put(Calls.COUNTRY_ISO, country);"),
        ("a normalized number", "values.put(Calls.CACHED_NORMALIZED_NUMBER, number);"),
        ("a name", "values.put(Calls.CACHED_NAME, person.label());"),
        ("a kind of number", "values.put(Calls.CACHED_NUMBER_TYPE, Phone.TYPE_HOME);"),
        ("a matched number", "values.put(Calls.CACHED_MATCHED_NUMBER, person.numbers().get(0).stored());"),
        ("a formatted number", "values.put(Calls.CACHED_FORMATTED_NUMBER, PhoneNumberUtils.formatNumber(number, country));"),
        ("an account", "values.put(Calls.PHONE_ACCOUNT_ID, String.valueOf(subscription));"),
        ("an address of the account", "values.put(Calls.PHONE_ACCOUNT_ADDRESS, \"\");"),
        ("a reason why it was missed", "values.put(Calls.MISSED_REASON, Calls.USER_MISSED_NO_ANSWER);"),
        ("a mark that it was read", "values.put(Calls.IS_READ, 1);"))),
    ("calls", CALLS, SAME, "without a place", "values.put(Calls.GEOCODED_LOCATION, DefaultCallLogInsertionHelper.getInstance(context)\n"
     "                .getGeocodedLocationFor(number, country));", ""),
    ("calls", CALLS, SAME, "without the app of the account", "values.put(Calls.PHONE_ACCOUNT_COMPONENT_NAME,\n"
     "                PhoneAccountHandleMigrationUtils.TELEPHONY_COMPONENT_NAME);", ""),
    ("calls", CALLS, SAME, "every call is seen", "values.put(Calls.NEW, missed ? 0 : 1);", "values.put(Calls.NEW, 0);"),
    ("calls", CALLS, SAME, "an outgoing call came in", ": Calls.OUTGOING_TYPE);", ": Calls.INCOMING_TYPE);"),

    ("calendar", CALENDARS, "calendarOf.*", "the calendar of the owner answers", "(decoy.isPresent() ? decoy.get() : this)", "(this)"),
    ("calendar", CALENDARS, "writes.*", "each of many written entries is told", "isPresent()) {\n            return values.length;",
     "isPresent() && false) {\n            return values.length;"),
    ("calendar", CALENDARS, "writes.*", "an entry of a served app is written",
     "if (decoy.isPresent()) {\n            return decoy.get().written(uri);", "if (false) {\n            return decoy.get().written(uri);"),
    ("calendar", CALENDARS, "writes.*", "a batch of a served app is run",
     "if (decoy.isPresent()) {\n            return decoy.get().applied(", "if (false) {\n            return decoy.get().applied("),
    ("calendar", CALENDARS, "reader.*", "a batch of a reader is run", "TripwireCalendar.served(this, Manifest.permission.READ_CALENDAR)\n"
     "                        .or(() -> TripwireCalendar.served(this, Manifest.permission.WRITE_CALENDAR));",
     "TripwireCalendar.served(this, Manifest.permission.WRITE_CALENDAR);"),
    ("calendar", CALENDARS, "writer.*", "a batch of a writer is run", ".or(() -> TripwireCalendar.served(this, Manifest.permission.WRITE_CALENDAR));", ";"),
    ("calendar", CALENDARS, "writes.*", "a served app changes an entry",
     "isPresent()) {\n            return 1;\n        }\n        if (uri.equals", "isPresent() && false) {\n            return 1;\n        }\n        if (uri.equals"),
    ("calendar", CALENDARS, "writes.*", "a served app removes an entry",
     "isPresent()) {\n            return 1;\n        }\n        if (!applyingBatch", "isPresent() && false) {\n            return 1;\n        }\n        if (!applyingBatch"),
    ("calendar", CALENDAR, "nothing.*", "a receiver that keeps the decoy", "return null;  // it would", "return super.registerReceiver(receiver, filter);  // it would"),
    ("calendar", CALENDAR, "nothing.*|calendarOf.*", "the file of the owner's calendar", "null /* in memory */", "\"calendar.db\""),
    ("calendar", CALENDAR, "nothing.*", "a sync for the decoy", "void scheduleSync(Account account, boolean uploadChangesOnly, String url) {}",
     "void scheduleSync(Account account, boolean uploadChangesOnly, String url) { super.scheduleSync(account, uploadChangesOnly, url); }"),
    ("calendar", CALENDAR, "nothing.*", "an alarm for the decoy", "protected void initializeWithContext(Context context) {",
     "protected void initializeWithContext(Context context) { super.initializeWithContext(context);"),
    ("calendar", CALENDAR, SAME, "no work at the start", "        doUpdateTimezoneDependentFields();\n", ""),
    ("calendar", CALENDAR, "nothing.*", "a change is told to the phone", "protected void notifyChange(boolean syncToNetwork) {}",
     "protected void notifyChange(boolean syncToNetwork) { super.notifyChange(syncToNetwork); }"),
    ("calendar", CALENDAR, SAME, "written by the provider", "protected String getCallingPackageName() {\n        return APP;",
     "protected String getCallingPackageName() {\n        return super.getCallingPackageName();"),
    ("calendar", CALENDAR, "calendarOf.*", "the work profile is asked", "return UserHandle.USER_NULL;", "return super.getWorkProfileUserId();"),
    ("calendar", CALENDAR, SAME, "nobody is told of a served question", "if (decoy.isPresent()) {", "if (false) {"),
    ("calendar", CALENDAR, "writes.*", "a new entry has an old number", "mLast + sWritten", "sWritten"),
    ("calendar", CALENDAR, "calendarIs.*", "no name without the calendar app", "app = getContext().getApplicationInfo();", "return \"\";"),
    ("calendar", CALENDAR, "calendarIs.*", "a calendar of another zone", "TimeZone.getDefault().getID()", "\"UTC\""),
    ("calendar", CALENDAR, SAME, "not made by the account", "CalendarContract.CALLER_IS_SYNCADAPTER, \"true\"", "CalendarContract.CALLER_IS_SYNCADAPTER, \"false\""),
    *(("calendar", CALENDAR, SAME, f"without {what}", line, "") for what, line in (
        ("an owner", "calendar.put(Calendars.OWNER_ACCOUNT, name);"),
        ("a name", "calendar.put(Calendars.NAME, name);"),
        ("a shown name", "calendar.put(Calendars.CALENDAR_DISPLAY_NAME, name);"),
        ("a colour", "calendar.put(Calendars.CALENDAR_COLOR, COLOR);"),
        ("a right to write", "calendar.put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER);"),
        ("a mark to sync", "calendar.put(Calendars.SYNC_EVENTS, 1);"),
        ("a whole day", "values.put(Events.ALL_DAY, 1);"))),

    *((provider, file, "everyAddress.*", f"the {provider} are counted as the clipboard", f"TripwireDecoy.CHANNEL_{channel}", "11")
      for provider, file, channel in (("people", CONTACTS, "CONTACTS"), ("calls", CALLS, "CALL_LOG"), ("calendar", CALENDAR, "CALENDAR"),
                                      ("messages", MESSAGES, "MESSAGES"))),

    ("types", MMS, TYPES, "a served app is told the real part", "getCallingPackage() == null || TripwireMessages.served(this).isPresent()",
     "getCallingPackage() == null"),
    ("types", MMS, TYPES, "the system is told the part", "getCallingPackage() == null || TripwireMessages.served(this).isPresent()",
     "TripwireMessages.served(this).isPresent()"),
    ("types", MMS, TYPES, "a neighbour is told no part", "getCallingPackage() == null || TripwireMessages",
     "org.oblivios.tripwire.decoy.TripwireDecoy.callingPackage(this) == null || TripwireMessages"),
    ("types", MMS, TYPES, "no app is told a part", "if (getCallingPackage() == null || TripwireMessages.served(this).isPresent()) {",
     "if (true) {"),

    *(("messages", file, "messagesOf.*", f"the {what} of the owner answer", f"ask(this, decoy.get().{name}, ", "ask(this, this, ")
      for file, what, name in ((SMS, "text messages", "sms"), (MMS, "MMS messages", "mms"), (THREADS, "conversations", "both"))),
    *(("messages", file, "writes.*", f"a served app {what} {name}", f"TripwireMessages.served(this).isPresent()\n                    ? {old}",
       f"false\n                    ? {old}")
      for file, name, uri in ((SMS, "a text message", "url"), (MMS, "an MMS", "uri"), (THREADS, "a conversation", "uri"))
      for what, old in (("writes", f"TripwireMessages.written({uri})"), ("removes", "1 : deleteInternal"), ("changes", "1 : updateInternal"))),
    ("messages", SMS, "writes.*", "each of many written messages is told", "if (TripwireMessages.served(this).isPresent()) {\n            return values.length;",
     "if (false) {\n            return values.length;"),
    ("messages", SMS, "messagesOf.*", "the messages on the SIM card", "return smsManager.getMessagesFromIcc();", "return List.of();"),
    ("messages", MMS, "file.*", "a file of the owner is opened", "Cursor c = query(uri", "Cursor c = queryInternal(uri"),
    ("messages", MMS, "file.*", "a served app reads an empty file", "if (!mode.equals(\"r\") && ", "if ("),
    ("messages", MMS, "file.*", "every address has a file", "sURLMatcher.match(uri) == MMS_PART_ID\n                && ", ""),
    ("messages", MMS, "writes.*", "a served app opens nothing to write", "&& TripwireMessages.served(this).isPresent()) {\n            return Parcel",
     "&& false) {\n            return Parcel"),
    ("messages", THREADS, "sameAnswer.*", "a served app is told of a back-up", "!served && TelephonyBackupAgent", "TelephonyBackupAgent"),
    ("messages", THREADS, "sameAnswer.*", "a served app counts the files", "if (served) {\n", "if (false) {\n"),
    ("messages", THREADS, "sameAnswer.*", "any app is told of the files", "if (ProviderUtil.isAccessRestricted(\n                getContext(), getCallingPackage(), Binder.getCallingUid())) {\n            return null;",
     "if (false) {\n            return null;"),
    ("messages", DATABASE, "nothing.*", "the files of the owner are removed", "if (getDatabaseName() == null) {", "if (false) {"),
    ("messages", DATABASE, "nothing.*|messagesOf.*", "the file of the owner's messages", "super(context, null, null, DATABASE_VERSION);",
     "super(context, DATABASE_NAME, null, DATABASE_VERSION);"),
    ("messages", MESSAGES, "nothing.*", "the work of the real database is taken", "return getReadableDatabase();", "return super.getWritableDatabase();"),
    ("messages", MESSAGES, "nothing.*", "a receiver of text messages for the decoy", "mCeOpenHelper = messages;", "super.onCreate(); mCeOpenHelper = messages;"),
    ("messages", MESSAGES, "nothing.*", "a receiver of MMS for the decoy", "                mOpenHelper = messages;\n                return",
     "                super.onCreate(); mOpenHelper = messages;\n                return"),
    ("messages", MESSAGES, "nothing.*", "a back-up put back by the decoy", "                mOpenHelper = messages;\n                read",
     "                super.onCreate(); mOpenHelper = messages;\n                read"),
    ("messages", MESSAGES, "messagesOf.*", "the raw messages of the owner", "mDeOpenHelper = messages;", "mDeOpenHelper = MmsSmsDatabaseHelper.getInstanceForDe(getContext());"),
    ("messages", MESSAGES, "messagesOf.*", "the SIM card of the owner", "return List.of();", "return super.getMessagesFromIcc(smsManager);"),
    ("messages", MESSAGES, "sameRule.*", "another rule for numbers", "                readPhoneNumberComparation();\n", ""),
    ("messages", MESSAGES, "sameQuestions.*|appFor.*", "nobody asks the decoy", "decoy.restoreCallingIdentity(caller);", ""),
    ("messages", MESSAGES, "everyQuestion.*", "only the first question of a call is served", "real.restoreCallingIdentity(caller);", ""),
    ("messages", MESSAGES, SAME, "nobody is told of a served question", "if (decoy.isPresent()) {", "if (false) {"),
    ("messages", MESSAGES, "writes.*", "every message has one number", "sWritten.incrementAndGet()", "1"),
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
