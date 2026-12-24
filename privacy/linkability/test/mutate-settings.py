#!/usr/bin/env python3
"""Mutation check for SettingsHardeningTest: every mutant of SettingsHardening.java must fail it.
Usage: mutate-settings.py <SettingsHardening.java>"""
import os, subprocess, sys, tempfile

src = open(sys.argv[1]).read()
here = os.path.dirname(os.path.abspath(__file__))
mutants = {
    "allow device_name": ('"accessibility_captioning_font_scale");', '"accessibility_captioning_font_scale", "device_name");'),
    "drop font_scale": ('"font_scale", ', ''),
    "drop user_rotation": ('"accelerometer_rotation", "user_rotation", "show_ime_with_hard_keyboard",', '"accelerometer_rotation", "show_ime_with_hard_keyboard",'),
    "drop show_ime": ('"user_rotation", "show_ime_with_hard_keyboard",', '"user_rotation",'),
    "drop device_provisioned": ('"device_provisioned", "user_setup_complete",', '"user_setup_complete",'),
    "drop user_setup_complete": ('"device_provisioned", "user_setup_complete",', '"device_provisioned",'),
    "drop tts_default_synth": ('"tts_default_synth", "tts_default_locale",', '"tts_default_locale",'),
    "drop key_repeat_delay": ('"key_repeat_timeout", "key_repeat_delay",', '"key_repeat_timeout",'),
    "drop caption typeface": ('"accessibility_captioning_typeface", "accessibility_captioning_font_scale");', '"accessibility_captioning_font_scale");'),
    "prefix match": ("ALLOWED_FOR_APPS.contains(name)", "ALLOWED_FOR_APPS.stream().anyMatch(name::startsWith)"),
    "case fold": ("ALLOWED_FOR_APPS.contains(name)", "ALLOWED_FOR_APPS.contains(name.toLowerCase())"),
    "allow null": ("return name != null && ALLOWED_FOR_APPS.contains(name);", "return name == null || ALLOWED_FOR_APPS.contains(name);"),
    "drop accessibility_enabled": ('"accessibility_enabled",', ''),
    "own: prefix match": ("entry.substring(0, slash).equals(packageName)", "entry.substring(0, slash).startsWith(packageName)"),
    "own: contains": ("entry.substring(0, slash).equals(packageName)", "entry.contains(packageName)"),
    "own: returns the whole value": ("return own == null ? null : own.toString();", "return value;"),
    "own: no separator": ("own.append(':');", "own.append(' ');"),
    "own: wrong split": ('value.split(":")', 'value.split(";")'),
    "own: entry without slash": ("slash >= 0 &&", "slash >= -1 &&"),
    "own: key device_name": ('Set.of("enabled_notification_listeners",', 'Set.of("device_name", "enabled_notification_listeners",'),
    "own: drop default_input_method": (', "default_input_method");', ');'),
    "own: null package passes": ("if (value == null || packageName == null || packageName.isEmpty()) {", "if (value == null) {"),
    "list substring": ("trimmed.equals(qualified) ||", "trimmed.contains(qualified) ||"),
    "list no trim": ("final String trimmed = entry.trim();", "final String trimmed = entry;"),
    "list bare name in every user": ("(userId == 0 && trimmed.equals(packageName))", "trimmed.equals(packageName)"),
    "list null true": ("|| userId < 0) {\n            return false;", "|| userId < 0) {\n            return true;"),
    "change: a table is withheld": ("if (path.size() < 2) {", "if (path.size() < 1) {"),
    "change: a long path passes": ("if (path.size() > 2\n                || !", "if (!"),
    "change: config passes": ('|| "system".equals(table))) {', '|| "system".equals(table) || "config".equals(table))) {'),
    "change: any table passes": ('|| !("global".equals(table) || "secure".equals(table) || "system".equals(table))) {', ') {'),
    "change: nothing withheld": ('|| name.startsWith("volume_") || name.matches("mobile_data[0-9]*"));', '|| name.startsWith("volume_") || name.matches("mobile_data[0-9]*")) && false;'),
    "change: any volume name": ('name.startsWith("volume_")', 'name.startsWith("volume")'),
    "change: any mobile_data name": ('name.matches("mobile_data[0-9]*")', 'name.startsWith("mobile_data")'),
    "change: drop zen_mode": ('"screen_brightness_mode", "zen_mode", "location_mode");', '"screen_brightness_mode", "location_mode");'),
    "change: own entries told to all": ("isAllowedForApps(name) || FOLLOWED", "isAllowedForApps(name) || isOwnEntryKey(name) || FOLLOWED"),
    "announced: seen keeps no value": ("return new Announced(value, value);", "return new Announced(null, value);"),
    "announced: compared with itself": ("last == null ? null : last.after, value", "value, value"),
    "announced: compared with the change before": ("last == null ? null : last.after, value", "last == null ? null : last.before, value"),
    "announced: told to all": ("return !Objects.equals(ownEntries(before, packageName),", "return true || !Objects.equals(ownEntries(before, packageName),"),
    "announced: compares values": ("!Objects.equals(ownEntries(before, packageName),\n                    ownEntries(after, packageName))", "!Objects.equals(before, after)"),
}
survived = []
for name, (old, new) in mutants.items():
    assert src.count(old) == 1, (name, src.count(old))
    with tempfile.TemporaryDirectory() as d:
        os.makedirs(d + "/m")
        open(d + "/m/SettingsHardening.java", "w").write(src.replace(old, new))
        out = d + "/out"
        os.makedirs(out)
        c = subprocess.run(["javac", "-d", out, d + "/m/SettingsHardening.java", here + "/SettingsHardeningTest.java"], capture_output=True)
        assert c.returncode == 0, (name, c.stderr.decode())
        r = subprocess.run(["java", "-cp", out, "com.android.providers.settings.SettingsHardeningTest"], capture_output=True)
        print(("killed  " if r.returncode != 0 else "SURVIVED"), name)
        if r.returncode == 0:
            survived.append(name)
print(f"{len(mutants) - len(survived)} of {len(mutants)} killed")
sys.exit(1 if survived else 0)
