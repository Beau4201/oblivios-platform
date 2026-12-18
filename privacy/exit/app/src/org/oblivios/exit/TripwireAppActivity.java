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
import android.view.View;
import android.widget.Toast;

import androidx.fragment.app.FragmentActivity;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.android.internal.compartments.CompartmentsAppPolicy;
import com.android.internal.tripwire.TripwireAppDetail;
import com.android.internal.tripwire.TripwireChannelRecord;
import com.google.android.setupcompat.template.FooterBarMixin;
import com.google.android.setupcompat.template.FooterButton;
import com.google.android.setupdesign.GlifPreferenceLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-app Tripwire page inside Compartments (ADR-449): shows observed and inferred
 * surface touches for one (userId, packageName) and offers one-tap switch to Substituted
 * with immediate Undo restoring the exact prior Compartments policy. The two actions of the page are the bar at the bottom.
 */
public final class TripwireAppActivity extends FragmentActivity {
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
            return AndroidPlatform.contextAsUser(ctx, UserHandle.of(userId)).getPackageManager();
        } catch (RuntimeException e) {
            return ctx.getPackageManager();
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.tripwire_app_activity);
    }

    static int channelTitleRes(int channel) {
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

    public static final class AppFragment extends SetupPageFragment {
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
        /** The primary button of the bar; hidden until the page knows that the app can be switched to Substituted. */
        private FooterButton substituteButton;
        private final ProfileClient.Reader<Loaded> reader =
                new ProfileClient.Reader<>(this::read, this::render);

        private static final class Loaded {
            TripwireAppDetail detail;
            CompartmentsAppPolicy policy;
            boolean appSlot;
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
        public void onViewCreated(View view, Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            Context ctx = requireContext();
            FooterBarMixin bar = ((GlifPreferenceLayout) view).getMixin(FooterBarMixin.class);
            FooterButton clear = new FooterButton.Builder(ctx)
                    .setText(R.string.tripwire_clear_app_title)
                    .setListener(v -> ProfileClient.write(() -> tripwire.clearApp(userId, pkg), ok -> reader.run()))
                    .setButtonType(FooterButton.ButtonType.OTHER)
                    .setTheme(com.google.android.setupdesign.R.style.SudGlifButton_Secondary)
                    .build();
            substituteButton = new FooterButton.Builder(ctx)
                    .setText(R.string.tripwire_substitute_title)
                    .setButtonType(FooterButton.ButtonType.OTHER)
                    .setTheme(com.google.android.setupdesign.R.style.SudGlifButton_Primary)
                    .build();
            substituteButton.setVisibility(View.GONE);  // render() shows it when the app can be switched
            bar.setSecondaryButton(clear);
            bar.setPrimaryButton(substituteButton);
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
            if (userId > 0) {
                Context ctx = getContext();
                if (ctx != null) {
                    try {
                        android.os.UserManager um = AndroidPlatform.contextAsUser(ctx, UserHandle.of(userId))
                                .getSystemService(android.os.UserManager.class);
                        l.appSlot = AppProfilesClient.isAppSlotProfile(um);
                    } catch (RuntimeException ignored) {
                    }
                }
            }
            return l;
        }

        private void render(Loaded l) {
            Context ctx = getContext();
            if (ctx == null || pkg == null || getView() == null) {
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

            header(info != null ? pm.getApplicationIcon(info) : ctx.getDrawable(R.drawable.ic_eye_24),
                    getString(R.string.tripwire_app_headline, displayTitle));
            description(identitySummary(ctx, l.policy, platformSigned));

            PreferenceCategory obsCat = category(ctx, R.string.tripwire_touched_title);
            screen.addPreference(obsCat);
            TripwireChannelRecord[] channels = l.detail == null || l.detail.channels == null
                    ? new TripwireChannelRecord[0] : l.detail.channels;
            boolean inferred = false;
            if (channels.length == 0) {
                obsCat.addPreference(ExitSettingsActivity.note(
                        ctx, null, getString(R.string.tripwire_no_activity)));
            } else {
                for (TripwireChannelRecord rec : channels) {
                    obsCat.addPreference(channelRow(ctx, rec));
                    inferred |= TripwirePresenter.isInferred(rec.label);
                }
            }
            PreferenceCategory known = group(ctx);
            screen.addPreference(known);
            known.addPreference(ExitSettingsActivity.note(ctx, R.drawable.ic_info_24, R.string.tripwire_known_title,
                    inferred ? R.string.tripwire_known_inferred_text : R.string.tripwire_known_text));

            // A platform-signed app accepts no decoy (ADR-211), and the page shows the rows only when the service answered.
            if (!platformSigned && l.detail != null && l.detail.decoyModes != null
                    && l.detail.decoyModes.length == TripwirePresenter.SURFACE_COUNT) {
                decoyRows(ctx, screen, l.detail.decoyModes);
            }

            boolean offerSubstitute = false;
            if (!platformSigned && l.policy != null) {
                PreferenceCategory actCat = group(ctx);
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
                    offerSubstitute = true;
                } else {
                    Preference already = new Preference(ctx);
                    already.setPersistent(false);
                    already.setTitle(R.string.tripwire_already_substituted_title);
                    if (userId == 0 || l.appSlot) {
                        already.setSummary(R.string.tripwire_already_substituted_summary);
                        already.setIntent(ExitAppActivity.intentFor(ctx, userId, pkg));
                    } else {
                        already.setSelectable(false);
                    }
                    actCat.addPreference(already);
                }
                if (actCat.getPreferenceCount() == 0) {
                    screen.removePreference(actCat);  // an empty card is no row
                }
            }

            // The bar of the page: "Clear activity" on the left, "Give substitute data" on the right when it is offered.
            substituteButton.setVisibility(offerSubstitute ? View.VISIBLE : View.GONE);
            substituteButton.setOnClickListener(v -> switchToSubstituted(l.policy));
        }

        /**
         * The decoy rows of this app: People and Clipboard, each a switch that writes an explicit mode. A region without the
         * country packs shows both as unavailable, and the app then sees the real data (ADR-470, ADR-471).
         */
        private void decoyRows(Context ctx, PreferenceScreen screen, int[] modes) {
            boolean region = TripwirePresenter.decoyRegionAvailable(AndroidPlatform.decoyCountry(ctx));
            PreferenceCategory cat = category(ctx, R.string.tripwire_decoys_title);
            screen.addPreference(cat);
            cat.addPreference(decoyRow(ctx, TripwirePresenter.ICON_CONTACTS, R.string.tripwire_people_title,
                    TripwirePresenter.decoyRowState(region, modes[TripwirePresenter.SURFACE_PEOPLE]),
                    R.string.tripwire_people_on_summary, R.string.tripwire_people_off_summary,
                    R.string.tripwire_people_unavailable_summary, TripwirePresenter.SURFACE_PEOPLE));
            cat.addPreference(decoyRow(ctx, TripwirePresenter.ICON_CLIPBOARD, R.string.tripwire_clipboard_title,
                    TripwirePresenter.decoyRowState(region, modes[TripwirePresenter.SURFACE_SECRETS]),
                    R.string.tripwire_clipboard_on_summary, R.string.tripwire_clipboard_off_summary,
                    R.string.tripwire_clipboard_unavailable_summary, TripwirePresenter.SURFACE_SECRETS));
            if (region) {
                PreferenceCategory limits = group(ctx);
                screen.addPreference(limits);
                limits.addPreference(ExitSettingsActivity.note(ctx, R.drawable.ic_info_24,
                        R.string.tripwire_people_limits_title, R.string.tripwire_people_limits_text));
                limits.addPreference(ExitSettingsActivity.note(ctx, R.drawable.ic_info_24,
                        R.string.tripwire_clipboard_limits_title, R.string.tripwire_clipboard_limits_text));
            }
        }

        private Preference decoyRow(Context ctx, int iconKind, int title, int state, int onSummary, int offSummary,
                int unavailableSummary, int surface) {
            SwitchPreferenceCompat row = new SwitchPreferenceCompat(ctx);
            row.setPersistent(false);
            row.setIcon(ChannelIcons.drawable(iconKind));
            row.setTitle(title);
            row.setChecked(state == TripwirePresenter.ROW_ON);
            row.setEnabled(state != TripwirePresenter.ROW_UNAVAILABLE);
            row.setSummary(state == TripwirePresenter.ROW_ON ? onSummary
                    : state == TripwirePresenter.ROW_OFF ? offSummary : unavailableSummary);
            row.setOnPreferenceChangeListener((p, v) -> {
                int mode = TripwirePresenter.decoyModeToSet((Boolean) v);
                ProfileClient.write(() -> tripwire.setAppDecoyMode(userId, pkg, surface, mode), ok -> reader.run());
                return false;
            });
            return row;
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
            CharSequence ago = rec.lastSeenSec > 0L
                    ? DateUtils.getRelativeTimeSpanString(rec.lastSeenSec * 1000L,
                            System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                    : "";
            TripwirePresenter.ChannelDisplay d = TripwirePresenter.describeChannel(
                    rec.channel, rec.fgSessions, rec.bgSessions, rec.deniedAttempts, rec.decoyHits);
            List<CharSequence> parts = new ArrayList<>(5);
            if (ago.length() > 0) {
                parts.add(ago);
            }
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
            if (TripwirePresenter.isInferred(rec.label)) {
                parts.add(getString(R.string.tripwire_label_inferred));
            }
            int icon = ChannelIcons.drawable(TripwirePresenter.channelIcon(rec.channel));
            return ExitSettingsActivity.note(ctx, icon, title, TextUtils.join(getString(R.string.list_separator), parts));
        }

        private static PreferenceCategory category(Context ctx, int title) {
            PreferenceCategory c = new PreferenceCategory(ctx);
            c.setPersistent(false);
            c.setTitle(title);
            return c;
        }
    }
}
