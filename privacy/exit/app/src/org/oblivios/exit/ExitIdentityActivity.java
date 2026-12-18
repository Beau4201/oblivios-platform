// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.UserHandle;
import android.view.View;
import android.widget.Toast;

import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;

import com.android.internal.compartments.CompartmentsAppPolicy;
import com.android.settingslib.widget.SelectorWithWidgetPreference;

import java.util.Set;

/**
 * The radio page of the device identity (ADR-209), as GrapheneOS builds its own pickers: a title, one sentence under each value,
 * one footer. With a package as data it sets the identity of that app and starts with {@code Follow default}; without data it
 * sets the default for new apps. A tap goes to the service and the rows are built again from what the service reports, so the
 * page never shows an identity that was not stored. Not exported: the pages of Compartments open it.
 */
public final class ExitIdentityActivity extends SpaceActivity {
    /** The page of one app of {@code userId} (PS-11): its identity, or Follow default. */
    static Intent intentForApp(Context ctx, int userId, String pkg) {
        return new Intent(ctx, ExitIdentityActivity.class).setData(Uri.fromParts("package", pkg, null))
                .putExtra(EXTRA_USER_ID, userId);
    }

    /** The page of the default for new apps. */
    static Intent intentForDefaults(Context ctx) {
        return new Intent(ctx, ExitIdentityActivity.class);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (created()) {
            setContentView(R.layout.identity_activity);
        }
    }

    public static final class IdentityFragment extends SetupPageFragment {
        private ProfileClient profiles;
        /** Null for the default for new apps. */
        private String pkg;
        /** The user of the app and the package manager of that user (PS-11). */
        private int userId;
        private PackageManager packages;
        private ApplicationInfo info;
        private final ProfileClient.Reader<Loaded> reader = new ProfileClient.Reader<>(this::read, this::render);

        /** What the service reports, read off the main thread (X1, G8). */
        private static final class Loaded {
            boolean available;
            boolean privateSpace;
            String profileLabel;
            CompartmentsAppPolicy defaults;
            CompartmentsAppPolicy app;
            boolean configured;
        }

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            Context ctx = requireContext();
            profiles = ProfileClient.find();
            pkg = ExitAppActivity.packageOf(requireActivity().getIntent());
            userId = ((SpaceActivity) requireActivity()).userId();
            packages = SpaceActivity.packagesOf(ctx, userId);
            if (pkg == null && userId != UserHandle.myUserId()) {
                requireActivity().finish();  // a Private Space has no default of its own (PS-11)
            }
            if (pkg != null) {
                try {
                    info = packages.getApplicationInfo(pkg, 0);
                } catch (PackageManager.NameNotFoundException e) {
                    info = null;
                }
            }
            setPreferenceScreen(getPreferenceManager().createPreferenceScreen(ctx));
            // Nothing to set: a package that is not installed, an exempt package or a system uid (no service: see render).
            if (pkg != null && (info == null || Policy.EXEMPT_PACKAGES.contains(pkg) || !UidRanges.isAppUid(info.uid))) {
                requireActivity().finish();
            }
        }

        @Override
        public void onViewCreated(View view, Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            header(R.drawable.ic_shield_24, pkg == null ? R.string.identity_defaults_profile : R.string.identity_title);
        }

        @Override
        public void onStart() {
            super.onStart();
            reader.run();
        }

        /** Runs on the worker thread. */
        private Loaded read() {
            Loaded l = new Loaded();
            l.available = profiles.available();
            if (!l.available) {
                return l;
            }
            l.privateSpace = getActivity() instanceof SpaceActivity
                    && ((SpaceActivity) getActivity()).isPrivateSpace();
            l.profileLabel = (pkg != null && userId != 0 && !l.privateSpace)
                    ? AppProfilesClient.profileLabel(userId, pkg) : null;
            l.defaults = profiles.getDefaults();
            l.app = pkg == null ? null : profiles.getAppForUser(userId, pkg);
            Set<String> configured = pkg == null ? null : profiles.getConfiguredOf(userId);
            l.configured = configured != null && configured.contains(pkg);
            return l;
        }

        private void render(Loaded l) {
            Context ctx = getContext();
            if (ctx == null) {
                return;
            }
            if (!l.available) {
                requireActivity().finish();  // no service: nothing to set
                return;
            }
            PreferenceScreen screen = getPreferenceScreen();
            screen.removeAll();
            CompartmentsAppPolicy defaults = l.defaults;
            CompartmentsAppPolicy app = l.app;
            if (defaults == null || (pkg != null && app == null)) {
                screen.addPreference(ExitSettingsActivity.note(ctx, null, getString(R.string.identity_error)));
                return;
            }
            int selected;
            int[] choices;
            PreferenceCategory radios = group(ctx);
            screen.addPreference(radios);
            if (pkg == null) {
                description(R.string.identity_default_description);
                selected = defaults.profile;
                choices = ProfileRows.profileChoices(true);
            } else {
                String display = AppProfilesClient.formatDisplayName(
                        String.valueOf(packages.getApplicationLabel(info)), l.profileLabel);
                description(getString(R.string.identity_app_description, display));
                selected = ProfileRows.selectedChoice(l.configured, app.profile);
                choices = ProfileRows.profileChoices(false);
                radios.addPreference(radio(ctx, ProfileRows.CHOICE_FOLLOW_DEFAULT, selected, R.string.identity_follow_default,
                        getString(R.string.identity_follow_default_summary, getString(ProfileText.profileName(ProfileRows.defaultOf(l.privateSpace, defaults.profile))))));
            }
            for (int profile : choices) {
                radios.addPreference(radio(ctx, profile, selected, ProfileText.profileName(profile),
                        getString(ProfileText.profileSummary(profile))));
            }
            PreferenceCategory good = new PreferenceCategory(ctx);
            good.setPersistent(false);
            good.setTitle(R.string.identity_good_to_know);
            screen.addPreference(good);
            good.addPreference(ExitSettingsActivity.note(ctx, R.drawable.ic_info_24, R.string.identity_warn_title,
                    pkg == null ? R.string.identity_warn_default : R.string.identity_warn_app));
        }

        private SelectorWithWidgetPreference radio(Context ctx, int value, int selected, int title, String summary) {
            SelectorWithWidgetPreference radio = new SelectorWithWidgetPreference(ctx);
            radio.setPersistent(false);
            radio.setTitle(title);
            radio.setSummary(summary);
            radio.setChecked(value == selected);
            radio.setOnClickListener(p -> {
                checkOnly(p);
                choose(value);
            });
            return radio;
        }

        /** The tapped radio shows at once; the page is built again from the service when the change ends. */
        private void checkOnly(SelectorWithWidgetPreference chosen) {
            PreferenceScreen screen = getPreferenceScreen();
            for (int g = 0; g < screen.getPreferenceCount(); g++) {
                Preference group = screen.getPreference(g);
                if (!(group instanceof PreferenceCategory)) {
                    continue;
                }
                PreferenceCategory c = (PreferenceCategory) group;
                for (int i = 0; i < c.getPreferenceCount(); i++) {
                    Preference p = c.getPreference(i);
                    if (p instanceof SelectorWithWidgetPreference) {
                        ((SelectorWithWidgetPreference) p).setChecked(p == chosen);
                    }
                }
            }
        }

        /** A refused or failed change says so and changes nothing; the page is built again from the service either way. */
        private void choose(int value) {
            ProfileClient.write(() -> {
                if (pkg == null) {
                    return profiles.setDefaultProfile(value);
                }
                return value == ProfileRows.CHOICE_FOLLOW_DEFAULT ? profiles.clearAppForUser(userId, pkg)
                        : profiles.setProfileForUser(userId, pkg, value);
            }, ok -> {
                if (getContext() == null) {
                    return;
                }
                if (!ok) {
                    String why = profiles.refusal();
                    Toast.makeText(requireContext(), why != null ? why : getString(R.string.identity_error), Toast.LENGTH_LONG).show();
                }
                reader.run();
            });
        }
    }
}
