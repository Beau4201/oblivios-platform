# SPDX-License-Identifier: Apache-2.0
"""What the structure checks of the data provider hooks share (ADR-470): read method bodies, run mutants."""
import pathlib
import sys


def method(text, head):
    """The body of the method whose declaration starts with head: up to the next line that closes at its indent."""
    start = text.find(head)
    if start < 0:
        return ""
    end = text.find("\n    }\n", start)
    return text[start:end] if end >= 0 else ""


def before(body, first, then):
    """Both occur in the body, and first comes before then."""
    a, b = body.find(first), body.find(then)
    return a >= 0 and b >= 0 and a < b


def run(name, usage, check, paths, mutants):
    """check(files) returns the failures; mutants are (path, old, new) that each must make it fail."""
    if len(sys.argv) < 2:
        sys.exit(usage)
    root = pathlib.Path(sys.argv[1])
    files = {p: (root / p).read_text(encoding="utf-8") if (root / p).exists() else "" for p in paths}
    problems = check(files)
    for problem in problems:
        print("FAIL: " + problem)
    if problems:
        sys.exit(f"{name}: {len(problems)} failed")
    print(f"{name}: OK")
    if "--mutate" not in sys.argv:
        return
    survived = 0
    for n, (path, old, new) in enumerate(mutants):
        if old not in files[path]:
            sys.exit(f"mutant {n}: no match for {old!r}")
        if not check(dict(files, **{path: files[path].replace(old, new, 1)})):
            survived += 1
            print(f"mutant {n} survived: {old!r}")
    print(f"mutants: {len(mutants) - survived}/{len(mutants)} killed")
    sys.exit(1 if survived else 0)
