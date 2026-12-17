#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Text and structure check of the binder method that turns the clipboard decoy on for all apps (ADR-471, patch 0007).

Usage: check-clipboard-switch.py <frameworks/base checkout with 0001 to 0007 applied> [--mutate]
"""
import sys

from provider_check import before, method, run

AIDL = "core/java/com/android/internal/tripwire/ITripwireService.aidl"
SET = "core/java/com/android/internal/tripwire/TripwireSettings.aidl"
TS = "services/core/java/com/android/server/tripwire/TripwireService.java"


def check(files):
    aidl, settings, ts, problems = files[AIDL], files[SET], files[TS], []

    def need(ok, what):
        if not ok:
            problems.append(what)

    # the transaction order is part of the ABI with org.oblivios.exit: the new method is the last of the interface
    need("void setClipboardDecoyGlobal(boolean enabled);" in aidl
         and "TripwireDecoyConfig getDecoyConfigForUid(int targetUid, int surface);\n\n    /**" in aidl
         and aidl.rstrip().endswith("void setClipboardDecoyGlobal(boolean enabled);\n}"),
         "setClipboardDecoyGlobal is appended after the last method of ITripwireService")
    need("boolean defaultBaitEnabled;\n    boolean clipboardDecoyGlobal;\n}" in settings,
         "TripwireSettings carries the switch after the existing fields")

    get = method(ts, "public TripwireSettings getSettings() {")
    need("s.clipboardDecoyGlobal = p.clipboardDecoyGlobal();" in get, "getSettings reports the switch")
    need(get.count("enforceManage();") == 1, "getSettings still needs MANAGE_TRIPWIRE")

    put = method(ts, "public void setClipboardDecoyGlobal(boolean enabled) {")
    need("enforceManage();" in put and before(put, "enforceManage();", "Binder.clearCallingIdentity()"),
         "only the owner's Compartments app (MANAGE_TRIPWIRE) turns the switch, checked before anything changes")
    need("synchronized (mStorageLock) {\n                mPolicy = mPolicy.withClipboardDecoyGlobal(enabled);\n"
         "                writeConfigLocked(mPolicy);\n            }" in put,
         "the policy is replaced and written under the storage lock, as the other settings are")
    need("EventLog.writeEvent(EVENT_TRIPWIRE_DECOY_CHANGED, SurfaceCatalog.SURFACE_SECRETS,\n"
         "                    enabled ? DecoyPolicy.DECOY_SUBSTITUTE : DecoyPolicy.DECOY_OFF);" in put
         and before(put, "writeConfigLocked(mPolicy);", "EventLog.writeEvent("),
         "the change is logged for the Secrets surface after it is written")
    need("Binder.restoreCallingIdentity(token);" in put and "finally {" in put, "the calling identity is restored on every path")
    need("withDefaultBait" not in put and "setHistory" not in put and "mPolicy.with" in put
         and put.count("mPolicy.with") == 1, "the setter changes the switch and nothing else")
    return problems


MUTANTS = (
    (AIDL, "    void setClipboardDecoyGlobal(boolean enabled);\n}", "}"),
    (AIDL, "    TripwireDecoyConfig getDecoyConfigForUid(int targetUid, int surface);\n",
     "    TripwireDecoyConfig getDecoyConfigForUid(int targetUid, int surface);\n    void getFirst();\n"),
    (SET, "    boolean clipboardDecoyGlobal;\n", ""),
    (TS, "s.clipboardDecoyGlobal = p.clipboardDecoyGlobal();", "s.clipboardDecoyGlobal = false;"),
    (TS, "    public void setClipboardDecoyGlobal(boolean enabled) {\n        enforceManage();\n",
     "    public void setClipboardDecoyGlobal(boolean enabled) {\n"),
    (TS, "mPolicy.withClipboardDecoyGlobal(enabled)", "mPolicy.withClipboardDecoyGlobal(!enabled)"),
    (TS, "mPolicy = mPolicy.withClipboardDecoyGlobal(enabled);\n                writeConfigLocked(mPolicy);",
     "mPolicy = mPolicy.withClipboardDecoyGlobal(enabled);"),
    (TS, "EVENT_TRIPWIRE_DECOY_CHANGED, SurfaceCatalog.SURFACE_SECRETS,", "EVENT_TRIPWIRE_DECOY_CHANGED, SurfaceCatalog.SURFACE_PEOPLE,"),
    (TS, "enabled ? DecoyPolicy.DECOY_SUBSTITUTE : DecoyPolicy.DECOY_OFF);", "enabled ? DecoyPolicy.DECOY_BAIT : DecoyPolicy.DECOY_OFF);"),
    (TS, "mPolicy = mPolicy.withClipboardDecoyGlobal(enabled);", "mPolicy = mPolicy.withDefaultBait(enabled);"),
)


if __name__ == "__main__":
    run("check-clipboard-switch", __doc__, check, (AIDL, SET, TS), MUTANTS)
