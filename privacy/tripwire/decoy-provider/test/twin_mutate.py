#!/usr/bin/env python3
"""Mutation check of what the real providers tell of a row (TW2-REV-36): each mutant changes one line of a patched provider,
and a test of twin.py has to fail on it. It needs what twin.py needs.

  twin_mutate.py            every mutant
  twin_mutate.py messages   those of one provider
"""
import shutil
import sys
from concurrent.futures import ThreadPoolExecutor

import twin
from twin import real

CONTACTS = "com/android/providers/contacts/ContactsProvider2.java"
OLD_API = "com/android/providers/contacts/LegacyApiSupport.java"
MMS = "com/android/providers/telephony/MmsProvider.java"

#: provider, file, what it breaks, the text, the text of the mutant
MUTANTS = [
    ("people", CONTACTS, "a served app is told the real row", "if (decoy.isPresent()) {\n                    try (Cursor c",
     "if (false) {\n                    try (Cursor c"),
    ("people", CONTACTS, "the parameters of the address count for the decoy", "ContentUris.withAppendedId(Data.CONTENT_URI, id),\n"
     "                            new String[] {Data.MIMETYPE}", "uri,\n                            new String[] {Data.MIMETYPE}"),
    ("people", CONTACTS, "a served app is told the real row by the old way", "&& tripwireDecoy(READ_PERMISSION).isPresent()) {\n"
     "                    return null;", "&& false) {\n                    return null;"),
    ("people", CONTACTS, "nobody is told a row by the old way", "if (LegacyApiSupport.isTypeOfRow(uri)\n"
     "                        && tripwireDecoy(READ_PERMISSION).isPresent()) {", "if (LegacyApiSupport.isTypeOfRow(uri)) {"),
    ("people", CONTACTS, "a served app is told no type by the old way", "if (LegacyApiSupport.isTypeOfRow(uri)\n"
     "                        && tripwireDecoy", "if (tripwireDecoy"),
    ("people", CONTACTS, "an unnamed caller is told the row", "sUriMatcher.match(uri) == DATA_ID || LegacyApiSupport",
     "LegacyApiSupport"),
    ("people", CONTACTS, "an unnamed caller is told the row by the old way",
     "sUriMatcher.match(uri) == DATA_ID || LegacyApiSupport.isTypeOfRow(uri)", "sUriMatcher.match(uri) == DATA_ID"),
    ("people", CONTACTS, "an unnamed caller is told no type at all", "? null : super.getTypeAnonymous(uri)", "? null : null"),
    ("people", OLD_API, "contact_methods/# is no row", "match == CONTACTMETHODS_ID || match", "match"),
    ("people", OLD_API, "people/#/contact_methods/# is no row", " || match == PEOPLE_CONTACTMETHODS_ID;", ";"),
    ("messages", MMS, "a served app is told the real part", "if (TripwireMessages.served(this).isPresent()) {\n"
     "                    return \"*/*\";", "if (false) {\n                    return \"*/*\";"),
    ("messages", MMS, "nobody is told a part", "if (TripwireMessages.served(this).isPresent()) {\n"
     "                    return \"*/*\";", "if (true) {\n                    return \"*/*\";"),
    ("messages", MMS, "an unnamed caller is told the part", "sURLMatcher.match(uri) == MMS_PART_ID ? \"*/*\" : super",
     "super"),
    ("messages", MMS, "an unnamed caller is told no type at all", "\"*/*\" : super.getTypeAnonymous(uri)", "\"*/*\" : \"*/*\""),
]


def run_mutant(numbered):
    """None when a test failed on it, else what went wrong; a mutant that does not compile proves nothing."""
    number, provider, file, what, old, new = numbered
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
    lines, _ = provider.run(".*Types?.*|nobody.*", [folder / "classes"], f"tmp{number}")
    failed = [line for line in lines if line.startswith("FAILED")]
    if failed:
        print(f"killed: {what} | {failed[0][:200]}", flush=True)
        return None
    return f"SURVIVED: {what}; {lines[-1][-200:]}"


def main():
    chosen = [mutant for mutant in MUTANTS if not sys.argv[1:] or mutant[0] in sys.argv[1:]]
    real.build()
    providers = {which: twin.Provider(which) for which in {mutant[0] for mutant in chosen}}
    with ThreadPoolExecutor(real.JOBS) as pool:
        list(pool.map(twin.Provider.build, providers.values()))
        wrong = [result for result in pool.map(run_mutant, [(number, providers[which], *rest)
                                                           for number, (which, *rest) in enumerate(chosen)]) if result]
    for result in wrong:
        print(result)
    print(f"mutation check of the types: {len(chosen) - len(wrong)}/{len(chosen)} mutants killed")
    sys.exit(1 if wrong else 0)


if __name__ == "__main__":
    main()
