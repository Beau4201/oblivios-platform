#!/bin/bash
# Who the activity manager tells of a freeze (ADR-568, DUU-04; REB-219, REB-226): its own methods, cut out of the
# source, against each kind of caller on a user and on a debuggable build (FreezeToldTest.java). The classes around
# them are stubs, written below.
# Usage: run-freeze-told.sh <frameworks/base with the patches>
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
F=$1/services/core/java/com/android/server/am/ActivityManagerService.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# method <the start of its declaration, a regular expression>: up to the brace that closes it
method() { awk -v start="^    $1" '$0 ~ start { on = 1 } on { print } on && /^    }/ { exit }' "$F"; }

{
    echo 'package org.oblivios.test;
import java.util.ArrayList;
import java.util.HashMap;
@interface NonNull {}
@interface UidFrozenState {}
class RemoteException extends Exception {}
final class android { static final class Manifest { static final class permission {
    static final String PACKAGE_USAGE_STATS = "usage"; } } }
final class permission { static final String DUMP = "dump"; }
final class Build { static boolean IS_DEBUGGABLE; }
final class Binder { static int uid; static int getCallingUid() { return uid; } }
final class Process { static final int SHELL_UID = 2000, FIRST_APPLICATION_UID = 10000; }
final class UserHandle { static int getAppId(int uid) { return uid % 100000; } }
final class Preconditions { static <T> T checkNotNull(T t, String m) { return java.util.Objects.requireNonNull(t, m); } }
final class Slog { static void w(String tag, String message) {} }
interface IUidFrozenStateChangedCallback { void onUidFrozenStateChanged(int[] uids, int[] states) throws RemoteException; }
final class RemoteCallbackList<T> { final ArrayList<T> items = new ArrayList<>();
    boolean register(T t) { return items.add(t); } int beginBroadcast() { return items.size(); }
    T getBroadcastItem(int i) { return items.get(i); } void finishBroadcast() {} }
final class UidRecord { boolean areAllProcessesFrozen() { return true; } }
final class ProcessList { final HashMap<Integer, UidRecord> mActiveUids = new HashMap<>(); }
final class CachedAppOptimizer { boolean isProcessFrozen(int pid) { return true; } }
final class Am {
    static final String TAG = "";
    static final int UID_FROZEN_STATE_FROZEN = 1, UID_FROZEN_STATE_UNFROZEN = 2;
    final Object mProcLock = new Object();
    final ProcessList mProcessList = new ProcessList();
    final CachedAppOptimizer mCachedAppOptimizer = new CachedAppOptimizer();
    final RemoteCallbackList<IUidFrozenStateChangedCallback> mUidFrozenStateChangedCallbackList =
            new RemoteCallbackList<>();
    void enforceCallingPermission(String permission, String function) {}'
    method 'private static boolean mayTellFreeze\('
    method 'public void registerUidFrozenStateChangedCallback\('
    method 'public @NonNull int\[\] getUidFrozenState\('
    method 'public void reportUidFrozenStateChanged\('
    method 'public boolean isProcessFrozen\(int pid\)'
    echo '}'
} > "$OUT/Am.java"
[ "$(grep -cE '^    public .*(registerUidFrozenStateChangedCallback|getUidFrozenState|reportUidFrozenStateChanged|isProcessFrozen)\(' "$OUT/Am.java")" = 4 ]

javac --release 17 -nowarn -d "$OUT" "$OUT/Am.java" "$T/FreezeToldTest.java"
java -cp "$OUT" org.oblivios.test.FreezeToldTest
