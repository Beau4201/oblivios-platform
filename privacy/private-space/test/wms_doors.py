#!/usr/bin/env python3
"""The entries of WindowManagerService against the decisions in wms-doors.tsv (ADR-524, list test).

An entry is a public override of the Binder interface or of WindowManagerInternal. It is closed by a permission check
that the source shows, or by a line in wms-doors.tsv: name, decision, the text that the body must hold (or -), why.
Decisions: gate (the body leaves out or refuses what a caller may not see), nodata (nothing of a user is given out or
changed), caller (system_server only, the caller applies the gate), open (a known gap, with its finding).

    wms_doors.py <frameworks/base> [<source file in it> <table beside this script> [<pattern of what gives data out>]]

The second form holds another class against its own table; "\n" in a needle is a line break, so that an order can be held,
and " ++ " joins two needles that must both be there.
With the pattern every method that matches it is an entry too, whether it has a hook of ours or not.
"""
import os
import re
import sys

SOURCE = "services/core/java/com/android/server/wm/WindowManagerService.java"
PERMISSION = re.compile(r"(check|enforce)CallingPermission\(|@EnforcePermission|enforceTaskPermission\(|"
                        r"_enforcePermission\(|checkCallingOrSelfPermission\(|enforceRecentsPermission|"
                        r"enforceCallingOrSelfPermission\(")
DECISIONS = ("gate", "nodata", "caller", "open")


METHOD = re.compile(r"(?:(?:public|protected|private|static|final|synchronized|@[\w.]+(?:\([^()]*\))?)\s+)*(?:<[^>]+>\s+)?"
                    r"[\w\[\]<>,.?]+(?:<[^()]*>)?\s+([A-Za-z_]\w*)\(")


def entries(text, giver="ObliviOS"):
    """{name: body} of the public overrides at class level and in LocalService, and of every method there that holds a
    hook of ObliviOS or matches giver; overloads are joined."""
    lines = text.split("\n")
    out, local, i = {}, False, 0
    while i < len(lines):
        line = lines[i]
        if re.match(r"    (private |public )?(final )?class LocalService(Impl)?\b", line):
            local = True
        elif local and line == "    }":
            local = False
        pad = "        " if local else "    "
        head = line[len(pad):] if line.startswith(pad) else " "
        found = None if head[:1] in (" ", "@", "/", "*") else METHOD.match(head)
        if not found or re.match(r"(?:\w+\s+)*(class|interface|new|return)\b", head):
            i += 1
            continue
        start, end = i, i
        while not re.search(r"[{;]\s*$|\}\s*$", lines[end]):
            end += 1
        if lines[end].rstrip().endswith("{"):
            while lines[end] != pad + "}":
                end += 1
        above = start - 1
        while lines[above].startswith((pad + "@", pad + "/", pad + " ")) and lines[above].strip() not in ("}", ""):
            above -= 1
        body = "\n".join(lines[above + 1:end + 1])
        public = head.startswith(("public ", "protected "))
        if (public and "@Override" in "\n".join(lines[above + 1:start])) or "ObliviOS" in body \
                or re.search(giver, body):
            key = ("local." if local else "") + found.group(1)
            out[key] = out.get(key, "") + body + "\n"
        i = end + 1
    return out


def check(text, decisions, giver="ObliviOS"):
    """The problems: an entry without permission or decision, a decision without entry, a lost gate."""
    found, problems = entries(text, giver), []
    for name, body in sorted(found.items()):
        if name not in decisions and (not PERMISSION.search(body) or "ObliviOS" in body):
            problems.append(f"undecided: {name}")
    for name, (decision, needle, why) in sorted(decisions.items()):
        if name not in found:
            problems.append(f"no such entry: {name}")
        elif decision not in DECISIONS or not why or (decision == "gate" and needle == "-"):
            problems.append(f"bad line: {name}")
        elif needle != "-":
            problems += [f"gate gone: {name}: {n}" for n in needle.split(" ++ ") if n not in found[name]]
    return found, problems


def self_test():
    """A new door and a lost gate are seen."""
    source = ("class W {\n    @Override\n    public void open(int userId) {\n        give(userId);\n    }\n"
              "    void hook() {\n        // ObliviOS\n    }\n}\n")
    assert check(source, {})[1] == ["undecided: hook", "undecided: open"]
    assert check(source, {"open": ["gate", "isHidden(", "why"], "hook": ["nodata", "-", "why"]})[1] == [
        "gate gone: open: isHidden("]
    writer = "class W {\n    private void write() {\n        Log.write();\n    }\n}\n"
    assert check(writer, {})[1] == []
    assert check(writer, {}, r"Log\.write\(")[1] == ["undecided: write"]


def main(tree, source=SOURCE, table="wms-doors.tsv", giver="ObliviOS"):
    here = os.path.dirname(os.path.abspath(__file__))
    with open(os.path.join(here, table), encoding="utf-8") as f:
        rows = [l.rstrip("\n").split("\t") for l in f if l.strip() and l[0] != "#"]
    decisions = {name: row[1:] for row in rows for name in row[0].split(",")}
    self_test()
    decisions = {n: [c[0], c[1].replace("\\n", "\n"), c[2]] if len(c) == 3 else c for n, c in decisions.items()}
    with open(os.path.join(tree, source), encoding="utf-8") as f:
        found, problems = check(f.read(), decisions, giver)
    if "--show" in sys.argv:  # the lines that decide an undecided entry
        key = re.compile(r"Calling|allingUid|[uU]serId|UserHandle|OfUsers|Snapshot|[cC]apture|ownerUid|Title|Binder\.|"
                         r"[Pp]ermission|isOwner|mOwnerUid|return [^;n]")
        for name, body in sorted(found.items()):
            if f"undecided: {name}" in problems:
                hits = [l.strip() for l in body.split("\n")[1:] if key.search(l) and not l.lstrip().startswith(("//", "*", "@", "public"))]
                print(f"## {name}: " + " ¦ ".join(h[:70] for h in hits[:3]))
        return 0
    print("\n".join(problems))
    print(f"wms_doors: {len(found)} entries, {len(decisions)} decided by hand, {len(problems)} problems")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(*[a for a in sys.argv[1:] if a != "--show"]))
