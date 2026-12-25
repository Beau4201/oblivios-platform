#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
# Test and type-check the provider decoy library on the build server, which has android.jar, framework.jar and aidl.
# Writes only a scratch directory there and reads the tree.
#   1. DecoyRowsTest: compiled against android.jar for the contract names, run without it.
#   2. All sources type-checked against framework.jar and the Tripwire AIDL, with a planted error as the failing control.
#   3. With the argument `mutate`: the mutants of DecoyRows.java must all fail the test.
# Usage:
#   TRIPWIRE_BUILD_SSH=<ssh-host> AOSP_TREE=<remote-tree> DECOY_JAR=<decoy-content-core jar> run-remote.sh [mutate]
set -euo pipefail
H=${TRIPWIRE_BUILD_SSH:?set TRIPWIRE_BUILD_SSH}
TREE=${AOSP_TREE:?set AOSP_TREE}
JAR=${DECOY_JAR:?set DECOY_JAR}
OUT_REL=${AOSP_OUT_REL:-out-lynx}
MODE=${1:-test}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
W=$(ssh "$H" 'mktemp -d /tmp/tripwire-dp.XXXXXX')
tar -cf - -C "$ROOT" src test -C "$ROOT/../../exit/app" src/com/android/internal/tripwire | ssh "$H" "tar -C $W -xf -"
ssh "$H" "cat > $W/decoy.jar" < "$JAR"
set +e
ssh "$H" "bash -s $W $TREE $OUT_REL $MODE" <<'REMOTE'
set -u
W=$1
TREE=$2
OUT_REL=$3
MODE=$4
cd "$TREE" || exit 1
JAVAC=$TREE/prebuilts/jdk/jdk21/linux-x86/bin/javac
JAVA=$TREE/prebuilts/jdk/jdk21/linux-x86/bin/java
ANDROID=$TREE/prebuilts/sdk/current/public/android.jar
I=$TREE/$OUT_REL/soong/.intermediates
FW=$I/frameworks/base/framework-minus-apex/android_common/combined/framework.jar
PURE=$W/src/org/oblivios/tripwire/decoy

run_test() {  # $1 = directory with DecoyRows.java and DecoyRoutes.java, $2 = output directory
    "$JAVAC" -nowarn -encoding UTF-8 -d "$2" -cp "$ANDROID:$W/decoy.jar" \
        "$1/DecoyRows.java" "$1/DecoyRoutes.java" "$W/test/DecoyRowsTest.java" || return 2
    "$JAVA" -ea -cp "$2:$W/decoy.jar" DecoyRowsTest
}

run_test "$PURE" "$W/out" || { echo "decoy-provider: FAILED (test)"; exit 1; }

mkdir -p "$W/gen"
for f in "$W"/src/com/android/internal/tripwire/*.aidl; do
    # the Exit app carries the whole Tripwire AIDL set: the copies of the tree, which may be older, stay off the search path
    "$TREE/$OUT_REL/host/linux-x86/bin/aidl" --lang=java -I"$W/src" -o "$W/gen" "$f" \
        || { echo "decoy-provider: FAILED (aidl on ${f##*/})"; exit 1; }
done
compile_all() {  # $1 = source directory of the library, $2 = output directory
    "$JAVAC" -proc:none -nowarn -encoding UTF-8 -source 21 -target 21 -XDstringConcat=inline \
        --system "$I/libcore/core-all-system-modules/android_common/system" \
        -cp "$FW:$W/decoy.jar" -d "$2" $(find "$1" "$W/gen" -name '*.java')
}
compile_all "$W/src/org" "$W/tc" >"$W/tc.log" 2>&1 || { echo "decoy-provider: FAILED (type-check)"; head -20 "$W/tc.log"; exit 1; }
mkdir -p "$W/probe" && cp -r "$W/src/org" "$W/probe/"
sed -i '0,/^public final class .*{/s//&\n    int probe = tripwire_no_such_symbol;/' "$W/probe/org/oblivios/tripwire/decoy/TripwireDecoy.java"
if compile_all "$W/probe/org" "$W/probe-out" >"$W/probe.log" 2>&1; then
    echo "decoy-provider: FAILED (the planted error was not caught)"
    exit 1
fi
echo "type-check: OK ($(find "$W/src/org" -name '*.java' | wc -l) sources, planted error caught)"

[ "$MODE" = mutate ] || exit 0
python3 - "$PURE" "$W" <<'PY'
import pathlib
import sys

MUTANTS = (
    ("status of a longer path served", "case \"provider_status\" -> path.size() == 1", "case \"provider_status\" -> path.size() >= 1"),
    ("provider says it has nothing", "(long) ProviderStatus.STATUS_NORMAL", "(long) ProviderStatus.STATUS_EMPTY"),
    ("contact id from zero", "long id = i + 1L;\n            String key", "long id = i;\n            String key"),
    ("no number flag", "row.put(Contacts.HAS_PHONE_NUMBER, 1L);", "row.put(Contacts.HAS_PHONE_NUMBER, 0L);"),
    ("normalized number is the stored one", "phone.put(Data.DATA4, number.e164());", "phone.put(Data.DATA4, number.stored());"),
    ("bucket counted from A", "phonebook.bucket().applyAsInt(sortKey)", "sortKey.charAt(0) - 'A' + 1"),
    ("label is the first letter", "phonebook.label().apply(bucket)", "sortKey.substring(0, 1)"),
    ("two data rows share an id", "phone.put(Data._ID, 2 * id);", "phone.put(Data._ID, 2 * id - 1);"),
    ("outgoing shown as incoming", "case OUTGOING -> Calls.OUTGOING_TYPE;", "case OUTGOING -> Calls.INCOMING_TYPE;"),
    ("duration in ms", "row.put(Calls.DURATION, (long) call.durationSeconds());",
     "row.put(Calls.DURATION, 1000L * call.durationSeconds());"),
    ("no cached name", "row.put(Calls.CACHED_NAME, names.get(call.number()));", "row.put(Calls.CACHED_NAME, call.number());"),
    ("end day exclusive", "julianDay(event.end().minusMillis(1))", "julianDay(event.end())"),
    ("instance of the wrong event", "instance.put(Instances.EVENT_ID, id);", "instance.put(Instances.EVENT_ID, 1L);"),
    ("asked column repeated", "columns.putIfAbsent(name, \"\");", "columns.put(name + \" \", \"\");"),
    ("text typed as integer", "value instanceof Long ? \"INTEGER\" : \"TEXT\"", "\"INTEGER\""),
    ("names not quoted", "replace(\"\\\"\", \"\\\"\\\"\")", "replace(\"\\\"\", \"\\\"\")"),
    ("filter URI served as the table", "rest.size() == 1 && ID.matcher(rest.get(0)).matches()", "rest.size() >= 1"),
    ("unknown first segment served", "path.get(1)) : null;\n            default -> null;", "path.get(1)) : null;\n            default -> byId(\"contacts\", List.of());"),
    ("data of a contact from the contacts table", "one(data ? \"data\" : \"contacts\"", "one(\"contacts\""),
    ("phones without the type filter", "id.where() == null ? \"mimetype = ?\"", "id.where() == null ? null"),
    ("voip calls served", "path.size() == 3 && path.get(1).equals(\"filter\")", "path.size() >= 2"),
    ("any authority path is a call", "if (path.isEmpty() || !path.get(0).equals(\"calls\")) {", "if (path.isEmpty()) {"),
    ("call filter on the wrong column", "byNumber(\"calls\", \"number\", \"number\", path.get(2))",
     "byNumber(\"calls\", \"normalized_number\", \"number\", path.get(2))"),
    ("short number matched by suffix", "if (digits.length() < MATCHED_DIGITS) {", "if (digits.isEmpty()) {"),
    ("selection replaces the route", "return routeWhere == null ? selection : \"(\" + routeWhere + \") AND (\" + selection + \")\";",
     "return selection;"),
    ("selection arguments first", "List<String> all = new ArrayList<>(routeArgs);",
     "List<String> all = new ArrayList<>(); if (selectionArgs != null) Collections.addAll(all, selectionArgs); all.addAll(routeArgs); selectionArgs = null;"),
    ("mms served as sms", "if (authority.equals(\"sms\")) {", "if (authority.equals(\"sms\") || authority.equals(\"mms\")) {"),
    ("any mms-sms path served", "path.equals(List.of(\"conversations\"))", "!path.isEmpty()"),
    ("inbox is the sent box", "String.valueOf(Sms.MESSAGE_TYPE_INBOX)", "String.valueOf(Sms.MESSAGE_TYPE_SENT)"),
    ("sent is the inbox", "String.valueOf(Sms.MESSAGE_TYPE_SENT)", "String.valueOf(Sms.MESSAGE_TYPE_INBOX)"),
    ("a message of a box served", "if (path.size() != 1) {", "if (path.isEmpty()) {"),
    ("every other box served as the threads", "return box.equals(\"conversations\") ? new Route(\"threads\", null, List.of()) : null;",
     "return new Route(\"threads\", null, List.of());"),
    ("conversations from the sms table", "return box.equals(\"conversations\") ? new Route(\"threads\"",
     "return box.equals(\"conversations\") ? new Route(\"sms\""),
    ("inbox is the whole table", "return one(\"sms\", \"type = ?\", String.valueOf(Sms.MESSAGE_TYPE_INBOX));",
     "return new Route(\"sms\", null, List.of());"),
    ("events served as calendars", "case \"events\" -> byId(\"events\", rest);", "case \"events\" -> byId(\"calendars\", rest);"),
    ("any calendar path served", "default -> null;\n        };\n    }\n\n    private static Route window(", "default -> byId(\"events\", List.of());\n        };\n    }\n\n    private static Route window("),
    ("window of a wrong shape served", "if (rest.size() != 3 || !NUMBER", "if (rest.size() < 3 || !NUMBER"),
    ("begin not checked", "|| !NUMBER.matcher(rest.get(1)).matches()", ""),
    ("end not checked", "|| !NUMBER.matcher(rest.get(2)).matches()", ""),
    ("window arguments swapped", "List.of(rest.get(2), rest.get(1))", "List.of(rest.get(1), rest.get(2))"),
    ("window by time on the days", "new Route(\"instances\", \"begin <= ? AND end >= ?\", args)", "new Route(\"instances\", \"startDay <= ? AND endDay >= ?\", args)"),
    ("any window kind served", "return rest.get(0).equals(\"whenbyday\") ? new Route(\"instances\", \"startDay <= ? AND endDay >= ?\", args) : null;", "return new Route(\"instances\", \"startDay <= ? AND endDay >= ?\", args);"),
)
pure = pathlib.Path(sys.argv[1])
sources = {name: (pure / name).read_text(encoding="utf-8") for name in ("DecoyRows.java", "DecoyRoutes.java")}
work = pathlib.Path(sys.argv[2])
for n, (what, old, new) in enumerate(MUTANTS):
    found = sum(text.count(old) for text in sources.values())
    if found != 1:
        sys.exit(f"mutant {what}: expected 1 match, found {found}")
    d = work / f"m{n}"
    d.mkdir()
    for name, text in sources.items():
        (d / name).write_text(text.replace(old, new), encoding="utf-8")
(work / "mutants").write_text("".join(f"{n} {m[0]}\n" for n, m in enumerate(MUTANTS)), encoding="utf-8")
PY
[ $? -eq 0 ] || exit 1
survived=0
total=0
while read -r n what; do
    total=$((total + 1))
    if run_test "$W/m$n" "$W/m$n/out" >"$W/m$n/log" 2>&1; then
        echo "SURVIVED: $what"
        survived=$((survived + 1))
    fi
done < "$W/mutants"
echo "decoy rows mutation check: $((total - survived))/$total mutants killed"
[ "$survived" -eq 0 ]
REMOTE
rc=$?
echo "Remote scratch directory kept for manual cleanup: $H:$W"
exit $rc
