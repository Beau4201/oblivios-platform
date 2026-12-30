#!/usr/bin/env python3
"""Every place of the package and user managers that writes something that is kept, against statistics-doors.tsv
(REB-206, REB-207; ADR-524, list test). The source is searched, so a new writer in any file, also a new one, is
undecided and fails, and so does one more write in a method that is already decided.

A line of the table: file:method, number of writes, decision, needles (or -), why. Decisions:
  gate       each needle (joined by " ++ ") stands in the method before its first write; "@name " before a needle names
             the method of the same file that holds it, because it is the only one that calls the writer
  nodata     what is written tells of no user, uid or package that a Private Space can hold
  logclear   event log only: the lines of a space are cleared by uid when it stops or goes (ADR-542)
  open       a known gap, named in SOURCE.md

    statistics_doors.py <frameworks/base with the patches> [--show]
"""
import pathlib
import re
import sys

BASE = "services/core/java/com/android/server/"
SEARCHED = ("pm", "apphibernation")
PULLS = BASE + "stats/pull/StatsPullAtomService.java"
SINK = re.compile(
    r"\b(?:\w*StatsLog\.(?:write|build)\w*|StatsEvent\.newBuilder|SecurityLog\.write\w*|EventLog\.write\w*"
    r"|EventLogTags\.write\w*|\w*[mM]etricsLogger\.\w+|MetricsLogger\.\w+|DevicePolicyEventLogger\s*\.\s*createEvent"
    r"|\w*[dD]rop[bB]ox\w*\.add\w+|\w+\.addErrorToDropBox|getSettingsProblemFile)\s*\(")
STATIC = re.compile(r"^import static [\w.]*(?:StatsLog|SecurityLog|EventLog|EventLogTags)\.(?:write|build|\*)", re.M)
METHOD = re.compile(r"^\s{4,12}(?!return\b|new\b|throw\b|else\b)(?:(?:[\w<>\[\],.?@]+\s+)+|(?=[A-Z]))(\w+)\s*\([^;]*$")
WORDS = ("if", "for", "while", "switch", "catch", "synchronized", "super", "this", "try")
DECISIONS = ("gate", "nodata", "logclear", "open")
USERS = re.compile(r"\.get(?:Alive)?User(?:s|Ids|Infos)\(")


def strip(text):
    """The code with its comments and the contents of its strings blanked, line for line."""
    return re.sub(r"/\*.*?\*/|//[^\n]*|\"(?:\\.|[^\"\\\n])*\"|'(?:\\.|[^'\\\n])'",
                  lambda m: re.sub(r"[^\n]", " ", m.group()), text, flags=re.S)


def methods(lines):
    """[(name, first line, line after the last)] of every method with a body."""
    out = []
    for first, line in enumerate(lines):
        head = METHOD.match(line)
        if not head or head.group(1) in WORDS:
            continue
        depth, end, opened = 0, first, False
        while end < len(lines) and not (opened and depth <= 0) and (opened or ";" not in lines[end]):
            depth += lines[end].count("{") - lines[end].count("}")
            opened = opened or "{" in lines[end]
            end += 1
        if opened:
            out.append((head.group(1), first, end))
    return out


def method_at(found, n):
    """(name, first line) of the innermost method that holds line n."""
    return max(((first, name) for name, first, end in found if first <= n < end), default=(0, "?"))[::-1]


def writers(text):
    """{method: [code from its header to each of its writes]}"""
    code = strip(text)
    all_methods, found = methods(code.split("\n")), {}
    for sink in SINK.finditer(code):
        if re.search(r"\bstatic [\w.<>]+\s+$", code[:sink.start()][-80:]):
            continue  # the declaration of getSettingsProblemFile
        n = code.count("\n", 0, sink.start())
        name, first = method_at(all_methods, n)
        found.setdefault(name, []).append("\n".join(text.split("\n")[first:n]))
    return found


def body_of(text, name):
    """The bodies of the methods of this name, joined."""
    lines = text.split("\n")
    return "\n".join("\n".join(lines[first:end]) for found, first, end in methods(strip(text).split("\n"))
                     if found == name)


def squeeze(text):
    return re.sub(r"\s+", " ", text)


def check(files, rows):
    """The problems of {path below server/: text} against {file:method: [count, decision, needles, why]}."""
    problems, seen, total = [], set(), 0
    for path, text in sorted(files.items()):
        if STATIC.search(text):
            problems.append(f"undecided: {path}: a writer is imported by its own name, which this list cannot see")
        for method, writes in sorted(writers(text).items()):
            key, total = f"{path}:{method}", total + len(writes)
            seen.add(key)
            if key not in rows:
                problems.append(f"undecided: {key} writes {len(writes)} time(s) something that is kept")
                continue
            count, decision, needles, why = rows[key]
            if decision not in DECISIONS or not why or (decision == "gate") == (needles == "-"):
                problems.append(f"bad line: {key}")
            elif int(count) != len(writes):
                problems.append(f"undecided: {key} writes {len(writes)} time(s), {count} decided")
            elif decision == "gate":
                for needle in needles.split(" ++ "):
                    holder = re.match(r"@(\w+) (.*)", needle)
                    where = body_of(text, holder.group(1)) if holder else writes[0]
                    if squeeze(holder.group(2) if holder else needle) not in squeeze(where):
                        problems.append(f"gate gone: {key}: {needle}")
    return problems + [f"no such writer: {key}" for key in sorted(set(rows) - seen)], total


def shape(users, pulls):
    """What the gates rest on: one place registers users, and the pulled statistics take their users from one method."""
    problems = []
    if strip(users).count("mUsers.put(") != 1:
        problems.append("a user is registered in more than one place")
    if "PrivateSpaceStats.onUserRegistered(" not in body_of(users, "addUserDataLU"):
        problems.append("addUserDataLU does not tell PrivateSpaceStats of a user")
    lines = strip(pulls).split("\n")
    all_methods = methods(lines)
    for n, line in enumerate(lines):
        name = method_at(all_methods, n)[0]
        if USERS.search(line) and name != "usersForStats":
            problems.append(f"StatsPullAtomService.{name} asks for the users itself, Private Spaces too")
    return problems


def self_test():
    """A new writer, one more write, a gate that is gone or comes after the write, a second registration are seen."""
    source = ("class A {\n    void one(int uid) {\n        if (hidden(uid)) {\n            return;\n        }\n"
              "        post(() -> {\n            FrameworkStatsLog.write(1, uid);\n        });\n    }\n}\n")
    row = {"A.java:one": ["1", "gate", "hidden(uid)", "why"]}
    assert check({"A.java": source}, row) == ([], 1)
    assert check({"A.java": source}, {})[0] == ["undecided: A.java:one writes 1 time(s) something that is kept"]
    twice = source.replace("uid);\n        });", "uid);\n        });\n        SecurityLog.writeEvent(2, uid);")
    assert check({"A.java": twice}, row)[0] == ["undecided: A.java:one writes 2 time(s), 1 decided"]
    late = "class A {\n    void one(int uid) {\n        EventLog.writeEvent(1, uid);\n        hidden(uid);\n    }\n}\n"
    assert check({"A.java": late}, row)[0] == ["gate gone: A.java:one: hidden(uid)"]
    assert check({"A.java": source.replace("hidden(uid)", "false")}, row)[0] == ["gate gone: A.java:one: hidden(uid)"]
    users = "class U {\n    void addUserDataLU(D d) {\n        mUsers.put(1, d);\n%s    }\n}\n"
    told = users % "        PrivateSpaceStats.onUserRegistered(d.p());\n"
    assert shape(told, "") == [] and len(shape(users % "", "")) == 1
    assert len(shape(told, "class P {\n    int pull() {\n        for (U u : um.getUsers()) {\n        }\n    }\n}\n")) == 1


def main(tree, *options):
    self_test()
    table = pathlib.Path(__file__).with_name("statistics-doors.tsv").read_text(encoding="utf-8")
    rows = {r[0]: r[1:] for r in (l.split("\t") for l in table.splitlines() if l and l[0] != "#")}
    base = pathlib.Path(tree) / BASE
    files = {str(p.relative_to(base)): p.read_text(encoding="utf-8")
             for part in SEARCHED for p in (base / part).rglob("*.java")}
    if "--show" in options:
        for path, text in sorted(files.items()):
            for method, writes in sorted(writers(text).items()):
                print(f"{path}:{method}\t{len(writes)}")
        return 0
    problems, total = check(files, rows)
    problems += shape(files["pm/UserManagerService.java"], (pathlib.Path(tree) / PULLS).read_text(encoding="utf-8"))
    for problem in problems:
        print("PROBLEM:", problem)
    print(f"statistics_doors: {total} writes in {len(files)} files, {len(problems)} problems")
    return 1 if problems or total < 60 else 0


if __name__ == "__main__":
    sys.exit(main(*sys.argv[1:]))
