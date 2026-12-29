#!/bin/bash
# Runs the two questions that keep the second factor PIN and the decoy's PIN apart, cut out of their sources, against
# every answer of the hardware (EqualPinsTest.java). The classes around them are stubs, written below.
# Usage: run-equal-pins.sh <frameworks/base with the patches>
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
L=$1/services/core/java/com/android/server/locksettings
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# method <file> <the start of its declaration, a regular expression>: up to the brace that closes it
method() { awk -v start="^    $2" '$0 ~ start { on = 1 } on { print } on && /^    }/ { exit }' "$1"; }

{
    echo 'package org.oblivios.test;
class RemoteException extends Exception {}
final class android { static final class os { static final class Build { static final boolean IS_DEBUGGABLE = false; } } }
final class Slog { static void w(String t, String m, Throwable e) {} static void e(String t, String m, Throwable e) {} }
final class Slogf { static void e(String t, String m, Object... a) {} }
final class ArrayUtils { static void zeroize(byte[] b) {} }
final class UserHandle { static final int USER_SYSTEM = 0; }
record LockscreenCredential(String text, int type) { boolean isNone() { return type == -1; } boolean isPin() { return type == 3; }
    boolean checkAgainstStoredType(int stored) { return type == stored; } static void zeroizeIfFromParcel(LockscreenCredential c) {} }
final class DecoyProfileState { static DecoyProfileState sDecoy; int decoyUserId = 10;
    static DecoyProfileState maybeGet(Object storage) { return sDecoy; } }
final class VerifyCredentialResponse { private final int code; private VerifyCredentialResponse(int c) { code = c; }
    static final VerifyCredentialResponse OK = new VerifyCredentialResponse(0), OTHER_ERROR = new VerifyCredentialResponse(1);
    static VerifyCredentialResponse fromTimeout(long t) { return t > 0 ? new VerifyCredentialResponse(2) : OTHER_ERROR; }
    static final VerifyCredentialResponse INCORRECT = new VerifyCredentialResponse(3), INCORRECT_AND_TIMEOUT = new VerifyCredentialResponse(4);
    boolean isMatched() { return code == 0; } boolean hasTimeout() { return code == 2 || code == 4; }
    boolean isCredCertainlyIncorrect() { return code >= 3; } }
final class SyntheticPassword { void zeroize() {} }
final class AuthenticationResult { SyntheticPassword syntheticPassword; VerifyCredentialResponse response; boolean usedWeaver; }
final class GateKeeperResponse { static final int RESPONSE_OK = 0, RESPONSE_RETRY = 1, RESPONSE_ERROR = -1; final int code;
    GateKeeperResponse(int c) { code = c; } int getResponseCode() { return code; } int getTimeout() { return 30000; }
    boolean getShouldReEnroll() { return false; } }
interface IGateKeeperService { GateKeeperResponse verifyChallenge(int u, long c, byte[] h, byte[] p) throws RemoteException; }
final class PasswordData { byte[] passwordHandle = {1}; int credentialType = 3; static PasswordData fromBytes(byte[] b) { return new PasswordData(); } }
final class SyntheticPasswordManager {
    static final long NULL_PROTECTOR_ID = 0; static final String TAG = "", PASSWORD_DATA_NAME = "";
    java.util.function.Supplier<AuthenticationResult> decoy; int questions;
    AuthenticationResult unlockLskfBasedProtector(IGateKeeperService g, long id, LockscreenCredential c, int u, Object p) {
        questions++; return decoy.get(); }
    byte[] loadState(String n, long id, int u) { return new byte[1]; } int fakeUserIdForBiometricSecondFactor(int u) { return u; }
    byte[] stretchLskf(LockscreenCredential c, PasswordData d) { return null; } byte[] stretchedLskfToGkPassword(byte[] b) { return null; }
    void reEnrollBiometricSecondFactorPin(IGateKeeperService g, long id, PasswordData d, byte[] p, int u) {}'
    method "$L/SyntheticPasswordManager.java" 'VerifyCredentialResponse verifyBiometricSecondFactorPin\('
    echo '}
final class LockSettings {
    static final String TAG = ""; final Object mStorage = null; final SyntheticPasswordManager mSpManager = new SyntheticPasswordManager();
    IGateKeeperService gatekeeper; long decoyProtector = 7; boolean secondFactor = true;
    IGateKeeperService getGateKeeperService() { return gatekeeper; } long getCurrentLskfBasedProtectorId(int u) { return decoyProtector; }
    long getBiometricSecondFactorPinId(int u) { return 5; } boolean isBiometricSecondFactorEnabledInternal(int u) { return secondFactor; }
    void checkWritePermission() {} void checkDecoyOwnerCredential(LockscreenCredential c) {}'
    method "$L/LockSettingsService.java" 'void refuseDecoyCredential\('
    method "$L/LockSettingsService.java" 'public boolean isBiometricSecondFactorPin\('
    echo '}'
} > "$OUT/LockSettings.java"
[ "$(grep -cE '(refuseDecoyCredential|isBiometricSecondFactorPin|verifyBiometricSecondFactorPin)\(.*' "$OUT/LockSettings.java")" = 4 ]

javac --release 17 -nowarn -d "$OUT" "$OUT/LockSettings.java" "$T/EqualPinsTest.java"
java -ea -cp "$OUT" org.oblivios.test.EqualPinsTest
