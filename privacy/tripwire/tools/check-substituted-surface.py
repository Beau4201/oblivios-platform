#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Text and structure check of who follows Substituted for People (ADR-470, ADR-475, patches 0004 and 0005).

Usage: check-substituted-surface.py <frameworks/base checkout with 0001 to 0005 applied> [--mutate]

The decoy mode is asked on paths that hold a lock (the clipboard asks inside its own), so the package and role reads of
`followsSubstituted` run only for the People surface, and only for an app that is Substituted at all (TW2-REV-01).
"""
from provider_check import before, method, run

TS = "services/core/java/com/android/server/tripwire/TripwireService.java"
HEAD = "    private int resolveDecoyMode(int uid, int surface) {"
FOLLOWS = "    private boolean followsSubstituted(int userId, String packageName) {"


def check(files):
    ts, problems = files[TS], []

    def need(ok, what):
        if not ok:
            problems.append(what)

    mode = method(ts, HEAD)
    need(mode != "", "resolveDecoyMode exists")
    need(mode.count("followsSubstituted(") == 1 and mode.count("isSubstitutedUid(uid)") == 1,
         "resolveDecoyMode asks the Substituted state once")
    need(before(mode, "surface == SurfaceCatalog.SURFACE_PEOPLE", "isSubstitutedUid(uid)")
         and before(mode, "isSubstitutedUid(uid)", "followsSubstituted(userId, pkg)")
         and "SURFACE_PEOPLE && isSubstitutedUid(uid)\n                && followsSubstituted(userId, pkg);" in mode,
         "the surface is tested first, then Substituted, then the owner's own apps (lazy `&&` keeps the reads away)")
    need("mPolicy.modeFor(userId, pkg, surface, isIdentifiedUid(uid), substituted);" in mode,
         "the mode of the policy is asked with that value")

    follows = method(ts, FOLLOWS)
    need(follows != "", "followsSubstituted exists")
    need(".isSystemApp()) {\n                return false;\n            }" in follows,
         "a preinstalled app never follows Substituted (ADR-475 point 2)")
    need("RoleManager.ROLE_DIALER" in follows and "RoleManager.ROLE_SMS" in follows
         and follows.count("contains(packageName)") == 2,
         "the default dialer and the default SMS app never follow Substituted (ADR-475 point 2)")
    need("catch (PackageManager.NameNotFoundException e) {\n            return false;" in follows,
         "an app that is not found follows nothing")
    need("Binder.restoreCallingIdentity(token);" in follows and "finally {" in follows,
         "the calling identity is restored on every path")

    app = method(ts, "    private boolean isSubstitutedApp(int userId, String packageName) {")
    need("c.isSubstituted(userId, packageName) && followsSubstituted(userId, packageName)" in app,
         "the page of an app shows the same rule as the decision")
    return problems


MUTANTS = (
    (TS, "surface == SurfaceCatalog.SURFACE_PEOPLE && isSubstitutedUid(uid)", "isSubstitutedUid(uid)"),
    (TS, "surface == SurfaceCatalog.SURFACE_PEOPLE && isSubstitutedUid(uid)",
     "surface == SurfaceCatalog.SURFACE_SECRETS && isSubstitutedUid(uid)"),
    (TS, "surface == SurfaceCatalog.SURFACE_PEOPLE && isSubstitutedUid(uid)\n                && followsSubstituted(userId, pkg);",
     "isSubstitutedUid(uid) && followsSubstituted(userId, pkg)\n                && surface == SurfaceCatalog.SURFACE_PEOPLE;"),
    (TS, "isSubstitutedUid(uid)\n                && followsSubstituted(userId, pkg);", "isSubstitutedUid(uid);"),
    (TS, "mPolicy.modeFor(userId, pkg, surface, isIdentifiedUid(uid), substituted);",
     "mPolicy.modeFor(userId, pkg, surface, isIdentifiedUid(uid), false);"),
    (TS, ".isSystemApp()) {\n                return false;", ".isSystemApp()) {\n                return true;"),
    (TS, "!roles.getRoleHoldersAsUser(RoleManager.ROLE_DIALER, user).contains(packageName)\n                    && ", ""),
    (TS, "&& !roles.getRoleHoldersAsUser(RoleManager.ROLE_SMS, user).contains(packageName)", ""),
    (TS, "catch (PackageManager.NameNotFoundException e) {\n            return false;",
     "catch (PackageManager.NameNotFoundException e) {\n            return true;"),
    (TS, "c.isSubstituted(userId, packageName) && followsSubstituted(userId, packageName)",
     "c.isSubstituted(userId, packageName)"),
)


if __name__ == "__main__":
    run("check-substituted-surface", __doc__, check, (TS,), MUTANTS)
