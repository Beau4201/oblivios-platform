#!/usr/bin/env python3
"""Text and structure check of the clipboard decoy hooks (ADR-471, ADR-474).

Usage: check-clipboard-decoy.py <frameworks/base checkout with 0004 to 0006 and 0032 to 0034 applied> [--mutate]
"""
import sys

from provider_check import before, run

CS = "services/core/java/com/android/server/clipboard/ClipboardService.java"
TS = "services/core/java/com/android/server/tripwire/TripwireService.java"
TI = "services/core/java/com/android/server/tripwire/TripwireInternal.java"
SPA = "services/accessibility/java/com/android/server/accessibility/SecurePasteAccessibility.java"


def method(text, head):
    """The body of a method of the inner Stub class (8 spaces of indent): up to the line that closes it."""
    start = text.find(head)
    if start < 0:
        return ""
    end = text.find("\n        }\n", start)
    return text[start:end] if end >= 0 else ""


def helper(text):
    return member(text, "private ClipData tripwireDeniedRead(int uid, String pkg) {")


def member(text, head):
    """The body of a method of the service itself (4 spaces of indent)."""
    start = text.find(head)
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
    need("return clipboard.primaryClip;" in read and read.count("noteTripwireClipboard(intendingUid, pkg);") == 1
         and before(read, "if (readAccess == ClipboardAccess.PayloadReadAccess.DENIED) {",
                    "return clipboard.primaryClip;"), "a read that is allowed returns the real clip")
    need(before(read, "tripwireDeniedRead(intendingUid, pkg)", "if (isDeviceLocked(intendingUserId, deviceId)) {"),
         "the lock-screen refusal is not served a decoy")
    need("showAccessDeniedNotificationLocked(pkg, intendingUid, intendingUserId," in read
         and before(read, "final ClipData tripwireDecoy", "showAccessDeniedNotificationLocked("),
         "the denied notification still shows")

    # the three other questions of a refused app agree with getPrimaryClip (TW2-REV-12)
    valid = "intendingDeviceId != DEVICE_ID_INVALID"
    ask = "tripwireDeniedRead(intendingUid, callingPackage)"
    described = method(cs, "public ClipDescription getPrimaryClipDescription(")
    need(f"final ClipData tripwireDecoy = {valid}\n                        ? {ask} : null;\n"
         "                return tripwireDecoy == null ? null : tripwireDecoy.getDescription();\n            }" in described,
         "a refused app that is served gets the description of its decoy clip, any other app nothing")
    for name, head in (("hasPrimaryClip", "public boolean hasPrimaryClip("),
                       ("hasClipboardText", "public boolean hasClipboardText(")):
        body = method(cs, head)
        need(f"return {valid}\n                        && {ask} != null;\n            }}" in body,
             f"{name} is true for a refused app that is served, else false")
        need(before(body, ask, "isDeviceLocked(intendingUserId, deviceId)"),
             f"{name} answers a locked device as getPrimaryClip does")
        need("if (isDeviceLocked(intendingUserId, deviceId)) {\n                return false;\n            }" in body,
             f"{name} still gives an allowed app nothing on a locked device")
    for name, head in (("setPrimaryClip", "public void setPrimaryClip("),
                       ("clearPrimaryClip", "public void clearPrimaryClip(")):
        body = method(cs, head)
        need(body != "" and "tripwireDeniedRead(" not in body and "decoyClipText" not in body,
             f"{name} is not changed by the decoy")
    need(cs.count("tripwireDeniedRead(") == 6, "the decoy helper is called at the five refusals only")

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
    need("if (text == null) {\n            return null;\n        }" in h and "return tripwireDecoyLocked(uid, text);" in h,
         "no text, no decoy clip")
    # TW2-REV-17, TW2-REV-21: a read under a paste from outside the app gets nothing and is counted
    need("held = SystemClock.elapsedRealtime() < mTripwirePasteHolds.get(uid);" in h
         and "!held && tw.getDecoyMode(" in h, "a held uid is not served, and its read is still counted")
    need("mTripwirePasteHolds.put(uid,\n                        SystemClock.elapsedRealtime() + "
         "ClipboardAccess.PASTE_GRANT_DISPATCH_TIMEOUT_MILLIS);" in cs, "a hold lasts as a paste grant may wait")
    paste = files[SPA]
    need(before(paste, "cmi.holdDecoyForPaste(targetConnection.getUid());", "mBoundServices"),
         "every accessibility paste holds the target's decoy, also one that gets no grant")
    # TW2-REV-16: the decoy is stamped and classified as a copied clip is, and stays one clip
    made = member(cs, "private ClipData tripwireDecoyLocked(int uid, String text) {")
    need("ClipData.newPlainText(null, text)" in made,
         "the decoy is plain text without a label, a URI or an Intent")
    need("setTimestamp(now - Math.min(age, SystemClock.elapsedRealtime()));" in made, "a time, after the boot")
    need(before(made, "clip.getDescription().setConfidenceScores(new ArrayMap<>());",
                "startClassificationLocked(clip, userId, DEVICE_ID_DEFAULT);"),
         "classified as a copied clip, from the first read on")
    need("clipboard.tripwireDecoys.put(uid, clip);" in made, "one clip per uid")
    need("tripwireDecoys.indexOfValue(clip)" not in cs,
         "nothing is written to a decoy after it is handed out")
    need("setPrimaryClip" not in h + made and "mPrimaryClip" not in h + made and "primaryClip =" not in h + made,
         "the helpers never write the clipboard")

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
    (CS, "if (tw == null) {\n            return null;\n        }\n        final boolean held;",
     "final boolean held;"),
    (CS, "held = SystemClock.elapsedRealtime() < mTripwirePasteHolds.get(uid);", "held = false;"),
    (CS, "clip.getDescription().setConfidenceScores(new ArrayMap<>());", ""),
    (CS, "SystemClock.elapsedRealtime() + ClipboardAccess.PASTE_GRANT_DISPATCH_TIMEOUT_MILLIS",
     "SystemClock.elapsedRealtime()"),
    (SPA, "cmi.holdDecoyForPaste(targetConnection.getUid());", ""),
    (CS, "clip.getDescription().setTimestamp(now - Math.min(age, SystemClock.elapsedRealtime()));", ""),
    (CS, "startClassificationLocked(clip, userId, DEVICE_ID_DEFAULT);", ""),
    (CS, "clipboard.tripwireDecoys.put(uid, clip);", ""),
    (CS, "            if (clipboard.primaryClip == clip) {\n",
     "            if (clipboard.tripwireDecoys.indexOfValue(clip) >= 0) {\n                return;\n            }\n"
     "            if (clipboard.primaryClip == clip) {\n"),
    (CS, "return tripwireDecoy == null ? null : tripwireDecoy.getDescription();", "return null;"),
    (CS, "final ClipData tripwireDecoy = intendingDeviceId != DEVICE_ID_INVALID\n"
         "                        ? tripwireDeniedRead(intendingUid, callingPackage) : null;",
     "final ClipData tripwireDecoy = tripwireDeniedRead(intendingUid, callingPackage);"),
    (CS, "&& tripwireDeniedRead(intendingUid, callingPackage) != null;", "&& false;"),
    (CS, "return intendingDeviceId != DEVICE_ID_INVALID\n"
         "                        && tripwireDeniedRead(intendingUid, callingPackage) != null;",
     "return tripwireDeniedRead(intendingUid, callingPackage) != null;"),
    (CS, "if (isDeviceLocked(intendingUserId, deviceId)) {\n                return false;\n            }",
     ""),
    (CS, "showAccessDeniedNotificationLocked(pkg, intendingUid, intendingUserId,\n                                intendingDeviceId, deviceId);\n                    }\n                    return tripwireDecoy;",
     "showAccessDeniedNotificationLocked(pkg, intendingUid, intendingUserId,\n                                intendingDeviceId, deviceId);\n                    }\n                    tw2(); return tripwireDecoy;"),
    (TS, "return seed == 0L ? null : ClipDecoy.text(", "return ClipDecoy.text("),
    (TS, 'SystemProperties.get("gsm.sim.operator.iso-country", "")', '""'),
    (TS, "final long seed = resolveDecoySeed(uid);", "final long seed = 1L;"),
    (TI, "@Nullable String decoyClipText(int uid);", "String decoyClipText(int uid);"),
)


if __name__ == "__main__":
    run("check-clipboard-decoy", __doc__, check, (CS, TS, TI, SPA), MUTANTS)
