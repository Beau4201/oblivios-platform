#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Verify the Tripwire system/sepolicy patch declarations, allow rules, exclusions, and neverallows."""
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
PATCH = ROOT / "patches" / "system-sepolicy" / "0001-service-type-find-rule-neverallows.patch"
PROVIDERS = ROOT / "patches" / "system-sepolicy" / "0002-provider-find-rules.patch"

PROVIDER_RULES = [
    "allow priv_app tripwire_service:service_manager find;",
    "allow radio tripwire_service:service_manager find;",
    "neverallow { appdomain -exit_app -priv_app -radio } tripwire_service:service_manager find;",
]

REQUIRED_SNIPPETS = (
    ("service type declaration", "+type tripwire_service,               system_server_service, service_manager_type;"),
    ("service_contexts mapping", "+tripwire                                  u:object_r:tripwire_service:s0"),
    ("exit_app allow rule", "+allow exit_app tripwire_service:service_manager find;"),
    ("appdomain neverallow", "+neverallow { appdomain -exit_app } tripwire_service:service_manager find;"),
    ("fuzzer exception", '+\t\t"tripwire":                                                            EXCEPTION_NO_FUZZER,'),
)

EXCLUDED_FILES = ("private/shell.te", "private/traceur_app.te", "private/system_app.te")

def main():
    if not PATCH.is_file():
        print(f"FAIL: missing patch {PATCH}")
        sys.exit(1)
    text = PATCH.read_text(encoding="utf-8")
    errors = []
    for label, snippet in REQUIRED_SNIPPETS:
        if snippet not in text:
            errors.append(f"missing {label}: {snippet}")
    for rel in EXCLUDED_FILES:
        marker = f"diff --git a/{rel} b/{rel}"
        idx = text.find(marker)
        if idx < 0:
            errors.append(f"missing exclusion hunk for {rel}")
            continue
        nxt = text.find("\ndiff --git ", idx + len(marker))
        chunk = text[idx:nxt if nxt >= 0 else len(text)]
        if "+  -tripwire_service" not in chunk:
            errors.append(f"{rel} does not exclude -tripwire_service")
    # 0002 opens `find` to the data providers and to nothing else: untrusted_app, shell and every other app domain stay out
    added = [l[1:] for l in PROVIDERS.read_text(encoding="utf-8").splitlines()
             if l.startswith("+") and not l.startswith(("+#", "+++"))]
    if added != PROVIDER_RULES:
        errors.append(f"{PROVIDERS.name} must add exactly {PROVIDER_RULES}, adds {added}")
    if errors:
        for e in errors:
            print("FAIL:", e)
        sys.exit(1)
    print("sepolicy check: OK")

if __name__ == "__main__":
    main()
