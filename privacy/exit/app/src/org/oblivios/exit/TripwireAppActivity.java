// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.UserHandle;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.MenuItem;
import android.widget.Toast;

import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;

import com.android.internal.compartments.CompartmentsAppPolicy;
import com.android.internal.tripwire.TripwireAppDetail;
import com.android.internal.tripwire.TripwireChannelRecord;
import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity;
import com.android.settingslib.widget.FooterPreference;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-app Tripwire page inside Compartments (ADR-449): shows observed and inferred
 * surface touches for one (userId, packageName) and offers one-tap switch to Substituted
 * with immediate Undo restoring the exact prior Compartments policy.
 */
public final class TripwireAppActivity extends CollapsingToolbarBaseActivity {
    static final String EXTRA_USER_ID = "org.oblivios.exit.TRIPWIRE_USER_ID";

    static Intent intentFor(Context ctx, int userId, String pkg) {
        return new Intent(ctx, TripwireAppActivity.class)
                .setData(Uri.fromParts("package", pkg, null))
                .putExtra(EXTRA_USER_ID, userId);
    }

    /** Returns a PackageManager scoped to {@code userId} so APP_SLOT icons/signatures resolve (TW-10). */
    static PackageManager packageManagerForUser(Context ctx, int userId) {
        if (userId <= 0) {
            return ctx.getPackageManager();
        }
        try {
            return ctx.createContextAsUser(UserHandle.of(userId), 0).getPackageManager();
        } catch (RuntimeException e) {
            return ctx.getPackageManager();
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.tripwire_app_activity);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public static final class AppFragment extends CalmPreferenceFragment {
        private static final String STATE_HAS_UNDO = "tw_has_undo";
        private static final String STATE_UNDO_PROFILE = "tw_undo_profile";
        private static final String STATE_UNDO_SENSORS = "tw_undo_sensors";
        private static final String STATE_UNDO_LOOPBACK = "tw_undo_loopback";
        private static final String STATE_UNDO_SETTINGS = "tw_undo_settings";
        private static final String STATE_UNDO_LOCATION = "tw_undo_location";
        private static final String STATE_UNDO_HAD_ENTRY = "tw_undo_had_entry";

        private TripwireClient tripwire;
        private ProfileClient profiles;
        private String pkg;
        private int userId;
        private TripwirePresenter.UndoSnapshot undoSnapshot;
        private final ProfileClient.Reader<Loaded> reader =
                new ProfileClient.Reader<>(this::read, this::render);

        private static final class Loaded {
            TripwireAppDetail detail;
            CompartmentsAppPolicy policy;
        }

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            Context ctx = requireContext();
            tripwire = TripwireClient.find();
            profiles = ProfileClient.find();
            Intent intent = requireActivity().getIntent();
            pkg = ExitAppActivity.packageOf(intent);
            userId = intent == null ? 0 : Math.max(0, intent.getIntExtra(EXTRA_USER_ID, 0));
            if (savedInstanceState != null && savedInstanceState.getBoolean(STATE_HAS_UNDO, false)) {
                undoSnapshot = TripwirePresenter.captureUndo(
                        savedInstanceState.getInt(STATE_UNDO_PROFILE),
                        savedInstanceState.getInt(STATE_UNDO_SENSORS),
                        savedInstanceState.getInt(STATE_UNDO_LOOPBACK),
                        savedInstanceState.getInt(STATE_UNDO_SETTINGS),
                        savedInstanceState.getInt(STATE_UNDO_LOCATION),
                        savedInstanceState.getBoolean(STATE_UNDO_HAD_ENTRY));
            }
            setPreferenceScreen(getPreferenceManager().createPreferenceScreen(ctx));
            if (pkg == null) {
                requireActivity().finish();
            }
        }

        @Override
        public void onSaveInstanceState(Bundle outState) {
            super.onSaveInstanceState(outState);
            if (undoSnapshot != null) {
                outState.putBoolean(STATE_HAS_UNDO, true);
                outState.putInt(STATE_UNDO_PROFILE, undoSnapshot.profile);
                outState.putInt(STATE_UNDO_SENSORS, undoSnapshot.sensors);
                outState.putInt(STATE_UNDO_LOOPBACK, undoSnapshot.loopback);
                outState.putInt(STATE_UNDO_SETTINGS, undoSnapshot.settings);
                outState.putInt(STATE_UNDO_LOCATION, undoSnapshot.location);
                outState.putBoolean(STATE_UNDO_HAD_ENTRY, undoSnapshot.hadEntry);
            }
        }

        @Override
        public void onStart() {
            super.onStart();
            if (pkg != null) {
                reader.run();
            }
        }

        private Loaded read() {
            Loaded l = new Loaded();
            l.detail = tripwire.getAppDetail(userId, pkg);
            l.policy = profiles.available() ? profiles.getAppForUser(userId, pkg) : null;
            return l;
        }

        private void render(Loaded l) {
            Context ctx = getContext();
            if (ctx == null || pkg == null) {
                return;
            }
            PreferenceScreen screen = getPreferenceScreen();
            screen.removeAll();

            PackageManager pm = packageManagerForUser(ctx, userId);
            CharSequence label = pkg;
            ApplicationInfo info = null;
            try {
                info = pm.getApplicationInfo(pkg, 0);
                label = pm.getApplicationLabel(info);
            } catch (PackageManager.NameNotFoundException ignored) {
                // Keep package name fallback.
            }
            boolean platformSigned = pm.checkSignatures(pkg, "android") == PackageManager.SIGNATURE_MATCH;

            String profileLabel = l.detail != null ? l.detail.profileLabel : null;
            CharSequence displayTitle;
            if (userId > 0) {
                if (profileLabel != null && !profileLabel.isEmpty()) {
                    displayTitle = getString(R.string.tripwire_profile_badge_label, label, profileLabel);
                } else {
                    displayTitle = getString(R.string.tripwire_profile_label, label, userId);
                }
            } else {
                displayTitle = label;
            }
            requireActivity().setTitle(displayTitle);

            Preference header = ExitSettingsActivity.note(ctx,
                    displayTitle,
                    identitySummary(ctx, l.policy, platformSigned));
            if (info != null) {
                header.setIcon(pm.getApplicationIcon(info));
            }
            screen.addPreference(header);

            PreferenceCategory obsCat = category(ctx, R.string.tripwire_observed_title);
            screen.addPreference(obsCat);
            TripwireChannelRecord[] channels = l.detail == null || l.detail.channels == null
                    ? new TripwireChannelRecord[0] : l.detail.channels;
            if (channels.length == 0) {
                obsCat.addPreference(ExitSettingsActivity.note(
                        ctx, null, getString(R.string.tripwire_no_activity)));
            } else {
                for (TripwireChannelRecord rec : channels) {
                    obsCat.addPreference(channelRow(ctx, rec));
                }
            }

            if (!platformSigned && l.policy != null) {
                PreferenceCategory actCat = category(ctx, R.string.tripwire_action_title);
                screen.addPreference(actCat);
                if (undoSnapshot != null) {
                    Preference undo = new Preference(ctx);
                    undo.setPersistent(false);
                    undo.setTitle(R.string.tripwire_undo_title);
                    undo.setSummary(R.string.tripwire_undo_summary);
                    undo.setOnPreferenceClickListener(x -> {
                        performUndo();
                        return true;
                    });
                    actCat.addPreference(undo);
                }
                int currentIdentity = effectiveIdentity(l.policy);
                if (TripwirePresenter.shouldOfferSubstituteAction(currentIdentity, false)) {
                    Preference sub = new Preference(ctx);
                    sub.setPersistent(false);
                    sub.setTitle(R.string.tripwire_substitute_title);
                    sub.setSummary(R.string.tripwire_substitute_summary);
                    sub.setOnPreferenceClickListener(x -> {
                        switchToSubstituted(l.policy);
                        return true;
                    });
                    actCat.addPreference(sub);
                } else {
                    Preference already = new Preference(ctx);
                    already.setPersistent(false);
                    already.setTitle(R.string.tripwire_already_substituted_title);
                    if (userId == 0) {
                        already.setSummary(R.string.tripwire_already_substituted_summary);
                        already.setIntent(ExitAppActivity.intentFor(ctx, pkg));
                    } else {
                        already.setSelectable(false);
                    }
                    actCat.addPreference(already);
                }
            }

            Preference clear = new Preference(ctx);
            clear.setPersistent(false);
            clear.setTitle(R.string.tripwire_clear_app_title);
            clear.setOnPreferenceClickListener(x -> {
                ProfileClient.write(() -> tripwire.clearApp(userId, pkg), ok -> reader.run());
                return true;
            });
            screen.addPreference(clear);

            FooterPreference footer = new FooterPreference(ctx);
            footer.setSummary(R.string.tripwire_app_footer);
            screen.addPreference(footer);
        }

        private static int effectiveIdentity(CompartmentsAppPolicy policy) {
            try {
                return ProfileRows.identityOf(
                        policy.profile, policy.sensors, policy.loopback, policy.settings, policy.location);
            } catch (IllegalArgumentException e) {
                return ProfileRows.IDENTITY_CUSTOM;
            }
        }

        private void switchToSubstituted(CompartmentsAppPolicy prior) {
            TripwirePresenter.UndoSnapshot captured = TripwirePresenter.captureUndo(
                    prior.profile, prior.sensors, prior.loopback, prior.settings, prior.location,
                    prior.configured);
            ProfileClient.write(() -> profiles.setProfileForUser(userId, pkg, ProfileRows.PROFILE_ISOLATED), ok -> {
                Context c = getContext();
                if (ok) {
                    undoSnapshot = captured;
                    if (c != null) {
                        Toast.makeText(c, R.string.tripwire_switched_toast, Toast.LENGTH_SHORT).show();
                    }
                }
                reader.run();
            });
        }

        private void performUndo() {
            TripwirePresenter.UndoSnapshot prior = undoSnapshot;
            if (prior == null) {
                return;
            }
            List<TripwirePresenter.RestoreStep> steps = TripwirePresenter.restoreSteps(prior);
            ProfileClient.write(() -> {
                for (TripwirePresenter.RestoreStep step : steps) {
                    boolean ok;
                    if (step.kind == TripwirePresenter.RestoreStep.KIND_CLEAR_APP) {
                        ok = profiles.clearAppForUser(userId, pkg);
                    } else if (step.kind == TripwirePresenter.RestoreStep.KIND_SET_PROFILE) {
                        ok = profiles.setProfileForUser(userId, pkg, step.arg1);
                    } else {
                        ok = profiles.setClassValueForUser(userId, pkg, step.arg1, step.arg2);
                    }
                    if (!ok) {
                        return false;
                    }
                }
                return true;
            }, ok -> {
                Context c = getContext();
                if (ok) {
                    undoSnapshot = null;
                    if (c != null) {
                        Toast.makeText(c, R.string.tripwire_undone_toast, Toast.LENGTH_SHORT).show();
                    }
                }
                reader.run();
            });
        }

        private CharSequence identitySummary(Context ctx, CompartmentsAppPolicy policy, boolean platformSigned) {
            if (platformSigned) {
                return getString(R.string.system_app_summary);
            }
            if (policy == null) {
                return null;
            }
            try {
                int id = ProfileRows.identityOf(
                        policy.profile, policy.sensors, policy.loopback, policy.settings, policy.location);
                CharSequence name = getString(id == ProfileRows.IDENTITY_CUSTOM
                        ? R.string.identity_custom : ProfileText.profileName(id));
                return getString(R.string.tripwire_identity_status, name);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        private Preference channelRow(Context ctx, TripwireChannelRecord rec) {
            CharSequence title = getString(channelTitleRes(rec.channel));
            CharSequence label = getString(TripwirePresenter.isInferred(rec.label)
                    ? R.string.tripwire_label_inferred : R.string.tripwire_label_observed);
            CharSequence ago = rec.lastSeenSec > 0L
                    ? DateUtils.getRelativeTimeSpanString(rec.lastSeenSec * 1000L,
                            System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                    : "";
            TripwirePresenter.ChannelDisplay d = TripwirePresenter.describeChannel(
                    rec.channel, rec.fgSessions, rec.bgSessions, rec.deniedAttempts, rec.decoyHits);
            List<CharSequence> parts = new ArrayList<>(5);
            parts.add(label);
            if (d.showBait) {
                parts.add(getResources().getQuantityString(
                        R.plurals.tripwire_bait_hits, d.decoyHits, d.decoyHits));
            }
            if (d.showSessions) {
                String sessions = getResources().getQuantityString(
                        R.plurals.tripwire_sessions, d.totalSessions, d.totalSessions);
                parts.add(d.bgSessions > 0
                        ? getString(R.string.tripwire_sessions_with_bg, sessions, d.bgSessions)
                        : sessions);
            }
            if (d.showDenied) {
                int pluralRes = d.isSilentClipboard
                        ? R.plurals.tripwire_silent_reads_denied
                        : R.plurals.tripwire_denied_attempts;
                parts.add(getResources().getQuantityString(pluralRes, d.deniedAttempts, d.deniedAttempts));
            }
            if (ago.length() > 0) {
                parts.add(ago);
            }
            return ExitSettingsActivity.note(ctx, title, TextUtils.join(" · ", parts));
        }

        private static int channelTitleRes(int channel) {
            switch (channel) {
                case 0: return R.string.tripwire_ch_location;
                case 1: return R.string.tripwire_ch_wifi;
                case 2: return R.string.tripwire_ch_bluetooth;
                case 3: return R.string.tripwire_ch_installed_apps;
                case 4: return R.string.tripwire_ch_microphone;
                case 5: return R.string.tripwire_ch_camera;
                case 6: return R.string.tripwire_ch_accessibility;
                case 7: return R.string.tripwire_ch_contacts;
                case 8: return R.string.tripwire_ch_call_log;
                case 9: return R.string.tripwire_ch_messages;
                case 10: return R.string.tripwire_ch_calendar;
                case 11: return R.string.tripwire_ch_clipboard_silent;
                case 12: return R.string.tripwire_ch_clipboard_paste;
                case 13: return R.string.tripwire_ch_passwords;
                case 14: return R.string.tripwire_ch_photos;
                case 15: return R.string.tripwire_ch_documents;
                case 16: return R.string.tripwire_ch_storage_bait;
                default: return R.string.tripwire_title;
            }
        }

        private static PreferenceCategory category(Context ctx, int title) {
            PreferenceCategory c = new PreferenceCategory(ctx);
            c.setPersistent(false);
            c.setTitle(title);
            return c;
        }
    }
}
