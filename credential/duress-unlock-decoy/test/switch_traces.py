#!/usr/bin/env python3
"""Lists what a user build writes or names that tells of an authorized switch or of the decoy (ADR-568, DUU-04).

The check of a credential has its own list (credential_log_lines.py). Read here, from the source:
  REB-163, REB-164, REB-173  log lines of the unlock, the silent switch and the quiescer: on a debuggable build only
  REB-170                    reasons and state lines of the device entry that name the unlock source
  REB-168, REB-169           the type of a user in a dump, a file, a log or an atom: through DecoyTypeVeil
  REB-171                    threads of the decoy code: a neutral name, and no warning for a blocking call
  REB-172                    the title of the stage's window: a neutral one, the same on both sides
  REB-174                    the shell command that names a routing failure: on a debuggable build only
  REB-175                    a log line of a freeze or a thaw of a process: on a debuggable build only
  REB-178                    the properties that the user dump prints for the decoy: a copy, as a secondary user has one
  REB-179                    a creation by the shell: refused as it was answered, before the identity is cleared
  REB-186                    the quiet hide of an overlay that is gone already: no rejection line either
  REB-187                    log lines of the silent switch itself: on a debuggable build only
  REB-188                    a freeze that binder work holds up: its log and trace lines on a debuggable build only
  REB-200                    every log and trace line of the freezer that names a process: on a debuggable build only

A file that the tree does not hold is skipped and named. The types of users are read in every file under the server, so
a sparse checkout is refused: there this missed three sites (2026-12-30). Extract one with `git archive`.

Usage: switch_traces.py <frameworks/base with the patches> [REB-nnn]
With a finding, only its traces count: a fix is one commit, and the others are open before theirs.
"""
import re
import sys
from pathlib import Path

from credential_log_lines import CALL, blank, blocks

SERVER = "services/core/java/com/android/server/"
LOCK = SERVER + "locksettings/"
UI = "packages/SystemUI/src/com/android/systemui/"
ENTRY = UI + "deviceentry/domain/interactor/"
GATE = re.compile(r"\bif \(.*(?:IS_DEBUGGABLE|isDebuggable)")
# What names a process in a statement without its strings, and the branches that a user build never takes.
PROCESS = re.compile(r"\b(?:pid|pids|getPid|name|processName|toPid|debugPid|current|app|proc|uid|r)\b")
NEVER_ON_USER = re.compile(r"\bif \(.*(?:IS_DEBUGGABLE|DEBUG_(?:FREEZER|COMPACTION|WRITEBACK)\b)")

# The methods whose log lines tell of the switch or of what came with it; None is the whole file.
METHODS = {
    ENTRY + "DeviceUnlockedInteractor.kt": ["handleUnlockEvents"],
    ENTRY + "BiometricSecondFactorInteractor.kt": ["onBiometricSecondFactorRequired", "onFingerprintsCleared", "drop"],
    SERVER + "am/RealUserQuiescer.java": None,
}
# Lines of files that also work without a decoy, by a part of their text.
NAMED = {SERVER + "am/UserController.java": "Silent switch to User"}
# The quiescer freezes all processes of the owner at once, so each line of a freeze or a thaw tells (REB-175).
FREEZER = SERVER + "am/CachedAppOptimizer.java"
FREEZES = [r"EventLogTags\.AM_FREEZE\b", r"EventLogTags\.AM_UNFREEZE\b", r'"freezing "', r'"sync unfroze "',
           r'"quick sync unfreeze "']
# file -> (what may not stand there, why)
TEXTS = {
    ENTRY + "DeviceEntryInteractor.kt": [
        (r"deviceUnlockSource\}", "a reason names the unlock source"),
        (r'"unlocked on shade from fingerprint"', "a reason names a fingerprint for a switch"),
        (r'"authorized switch"\)', "a logged reason names the switch")],
}
# What names the type of a user that exists, and where a type leaves the system.
TYPE = re.compile(r"\.userType\b|\+\s*userType\b|\(userType,\s*$|userDetails\.getName\(\)|writeString8\(userType\b")
SINK = re.compile(r"print|Slogf?\.|\bLog\.|\.write\w*\(|LauncherUserInfo|\bline\s*=|\breturn \"")
# Part of a statement -> why it names no decoy.
ALLOWED = {
    "Persisting emulated system user data": "the system user",
    "Upgrading user ": "profiles only",
    "Cannot reuse pre-created user": "the requested type; pre-created users are switched off upstream",
    "Reusing pre-created user": "the requested type, as above",
    "getPreCreatedUser():": "the requested type",
    "found pre-created user of type": "the requested type",
    "more than one user type was specified": "the types that the caller typed",
    "Maximum supported users of type ": "the type that the caller typed",
    "Remaining creatable users of type ": "the type that the caller typed",
}
THREAD = re.compile(r"new (?:Handler)?Thread\(|\bwithin\(")
TELLING_NAME = re.compile(r'"(\w*(?:Decoy|Switch|Return)\w*)"')


def closed(code, at):
    """The end of the parenthesis that opens at or after this place."""
    depth = 0
    for i in range(code.find("(", at), len(code)):
        depth += {"(": 1, ")": -1}.get(code[i], 0)
        if depth == 0:
            return i + 1
    return len(code)


def main(root, only=None):
    found = []  # (finding, line)
    missing = []

    def read(name):
        path = root / name
        if not path.is_file():
            missing.append(name)
            return None
        text = path.read_text()
        return text, blank(text)

    def tell(finding, name, text, at, what):
        found.append((finding, f"{name.split('/')[-1]}:{text.count(chr(10), 0, at) + 1}: {what}"))

    def gated(code, at):
        return any(GATE.search(b) for b in blocks(code, at))

    def shown(name, code, at):
        """The finding of a type that leaves unveiled: the user dump and list (REB-168), or the rest (REB-169)."""
        dump = name.endswith("/UserManagerServiceShellCommand.java") or any(
            re.search(r"\bdumpUserLU\s*\([^;]*$", b) for b in blocks(code, at))
        return "REB-168" if dump else "REB-169"

    if not (root / SERVER / "pm/PackageManagerShellCommand.java").is_file():
        sys.exit("not a whole tree (no pm/PackageManagerShellCommand.java): run on a `git archive` of it")

    for name, methods in METHODS.items():
        if not (file := read(name)):
            continue
        text, code = file
        for call in CALL.finditer(code):
            inside = methods is None or any(
                re.search(rf"\b(?:{'|'.join(methods)})\s*\([^;]*$", b) for b in blocks(code, call.start()))
            if inside and not gated(code, call.start()):
                tell("REB-163" if methods else "REB-173", name, text, call.start(),
                     "a line of a user build: " + text[call.start():].split("\n")[0].strip())

    for name, part in NAMED.items():
        if not (file := read(name)):
            continue
        text, code = file
        for call in CALL.finditer(code):
            if part in text[call.start():closed(code, call.start())] and not gated(code, call.start()):
                tell("REB-164", name, text, call.start(), f"a line of a user build: ... {part} ...")

    if file := read(FREEZER):
        text, code = file
        for pattern in FREEZES:
            if not (lines := list(re.finditer(pattern, text))):
                sys.exit(f"{FREEZER}: no {pattern}: correct the list")
            for line in lines:
                if not gated(code, line.start()):
                    tell("REB-175", FREEZER, text, line.start(), "a line of a user build tells of a freeze")

    if file := read(FREEZER):
        text, code = file
        for pattern in [r'"Kill app due to repeated', r'"Reschedule freeze ']:
            if not (lines := list(re.finditer(pattern, text))):
                sys.exit(f"{FREEZER}: no {pattern}: correct the list")
            for line in lines:
                if not gated(code, line.start()):
                    tell("REB-188", FREEZER, text, line.start(), "a line of a user build tells of a held up freeze")

    if file := read(FREEZER):
        text, code = file
        traces = list(re.finditer(r"\bPerfettoTrace\.instant\s*\(FREEZER_CATEGORY\b", code))
        if not traces:
            sys.exit(f"{FREEZER}: no perfetto trace of the freezer: correct the check")
        for call in traces:
            if not any(NEVER_ON_USER.search(b) for b in blocks(code, call.start())):
                tell("REB-200", FREEZER, text, call.start(), "a user build traces a freeze or a thaw with its uid")
        calls = [*CALL.finditer(code), *re.finditer(r"\bTrace\.instantForTrack\s*\(", code)]
        for call in calls:
            end = closed(code, call.start())
            # The lines of compaction and of the zram writeback tell of no freeze.
            if re.search(r"compact|pidfd|writeback", text[call.start():end], re.I) or not PROCESS.search(code[call.start():end]):
                continue
            if not any(NEVER_ON_USER.search(b) for b in blocks(code, call.start())):
                tell("REB-200", FREEZER, text, call.start(), "a line of a user build names a process of the freezer")

    name = SERVER + "am/ActivityManagerService.java"
    if file := read(name):
        text, code = file
        if (at := code.find("Flags.traceUpdateAppFreezeStateLsp()")) < 0:
            sys.exit(f"{name}: no trace of a change of the freezer: correct the check")
        if not GATE.search(code[code.rfind("\n", 0, at) + 1:at]):
            tell("REB-200", name, text, at, "a user build traces the freeze of a process")

    name = SERVER + "am/UserController.java"
    if file := read(name):
        text, code = file
        for call in CALL.finditer(code):
            silent = any(re.search(r"\bswitchToUserSilently\s*\([^;]*$", b) for b in blocks(code, call.start()))
            # The switch event is the one that switchUser writes for every switch.
            event = text.startswith("EventLog.", call.start())
            if silent and not event and not gated(code, call.start()):
                tell("REB-187", name, text, call.start(),
                     "a line of a user build: " + text[call.start():].split("\n")[0].strip())

    name = UI + "scene/domain/interactor/SceneInteractorImpl.kt"
    if file := read(name):
        text, code = file
        hide = code.find("fun instantlyHideOverlay(")
        check = code.find("validateOverlayChange(", hide)
        if hide < 0 or check < 0:
            sys.exit(f"{name}: no quiet hide of an overlay: correct the check")
        if not re.search(r"if \(quiet\b", code[hide:check]):
            tell("REB-186", name, text, check, "a quiet hide is still rejected with its reason in a log")

    for name, rules in TEXTS.items():
        if not (file := read(name)):
            continue
        text, code = file
        for pattern, why in rules:
            for match in re.finditer(pattern, text):
                tell("REB-170", name, text, match.start(), why)
        for call in re.finditer(r"deviceEntryLogger\.\w+\(", code):
            if "$state" in text[call.start():closed(code, call.start())] and not gated(code, call.start()):
                tell("REB-170", name, text, call.start(), "the state, with the unlock source, in a line of a user build")

    types = sorted((root / SERVER).rglob("*.java")) + [root / "core/java/android/content/pm/UserInfo.java"]
    for path in types:
        name = str(path.relative_to(root))
        if not (file := read(name)):
            continue
        text, code = file
        start = 0
        for end in re.finditer(r"[;{}]", code):
            statement = re.sub(r"getUserTypeForStatsd\([^()]*\)", "", text[start:end.start()])
            plain = re.sub(r"//[^\n]*|/\*.*?\*/", "", statement, flags=re.S)
            if TYPE.search(plain) and SINK.search(plain) and "DecoyTypeVeil" not in plain \
                    and not any(part in plain for part in ALLOWED):
                at = start + len(text[start:end.start()].rstrip())
                tell(shown(name, code, at - 1), name, text, at, "a user's type leaves unveiled")
            start = end.end()
    for name, anchor in [(SERVER + "pm/UserManagerService.java", '"Creating user %d of type'),
                         (SERVER + "pm/UserJourneyLogger.java", "switch (")]:
        if not (file := read(name)):
            continue
        text, _ = file
        at = text.find(anchor, text.find("int getUserTypeForStatsd(") if anchor == "switch (" else 0)
        if at < 0:
            sys.exit(f"{name}: no '{anchor}': correct the list")
        if "DecoyTypeVeil" not in text[at:text.find("\n", text.find("\n", at) + 1)]:
            tell("REB-169", name, text, at, "a user's type leaves unveiled")

    for name in [LOCK + "DecoyLauncherLook.java", LOCK + "DecoyProfileHelper.java", LOCK + "ReturnToRealUserHelper.java",
                 UI + "keyguard/AuthorizedSwitchStage.java"]:
        if not (file := read(name)):
            continue
        text, code = file
        for thread in THREAD.finditer(code):
            made = text[thread.start():closed(code, thread.start())]
            if telling := TELLING_NAME.search(made):
                tell("REB-171", name, text, thread.start(), f"a thread is named {telling[1]}")
            if name.startswith(LOCK + "DecoyL") or name.startswith(LOCK + "DecoyP"):
                if made.startswith("new Thread(") and "allowBlockingForCurrentThread" not in made:
                    tell("REB-171", name, text, thread.start(), "a blocking call of this thread is reported with its stack")

    stage = read(UI + "keyguard/AuthorizedSwitchStage.java")
    rules = read(SERVER + "wm/AuthorizedSwitchRules.java")
    if stage and rules:
        title = re.search(r'lp\.setTitle\("(\w+)"\)', stage[0])
        matched = re.search(r'STAGE_TITLE = "(\w+)"', rules[0])
        if not title or not matched:
            sys.exit("no title of the stage: correct the check")
        if title[1] != matched[1]:
            tell("REB-172", UI + "keyguard/AuthorizedSwitchStage.java", stage[0], title.start(),
                 "the window manager looks for another title")
        if "Switch" in title[1]:
            tell("REB-172", UI + "keyguard/AuthorizedSwitchStage.java", stage[0], title.start(),
                 f"the window is named {title[1]}")

    name = SERVER + "pm/UserManagerService.java"
    if file := read(name):
        text, _ = file
        shown_as = re.search(r"shownProperties =[^;]*;", text)
        creation = text.find("UserInfo createUserInternalUncheckedNoTracing(")
        cleared = text.find("clearCallingIdentity()", creation)
        if not shown_as or creation < 0 or cleared < 0:
            sys.exit(f"{name}: no shownProperties or no creation: correct the check")
        if "getDefaultUserPropertiesReference" in shown_as[0] and "new UserProperties(" not in shown_as[0]:
            tell("REB-178", name, text, shown_as.start(), "the dump prints the defaults of a type as a user's own")
        locked = text.find("synchronized (mPackagesLock)", cleared)
        restored = text.find("Binder.restoreCallingIdentity(ident);", locked)
        asked = text.find("canAddMoreUsersOfType(userTypeDetails)", locked)
        if locked < 0 or not locked < restored < asked < text.find("getNextAvailableId()", locked):
            tell("REB-179", name, text, creation, "a creation by the shell is checked without its identity only")

    name = LOCK + "LockSettingsShellCommand.java"
    if file := read(name):
        text, code = file
        at = text.find('cmd.equals("check-credential-routing-status")')
        if at >= 0 and "IS_DEBUGGABLE" not in text[text.rfind("\n", 0, at):at]:
            tell("REB-174", name, text, at, "a user build names a recorded routing failure")

    counted = [(finding, line) for finding, line in found if only in (None, finding)]
    for finding, line in counted:
        print(f"{finding} {line}")
    for name in missing:
        print(f"skipped, not in this tree: {name}")
    print(f"{len(counted)} tell of a switch or of the decoy")
    return 1 if counted else 0


if __name__ == "__main__":
    if len(sys.argv) not in (2, 3):
        sys.exit(__doc__)
    sys.exit(main(Path(sys.argv[1]), *sys.argv[2:]))
