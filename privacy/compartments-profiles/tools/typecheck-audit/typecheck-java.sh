#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
# Type-check of the changed Java files of one disposable repository of the audit worktree on the build server.
# Reads the base (HEAD~1) and head files, compiles both with the classpath of the module's own javac step (ninja -t commands)
# and the module's old jar, and reports only the errors that head adds. A probe (an unknown symbol planted in every changed
# file) must add errors in every file. FILTER=<regex> limits the files. Needs `ssh oblivios-build`; touches only a scratch dir.
# Type-check of the changed Java files of one disposable repo against the classpath of the module's own javac step.
# usage: tc-java.sh <disposable repo dir> <jar of the module, relative to out-lynx/soong/.intermediates> [ssh host]
# base = HEAD~1 files, head = HEAD files; only errors that head adds count. A probe (an unknown symbol planted in every
# changed file) must add errors in every file, or the check proves nothing.
set -u
R=${1:?repo}; JARREL=${2:?jar}; H=${3:-oblivios-build}
B=${TC_BASE:-HEAD~1}  # TC_BASE: the base when the change is more than the last commit
FILES=$(git -C "$R" diff --name-only "$B" HEAD | grep -E '\.java$' | grep -E "${FILTER:-.}")
[ -n "$FILES" ] || { echo "typecheck: FAILED (no java files)"; exit 1; }
# TC_CONTEXT="<path> ...": unchanged files, present at both commits, compiled in both runs because the module's old jar
# predates an earlier commit that changed them.
FILES="$FILES ${TC_CONTEXT:-}"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
for set in base head; do
  ref=HEAD; [ $set = base ] && ref=$B
  for f in $FILES; do
    mkdir -p "$T/$set/$(dirname "$f")"
    git -C "$R" show "$ref:$f" > "$T/$set/$f" 2>/dev/null || rm -f "$T/$set/$f"
  done
done
W=$(ssh "$H" 'mktemp -d /srv/oblivios/scratch/audit-tcj.XXXXXX') || { echo "typecheck: FAILED (ssh)"; exit 1; }
tar -C "$T" -cf - base head | ssh "$H" "tar -C $W -xf -"
ssh "$H" "bash -s $W $JARREL" <<'REMOTE'
W=$1; JARREL=$2
cd /srv/oblivios/platform-primary || exit 1
I=out-lynx/soong/.intermediates; JAR=$I/$JARREL
J=prebuilts/jdk/jdk21/linux-x86/bin/javac
N=prebuilts/build-tools/linux-x86/bin/ninja
$N -f out-lynx/combined-lynx.ninja -t commands "$JAR" 2>/dev/null | grep -E 'jdk21/linux-x86/bin/javac' | tail -1 > $W/cmd.txt
CP=$(python3 -c 'import re,sys; l=open(sys.argv[1]).read(); m=re.search(r"-classpath (\S+)", l); print(m.group(1) if m else "")' $W/cmd.txt)
SYS=$(python3 -c 'import re,sys; l=open(sys.argv[1]).read(); m=re.search(r"--system (\S+)", l); print(m.group(1) if m else "")' $W/cmd.txt)
[ -n "$CP" ] || { echo "no classpath from the javac step of $JARREL"; echo "typecheck: FAILED (setup)"; exit 2; }
echo "classpath entries: $(echo $CP | tr ':' '\n' | wc -l), own jar present: $([ -f $JAR ] && echo yes || echo NO), --system: ${SYS:-none}"
SYSOPT=""; [ -n "$SYS" ] && SYSOPT="--system $SYS"
comp() { # <dir> <outname>
  local D=$1
  find $D -name '*.java' > $D/files.txt
  [ -s $D/files.txt ] || return 0
  mkdir -p $D/out
  # sources first: the changed files shadow the classes of the old module jar on the class path
  $J -proc:none -nowarn -encoding UTF-8 -source 21 -target 21 -Xmaxerrs 3000 -XDshould-stop.ifError=FLOW $SYSOPT \
     -classpath "$CP:$JAR" -d $D/out @$D/files.txt > $D/javac.log 2>&1
  grep -E '(^|: )error:' $D/javac.log | sed -E "s#^[^ ]*/(base|head|probe)/#/#; s/(:[0-9]+)+: error:/: error:/" | sort > $D/errors.txt
  [ -f $D/errors.txt ] || : > $D/errors.txt
}
comp $W/base; comp $W/head
# probe: an unknown symbol after the package line of every changed file
cp -r $W/head $W/probe; rm -rf $W/probe/out $W/probe/javac.log $W/probe/errors.txt
for f in $(find $W/probe -name '*.java'); do sed -i '0,/^package .*;/s//&\nclass AuditProbe { int p = audit_no_such_symbol; }/' $f; done
comp $W/probe
nb=$(wc -l < $W/base/errors.txt); nh=$(wc -l < $W/head/errors.txt)
echo "files: $(find $W/head -name '*.java' | wc -l); errors in base: $nb, in head: $nh"
echo "baseline errors (same in base and head):"; sed -E "s/^(.{0,200}).*/\1/" $W/head/errors.txt | uniq -c | head -20
NEW=$(comm -13 $W/base/errors.txt $W/head/errors.txt)
PNEW=$(comm -13 $W/head/errors.txt $W/probe/errors.txt | sed -E 's/: error:.*//' | sort -u)
nf=$(find $W/head -name '*.java' | wc -l); pf=$(echo "$PNEW" | grep -c .)
echo "probe: new errors in $pf of $nf files"
if [ -n "$NEW" ]; then echo "$NEW" | head -30; echo "typecheck: FAILED"; else
  if [ "$pf" = "$nf" ]; then echo "typecheck: OK (probe caught in every file)"; else echo "typecheck: FAILED (probe missed a file)"; fi
fi
REMOTE
rc=$?
ssh "$H" "rm -rf $W"
exit $rc
