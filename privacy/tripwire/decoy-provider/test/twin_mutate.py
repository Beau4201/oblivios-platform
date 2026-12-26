#!/usr/bin/env python3
"""Mutation check of the door and the decoys behind it (ADR-535) and of what the real providers tell of a row (ADR-530): each
mutant changes one place of a patched provider or of the library, and a test of twin.py has to fail on it. It needs what
twin.py needs.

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
CONTACTS, PEOPLE, OLD_API, DIRECTORIES, PLACES, CALLS = (f"{PACKAGE}{name}.java" for name in (
    "ContactsProvider2", "TripwirePeople", "LegacyApiSupport", "ContactDirectoryManager", "CallComposerLocationProvider",
    "TripwireCallLog"))
CALENDAR = "com/android/providers/calendar/TripwireCalendar.java"
PROVIDER2 = "com/android/providers/calendar/CalendarProvider2.java"
ALARMS = "com/android/providers/calendar/CalendarAlarmManager.java"
SMS, MMS, THREADS, DATABASE, MESSAGES = (f"com/android/providers/telephony/{name}.java" for name in (
    "SmsProvider", "MmsProvider", "MmsSmsProvider", "MmsSmsDatabaseHelper", "TripwireMessages"))
#: absolute paths: the library is no part of the provider
LIBRARY, DOOR, CONTEXT = (str(real.DECOY / f"src/org/oblivios/tripwire/decoy/{name}.java") for name in (
    "TripwireDecoy", "TripwireDoor", "DecoyContext"))

JOBS = 5  # each holds up to 1 GB

TYPES = ".*Types?.*|nobody.*"
ALARM = "mAlarms.put(alarmTime, Math.max(alarmTime, mCheckTime + MIN_FUTURITY) - mClock + delay());"
SAME = "everyAddress.*|sameQuestions.*"
WRITES = "sameWrites|written.*"
OUTSIDE = "nothing.*|" + WRITES

#: provider, file, the tests that see it, what it breaks, the text, the text of the mutant
MUTANTS = [
    # the door: every method of it goes to the decoy, with the permission of that method
    *(("door", DOOR, "everyMethod.*", f"door: {method} of a served app goes to the real provider", f"ask(provider -> provider.{method}(",
       f"ask(provider -> mReal.{method}(") for method in ("query", "getType", "getStreamTypes", "canonicalize", "uncanonicalize", "refresh", "insert",
                                                         "bulkInsert", "delete", "update", "openFile", "openAssetFile", "openTypedAssetFile", "applyBatch", "call")),
    *(("door", DOOR, "everyMethod.*", f"door: {method} by another permission", f"{asked}, {right});", f"{asked}, {wrong});")
      for asks, right, wrongs in (
          ((("query", "queryArgs, cancellationSignal)"), ("getType", "getType(uri)"), ("getStreamTypes", "getStreamTypes(uri, mimeTypeFilter)"),
            ("canonicalize", ".canonicalize(uri)"), ("uncanonicalize", ".uncanonicalize(uri)"),
            ("refresh", "refresh(uri, extras, cancellationSignal)"), ("openTypedAssetFile", "opts, signal)")), "mRead", ("mWrite",)),
          ((("insert", ".insert(uri, initialValues, extras)"), ("bulkInsert", "bulkInsert(uri, initialValues)"), ("delete", "delete(uri, extras)"),
            ("update", "update(uri, values, extras)")), "mWrite", ("mRead",)))
      for method, asked in asks for wrong in wrongs),
    *(("door", DOOR, "everyMethod.*", f"door: a call and a batch by {wrong} alone", "return new String[] {mRead, mWrite};",
       f"return new String[] {{{wrong}}};") for wrong in ("mRead", "mWrite")),
    ("door", LIBRARY, "writeWithout.*", "door: a write without a permission goes to the real provider",
     "if (permission == null || context", "if (context"),
    ("door", DOOR, "writeWithout.*", "door: who calls is not asked", "arg, extras), readOrWrite(false));", "arg, extras), readOrWrite(true));"),
    ("door", DOOR, "writeWithout.*", "door: a batch with a write is one that reads", "ContentProviderOperation::isWriteOperation",
     "ContentProviderOperation::isReadOperation"),
    ("messages", MESSAGES, "appFor.*", "door: another app is the one that writes messages", "app -> !ProviderUtil", "app -> ProviderUtil"),
    ("door", DOOR, "everyMethod.*", "door: a file is opened by the other permission", "mode.contains(\"w\") ? mWrite : mRead",
     "mode.contains(\"w\") ? mRead : mWrite"),
    ("door", DOOR, "everyMethod.*", "door: the check of a grant is asked to the decoy", "return mReal.checkUriPermission(uri, uid, modeFlags);",
     "return ask(provider -> provider.checkUriPermission(uri, uid, modeFlags), mRead);"),
    # not a mutant: forCaller without its test of the own uid; callingPackage has stopped that caller before
    ("door", LIBRARY, "neighbour.*", "door: the system is served",
     "if (uid == Process.myUid() || UserHandle.getAppId(uid) < Process.FIRST_APPLICATION_UID) {", "if (uid == Process.myUid()) {"),
    ("people", DOOR, "everyAddress.*", "door: nobody is told of a served call",
     "TripwireDecoy.report(Binder.getCallingUid(), app, mChannel);", ""),
    ("door", DOOR, "everyMethod.*", "door: the decoy does not know who asks", "decoy.restoreCallingIdentity(caller);", ""),
    ("people", DOOR, "sameCalls|accounts.*", "door: the app of an account is not known", "DecoyContext.sApp.set(app);", ""),
    ("door", DOOR, "callerIs.*", "door: the thread keeps the app for the decoy", "decoy.clearCallingIdentity();", ""),
    ("door", DOOR, "callerIs.*", "door: the provider forgets who asks", "mReal.restoreCallingIdentity(caller);", ""),
    ("messages", DOOR, "folder.*", "door: the folders of an earlier process stay", "DecoyContext.sweep(real.getContext());", ""),

    # what a decoy has around it
    ("messages", CONTEXT, "folder.*", "around: a folder in use is removed", "if (!sFolders.contains(folder)) {", "if (true) {"),
    ("people", CONTEXT, "another.*|unfinished.*", "around: the folder of a dropped decoy stays",
     "            FileUtils.deleteContentsAndDir(gone);\n", ""),
    ("door", CONTEXT, "fileThat.*", "around: a file that comes meanwhile keeps the folder",
     "mFolder.renameTo(gone) || gone.exists()", "mFolder.exists()) && (gone = mFolder) != null && (true"),
    ("people", CONTEXT, "nothing.*", "around: the making of a decoy is told", "if (mDecoy.mFilled) {", "if (true) {"),
    ("people", CONTEXT, WRITES, "around: a change of the app is not told", "if (mDecoy.mFilled) {", "if (false) {"),
    ("people", CONTEXT, WRITES, "around: a change of the app starts a sync", "flags & ~NOTIFY_SYNC_TO_NETWORK", "flags"),
    ("people", CONTEXT, "sameFiles|filesOf.*", "around: the decoy asks the phone for its own rows",
     "ContentProvider provider = name == null ? null : mDecoy.mProviders.get(name);", "ContentProvider provider = null;"),
    ("door", CONTEXT, "around.*", "around: the files of the owner", "return folder(\"files\");", "return super.getFilesDir();"),
    ("messages", CONTEXT, "nothing.*|messageOf.*", "around: the attachments of the owner", "return folder(\"app_\" + name);",
     "return super.getDir(name, mode);"),
    ("door", CONTEXT, "around.*", "around: the preferences of the owner",
     "super.getSharedPreferences(new File(folder(\"shared_prefs\"), name + \".xml\"), mode)", "super.getSharedPreferences(name, mode)"),
    ("door", CONTEXT, "around.*", "around: a receiver that keeps the decoy",
     "IntentFilter filter) {\n        return null;", "IntentFilter filter) {\n        return super.registerReceiver(receiver, filter);"),
    ("door", CONTEXT, "around.*", "around: a service for the decoy", "public ComponentName startService(Intent service) {\n        return null;",
     "public ComponentName startService(Intent service) {\n        return super.startService(service);"),
    ("messages", CONTEXT, "sameWrites|appFor.*", "around: a broadcast of the decoy", "public void sendBroadcast(Intent intent) {}",
     "public void sendBroadcast(Intent intent) { super.sendBroadcast(intent); }"),
    ("people", CONTEXT, "sameCalls|accounts.*", "around: the accounts of the owner", "if (type.packageName.equals(app)) {", "if (true) {"),
    ("door", CONTEXT, "around.*", "around: the work profile", "users.removeIf(user -> user.id != UserHandle.myUserId());", ""),
    ("door", CONTEXT, "around.*", "around: the parent of a profile", "public UserInfo getProfileParent(int userId) {\n            return null;",
     "public UserInfo getProfileParent(int userId) {\n            return super.getProfileParent(userId);"),

    # which decoy an app gets
    ("people", LIBRARY, "another.*", "kept: one decoy for every app", "Arrays.asList(source, seed, ", "Arrays.asList(source, "),
    ("people", LIBRARY, "sameAnswers.*|newRule.*", "kept: one decoy for every source", "Arrays.asList(source, seed, ", "Arrays.asList(seed, "),
    ("people", LIBRARY, "another.*", "kept: decoys without end", "if (sDecoys.size() > MAX_DECOYS) {", "if (false) {"),
    ("people", LIBRARY, "another.*", "kept: the folder of the oldest", "dropped.forEach(Kept::close);", ""),
    ("people", LIBRARY, "written.*", "kept: a new decoy for every question", "if (kept.decoy == null) {", "if (true) {"),
    ("people", LIBRARY, "unfinished.*", "kept: the folder of one that failed", "                if (mContext == null) {\n                    context.remove();\n                }\n", ""),
    ("door", LIBRARY, "callOn.*", "kept: a call does not count", "            kept.mUsers.incrementAndGet();\n", "            kept.mUsers.set(2);\n"),
    ("door", LIBRARY, "callOn.*|dropped.*", "kept: the files go with the first that ends", "if (mUsers.decrementAndGet() == 0 && mContext != null) {",
     "if (mUsers.decrementAndGet() >= 0 && mContext != null) {"),
    ("door", LIBRARY, "callOn.*|dropped.*", "kept: the files stay after the last call", "if (mUsers.decrementAndGet() == 0 && mContext != null) {", "if (false) {"),
    ("door", LIBRARY, "failedCall.*", "kept: a call that got no decoy counts on", "            if (!served) {\n                kept.close();\n            }\n", ""),
    ("door", CONTEXT, "dropped.*", "around: a dropped decoy makes a folder", "        mRemoved = true;\n", ""),
    ("door", LIBRARY, "noApp.*", "kept: an app waits for the decoy of another one", "        public void close() {", "        public synchronized void close() {"),
    ("messages", LIBRARY, "fullDecoy.*", "kept: an app fills the memory", "database.setMaximumSize(MAX_BYTES);", ""),
    # the same faults, which the walk has to find without a test that was written for them
    *(("life", file, "", f"walk: {what}", old, new) for file, what, old, new in (
        (DOOR, "the folders of an earlier process stay", "DecoyContext.sweep(real.getContext());", ""),
        (CONTEXT, "a dropped decoy makes a folder", "        mRemoved = true;\n", ""),
        (CONTEXT, "a file that comes meanwhile keeps the folder", "mFolder.renameTo(gone) || gone.exists()",
         "mFolder.exists()) && (gone = mFolder) != null && (true"),
        (LIBRARY, "the folder of one that failed", "                if (mContext == null) {\n                    context.remove();\n                }\n", ""),
        (LIBRARY, "the files go with the first that ends", "if (mUsers.decrementAndGet() == 0 && mContext != null) {",
         "if (mUsers.decrementAndGet() >= 0 && mContext != null) {"),
        (LIBRARY, "the files stay after the last call", "if (mUsers.decrementAndGet() == 0 && mContext != null) {", "if (false) {"),
        (LIBRARY, "a dropped decoy is kept", "dropped.forEach(Kept::close);", ""))),

    # the people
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
    ("people", CONTACTS, "firstQuestion.*", "a question before the provider is ready", "                    waitForAccess(mReadAccessLatch);\n"
     "                    return TripwirePeople", "                    return TripwirePeople"),
    ("people", DIRECTORIES, SAME, "no default directory", "db) {\n        insertDefaultDirectory(db);\n        insertLocalInv",
     "db) {\n        insertLocalInv"),
    ("people", DIRECTORIES, SAME, "no directory for hidden people",
     "db) {\n        insertDefaultDirectory(db);\n        insertLocalInvisibleDirectory(db);\n    }\n\n    private",
     "db) {\n        insertDefaultDirectory(db);\n    }\n\n    private"),
    ("people", PEOPLE, "scopes.*", "an app with Contact Scopes gets the decoy", "CONTACT_SCOPES_ENABLED) ? null", "CONTACT_SCOPES_ENABLED) ? \"\""),
    ("people", PEOPLE, "sameAnswers.*", "a decoy keeps the letters of another language", "List.of(ContactLocaleUtils.getInstance(),",
     "List.of(\"\","),
    ("people", PEOPLE, "newRule.*", "a decoy keeps an old rule for numbers", "real.getUseStrictPhoneNumberComparisonParameter());", "\"\");"),
    ("people", PEOPLE, "letters.*", "the letters are those of another list",
     "return new FastScrollingIndexCache(context.getSharedPreferences(\"LetterCountCache\", 0));",
     "return super.newFastScrollingIndexCache(context);"),
    ("people", PEOPLE, "sameAnswersInOther.*", "a lookup key of the language of the phone",
     "keepLanguage(sb, displayName, mPersona.country());", ""),
    ("people", PEOPLE, "writtenPersonHas.*", "a written person has a key of the persona", "if (!mFilled) {", "if (true) {"),
    ("people", PEOPLE, "lookupKey.*", "a lookup key of any language", "new ULocale(\"und_\" + country)", "new ULocale(\"und\")"),
    ("people", PEOPLE, "numbers.*", "a number of the country where the phone is",
     ".withValue(Phone.NORMALIZED_NUMBER, person.numbers().get(0).e164())", ""),
    ("people", PEOPLE, SAME, "a number without a type", ".withValue(Phone.TYPE, Phone.TYPE_HOME)", ""),
    ("people", PEOPLE, SAME, "changed when the app asked", "changed.add(person.changed().toEpochMilli());",
     "changed.add(person.changed().toEpochMilli()); if (true) continue;"),
    ("people", PEOPLE, "sameNames.*", "a contact of the same name changed when the app asked",
     "WHERE contact_last_updated_timestamp NOT IN (\"\n                    + TextUtils.join(\",\", changed) + \")\",",
     "WHERE _id = (SELECT max(_id) FROM contacts)\","),
    ("people", PEOPLE, "nothing.*", "a broadcast for the decoy", "protected void postOnCreate() {}",
     "protected void postOnCreate() { android.app.ActivityThread.currentApplication().sendBroadcast(new android.content.Intent(\"made\")); }"),
    ("people", PEOPLE, "sameQuestions.*", "a database made when the app asked", "String.valueOf(mCreated)",
     "String.valueOf(System.currentTimeMillis())"),
    ("people", PEOPLE, "nothing.*", "a listener that keeps the decoy", "protected void startListeningToDeviceConfigUpdates() {}",
     "protected void startListeningToDeviceConfigUpdates() { super.startListeningToDeviceConfigUpdates(); }"),
    ("people", PEOPLE, "newRule.*", "another rule for numbers", "            super.updateUseStrictPhoneNumberComparison();\n", ""),
    *(("people", PEOPLE, "nothingOfTheDecoy.*", f"a country monitor for the {what}", f"Iso() {{\n{space}return mReal.getCurrentCountryIso();",
       f"Iso() {{\n{space}return super.getCurrentCountryIso();") for what, space in (("people", " " * 12), ("profile", " " * 24))),
    ("people", PEOPLE, "groupOf.*", "a group of the app starts a sync", "protected void requestSync(Account account) {}",
     "protected void requestSync(Account account) { super.requestSync(account); }"),
    ("people", PEOPLE, "parent.*", "the parent is asked", "isContactSharingEnabledForCloneProfile() {\n        return false;",
     "isContactSharingEnabledForCloneProfile() {\n        return super.isContactSharingEnabledForCloneProfile();"),
    ("people", PEOPLE, "parent.*", "nobody in a profile that uses the people of its parent", "return !mFilled || super.areContactWritesEnabled();",
     "return super.areContactWritesEnabled();"),
    ("people", PEOPLE, "parent.*", "a served app writes in such a profile", "return !mFilled || super.areContactWritesEnabled();", "return true;"),
    ("people", PEOPLE, "unstarted.*", "a decoy that is not ready is kept", "shouldThrowExceptionForInitializationError() {\n        return true;",
     "shouldThrowExceptionForInitializationError() {\n        return false;"),
    ("people", PEOPLE, "decoyIs.*", "people without a bound", "TripwireDecoy.bounded(getDatabaseHelper().getWritableDatabase())",
     "getDatabaseHelper().getWritableDatabase()"),
    ("people", PEOPLE, "decoyIs.*", "a profile without a bound", "TripwireDecoy.bounded(helper.getWritableDatabase());", ""),

    # the calls
    ("calls", CALLS, "sameAnswersInOther.*", "a lookup key of the language of the phone in a call",
     "TripwirePeople.keepLanguage(key, person.label(), country);", ""),
    ("calls", CALLS, "place.*", "the places of the owner are those of the decoy", "decoy);\n    }\n\n    /** The calls were made",
     "one -> real);\n    }\n\n    /** The calls were made"),
    ("calls", CALLS, "decoyIs.*", "places in a file", "super.newOpenHelper(null)", "super.newOpenHelper(name)"),
    ("calls", CALLS, "decoyIs.*", "places without a bound", "TripwireDecoy.bounded(memory.getWritableDatabase());", ""),
    ("calls", CALLS, "decoyIs.*", "calls without a bound", "        TripwireDecoy.bounded(db);\n", ""),
    ("calls", CALLS, "decoyIs.*", "calls in a file", "super(context, null /* in memory */);", "super(context, \"calllog.db\");"),
    ("calls", CALLS, "callsAre.*", "one decoy for every SIM", "List.of(TripwireCallLog.class, subscription())", "TripwireCallLog.class"),
    ("calls", CALLS, "callsAre.*", "a phone without a SIM", "SubscriptionManager.isValidSubscriptionId(id) ? id : 1", "id"),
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

    # the calendar
    ("calendar", CALENDAR, "decoyIs.*", "the calendar in a file", "null /* in memory */", "\"calendar.db\""),
    ("calendar", CALENDAR, "decoyIs.*", "a calendar without a bound", "        TripwireDecoy.bounded(getWritableDatabase());\n", ""),
    ("calendar", CALENDAR, OUTSIDE, "a sync for the decoy", "void scheduleSync(Account account, boolean uploadChangesOnly, String url) {}",
     "void scheduleSync(Account account, boolean uploadChangesOnly, String url) { super.scheduleSync(account, uploadChangesOnly, url); }"),
    ("calendar", CALENDAR, "sameAlerts", "no alerts after a change", "                        mCheck = SystemClock.elapsedRealtime() + ALARM_CHECK_DELAY_MILLIS + delay();\n", ""),
    ("calendar", CALENDAR, "sameAlerts", "a check without the wait", "mCheck = SystemClock.elapsedRealtime() + ALARM_CHECK_DELAY_MILLIS + delay();",
     "mCheck = SystemClock.elapsedRealtime();"),
    ("calendar", CALENDAR, "sameAlerts", "the alerts are not made again", "removeAlarms = mRemoveAlarms;", ""),
    ("calendar", CALENDAR, "sameAlerts", "the alerts are not made again while a check waits", "getAndSet(true) || removeAlarms)", "getAndSet(true))"),
    ("calendar", CALENDAR, "alertsAreListed.*", "no alerts of what came near", "mRegularCheck = regularCheckAfter(SystemClock.elapsedRealtime());",
     "mRegularCheck = NEVER;"),
    ("calendar", CALENDAR, "alertsAreListed.*", "the alerts of what came near once", "mRegularCheck = regularCheckAfter(due);", "mRegularCheck = NEVER;"),
    ("calendar", CALENDAR, "alertsAreListed.*", "the check keeps a dropped decoy",
     "            handler.postDelayed(() -> {\n                TripwireCalendar calendar = self.get();",
     "            TripwireCalendar calendar = self.get();\n            handler.postDelayed(() -> {"),
    ("calendar", CALENDAR, "alertsAreListed.*", "the list of decoys keeps a dropped one", "Collections.newSetFromMap(new WeakHashMap<>())", "new java.util.HashSet<>()"),
    ("calendar", CALENDAR, "nextAlert.*", "no check when an alarm goes off", ALARM, ""),
    ("calendar", CALENDAR, "nextAlert.*", "nobody waits for an alarm", "waitForCheck(nextCheck() - ", "waitForCheck(Math.min(mCheck, mRegularCheck) - "),
    ("calendar", CALENDAR, "nextAlert.*", "an alarm in the very moment of its alert", ALARM, ALARM.replace(" + delay()", "")),
    ("calendar", CALENDAR, "pastAlerts.*", "an alarm in the past goes off at once", "Math.max(alarmTime, mCheckTime + MIN_FUTURITY)", "Math.max(alarmTime, mCheckTime)"),
    ("calendar", CALENDAR, "fraction.*", "a loop of alarms", "Math.max(alarmTime, mCheckTime + MIN_FUTURITY)", "Math.max(alarmTime, mCheckTime)"),
    ("calendar", CALENDAR, "alertIs.*", "a late check waits for its thread", "                    calendar.runChecks();\n                    return", "                    return"),
    ("calendar", CALENDAR, "alertIs.*", "a late check is one of now", "time = due + mClock;", "time = elapsed + mClock;"),
    ("calendar", CALENDAR, "alertIs.*", "an alert tells when it was really listed", "values.put(CalendarAlerts.CREATION_TIME, mCheckTime);", ""),
    ("calendar", CALENDAR, "alertIs.*", "no check when the clock was set", "            decoy.mCalendarAlarm.checkNextAlarm(false);\n", ""),
    ("calendar", CALENDAR, "manyChecks.*", "a call runs every check that fell due", "SystemClock.uptimeMillis() < end && ", ""),
    ("calendar", CALENDAR, "nextAlert.*", "the checks that are left wait for the next call", "        if (any) {\n            waitForCheck();\n        }\n", ""),
    ("calendar", CALENDAR, "allAlerts.*", "a hundred checks in one go", "SystemClock.uptimeMillis() < end && ", "end++ < MAX_TIME + 100 + SystemClock.uptimeMillis() && "),
    ("calendar", CALENDAR, "noMoreAlarms.*", "alarms without end", "if (mAlarms.size() >= MAX_ALARMS) {", "if (false) {"),
    ("calendar", CALENDAR, "noMoreAlarms.*", "one alarm less than the phone", "mAlarms.size() >= MAX_ALARMS", "mAlarms.size() >= MAX_ALARMS - 1"),
    ("calendar", CALENDAR, "clockPasses.*", "the clock is not looked at", "                followClock(elapsed);\n", ""),
    ("calendar", CALENDAR, "clockPasses.*", "the clock is followed before what was due", "if (nextCheck() > elapsed) {", "if (true) {"),
    ("calendar", CALENDAR, "clockPasses.*", "an alarm that the clock passed was due before", "Math.max(time - mClock + delay(), elapsed)", "time - mClock + delay()"),
    ("calendar", CALENDAR, "clockPasses.*", "an alarm keeps its time by the old clock", "if (Math.abs(set) > CLOCK_CHANGE) {", "if (false) {"),
    ("calendar", CALENDAR, "fraction.*", "each tick of the clock is a change", "if (Math.abs(set) > CLOCK_CHANGE) {", "if (set != 0) {"),
    ("calendar", CALENDAR, "clockPasses.*", "the thread waits after the clock was set", "decoy.waitForCheck(0);", "decoy.waitForCheck();"),
    ("calendar", PROVIDER2, "alertIs.*", "the decoys do not hear of the clock", "            TripwireCalendar.onPhoneChanged();\n", ""),
    ("calendar", ALARMS, "lateCheck.*", "a check has the clock of now", "final long currentMillis = currentTimeMillis();", "final long currentMillis = System.currentTimeMillis();"),
    ("calendar", CALENDAR, "brokenDecoy.*", "a broken decoy ends the process", "} catch (RuntimeException e) {",
     "} catch (IllegalMonitorStateException e) {"),
    ("calendar", CALENDAR, "fillingIs.*", "a decoy without a check is reported", "return 0;", "return super.getRealtimeMillis();"),
    ("calendar", CALENDAR, "alertsAre.*", "no check before the app", "        checkAlarms(mClock + SystemClock.elapsedRealtime(), false);\n", ""),
    ("calendar", CALENDAR, SAME, "no work at the start", "        doUpdateTimezoneDependentFields();\n", ""),
    ("calendar", CALENDAR, SAME, "written by the provider", "return mFilled ? super.getCallingPackageName() : APP;",
     "return super.getCallingPackageName();"),
    ("calendar", CALENDAR, WRITES, "an entry of the app is one of the calendar app", "return mFilled ? super.getCallingPackageName() : APP;",
     "return APP;"),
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

    # each provider is counted as itself
    *((provider, file, "everyAddress.*", f"the {provider} are counted as the clipboard", f"TripwireDecoy.CHANNEL_{channel}", "11")
      for provider, file, channel in (("people", CONTACTS, "CONTACTS"), ("calls", CALLS, "CALL_LOG"), ("calendar", CALENDAR, "CALENDAR"),
                                      ("messages", MESSAGES, "MESSAGES"))),

    # the messages
    ("types", MMS, TYPES, "the system is told the part", "if (getCallingPackage() == null) {", "if (false) {"),
    ("types", MMS, TYPES, "a neighbour is told no part", "if (getCallingPackage() == null) {",
     "if (org.oblivios.tripwire.decoy.TripwireDecoy.callingPackage(this) == null) {"),
    ("types", MMS, TYPES, "no app is told a part", "if (getCallingPackage() == null) {", "if (true) {"),
    *(("messages", file, "messagesOf.*", f"the {what} of the owner answer", f"decoy -> decoy.{name}", "decoy -> this")
      for file, what, name in ((SMS, "text messages", "sms"), (MMS, "MMS messages", "mms"), (THREADS, "conversations", "both"))),
    ("messages", SMS, "messagesOf.*", "the messages on the SIM card", "return smsManager.getMessagesFromIcc();", "return List.of();"),
    *(("messages", SMS, "simCard.*", f"a {what} the SIM card", f"return {new};", "return true;") for what, new in (
        ("message is removed from", "smsManager.deleteMessageFromIcc(messageIndex)"),)),
    ("messages", MESSAGES, "messagesOf.*", "the SIM card of the owner", "return List.of();", "return super.getMessagesFromIcc(smsManager);"),
    ("messages", MESSAGES, "simCard.*", "a served app writes the SIM card", "return false;\n            }\n\n            @Override\n            boolean deleteM",
     "return super.copyMessageToIcc(smsManager, pdu, status);\n            }\n\n            @Override\n            boolean deleteM"),
    ("messages", MESSAGES, "simCard.*", "a served app empties the SIM card", "return true;", "return super.deleteMessageFromIcc(smsManager, messageIndex);"),
    ("messages", MESSAGES, "sameAnswer.*", "a served app is told of a back-up",
     "boolean isRestoring() {\n                return false;", "boolean isRestoring() {\n                return super.isRestoring();"),
    ("messages", THREADS, "sameAnswer.*", "no app is told of a back-up", "return TelephonyBackupAgent.getIsRestoring();", "return false;"),
    ("messages", DATABASE, "messagesOf.*", "the raw messages of the owner",
     "        // ObliviOS (ADR-535): the providers of a decoy, and what works for them, get its database\n"
     "        MmsSmsDatabaseHelper decoy = TripwireMessages.databaseOf(context);", "        MmsSmsDatabaseHelper decoy = null;"),
    ("messages", DATABASE, "messagesOf.*", "the database of the owner", "        // ObliviOS (ADR-535): as above\n"
     "        MmsSmsDatabaseHelper decoy = TripwireMessages.databaseOf(context);", "        MmsSmsDatabaseHelper decoy = null;"),
    ("messages", DATABASE, "fullDecoy.*", "messages in a file", "super(context, null, null, DATABASE_VERSION);",
     "super(context, DATABASE_NAME, null, DATABASE_VERSION);"),
    *(("messages", MESSAGES, "resultOf.*", f"what waits for {what} of the owner is sent",
       f"void dispatchPendingIntents(Context context, Uri {name}, ContentValues values) {{}}",
       f"void dispatchPendingIntents(Context context, Uri {name}, ContentValues values) {{ super.dispatchPendingIntents(context, {name}, values); }}")
      for what, name in (("a text message", "url"), ("an MMS message", "uri"))),
    ("messages", MESSAGES, "nothing.*", "the work of the real database is taken", "return getReadableDatabase();", "return super.getWritableDatabase();"),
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
