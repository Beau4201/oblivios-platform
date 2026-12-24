package com.android.providers.settings;

/**
 * Host check of SettingsHardening: the allowlist is exactly the keys below (the 15 of the design
 * plus the in-process readers that the whole-branch review found) and nothing near them passes.
 * Run by run-settings-test.sh (javac and java, no Android).
 */
public final class SettingsHardeningTest {
    private static void check(boolean condition, String what) {
        if (!condition) {
            throw new AssertionError(what);
        }
    }

    private static boolean withheld(String... path) {
        return SettingsHardening.isChangeWithheld(java.util.List.of(path));
    }

    public static void main(String[] args) {
        String[] allowed = {"airplane_mode_on", "animator_duration_scale",
                "transition_animation_scale", "window_animation_scale", "android_id",
                "long_press_timeout", "multi_press_timeout", "speak_password", "show_password",
                "font_scale", "time_12_24", "date_format", "accelerometer_rotation",
                "user_rotation", "show_ime_with_hard_keyboard",
                // read by TextView and PhoneFallbackEventHandler in the app process; 1 after setup
                "device_provisioned", "user_setup_complete",
                // TtsEngines and TextToSpeechService: the engine, locale, rate and pitch of the user
                "tts_default_synth", "tts_default_locale", "tts_default_rate", "tts_default_pitch",
                // TextKeyListener, ShowSecretsSetting, ViewConfiguration
                "auto_caps", "auto_replace", "auto_punctuate", "show_password_touch",
                "show_password_physical", "key_repeat_timeout", "key_repeat_delay",
                "accessibility_text_cursor_blink_interval_ms",
                // ConfirmationPrompt: a running accessibility service refuses the prompt
                "accessibility_enabled",
                // CaptioningManager: how the app draws the captions of the user
                "accessibility_captioning_enabled", "accessibility_captioning_locale",
                "accessibility_captioning_easy_reader_enabled", "accessibility_captioning_preset",
                "accessibility_captioning_background_color",
                "accessibility_captioning_foreground_color", "accessibility_captioning_edge_type",
                "accessibility_captioning_edge_color", "accessibility_captioning_window_color",
                "accessibility_captioning_typeface", "accessibility_captioning_font_scale"};
        for (String key : allowed) {
            check(SettingsHardening.isAllowedForApps(key), "allowed: " + key);
        }
        // identifying or personal keys seen on the device: all must be hidden
        String[] hidden = {"device_name", "boot_count", "database_creation_buildid",
                "default_input_method", "next_alarm_formatted", "system_locales",
                "screen_brightness", "ringtone", "adb_enabled", "enabled_notification_listeners",
                "autofill_service", "oblivios_settings_open",
                "oblivios_settings_real_packages", "oblivios_loopback_open"};
        for (String key : hidden) {
            check(!SettingsHardening.isAllowedForApps(key), "hidden: " + key);
        }
        // matching is exact, not by prefix, substring or case
        check(!SettingsHardening.isAllowedForApps("font_scale2"), "no suffix match");
        check(!SettingsHardening.isAllowedForApps("device_font_scale"), "no substring match");
        check(!SettingsHardening.isAllowedForApps("FONT_SCALE"), "no case folding");
        check(!SettingsHardening.isAllowedForApps(""), "empty name");
        check(!SettingsHardening.isAllowedForApps(null), "null name");

        // the list settings: an app reads its own entries and no others
        String[] ownKeys = {"enabled_notification_listeners", "enabled_accessibility_services",
                "enabled_input_methods", "default_input_method"};
        for (String key : ownKeys) {
            check(SettingsHardening.isOwnEntryKey(key), "own-entry key: " + key);
            check(!SettingsHardening.isAllowedForApps(key), "still hidden as a whole: " + key);
            check(withheld("secure", key), "announced only to a package whose entry changed: " + key);
        }
        check(!SettingsHardening.isOwnEntryKey("device_name"), "device_name is not a list");
        check(!SettingsHardening.isOwnEntryKey("enabled_notification_listeners2"), "exact key");
        check(!SettingsHardening.isOwnEntryKey(null), "null key");
        String list = "a.b/.X:c.d/.Y:e.f/.Z";
        check("c.d/.Y".equals(SettingsHardening.ownEntries(list, "c.d")), "one own entry");
        check(SettingsHardening.ownEntries(list, "x.y") == null, "no own entry");
        check("c.d/.Y:c.d/.W".equals(SettingsHardening.ownEntries("c.d/.Y:a.b/.X:c.d/.W", "c.d")),
                "two own entries keep their order and a colon between them");
        check("c.d/.Y;12;34".equals(SettingsHardening.ownEntries("a.b/.X:c.d/.Y;12;34", "c.d")),
                "an input method keeps its subtype ids");
        check(SettingsHardening.ownEntries("c.dx/.Y", "c.d") == null, "no prefix match");
        check(SettingsHardening.ownEntries("xc.d/.Y", "c.d") == null, "no suffix match");
        check(SettingsHardening.ownEntries("c.d/.Y", "c") == null, "no match on a leading part");
        check(SettingsHardening.ownEntries("c.d", "c.d") == null, "an entry without a class");
        check(SettingsHardening.ownEntries("/c.d", "c.d") == null, "an empty package");
        check(SettingsHardening.ownEntries("", "c.d") == null, "empty value");
        check(SettingsHardening.ownEntries(null, "c.d") == null, "null value");
        check(SettingsHardening.ownEntries(list, null) == null, "null package");
        check(SettingsHardening.ownEntries(list, "") == null, "empty package name");
        check(SettingsHardening.ownEntries("/.Y:c.d/.W", "") == null,
                "an entry with an empty package never matches an empty package name");

        // a change of a list is news for the package whose entries changed, and for no other (CMP-AUD-25)
        SettingsHardening.Announced first = SettingsHardening.Announced.next(null, "a.b/.X", 5000);
        check(first.changedFor("a.b"), "the first change since boot, to a package in the list");
        check(!first.changedFor("c.d"), "the first change since boot, to another package");
        SettingsHardening.Announced seen = SettingsHardening.Announced.seen("a.b/.X");
        SettingsHardening.Announced added = SettingsHardening.Announced.next(seen, "a.b/.X:c.d/.Y", 100);
        check(added.changedFor("c.d"), "its entry was added");
        check(!added.changedFor("a.b"), "another entry was added");
        SettingsHardening.Announced removed = SettingsHardening.Announced.next(added, "c.d/.Y", 5000);
        check(removed.changedFor("a.b"), "its entry was removed");
        check(!removed.changedFor("c.d"), "another entry was removed");
        SettingsHardening.Announced soon = SettingsHardening.Announced.next(removed, "c.d/.Y:e.f/.Z", 5999);
        check(soon.changedFor("a.b") && soon.changedFor("e.f") && !soon.changedFor("c.d"),
                "two changes within a second are compared as one");
        SettingsHardening.Announced later =
                SettingsHardening.Announced.next(soon, "c.d/.Y:e.f/.Z:g.h/.V", 6999);
        check(later.changedFor("g.h") && !later.changedFor("a.b"), "a second apart, they are two");
        check(SettingsHardening.Announced.next(seen, null, 100).changedFor("a.b"), "the list was emptied");
        SettingsHardening.Announced on = SettingsHardening.Announced.next(seen, "a.b/.X:c.d/.Y", 10000);
        SettingsHardening.Announced off = SettingsHardening.Announced.next(on, "a.b/.X", 10500);
        check(off.changedFor("c.d"), "an entry added and removed within a second is still news");
        check(!off.changedFor("a.b"), "an entry that stayed is no news");

        check(SettingsHardening.listContains("a.b,c.d", "c.d"), "second entry");
        check(SettingsHardening.listContains(" a.b , c.d ", "a.b"), "entries are trimmed");
        check(!SettingsHardening.listContains("a.bc,c.d", "a.b"), "no prefix match");
        check(!SettingsHardening.listContains("a.b", "a.b.c"), "no extension match");
        check(!SettingsHardening.listContains("", "a.b"), "empty list");
        check(!SettingsHardening.listContains(null, "a.b"), "null list");
        check(!SettingsHardening.listContains("a.b", null), "null package");
        for (String name : new String[] {"font_scale", "screen_brightness",
                "screen_brightness_mode", "zen_mode", "location_mode", "volume_music_speaker",
                "volume_ring", "mobile_data", "mobile_data1"}) {
            check(!withheld("system", name), "announced: " + name);
        }
        for (String name : new String[] {"adb_enabled", "device_name", "oblivios_loopback_app_ids",
                "volume", "mobile_data_always_on", "screen_brightness_float", "zen_mode_config_etag",
                "location_mode_x", "Volume_ring"}) {
            check(withheld("global", name), "withheld: " + name);
        }
        check(withheld("secure", "device_name"), "the secure table");
        check(withheld("config", "volume_ring"), "no key of the config table is announced");
        check(withheld("other", "font_scale"), "an unknown table is withheld");
        check(withheld("system", "font_scale", "x"), "a longer path is withheld");
        check(!SettingsHardening.isChangeWithheld(java.util.List.of()), "the root names no setting");
        check(!SettingsHardening.isChangeWithheld(java.util.List.of("global")), "a table names no key");
        check(SettingsHardening.listContains("10/a.b", 10, "a.b"), "a qualified entry");
        check(!SettingsHardening.listContains("10/a.b", 0, "a.b"), "another user's entry");
        check(!SettingsHardening.listContains("a.b", 10, "a.b"), "a bare entry names user 0 only");
        System.out.println("ok");
    }
}
