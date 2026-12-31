#!/usr/bin/env python3
"""Lists everything the freezer writes on a user build (ADR-568, DUU-04; REB-210, REB-211).

An authorized switch freezes or thaws every process of the owner at once, and a compaction, a writeback of its memory
and a prefetch follow. So each writer in the classes of the freezer (log, event, atom, trace) stands in a block that a
user build never enters, or ALLOWED names it with the reason. A writer that is added later is neither, and is listed.
The same holds for what a dump, a report or a trace of the activity manager writes of that state (REB-219).

Usage: freezer_sinks.py <frameworks/base with the patches>
switch_traces.py calls sinks() and gives its lines their finding.
"""
import re
import sys
from pathlib import Path

from credential_log_lines import blank, blocks

AM = "services/core/java/com/android/server/am/"
FILES = ["CachedAppOptimizer.java", "Freezer.java", "RealUserQuiescer.java", "compaction/*.java"]
SINK = re.compile(r"\b(?:\w*StatsLog\.write\w*|EventLog(?:Tags)?\.write\w*|(?:Perfetto)?Trace\.[a-z]\w*"
                  r"|Slogf?\.[a-z]\w*|Log\.[a-z]\w*|SystemProperties\.set|\w*[dD]rop[bB]ox\w*\.add\w*)\s*\(")
# A condition that is never true on a user build. One with || or a negation can be.
NEVER_ON_USER = re.compile(r"\bif \((?:(?!\|\|)(?!\!\s*Build)(?!\!\s*DEBUG_).)*"
                           r"\b(?:Build\.IS_DEBUGGABLE|DEBUG_(?:FREEZER|COMPACTION|WRITEBACK))\b(?:(?!\|\|).)*$")
DEBUG = ["DEBUG_FREEZER", "DEBUG_COMPACTION", "DEBUG_WRITEBACK"]
# Part of a statement -> why a user build may write it.
ALLOWED = {
    '"BinderMonitor enabled"': "once, when the monitor starts",
    '"Binder monitor failed"': "the monitor, no process",
    '"BinderMonitor disabled"': "once, when the monitor ends",
    '"compactAllSystem"': "the system after the start, no process",
    '"compactSystem"': "the memory of the system, no process",
    '"Performing native compaction for pid="': "a command of the shell only",
    '"compactNative"': "a command of the shell only",
    '"Failed compacting native pid= "': "a command of the shell only",
    '"unbalanced call to enableFreezer': "a setting",
    '"freezer override set to "': "a setting, by the shell",
    '"Freezer " + (useFreezer': "a setting",
    '"Unable to parse app compact proc state': "a setting",
    '"Unable to parse default app compact': "a setting",
    '"Freezer timeout set to "': "a setting",
    '"Freezer exemption set to "': "a setting",
    '"Freezer binder state set to enabled="': "a setting",
    '"Failed to parse default app compaction proc state': "a setting",
    '"Unable to check file locks"': "names no process",
    '"failed to retrieve binder report"': "the monitor, no process",
    '"Ignoring TransactionTooLarge failure"': "any failed call, no process",
    '"Ignoring unknown synchronous message failure"': "any failed call, no process",
    '"unknown binder error code: "': "the monitor, no process",
    '"binderErrorSync"': "a trace without a process",
    '"binderErrorAsync"': "a trace without a process",
    '"Unable to parse binderfs stats"': "a file, no process",
    '"Compaction: Unknown requested action"': "never reached: both profiles have their case",
    '"Stats cannot be logged for compaction type."': "never reached, no process",
}


def statement(text, code, at):
    depth = 0
    for i in range(code.find("(", at), len(code)):
        depth += {"(": 1, ")": -1}.get(code[i], 0)
        if depth == 0:
            return text[at:i + 1]
    return text[at:]


# A dump, a report or a trace of the activity manager that writes what is or was frozen or compacted (REB-219).
OUTPUT = re.compile(r"\b(?:(?:pw|ipw|proto|os|info|sb)\.(?:print\w*|write|append)|Slogf?\.[a-z]\w*|Log\.[a-z]\w*"
                    r"|(?:Perfetto)?Trace\.[a-z]\w*|EventLog(?:Tags)?\.write\w*|\w*StatsLog\.write\w*"
                    r"|mCompactStatsManager\.dump)\s*\(")
# The Binder calls that answer or register for the state: each asks mayTellFreeze (run-freeze-told.sh runs them).
ASKED = ["public boolean isProcessFrozen(int pid)", "public @NonNull int[] getUidFrozenState(",
         "public void registerUidFrozenStateChangedCallback("]
STATE = re.compile(r"[Ff]rozen|FROZEN|UNFREEZE_REASON|PendingCompact|mLastCompact|PendingFreeze|FreezeUnfreezeTime"
                   r"|mCompactStatsManager\.dump")
# A method that a user build leaves before it writes.
LEFT = re.compile(r"\bif \((?:[^\n&]*\|\| )?!Build\.IS_DEBUGGABLE(?: \|\|[^\n&]*)?\) \{\s*return\b")
ALLOWED_DUMPS = {
    '"Package is frozen;"': "a package that is frozen for an install, no process",
    "for the process lifetime or": "the help text of the shell",
    "isfrozen <PROCESS>": "the help text of the shell",
    "Print the frozen status": "the help text of the shell",
    'frozen ? "true" : "false"': "am isfrozen, checked below",
}


def dumps(root):
    """(path, place, text of the file, statement) of each place that writes the state on a user build."""
    for needed in ["ProcessStateDataSource.java", "ActivityManagerShellCommand.java", "ProcessErrorStateRecord.java",
                   "ProcessCachedOptimizerRecord.java"]:
        if not (root / AM / needed).is_file():
            sys.exit(f"not a whole tree: no {needed}")
    found = 0
    for path in sorted((root / AM).glob("*.java")):
        text = path.read_text()
        code = blank(text)
        for sink in OUTPUT.finditer(code):
            made = text[sink.start():code.find(";", sink.start())]
            if not STATE.search(made):
                continue
            found += 1
            method = max(code.rfind("\n    }\n", 0, sink.start()), 0)
            if (any(NEVER_ON_USER.search(b) for b in blocks(code, sink.start()))
                    or LEFT.search(code[method:sink.start()]) or "Build.IS_DEBUGGABLE &&" in made
                    or any(a in made for a in ALLOWED_DUMPS)):
                continue
            yield str(path.relative_to(root)), sink.start(), text, " ".join(made.split())[:110]
    if found < 20:
        sys.exit(f"only {found} places found: correct STATE")
    # `am isfrozen` answers from the kernel: the answer for a quiesced user is that of a running process.
    name = AM + "ActivityManagerShellCommand.java"
    text = (root / name).read_text()
    at = text.find("Process.isProcessFrozen(")
    if at < 0:
        sys.exit(f"{name}: no isfrozen: correct the check")
    if "isQuiesced(" not in text[at:text.find(";", at)]:
        yield name, at, text, "am isfrozen answers for a quiesced user"
    name = AM + "ActivityManagerService.java"
    text = (root / name).read_text()
    for head in ASKED:
        at = text.find(head)
        if at < 0:
            sys.exit(f"{name}: no {head}: correct ASKED")
        if "mayTellFreeze()" not in text[at:text.find("\n    }\n", at)]:
            yield name, at, text, f"an app or a shell is answered by {head}"


def sinks(root):
    """(path, place, text of the file, statement) of each writer that a user build reaches and nobody decided."""
    used, count = set(), 0
    paths = [p for f in FILES for p in sorted((root / AM).glob(f))]
    if len(paths) < 4:
        sys.exit("not a whole tree: no classes of the freezer")
    for path in paths:
        text = path.read_text()
        code = blank(text)
        for sink in SINK.finditer(code):
            count += 1
            if any(NEVER_ON_USER.search(b) for b in blocks(code, sink.start())):
                continue
            made = statement(text, code, sink.start())
            # The end of a trace names nothing, and is needed by each begin of the same block.
            begins = [b for b in ALLOWED if made.startswith("Trace.traceEnd(") and re.search(
                r"Trace\.traceBegin\([^;]*" + re.escape(b), text[max(0, sink.start() - 2500):sink.start()])]
            hit = [a for a in ALLOWED if a in made] or begins
            if hit:
                used.update(hit)
                continue
            yield str(path.relative_to(root)), sink.start(), text, " ".join(made.split())[:110]
    if gone := set(ALLOWED) - used:
        sys.exit(f"no such line any more, correct ALLOWED: {sorted(gone)}")
    config = (root / AM / "ActivityManagerDebugConfig.java").read_text()
    for name in DEBUG:
        if not re.search(rf"\b{name} = DEBUG_ALL \|\| false;", config):
            sys.exit(f"{name} may be on: correct NEVER_ON_USER")
    if count < 60:
        sys.exit(f"only {count} writers found: correct SINK")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    root = Path(sys.argv[1])
    listed = [f"{name.split('/')[-1]}:{text.count(chr(10), 0, at) + 1}: {what}"
              for name, at, text, what in [*sinks(root), *dumps(root)]]
    print("\n".join([*listed, f"{len(listed)} writers of the freezer reach a user build"]))
    sys.exit(1 if listed else 0)
