// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.android.internal.compartments.CompartmentsAppPolicy;
import com.android.internal.tripwire.TripwireSettings;
import com.android.settingslib.widget.ButtonPreference;

import java.util.List;

/**
 * The "Compartments" entry under Network &amp; internet (a preference of the Settings app that starts this activity): the one-time
 * consent, the default device identity and the list of apps, the hidden-address switch, the hosts that the speed guard shows an
 * address to for now (with "Hide again"), the warnings, and the hosts the user showed an address to (ADR-209). It is built like
 * the pages of the Settings app (the collapsing toolbar, the preference widgets and the theme of SettingsLib, as the Updater
 * does); the fragment only draws what {@link Presenter} lists and posts each change to {@link ExitRuntime}.
 */
public final class ExitSettingsActivity extends PageActivity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.settings_activity);
    }

    /** A line that shows text and is not a control. */
    static Preference note(Context ctx, CharSequence title, CharSequence summary) {
        Preference p = new Preference(ctx);
        p.setPersistent(false);
        p.setSelectable(false);
        if (title != null) {
            p.setTitle(title);
        }
        if (summary != null) {
            p.setSummary(summary);
        }
        return p;
    }

    /** A line that shows text with an icon and is not a control: a "how it works" row of the setup screens. */
    static Preference note(Context ctx, int icon, int title, int summary) {
        return note(ctx, icon, ctx.getText(title), ctx.getText(summary));
    }

    static Preference note(Context ctx, int icon, CharSequence title, CharSequence summary) {
        Preference p = note(ctx, title, summary);
        p.setIcon(icon);
        return p;
    }

    public static final class MainFragment extends SettingsPageFragment implements ExitRuntime.Listener {
        private final Handler main = new Handler(Looper.getMainLooper());
        private ExitRuntime rt;
        private CompanyNames names;
        private AppIndex index = AppIndex.EMPTY;
        private boolean consentChoice = true;
        /** What the screen was built from: it is built again only when this changes, and refreshed in place otherwise. */
        private String built = "";
        private Preference appsPref;
        private Preference overridesPref;
        /** The hide-my-address switch; null while the consent screen is shown. */
        private SwitchPreferenceCompat switchPref;
        /** The row of the default for new apps; null when the page has no identity group. */
        private Preference defaultPref;
        private ProfileClient profiles;
        private TripwireClient tripwire;
        /** The Tripwire overview and settings rows; null when the service is absent. */
        private Preference tripwireOverviewPref;
        private Preference tripwireSettingsPref;
        /** The defaults of the service as the last read reported them (X1, G8); null until the first read ends. */
        private Defaults loaded;
        private final ProfileClient.Reader<Defaults> reader = new ProfileClient.Reader<>(this::read, v -> {
            loaded = v;
            render();
        });

        private static final class Defaults {
            /** Null when the service cannot say. */
            CompartmentsAppPolicy policy;
            boolean tripwireAvailable;
            int tripwireActiveApps;
            int tripwireBaitHits;
            TripwireSettings tripwireSettings;
        }

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            Context ctx = requireContext();
            rt = ExitRuntime.get(ctx);
            names = rt.companyNames();
            profiles = ProfileClient.find();
            tripwire = TripwireClient.find();
            setPreferenceScreen(getPreferenceManager().createPreferenceScreen(ctx));
            AppIndex.load(ctx, main, i -> {
                index = i;
                built = "";
                render();
            });
        }

        @Override
        public void onViewCreated(View view, Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            built = "";  // a new view draws its rows and its sentence again
        }

        @Override
        public void onStart() {
            super.onStart();
            rt.setListener(this);
            reader.run();  // the default for new apps may have changed on the page that was open
            render();
        }

        @Override
        public void onStop() {
            rt.clearListener(this);
            super.onStop();
        }

        @Override
        public void onChanged(ExitRuntime.Snapshot s) {
            main.post(this::render);
        }

        /** Runs on the worker thread. */
        private Defaults read() {
            Defaults d = new Defaults();
            d.policy = profiles.available() ? profiles.getDefaults() : null;
            if (tripwire.available()) {
                TripwireSettings ts = tripwire.getSettings();
                if (ts != null) {
                    d.tripwireAvailable = true;
                    d.tripwireSettings = ts;
                    List<TripwirePresenter.OverviewItem> items = tripwire.getOverview();
                    TripwirePresenter.OverviewPartition part = TripwirePresenter.partitionOverview(items);
                    d.tripwireActiveApps = part.baitHits.size() + part.recent.size();
                    int hits = 0;
                    for (TripwirePresenter.OverviewItem item : part.baitHits) {
                        hits += item.decoyHits;
                    }
                    d.tripwireBaitHits = hits;
                }
            }
            return d;
        }

        private void render() {
            Context ctx = getContext();
            if (ctx == null || rt == null) {
                return;
            }
            ExitRuntime.Snapshot s = rt.snapshot();
            PreferenceScreen screen = getPreferenceScreen();
            if (!rt.runsHere() || s == null) {
                if (!"owner".equals(built)) {
                    reset(screen);
                    screen.addPreference(note(ctx, null, getString(R.string.owner_only)));
                    built = "owner";
                }
                return;
            }
            if (loaded == null) {
                return;  // the first read of the service ends soon and renders again
            }
            String shape = shapeOf(s);
            if (!shape.equals(built)) {
                build(ctx, screen, s);
                built = shape;
            }
            refresh(s);
        }

        private String shapeOf(ExitRuntime.Snapshot s) {
            StringBuilder k = new StringBuilder();
            k.append(s.consent).append('|').append(s.choices.damaged());
            for (Policy.Warning w : Policy.Warning.values()) {
                if (s.status.warnings.contains(w)) {
                    k.append('|').append(w.name());
                }
            }
            for (Status.Promoted q : Presenter.ownerPromotions(s.status.promotions, index.users())) {
                k.append('|').append(q.uid).append(':').append(q.company);
            }
            k.append('|').append(index.listed.size()).append('|').append(loaded.policy != null)
                    .append('|').append(loaded.tripwireAvailable);
            return k.toString();
        }

        private void build(Context ctx, PreferenceScreen screen, ExitRuntime.Snapshot s) {
            reset(screen);
            switchPref = null;
            defaultPref = null;
            appsPref = null;
            overridesPref = null;
            tripwireOverviewPref = null;
            tripwireSettingsPref = null;
            if (s.consent == Consent.UNSET) {
                // ADR-484, page 2: the sentence as intro, the switch, the long explanation as footer. The Continue is a button
                // row after the footer: Settings has no pinned primary button on a preference page (open point of the design).
                title(getText(R.string.consent_title));
                intro(R.string.consent_text);
                PreferenceCategory ask = group(ctx);
                screen.addPreference(ask);
                SwitchPreferenceCompat choice = new SwitchPreferenceCompat(ctx);
                choice.setPersistent(false);
                choice.setTitle(R.string.consent_switch);
                choice.setIcon(R.drawable.ic_globe_24);
                choice.setChecked(consentChoice);
                choice.setOnPreferenceChangeListener((p, v) -> {
                    consentChoice = (Boolean) v;
                    return true;
                });
                ask.addPreference(choice);
                screen.addPreference(footer(ctx, getText(R.string.consent_footer)));
                ButtonPreference go = new ButtonPreference(ctx);
                go.setTitle(R.string.consent_confirm);
                go.setOnClickListener(v -> rt.setConsent(consentChoice ? Consent.ON : Consent.OFF));
                screen.addPreference(go);
            } else {
                buildMain(ctx, screen, s);
            }
        }

        /**
         * The page as the reference shows it (ADR-484, page 1): the intro line, the default identity and the apps, Tripwire and the
         * network address under their headings, then what Compartments does not hide. An image without the policy service has no
         * identity words: only the network address, with the list of apps in its group.
         */
        private void buildMain(Context ctx, PreferenceScreen screen, ExitRuntime.Snapshot s) {
            title(getText(R.string.app_name));  // the consent page has a title of its own
            CompartmentsAppPolicy defaults = loaded.policy;
            boolean identity = defaults != null;
            intro(identity ? R.string.compartments_intro : R.string.masked_summary);
            if (identity) {
                PreferenceCategory group = group(ctx);
                screen.addPreference(group);
                defaultPref = row(ctx, R.drawable.ic_shield_24, R.string.identity_defaults_profile);
                defaultPref.setIntent(ExitIdentityActivity.intentForDefaults(ctx));
                group.addPreference(defaultPref);
                appsPref = appsRow(ctx);
                appsPref.setSummary(R.string.apps_identity_summary);
                group.addPreference(appsPref);
            }

            if (loaded.tripwireAvailable) {
                PreferenceCategory tw = group(ctx, R.string.tripwire_title);
                screen.addPreference(tw);
                tripwireOverviewPref = row(ctx, R.drawable.ic_eye_24, R.string.tripwire_overview_title);
                tripwireOverviewPref.setIntent(new Intent(ctx, TripwireOverviewActivity.class));
                tw.addPreference(tripwireOverviewPref);
                tripwireSettingsPref = row(ctx, R.drawable.ic_clock_24, R.string.tripwire_settings_title);
                tripwireSettingsPref.setIntent(new Intent(ctx, TripwireSettingsActivity.class));
                tw.addPreference(tripwireSettingsPref);
            }

            PreferenceCategory network = group(ctx, R.string.address_title);
            screen.addPreference(network);
            switchPref = new SwitchPreferenceCompat(ctx);
            switchPref.setPersistent(false);
            switchPref.setTitle(R.string.masked_title);
            switchPref.setIcon(R.drawable.ic_globe_24);
            switchPref.setOnPreferenceChangeListener((p, v) -> {
                ExitRuntime.Snapshot now = rt.snapshot();
                if (now != null && (Boolean) v != (now.consent == Consent.ON)) {
                    rt.setConsent((Boolean) v ? Consent.ON : Consent.OFF);
                }
                return true;
            });
            network.addPreference(switchPref);
            for (Policy.Warning w : Policy.Warning.values()) {
                if (s.status.warnings.contains(w)) {
                    network.addPreference(note(ctx, null, getString(warningText(w))));
                }
            }
            if (s.choices.damaged()) {
                network.addPreference(note(ctx, null, getString(R.string.warn_damaged)));
            }
            overridesPref = row(ctx, R.drawable.ic_check_24, R.string.overrides_title);
            overridesPref.setIntent(new Intent(ctx, ExitOverridesActivity.class));
            network.addPreference(overridesPref);
            if (!identity) {
                appsPref = appsRow(ctx);
                network.addPreference(appsPref);
            }
            if (identity) {
                PreferenceCategory hidden = group(ctx);
                screen.addPreference(hidden);
                Preference visible = row(ctx, R.drawable.ic_info_24, R.string.identity_visible_title);
                visible.setSummary(R.string.identity_visible_summary);
                visible.setIntent(new Intent(ctx, ExitVisibleActivity.class));
                hidden.addPreference(visible);
            }

            List<Status.Promoted> ownPromotions = Presenter.ownerPromotions(s.status.promotions, index.users());
            if (!ownPromotions.isEmpty()) {
                PreferenceCategory promoted = group(ctx);
                promoted.setTitle(R.string.promoted_title);
                screen.addPreference(promoted);
                promoted.addPreference(note(ctx, null, getString(R.string.promoted_summary)));
                for (Status.Promoted q : ownPromotions) {
                    promoted.addPreference(promotedRow(ctx, q));
                }
            }
        }

        private Preference appsRow(Context ctx) {
            Preference p = row(ctx, R.drawable.ic_apps_24, R.string.apps_title);
            p.setIntent(new Intent(ctx, ExitAppsActivity.class));
            return p;
        }

        /** The values that change often, set in place so that the list does not flicker when the status is polled. */
        private void refresh(ExitRuntime.Snapshot s) {
            if (switchPref != null) {
                // D4: an error is the summary of the switch, its detail only on a debug build
                boolean failing = s.status.lastError != null && s.status.phase != Status.Phase.RUNNING;
                switchPref.setSummary(failing ? getString(R.string.status_error_title) + "\n" + errorText(s.status.lastError)
                        : statusSummary(s.status));
                boolean on = s.consent == Consent.ON;
                if (switchPref.isChecked() != on) {
                    switchPref.setChecked(on);
                }
            }
            if (defaultPref != null) {
                CompartmentsAppPolicy d = loaded.policy;
                defaultPref.setSummary(d == null ? null : getString(ProfileText.profileName(d.profile)));
            }
            if (defaultPref == null && appsPref != null) {
                int tor = s.choices.torApps(0).size();  // PS-24: user 0 is told nothing of another user
                int open = s.choices.openApps(0).size();
                appsPref.setSummary(tor == 0 && open == 0 ? getString(R.string.apps_summary_none) : getString(R.string.apps_summary, tor, open));
            }
            if (overridesPref != null) {
                int allowed = Presenter.overrideRows(s.choices, index.users(), names).size();
                overridesPref.setSummary(allowed == 0 ? getString(R.string.overrides_none) : getString(R.string.overrides_summary, allowed));
            }
            if (tripwireOverviewPref != null) {
                if (loaded.tripwireBaitHits > 0) {
                    String hits = getResources().getQuantityString(
                            R.plurals.tripwire_bait_hits, loaded.tripwireBaitHits, loaded.tripwireBaitHits);
                    tripwireOverviewPref.setSummary(getString(
                            R.string.tripwire_overview_summary_bait, hits, loaded.tripwireActiveApps));
                } else {
                    tripwireOverviewPref.setSummary(getString(
                            R.string.tripwire_overview_summary_clean, loaded.tripwireActiveApps));
                }
            }
            if (tripwireSettingsPref != null) {
                TripwireSettings ts = loaded.tripwireSettings;
                CharSequence mode = ts != null && ts.historyEnabled
                        ? getString(R.string.tripwire_mode_history, ts.retentionDays)
                        : getString(R.string.tripwire_mode_memory);
                // Slice 1: show memory/history mode only; invisible bait is Slice 3 (TW-04).
                tripwireSettingsPref.setSummary(mode);
            }
        }

        /** What went wrong, in plain words; the name of the exception only where the image is a debug build. */
        private String errorText(String lastError) {
            String plain = getString(R.string.status_error);
            // Build.IS_DEBUGGABLE is not in the SDK the app builds against; the build type says the same.
            boolean debug = "userdebug".equals(Build.TYPE) || "eng".equals(Build.TYPE);
            return debug ? plain + "\n" + getString(R.string.status_error_detail, lastError) : plain;
        }

        private String statusSummary(Status st) {
            switch (st.phase) {
                case RUNNING:
                    return getString(R.string.status_running_summary);
                case CONNECTING:
                    return getString(R.string.status_connecting_summary);
                case PAUSED:
                    return getString(R.string.status_paused_summary);
                default:
                    return getString(R.string.status_idle_summary);
            }
        }

        /** One company that the speed guard shows an address to for now; a tap hides it again. */
        private Preference promotedRow(Context ctx, Status.Promoted q) {
            String name = names.nameOf(q.company);
            String company = name != null ? name : getString(R.string.notif_unknown_company);
            Preference p = new Preference(ctx);
            p.setPersistent(false);
            p.setTitle(getString(R.string.override_row, index.labelOfUid(q.uid, getString(R.string.promoted_unknown_app)), company));
            p.setSummary(R.string.override_remove);
            p.setOnPreferenceClickListener(x -> {
                rt.release(q.uid, q.company);
                return true;
            });
            return p;
        }

        private static int warningText(Policy.Warning w) {
            switch (w) {
                case VPN_ACTIVE:
                    return R.string.warn_vpn;
                case PRIVATE_DNS_LIMITED:
                    return R.string.warn_dns;
                case MASK_TIER_OFF_TOO_MANY_APPS:
                    return R.string.warn_masks_off;
                case TOO_MANY_OPEN_APPS:
                    return R.string.warn_too_many_open;
                default:
                    return R.string.warn_too_many;
            }
        }
    }
}
