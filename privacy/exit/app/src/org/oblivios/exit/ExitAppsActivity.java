// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.preference.EditTextPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;

import com.android.internal.compartments.CompartmentsAppPolicy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The apps of this user with what each is set to (trackers hidden, Tor, never hidden), with the search of the Settings pages in the
 * toolbar. A tap on an app opens the page of that app ({@link ExitAppActivity}), the same page that the app's info page in
 * Settings opens, so an app is set in one place.
 */
public final class ExitAppsActivity extends SpaceActivity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (created()) {
            setContentView(R.layout.apps_activity);
        }
    }

    public static final class AppsFragment extends SetupPageFragment implements ExitRuntime.Listener {
        private final Handler main = new Handler(Looper.getMainLooper());
        private ExitRuntime rt;
        private AppIndex index = AppIndex.EMPTY;
        private String query = "";
        /** The packages of the rows that are shown, with the query: the rows are built again only when this changes. */
        private String built = "";
        private final Map<String, Preference> rows = new HashMap<>();
        private ProfileClient profiles;
        /** The user whose apps are listed (PS-11: this one, or a Private Space). */
        private int userId;
        /** The identities as the service reported them, read off the main thread (X1, G8); null until the first read ends. */
        private Identities identities;
        /** The rows that are shown, for the summaries. */
        private List<Presenter.AppRow> listed = new ArrayList<>();
        private final ProfileClient.Reader<Identities> reader = new ProfileClient.Reader<>(this::read, v -> {
            identities = v;
            summaries();
        });

        private static final class Identities {
            /** Null when the service cannot say. */
            Set<String> configured;
            CompartmentsAppPolicy defaults;
            /** The identity of each configured app (a profile or ProfileRows.IDENTITY_CUSTOM), IDENTITY_UNKNOWN when the service cannot say. */
            final Map<String, Integer> own = new HashMap<>();
        }

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            Context ctx = requireContext();
            rt = ExitRuntime.get(ctx);
            profiles = ProfileClient.find();
            userId = ((SpaceActivity) requireActivity()).userId();
            setPreferenceScreen(getPreferenceManager().createPreferenceScreen(ctx));
            AppIndex.load(ctx, userId, main, i -> {
                index = i;
                built = "";
                render();
            });
        }

        void setQuery(String q) {
            query = q == null ? "" : q.trim();
            render();
        }

        @Override
        public void onViewCreated(View view, Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            header(R.drawable.ic_apps_24, R.string.apps_title);
            description(R.string.apps_intro);
            built = "";  // a new view draws its rows again
        }

        /** The search of the list: a row above it that asks for the words, as the search of Settings does on a setup page. */
        private Preference searchRow(Context ctx) {
            EditTextPreference p = new EditTextPreference(ctx);
            p.setKey("apps_search");
            p.setPersistent(false);
            p.setIcon(R.drawable.ic_search_24dp);
            p.setTitle(R.string.apps_search_hint);
            p.setDialogTitle(R.string.apps_search_hint);
            p.setText(query);
            if (!query.isEmpty()) {
                p.setSummary(query);
            }
            p.setOnPreferenceChangeListener((x, v) -> {
                setQuery((String) v);
                return false;
            });
            return p;
        }

        @Override
        public void onStart() {
            super.onStart();
            rt.setListener(this);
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

        private void render() {
            Context ctx = getContext();
            if (ctx == null || rt == null) {
                return;
            }
            ExitRuntime.Snapshot s = rt.snapshot();
            PreferenceScreen screen = getPreferenceScreen();
            if (!rt.runsHere() || s == null) {
                if (!"owner".equals(built)) {
                    screen.removeAll();
                    rows.clear();
                    screen.addPreference(ExitSettingsActivity.note(ctx, null, getString(R.string.owner_only)));
                    built = "owner";
                }
                return;
            }
            List<Presenter.AppRow> list = Presenter.appRows(s.choices, userId, index.listed, query);
            StringBuilder shape = new StringBuilder(query).append('#');
            for (Presenter.AppRow r : list) {
                shape.append(r.pkg).append(',');
            }
            if (!shape.toString().equals(built)) {
                screen.removeAll();
                rows.clear();
                PreferenceCategory search = group(ctx);
                screen.addPreference(search);
                search.addPreference(searchRow(ctx));
                PreferenceCategory apps = group(ctx);
                screen.addPreference(apps);
                for (Presenter.AppRow r : list) {
                    Preference p = new Preference(ctx);
                    p.setKey(r.pkg);
                    p.setPersistent(false);
                    p.setTitle(r.label);
                    p.setSingleLineTitle(true);
                    Drawable icon = index.icons.get(r.pkg);
                    if (icon != null) {
                        p.setIcon(icon);
                    }
                    p.setIntent(ExitAppActivity.intentFor(ctx, userId, r.pkg));
                    rows.put(r.pkg, p);
                    apps.addPreference(p);
                }
                built = shape.toString();
            }
            listed = list;
            summaries();
            reader.run();
        }

        /**
         * The identity of an app (ADR-209): its own when the user set it (Custom when a detail differs), else the default for
         * new apps; one call per configured app and one for the defaults, however long the list is. Runs on the worker thread.
         */
        private Identities read() {
            Identities v = new Identities();
            if (!profiles.available()) {
                return v;
            }
            Set<String> set = profiles.getConfiguredOf(userId);
            v.defaults = profiles.getDefaults();
            if (set == null || v.defaults == null) {
                return v;
            }
            v.configured = set;
            for (String pkg : set) {
                v.own.put(pkg, ownIdentity(pkg));
            }
            return v;
        }

        /** The identity the user set for an app (Custom included), or IDENTITY_UNKNOWN when the service cannot say. */
        private int ownIdentity(String pkg) {
            CompartmentsAppPolicy a = profiles.getAppForUser(userId, pkg);
            if (a == null) {
                return ProfileRows.IDENTITY_UNKNOWN;
            }
            try {
                return ProfileRows.identityOf(a.profile, a.sensors, a.loopback, a.settings, a.location);
            } catch (IllegalArgumentException e) {
                return ProfileRows.IDENTITY_UNKNOWN;
            }
        }

        /** Sets the summary of every shown row from what was read last; the address only until the first read ends. */
        private void summaries() {
            if (getContext() == null) {
                return;
            }
            Identities v = identities;
            for (Presenter.AppRow r : listed) {
                Preference p = rows.get(r.pkg);
                if (p != null) {
                    String address = getString(hintOf(r.choice));
                    String identity = null;
                    if (index.platform.contains(r.pkg)) {
                        identity = getString(R.string.identity_system);
                    } else if (v != null && v.configured != null) {
                        if (!v.configured.contains(r.pkg)) {
                            identity = getString(ProfileText.profileName(ProfileRows.defaultOf(userId, v.defaults.profile)));
                        } else {
                            Integer read = v.own.get(r.pkg);
                            int own = read == null ? ProfileRows.IDENTITY_UNKNOWN : read;
                            identity = own == ProfileRows.IDENTITY_UNKNOWN ? null
                                    : getString(own == ProfileRows.IDENTITY_CUSTOM ? R.string.identity_custom : ProfileText.profileName(own));
                        }
                    }
                    p.setSummary(identity == null ? address
                            : r.choice == Choices.Choice.DIRECT ? identity
                            : getString(r.choice == Choices.Choice.TOR ? R.string.apps_row_tor : R.string.apps_row_open, identity));
                }
            }
        }

        private static int hintOf(Choices.Choice c) {
            switch (c) {
                case TOR:
                    return R.string.app_tor_hint;
                case OPEN:
                    return R.string.app_open_hint;
                default:
                    return R.string.app_direct_hint;
            }
        }
    }
}
