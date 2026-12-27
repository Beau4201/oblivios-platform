// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.UserHandle;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.ContextThemeWrapper;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.Toast;

import androidx.fragment.app.Fragment;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.android.internal.compartments.CompartmentsAppPolicy;
import com.android.internal.tripwire.TripwireAppDetail;
import com.android.internal.tripwire.TripwireChannelRecord;
import com.google.android.material.snackbar.Snackbar;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-app Tripwire page inside Compartments (ADR-449, ADR-484): built like App info of Settings. The head shows the app's own
 * logo and name; the rows say what the app touched (Observed or Inferred), offer one tap to Substituted, and show the decoys of
 * the app. Undo is a row at the top and a Snackbar action only after a change, restoring the exact prior Compartments policy;
 * Clear activity and How Tripwire works are in the menu of the toolbar.
 */
public final class TripwireAppActivity extends PageActivity {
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

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.tripwire_app_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.tripwire_how) {
            startActivity(new Intent(this, TripwireHowActivity.class));
            return true;
        }
        if (item.getItemId() == R.id.tripwire_clear_app) {
            Fragment page = getSupportFragmentManager().findFragmentById(R.id.fragment_container_view);
            if (page instanceof AppFragment) {
                ((AppFragment) page).clearActivity();
            }
            return true;
        }
        return super.onOptionsItemSelected(item);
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

    public static final class AppFragment extends SettingsPageFragment {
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
        public void onStart() {
            super.onStart();
            if (pkg != null) {
                reader.run();
            }
        }

        /** The menu item Clear activity: the records of this app go, the page is read again. */
        void clearActivity() {
            if (pkg != null) {
                ProfileClient.write(() -> tripwire.clearApp(userId, pkg), ok -> reader.run());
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
            reset(screen);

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
            Drawable logo = info != null ? pm.getApplicationIcon(info) : ctx.getDrawable(R.drawable.ic_eye_24);
            screen.addPreference(new AppHeaderPreference(ctx, logo, displayTitle, headerLine(l.detail)));

            // Undo is no standing action: it is a row at the top only after a change (ADR-484).
            if (undoSnapshot != null && !platformSigned && l.policy != null) {
                PreferenceCategory undoGroup = group(ctx);
                screen.addPreference(undoGroup);
                Preference undo = row(ctx, R.drawable.ic_undo_24, R.string.tripwire_undo_title);
                undo.setSummary(getString(R.string.tripwire_undo_restore, undoTargetName()));
                undo.setOnPreferenceClickListener(x -> {
                    performUndo();
                    return true;
                });
                undoGroup.addPreference(undo);
            }

            PreferenceCategory obsCat = group(ctx, R.string.tripwire_touched_title);
            screen.addPreference(obsCat);
            TripwireChannelRecord[] channels = l.detail == null || l.detail.channels == null
                    ? new TripwireChannelRecord[0] : l.detail.channels;
            boolean inferred = false;
            boolean media = false;
            if (channels.length == 0) {
                obsCat.addPreference(ExitSettingsActivity.note(
                        ctx, null, getString(R.string.tripwire_no_activity)));
            } else {
                for (TripwireChannelRecord rec : channels) {
                    obsCat.addPreference(channelRow(ctx, rec));
                    inferred |= TripwirePresenter.isInferred(rec.label);
                    media |= TripwirePresenter.isMediaChannel(rec.channel);
                }
            }

            if (!platformSigned && l.detail != null && TripwirePresenter.hasUpdateFindings(
                    l.detail.newPermissions, l.detail.newChannels, l.detail.newBackgroundChannels)) {
                updateRows(ctx, screen, l.detail);
            }

            // Substitute media is Storage Scopes of the platform, reached through App info (ADR-472 point 3).
            if (!platformSigned && userId == 0 && media) {
                PreferenceCategory mediaGroup = group(ctx);
                screen.addPreference(mediaGroup);
                Preference scopes = row(ctx, R.drawable.ic_shield_24, R.string.tripwire_media_title);
                scopes.setSummary(R.string.tripwire_media_summary);
                scopes.setIntent(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", pkg, null)));
                mediaGroup.addPreference(scopes);
            }

            if (platformSigned) {
                PreferenceCategory system = group(ctx);
                screen.addPreference(system);
                system.addPreference(ExitSettingsActivity.note(ctx, null, getString(R.string.system_app_summary)));
            } else if (l.policy != null) {
                actions(ctx, screen, l, label);
            }

            // A platform-signed app accepts no decoy (ADR-211), and the page shows the rows only when the service answered.
            boolean region = TripwirePresenter.decoyRegionAvailable(AndroidPlatform.decoyCountry(ctx));
            if (!platformSigned && l.detail != null && l.detail.decoyModes != null
                    && l.detail.decoyModes.length == TripwirePresenter.SURFACE_COUNT) {
                decoyRows(ctx, screen, l.detail.decoyModes, region, l.detail.contactScopes);
            }

            if (!platformSigned && l.policy != null) {
                PreferenceCategory identityGroup = group(ctx);
                screen.addPreference(identityGroup);
                Preference id = row(ctx, R.drawable.ic_shield_24, R.string.identity_title);
                id.setSummary(identityName(l.policy));
                if (userId == 0 || l.appSlot) {
                    id.setIntent(ExitIdentityActivity.intentForApp(ctx, userId, pkg));
                } else {
                    id.setSelectable(false);
                }
                identityGroup.addPreference(id);
            }

            screen.addPreference(footer(ctx, getText(inferred
                    ? R.string.tripwire_known_inferred_footer : R.string.tripwire_known_footer)));
            if (!platformSigned && region && l.detail != null && l.detail.decoyModes != null
                    && l.detail.decoyModes.length == TripwirePresenter.SURFACE_COUNT) {
                // What the app can notice of a decoy: kept as footers, the reference draws no such text (ADR-470, ADR-471).
                screen.addPreference(footer(ctx, getString(R.string.tripwire_limits_footer,
                        getString(R.string.tripwire_people_limits_title), getString(R.string.tripwire_people_limits_text))));
                screen.addPreference(footer(ctx, getString(R.string.tripwire_limits_footer,
                        getString(R.string.tripwire_clipboard_limits_title), getString(R.string.tripwire_clipboard_limits_text))));
            }
        }

        /** What the last update newly asks or touches, each with how it is known (design 5.6). */
        private void updateRows(Context ctx, PreferenceScreen screen, TripwireAppDetail d) {
            PreferenceCategory cat = group(ctx, R.string.tripwire_update_title);
            screen.addPreference(cat);
            PackageManager pm = ctx.getPackageManager();
            for (String permission : d.newPermissions) {
                CharSequence name = permission;
                try {
                    name = pm.getPermissionInfo(permission, 0).loadLabel(pm);
                } catch (PackageManager.NameNotFoundException ignored) {
                    // The permission is defined by an app of another user: its name stays.
                }
                cat.addPreference(ExitSettingsActivity.note(ctx,
                        R.drawable.ic_shield_24, name,
                        getString(R.string.tripwire_update_asks)));
            }
            for (int channel : d.newChannels) {
                cat.addPreference(updateRow(ctx, channel, R.string.tripwire_update_new_access));
            }
            for (int channel : d.newBackgroundChannels) {
                cat.addPreference(updateRow(ctx, channel, R.string.tripwire_update_background));
            }
            Preference dismiss = row(ctx, R.drawable.ic_check_24, R.string.tripwire_update_dismiss);
            dismiss.setOnPreferenceClickListener(x -> {
                ProfileClient.write(() -> tripwire.dismissUpdate(userId, pkg), ok -> reader.run());
                return true;
            });
            cat.addPreference(dismiss);
            // ADR-512: a finding expires with the history it was compared with, and the page says so
            cat.addPreference(footer(ctx, getText(R.string.tripwire_update_kept)));
        }

        private Preference updateRow(Context ctx, int channel, int summary) {
            return ExitSettingsActivity.note(ctx,
                    ChannelIcons.drawable(TripwirePresenter.channelIcon(channel)),
                    getString(channelTitleRes(channel)), getString(summary));
        }

        /** "2 sessions, 2 in background", or the empty line, under the name of the app. */
        private CharSequence headerLine(TripwireAppDetail d) {
            if (d == null || d.totalSessions <= 0) {
                return getString(R.string.tripwire_app_row_empty);
            }
            String sessions = getResources().getQuantityString(R.plurals.tripwire_sessions, d.totalSessions, d.totalSessions);
            return d.bgSessions > 0 ? getString(R.string.tripwire_app_row_summary_bg, sessions, d.bgSessions) : sessions;
        }

        /** One tap to Substituted, with what happens in the row itself, or the row that says it already is (ADR-484). */
        private void actions(Context ctx, PreferenceScreen screen, Loaded l, CharSequence label) {
            PreferenceCategory actCat = group(ctx, R.string.tripwire_actions_title);
            screen.addPreference(actCat);
            if (TripwirePresenter.shouldOfferSubstituteAction(effectiveIdentity(l.policy), false)) {
                Preference give = row(ctx, R.drawable.ic_shield_24, R.string.tripwire_substitute_title);
                give.setSummary(getString(R.string.tripwire_substitute_summary, label));
                give.setOnPreferenceClickListener(x -> {
                    switchToSubstituted(l.policy);
                    return true;
                });
                actCat.addPreference(give);
            } else {
                Preference already = row(ctx, R.drawable.ic_shield_24, R.string.tripwire_already_substituted_title);
                if (userId == 0 || l.appSlot) {
                    already.setSummary(R.string.tripwire_already_substituted_summary);
                    already.setIntent(ExitAppActivity.intentFor(ctx, userId, pkg));
                } else {
                    already.setSelectable(false);
                }
                actCat.addPreference(already);
            }
        }

        /**
         * The decoy rows of this app: People and Clipboard, each a switch that writes an explicit mode. A region without the
         * country packs shows both as unavailable, and the app then sees the real data (ADR-470, ADR-471).
         */
        private void decoyRows(Context ctx, PreferenceScreen screen, int[] modes, boolean region, boolean contactScopes) {
            PreferenceCategory cat = group(ctx, R.string.tripwire_decoys_title);
            screen.addPreference(cat);
            int people = TripwirePresenter.decoyRowState(region, modes[TripwirePresenter.SURFACE_PEOPLE]);
            boolean scoped = TripwirePresenter.contactScopesDecide(people, contactScopes);
            cat.addPreference(decoyRow(ctx, TripwirePresenter.ICON_CONTACTS, R.string.tripwire_people_title, people,
                    scoped ? R.string.tripwire_people_scopes_summary : R.string.tripwire_people_on_summary,
                    R.string.tripwire_people_off_summary,
                    R.string.tripwire_people_unavailable_summary, TripwirePresenter.SURFACE_PEOPLE));
            // design 5.3: the page links to the scopes that decide; App info holds them, for the owner's own apps
            if (scoped && userId == 0) {
                Preference scopes = row(ctx, R.drawable.ic_shield_24, R.string.tripwire_people_scopes_title);
                scopes.setSummary(R.string.tripwire_people_scopes_link);
                scopes.setIntent(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", pkg, null)));
                cat.addPreference(scopes);
            }
            cat.addPreference(decoyRow(ctx, TripwirePresenter.ICON_CLIPBOARD, R.string.tripwire_clipboard_title,
                    TripwirePresenter.decoyRowState(region, modes[TripwirePresenter.SURFACE_SECRETS]),
                    R.string.tripwire_clipboard_on_summary, R.string.tripwire_clipboard_off_summary,
                    R.string.tripwire_clipboard_unavailable_summary, TripwirePresenter.SURFACE_SECRETS));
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

        /** The identity of the app in words: its name, or Custom when a detail differs from it. */
        private CharSequence identityName(CompartmentsAppPolicy policy) {
            int id = effectiveIdentity(policy);
            return getString(id == ProfileRows.IDENTITY_CUSTOM ? R.string.identity_custom : ProfileText.profileName(id));
        }

        /** What Undo restores, in words: the identity before the change, or Follow default when the app had no entry. */
        private CharSequence undoTargetName() {
            TripwirePresenter.UndoSnapshot s = undoSnapshot;
            if (s == null || !s.hadEntry) {
                return getString(R.string.identity_follow_default);
            }
            try {
                int id = ProfileRows.identityOf(s.profile, s.sensors, s.loopback, s.settings, s.location);
                return getString(id == ProfileRows.IDENTITY_CUSTOM ? R.string.identity_custom : ProfileText.profileName(id));
            } catch (IllegalArgumentException e) {
                return getString(R.string.identity_custom);
            }
        }

        private void switchToSubstituted(CompartmentsAppPolicy prior) {
            TripwirePresenter.UndoSnapshot captured = TripwirePresenter.captureUndo(
                    prior.profile, prior.sensors, prior.loopback, prior.settings, prior.location,
                    prior.configured);
            ProfileClient.write(() -> profiles.setProfileForUser(userId, pkg, ProfileRows.PROFILE_ISOLATED), ok -> {
                if (ok) {
                    undoSnapshot = captured;
                    confirmSwitched();
                }
                reader.run();
            });
        }

        /**
         * The Snackbar of ADR-484 with its Undo action. The Settings theme of this page is not a Material theme and the Snackbar
         * layout does not inflate on it (unresolved android:textColorLink, TRP-013 on emulator 2026121801), so it gets one of its
         * own. The catch stays: the Undo row of render() is the way back either way.
         */
        private void confirmSwitched() {
            if (getView() == null) {
                return;
            }
            try {
                Context material = new ContextThemeWrapper(requireContext(),
                        com.google.android.material.R.style.Theme_MaterialComponents_DayNight);
                Snackbar.make(material, requireView(), getText(R.string.tripwire_switched_toast), Snackbar.LENGTH_LONG)
                        .setAction(R.string.tripwire_undo_action, v -> performUndo())
                        .show();
            } catch (RuntimeException e) {
                Toast.makeText(requireContext(), R.string.tripwire_switched_toast, Toast.LENGTH_SHORT).show();
            }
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

        private Preference channelRow(Context ctx, TripwireChannelRecord rec) {
            CharSequence title = getString(channelTitleRes(rec.channel));
            CharSequence ago = rec.lastSeenSec > 0L
                    ? DateUtils.getRelativeTimeSpanString(rec.lastSeenSec * 1000L,
                            System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                    : "";
            TripwirePresenter.ChannelDisplay d = TripwirePresenter.describeChannel(
                    rec.channel, rec.fgSessions, rec.bgSessions, rec.deniedAttempts, rec.decoyHits,
                    rec.substituteSessions);
            List<CharSequence> parts = new ArrayList<>(5);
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
            if (d.showSubstituted) {
                parts.add(getResources().getQuantityString(
                        R.plurals.tripwire_substituted_reads, d.substituteSessions, d.substituteSessions));
            }
            if (ago.length() > 0) {
                parts.add(ago);
            }
            // The row says how the system knows it, then what happened (spec section 4.4).
            String how = TripwirePresenter.isInferred(rec.label)
                    ? getString(R.string.tripwire_inferred_summary, TextUtils.join(getString(R.string.list_separator), parts))
                    : getString(R.string.tripwire_observed_summary, TextUtils.join(getString(R.string.list_separator), parts));
            int icon = ChannelIcons.drawable(TripwirePresenter.channelIcon(rec.channel));
            return ExitSettingsActivity.note(ctx, icon, title, how);
        }
    }
}
