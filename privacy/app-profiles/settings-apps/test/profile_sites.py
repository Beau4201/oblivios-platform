#!/usr/bin/env python3
"""Every place in Settings and SettingsLib that asks for profiles or for all users has a decision in profile-sites.tsv
(ADR-534, ADR-524: a list test). A new place, one place more in a file, or one that is gone fails until the list is right.

Usage: profile_sites.py <tree> <Settings with the patches> <frameworks/base with the patches> [--print]
The two repositories hold only the files that we changed or read; every other file comes from the tree.
--print writes the places as they are now, without a decision, for a new list."""
import collections
import pathlib
import re
import sys

HERE = pathlib.Path(__file__).resolve().parent
LIST = HERE / "profile-sites.tsv"
SETTINGS, BASE = pathlib.Path("packages/apps/Settings"), pathlib.Path("frameworks/base")
ROOTS = [SETTINGS / "src", BASE / "packages/SettingsLib"]

#: The decisions. A reason is needed for each.
DECISIONS = {"rule", "own", "work", "write", "device", "unreachable", "helper"}

#: What gives more than one user. getProfiles without an argument is about Bluetooth.
CALLS = re.compile(
    r"\b(?:(getProfiles)\s*\(\s*(?!\))"
    r"|(getUserProfiles|getEnabledProfiles|getAllProfiles|getProfilesIncludingCommunal|getProfileIds|getProfileIdsWithDisabled"
    r"|getEnabledProfileIds|getAliveUsers|getUsers|getUserCount|getUsersForUiDisplay|getUserHandles|getSerialNumbersOfUsers"
    r"|getShownUsers|getShownProfiles"
    r"|getPackagesForOps|getUidsWithPolicy|getRunningServices|getRunningAppProcesses"
    r"|getHistoricalNotificationsWithAttribution|getActiveNotificationsWithAttribution|querySummary)\s*\("
    r"|\.(userProfiles|enabledProfiles|allProfiles|aliveUsers|users)\b(?!\.[A-Z]))")
#: Comments, texts and the names of packages, so that a name in them is no place.
NOISE = re.compile(r'//[^\n]*|/\*.*?\*/|"(?:\\.|[^"\\\n])*"|^(?:import|package) [^\n]*', re.S | re.M)


def files(tree, over):
    """Each source once: the copy with our patches where there is one."""
    for root in ROOTS:
        part = SETTINGS if root.is_relative_to(SETTINGS) else BASE
        names = {f.relative_to(top) for top in (tree / part, over[part]) for f in (top / root.relative_to(part)).rglob("*")
                 if f.suffix in (".java", ".kt") and not {"tests", "test", "testutils"} & set(f.relative_to(top).parts)}
        for name in sorted(names):
            ours = over[part] / name
            yield part / name, ours if ours.is_file() else tree / part / name


def short(name):
    return (str(name).replace("packages/apps/Settings/src/com/android/settings/", "Settings:")
            .replace("frameworks/base/packages/SettingsLib/", "SettingsLib:").replace("src/com/android/settingslib/", ""))


def sites(tree, over):
    """The calls of each file that has one, as text: each name, and how often where that is more than once."""
    found = {}
    for name, file in files(tree, over):
        text = NOISE.sub(lambda m: '""' if m[0][0] == '"' else " ", file.read_text())
        if calls := collections.Counter(next(filter(None, m.groups())) for m in CALLS.finditer(text)):
            found[short(name)] = " ".join(call if n == 1 else f"{call}*{n}" for call, n in sorted(calls.items()))
    return found


def main():
    tree, settings, base = (pathlib.Path(a).resolve() for a in sys.argv[1:4])
    found = sites(tree, {SETTINGS: settings, BASE: base})
    if "--print" in sys.argv:
        print(*("\t".join(site) for site in found.items()), sep="\n")
        return 0
    decided, faults, reason = {}, [], None
    for number, line in enumerate(LIST.read_text().splitlines(), 1):
        if not line or line.startswith("#"):
            continue
        name, _, calls = line.strip().partition("\t")
        if not line.startswith(" "):
            reason = name in DECISIONS and calls.strip()
        if line.startswith(" ") and name in decided:
            faults.append(f"line {number} decides {name} again")
        elif not reason or not calls:
            faults.append(f"line {number} has no decision, no reason or no calls: {line.strip()}")
        elif line.startswith(" "):
            decided[name] = calls
    for name in sorted(found.keys() | decided.keys()):
        if found.get(name) != decided.get(name):
            faults.append(f"{name}: asks for {found.get(name, 'nothing')}, decided for {decided.get(name, 'nothing')}")
    print(*faults, sep="\n", end="\n" if faults else "")
    print(f"profile-sites: {len(found)} files, {len(faults)} faults")
    return 1 if faults or not found else 0


if __name__ == "__main__":
    sys.exit(main())
