#!/usr/bin/env python3
"""Text and structure check of the clipboard decoy hooks (ADR-471, ADR-474).

Usage: check-clipboard-decoy.py <frameworks/base checkout with 0004 to 0006 applied> [--mutate]
"""
import sys

from provider_check import before, run

CS = "services/core/java/com/android/server/clipboard/ClipboardService.java"
TS = "services/core/java/com/android/server/tripwire/TripwireService.java"
TI = "services/core/java/com/android/server/tripwire/TripwireInternal.java"


def method(text, head):
    """The body of a method of the inner Stub class (8 spaces of indent): up to the line that closes it."""
    start = text.find(head)
    if start < 0:
        return ""
    end = text.find("\n        }\n", start)
    return text[start:end] if end >= 0 else ""


def helper(text):
    start = text.find("private static ClipData tripwireDeniedRead(int uid, String pkg) {")
    end = text.find("\n    }\n", start)
    return text[start:end] if start >= 0 and end >= 0 else ""


def check(files):
    cs, ts, ti, problems = files[CS], files[TS], files[TI], []

    def need(ok, what):
        if not ok:
            problems.append(what)

    read = method(cs, "public ClipData getPrimaryClip(")
    # site 1: the access is not allowed (a background or unfocused read); the DEVICE_ID_INVALID rule is the old one
    need("if (!accessAllowed) {\n                // ObliviOS (ADR-449, TW-01): mAppOps.checkPackage already verified pkg ownership.\n"
         "                // ObliviOS (ADR-471): an app that is served the decoy gets a place name instead of nothing.\n"
         "                return intendingDeviceId != DEVICE_ID_INVALID\n"
         "                        ? tripwireDeniedRead(intendingUid, pkg) : null;\n            }" in read,
         "a silent denied read of an app that is not allowed asks for the decoy")
    # site 2: the payload read is DENIED, and nothing else of the read changes
    need("if (readAccess == ClipboardAccess.PayloadReadAccess.DENIED) {\n"
         "                    final ClipData tripwireDecoy = tripwireDeniedRead(intendingUid, pkg);\n" in read
         and "                    return tripwireDecoy;\n                }" in read,
         "a denied payload read asks for the decoy and returns it")
    need(read.count("tripwireDeniedRead(") == 2, "getPrimaryClip asks for the decoy at its two denial sites only")
    need("return clipboard.primaryClip;" in read and read.count("noteTripwireClipboard(intendingUid, pkg, false);") == 1
         and before(read, "if (readAccess == ClipboardAccess.PayloadReadAccess.DENIED) {",
                    "return clipboard.primaryClip;"), "a read that is allowed returns the real clip")
    need(before(read, "tripwireDeniedRead(intendingUid, pkg)", "if (isDeviceLocked(intendingUserId, deviceId)) {"),
         "the lock-screen refusal is not served a decoy")
    need("showAccessDeniedNotificationLocked(pkg, intendingUid, intendingUserId," in read
         and before(read, "final ClipData tripwireDecoy", "showAccessDeniedNotificationLocked("),
         "the denied notification still shows")

    # the other reads, and every write, stay as they were
    for name, head in (("getPrimaryClipDescription", "public ClipDescription getPrimaryClipDescription("),
                       ("hasPrimaryClip", "public boolean hasPrimaryClip("),
                       ("setPrimaryClip", "public void setPrimaryClip("),
                       ("clearPrimaryClip", "public void clearPrimaryClip(")):
        body = method(cs, head)
        need(body != "" and "tripwireDeniedRead(" not in body and "decoyClipText" not in body,
             f"{name} is not changed by the decoy")
    need(cs.count("tripwireDeniedRead(") == 3, "the decoy helper is called at two sites only")

    h = helper(cs)
    need(before(h, "UserHandle.getAppId(uid) < Process.FIRST_APPLICATION_UID", "LocalServices.getService("),
         "a system uid is never served")
    need("if (tw == null) {\n            return null;" in h, "without the Tripwire service the read stays nothing")
    need("tw.getDecoyMode(uid, com.android.server.tripwire.SurfaceCatalog.SURFACE_SECRETS)\n"
         "                == com.android.server.tripwire.DecoyPolicy.DECOY_SUBSTITUTE ? tw.decoyClipText(uid) : null;" in h,
         "only the Secrets surface in the Substitute mode is served")
    need(h.count("tw.recordTouch(") == 1 and "true, text != null, text != null);" in h
         and "CHANNEL_CLIPBOARD_SILENT" in h and before(h, "tw.getDecoyMode(", "tw.recordTouch("),
         "one count per read, a decoy hit only when a clip is returned")
    need("return text == null ? null : ClipData.newPlainText(null, text);" in h,
         "the decoy is plain text without a label, a URI or an Intent")
    need("setPrimaryClip" not in h and "mPrimaryClip" not in h and "primaryClip =" not in h,
         "the helper never writes the clipboard")

    need("String decoyClipText(int uid);" in ti and "@Nullable" in ti[ti.find("decoyClipText") - 120:ti.find("decoyClipText")],
         "TripwireInternal declares decoyClipText as nullable")
    d = method_service(ts)
    need("final long seed = resolveDecoySeed(uid);" in d and "return seed == 0L ? null : ClipDecoy.text(" in d,
         "no seed, no decoy text")
    need('ClipDecoy.country(SystemProperties.get("gsm.sim.operator.iso-country", ""),' in d
         and "Locale.getDefault().getCountry()" in d, "the country is the SIM's, else the locale's")
    need("resolveDecoyMode" not in d, "decoyClipText leaves the mode to its caller (one source of the mode)")
    return problems


def method_service(text):
    start = text.find("public String decoyClipText(int uid) {")
    end = text.find("\n        }\n", start)
    return text[start:end] if start >= 0 and end >= 0 else ""


MUTANTS = (
    (CS, "return intendingDeviceId != DEVICE_ID_INVALID\n                        ? tripwireDeniedRead(intendingUid, pkg) : null;",
     "return null;"),
    (CS, "return intendingDeviceId != DEVICE_ID_INVALID\n                        ? tripwireDeniedRead(intendingUid, pkg) : null;",
     "return tripwireDeniedRead(intendingUid, pkg);"),
    (CS, "return tripwireDecoy;", "return null;"),
    (CS, "final ClipData tripwireDecoy = tripwireDeniedRead(intendingUid, pkg);",
     "final ClipData tripwireDecoy = null;"),
    (CS, "== com.android.server.tripwire.DecoyPolicy.DECOY_SUBSTITUTE ? tw.decoyClipText(uid) : null;",
     "!= com.android.server.tripwire.DecoyPolicy.DECOY_OFF ? tw.decoyClipText(uid) : null;"),
    (CS, "tw.getDecoyMode(uid, com.android.server.tripwire.SurfaceCatalog.SURFACE_SECRETS)",
     "tw.getDecoyMode(uid, com.android.server.tripwire.SurfaceCatalog.SURFACE_PEOPLE)"),
    (CS, "true, text != null, text != null);", "true, true, true);"),
    (CS, "ClipData.newPlainText(null, text)", "ClipData.newPlainText(\"decoy\", text)"),
    (CS, "if (UserHandle.getAppId(uid) < Process.FIRST_APPLICATION_UID) {\n            return null;\n        }\n"
         "        final com.android.server.tripwire.TripwireInternal tw",
     "final com.android.server.tripwire.TripwireInternal tw"),
    (CS, "if (tw == null) {\n            return null;\n        }\n        final String text",
     "final String text"),
    (CS, "// ObliviOS (ADR-449, TW-01): record background/unfocused metadata probes; foreground\n"
         "                // TextView paste-toolbar checks pass clipboardAccessAllowed and stay uncounted here.\n"
         "                if (intendingDeviceId != DEVICE_ID_INVALID) {\n"
         "                    noteTripwireClipboard(intendingUid, callingPackage, true);\n"
         "                }\n                return null;",
     "// ObliviOS: description\n                if (intendingDeviceId != DEVICE_ID_INVALID) {\n"
     "                    tripwireDeniedRead(intendingUid, callingPackage);\n                }\n                return null;"),
    (CS, "// ObliviOS (ADR-449, TW-01): record background/unfocused presence probes.\n"
         "                if (intendingDeviceId != DEVICE_ID_INVALID) {\n"
         "                    noteTripwireClipboard(intendingUid, callingPackage, true);\n"
         "                }\n                return false;",
     "// ObliviOS: presence\n                if (intendingDeviceId != DEVICE_ID_INVALID) {\n"
     "                    tripwireDeniedRead(intendingUid, callingPackage);\n                }\n                return false;"),
    (CS, "showAccessDeniedNotificationLocked(pkg, intendingUid, intendingUserId,\n                                intendingDeviceId, deviceId);\n                    }\n                    return tripwireDecoy;",
     "showAccessDeniedNotificationLocked(pkg, intendingUid, intendingUserId,\n                                intendingDeviceId, deviceId);\n                    }\n                    tw2(); return tripwireDecoy;"),
    (TS, "return seed == 0L ? null : ClipDecoy.text(", "return ClipDecoy.text("),
    (TS, 'SystemProperties.get("gsm.sim.operator.iso-country", "")', '""'),
    (TS, "final long seed = resolveDecoySeed(uid);", "final long seed = 1L;"),
    (TI, "@Nullable String decoyClipText(int uid);", "String decoyClipText(int uid);"),
)


if __name__ == "__main__":
    run("check-clipboard-decoy", __doc__, check, (CS, TS, TI), MUTANTS)
