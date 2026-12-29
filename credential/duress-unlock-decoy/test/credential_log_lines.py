#!/usr/bin/env python3
"""Lists the log lines that tell of a decoy or of the PIN that was typed (REB-133, REB-153).

Two rules: the check of a lock screen credential writes no line (ADR-561), and a line of the classes that work only with a
decoy is written on a debuggable build only (ADR-304, P6). Every log call of those classes and methods is read from the
source; one that breaks its rule is printed, unless ALLOWED names it with the reason.

Not covered: the lines of SyntheticPasswordManager for broken secure hardware or a damaged file, which come from upstream
and are written once for each user that is checked.

Usage: credential_log_lines.py <frameworks/base with the patches>
"""
import re
import sys
from pathlib import Path

LOCK = "services/core/java/com/android/server/locksettings/"
UI = "packages/SystemUI/src/com/android/"
# The methods that run for a typed credential; None is the whole file.
CHECK = {
    LOCK + "LockSettingsService.java": [
        "doVerifyCredential", "doVerifyCredentialInner", "checkBiometricSecondFactorPin", "doCheckBiometricSecondFactorPin",
        "reportResultToSoftwareRateLimiter", "resetBiometricSecondFactorFailuresLocked", "onCredentialVerified",
        "sendCredentialsOnUnlockIfRequired"],
    LOCK + "BiometricSecondFactorAuthTokens.java": ["hasPendingAuthToken", "release", "drop"],
    LOCK + "SoftwareRateLimiter.java": None,
    UI + "keyguard/KeyguardUpdateMonitor.java": ["onBiometricSecondFactorVerified"],
    UI + "systemui/deviceentry/domain/interactor/BiometricSecondFactorInteractor.kt": [
        "authenticate", "authenticateLocked", "handleMatchExpired", "handleLockout", "onSwitchAuthorized", "onPinVerified"],
}
DECOY = [LOCK + "Decoy*.java", LOCK + "ReturnToRealUserHelper.java", UI + "systemui/keyguard/AuthorizedSwitch*.java",
         "services/core/java/com/android/server/Decoy*.java"]
# Part of the text of a line -> why it tells nothing.
ALLOWED = {
    "revious credential": "a check of the previous credential routes to no decoy",
    "revious lockscreen credential": "a check of the previous credential routes to no decoy",
    "FRP credential": "before the set-up of the device",
    "epair mode": "repair mode, not a check at the lock screen",
    "Credential is too short": "refused before any check, once, with and without a decoy",
    "Failed to register keyguard locked state listener": "at each boot, with and without a decoy",
    "has no biometric second factor PIN": "nothing is checked, whatever was typed",
    "gatekeeper verify of biometric second factor PIN failed": "Gatekeeper is gone, whatever was typed",
}
# Lines of classes that also work without a decoy, by a part of their text: on a debuggable build only.
NAMED = [("services/core/java/com/android/server/am/UserController.java", "authorized s"),
         ("services/core/java/com/android/server/pm/UserManagerService.java", "on duress"),
         ("services/core/java/com/android/server/biometrics/sensors/fingerprint/FingerprintUtils.java", "duress finger")]
CALL = re.compile(r"\b(?:Log|Slogf?|EventLog)\.(?:[vdiwe]|wtf|writeEvent)\s*\(")


def blank(text):
    """The text without comments and strings, each character at its place."""
    pattern = r"//[^\n]*|/\*.*?\*/|\"\"\".*?\"\"\"|\"(?:\\.|[^\"\\\n])*\"|'(?:\\.|[^'\\\n])'"
    return re.sub(pattern, lambda m: re.sub(r"[^\n]", " ", m[0]), text, flags=re.S)


def blocks(code, at):
    """What stands before each brace that is open at this place, from the inside out."""
    depth = 0
    for i in range(at - 1, -1, -1):
        if code[i] == "}":
            depth += 1
        elif code[i] == "{":
            if depth == 0:
                start = max(code.rfind(c, 0, i) for c in ";{}")
                yield " ".join(code[start + 1:i].split())
            else:
                depth -= 1


def main(root):
    found = read = 0
    files = {f: methods for f, methods in CHECK.items()}
    files.update({str(p.relative_to(root)): "decoy" for g in DECOY for p in sorted(root.glob(g))})
    for name, rule in files.items():
        text = (root / name).read_text()
        code = blank(text)
        if isinstance(rule, list):
            for method in rule:
                if not re.search(rf"\b{method}\s*\(", code):
                    sys.exit(f"{name}: no method {method}: correct the list")
        for call in CALL.finditer(code):
            around = list(blocks(code, call.start()))
            if isinstance(rule, list) and not any(re.search(rf"\b(?:{'|'.join(rule)})\s*\([^;]*$", b) for b in around):
                continue
            read += 1
            if rule == "decoy" and any(re.search(r"\bif \(.*IS_DEBUGGABLE", b) for b in around):
                continue
            line = " ".join(text[call.start():code.find(";", call.start())].split())[:150]
            if any(part in line for part in ALLOWED):
                continue
            found += 1
            print(f"{name.split('/')[-1]}:{code.count(chr(10), 0, call.start()) + 1}: {line}")
    for name, part in NAMED:
        text = (root / name).read_text()
        code = blank(text)
        calls = [c for c in CALL.finditer(code) if part in text[c.start():code.find(";", c.start())]]
        if not calls:
            sys.exit(f"{name}: no line with '{part}': correct the list")
        for call in calls:
            read += 1
            if not any(re.search(r"\bif \(.*IS_DEBUGGABLE", b) for b in blocks(code, call.start())):
                found += 1
                print(f"{name.split('/')[-1]}:{code.count(chr(10), 0, call.start()) + 1}: ... {part} ...")
    print(f"{len(files) + len({n for n, _ in NAMED})} files, {read} lines read, {found} tell of a decoy or of the PIN that was typed")
    return 1 if found else 0


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    sys.exit(main(Path(sys.argv[1])))
