// SPDX-License-Identifier: Apache-2.0
package com.android.server.appprofiles;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.app.AppGlobals;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.IPackageManager;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ParceledListSlice;
import android.content.pm.ProviderInfo;
import android.content.pm.UserInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.RemoteException;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;

import com.android.server.LocalServices;
import com.android.server.pm.UserManagerInternal;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.test.StateWalk;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowSettings;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which slot may start, on the real {@link AppProfilesService} (ADR-524, AP-REV-36, -40, -42, -47, -48): any order of boots,
 * new and removed slots, SMS that the owner allows, and a failure of the package manager, of the user restriction, of the
 * settings that hold the mark of the SMS default or of the list of users. What a slot has closed is kept by the phone of this test and never asked
 * of the service.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, manifest = Config.NONE,
        shadows = {AppProfilesServiceWalk.Packages.class, AppProfilesServiceWalk.UserSettings.class})
public class AppProfilesServiceWalk {
    private static final String SETTINGS = "com.android.settings";
    private static final String CONTACTS = "com.android.providers.contacts";
    private static final String TELEPHONY = "com.android.providers.telephony";
    /** What a slot must not have: one of each of the three packages. */
    private static final Set<String> CLOSED = Set.of("settings.Activity", CONTACTS + ".ContactsProvider2",
            TELEPHONY + ".TelephonyProvider");

    @Implements(AppGlobals.class)
    public static class Packages {
        static IPackageManager sPackages;

        @Implementation
        public static IPackageManager getPackageManager() {
            return sPackages;
        }
    }

    /** The secure settings, per user as on a phone: those of Robolectric are one for all users. */
    @Implements(Settings.Secure.class)
    public static class UserSettings extends ShadowSettings.ShadowSecure {
        static final Map<String, Integer> sValues = new HashMap<>();
        /** The users whose settings give no answer now, and whose settings refuse a write; 0 for none. */
        static int sAway;
        static int sRefusing;

        /** As the real one, which gives the default also when the provider gives no answer. */
        @Implementation
        public static int getIntForUser(ContentResolver resolver, String name, int def, int user) {
            return user == sAway ? def : sValues.getOrDefault(user + " " + name, def);
        }

        /** As the real one, which tells of a provider that is away, and not of one that refused the write. */
        @Implementation
        public static boolean putIntForUser(ContentResolver resolver, String name, int value, int user) {
            if (user != sAway && user != sRefusing) {
                sValues.put(user + " " + name, value);
            }
            return user != sAway;
        }
    }

    /** The settings provider: no bundle when it is away, one with an empty value for what is not set. */
    private static final class SettingsProvider extends ContentProvider {
        @Override
        public Bundle call(String method, String name, Bundle args) {
            assertEquals(Settings.CALL_METHOD_GET_SECURE, method);
            final int user = args.getInt(Settings.CALL_METHOD_USER_KEY, -1);
            if (user == UserSettings.sAway) {
                return null;
            }
            final Integer value = UserSettings.sValues.get(user + " " + name);
            return Bundle.forPair(Settings.NameValueTable.VALUE, value == null ? null : value.toString());
        }

        @Override
        public boolean onCreate() {
            return true;
        }

        @Override
        public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String getType(Uri uri) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int delete(Uri uri, String where, String[] args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int update(Uri uri, ContentValues values, String where, String[] args) {
            throw new UnsupportedOperationException();
        }
    }

    enum Event { BOOT, CREATE, REMOVE, ALLOW_SMS, FAIL_COMPONENTS, FAIL_COMPONENTS_UNCHECKED, FAIL_RESTRICTION, FAIL_SETTINGS,
        REFUSE_MARK, FAIL_USERS, HEAL }

    private static final class Phone implements StateWalk.World<Event> {
        final Set<Integer> slots = new LinkedHashSet<>(Arrays.asList(10, 11));
        final Set<Integer> removed = new HashSet<>();
        /** Per slot: the components that are disabled, and whether the SMS restriction was ever set. */
        final Map<Integer, Set<String>> disabled = new HashMap<>();
        final Set<Integer> restricted = new HashSet<>();
        /** The slots that the owner allowed SMS while they could start, and those of them that lost it again. */
        final Set<Integer> allowed = new HashSet<>();
        final Set<Integer> overruled = new HashSet<>();
        /** The slot whose calls fail now, 0 for none, and how. */
        int failing;
        Event failure;
        boolean usersFail;
        int next = 12;
        AppProfilesService service;
        /** The slots that nothing failed for in the last boot or creation: each of them may start. */
        final Set<Integer> healthy = new HashSet<>();

        Phone() throws Exception {
            new File(Environment.getDataSystemDirectory(), "app_profiles.bin").delete();
            UserSettings.sValues.clear();
            UserSettings.sAway = 0;
            UserSettings.sRefusing = 0;
            ShadowContentResolver.registerProviderInternal(Settings.AUTHORITY, new SettingsProvider());
            Packages.sPackages = packages();
            LocalServices.removeServiceForTest(UserManagerInternal.class);
            LocalServices.addService(UserManagerInternal.class, users());
        }

        private IPackageManager packages() {
            return (IPackageManager) Proxy.newProxyInstance(IPackageManager.class.getClassLoader(),
                    new Class<?>[] {IPackageManager.class}, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "getPackageInfo":
                                return info((String) args[0], ((Number) args[1]).longValue());
                            case "getInstalledApplications": {
                                final int user = (int) args[args.length - 1];
                                final ApplicationInfo app = new ApplicationInfo();
                                app.packageName = "app.of." + user;
                                app.flags = ApplicationInfo.FLAG_INSTALLED;
                                return new ParceledListSlice<>(new ArrayList<>(List.of(app)));
                            }
                            case "setComponentEnabledSettings": {
                                final int user = (int) args[1];
                                if (user == failing && failure == Event.FAIL_COMPONENTS) {
                                    throw new RemoteException("refused");
                                }
                                if (user == failing && failure == Event.FAIL_COMPONENTS_UNCHECKED) {
                                    throw new IllegalStateException("refused");
                                }
                                for (Object o : (List<?>) args[0]) {
                                    disabled.computeIfAbsent(user, k -> new HashSet<>()).add(
                                            ((PackageManager.ComponentEnabledSetting) o).getClassName());
                                }
                                return null;
                            }
                            default:
                                final Class<?> type = method.getReturnType();
                                if (type == boolean.class) {
                                    return false;
                                }
                                return type == int.class ? 0 : null;
                        }
                    });
        }

        /**
         * As the package manager for a slot, whose storage is locked whenever the service closes it: without a direct boot
         * flag it leaves out the parts that do not run before the unlock (ComputerEngine.updateFlags). Of the three
         * packages Settings and the telephony provider run before it as a whole, the contacts package does not.
         */
        private static PackageInfo info(String name, long flags) {
            final PackageInfo info = new PackageInfo();
            info.packageName = name;
            info.applicationInfo = new ApplicationInfo();
            info.applicationInfo.flags = ApplicationInfo.FLAG_INSTALLED | ApplicationInfo.FLAG_SYSTEM;
            if (name.equals(SETTINGS)) {
                final ActivityInfo activity = new ActivityInfo();
                activity.name = "settings.Activity";
                info.activities = new ActivityInfo[] {activity};
            } else if (name.equals(CONTACTS) && (flags & PackageManager.MATCH_DIRECT_BOOT_UNAWARE) != 0) {
                info.providers = providers(CONTACTS + ".ContactsProvider2", CONTACTS + ".CallLogProvider");
            } else if (name.equals(TELEPHONY) && ((flags & PackageManager.MATCH_DIRECT_BOOT_AWARE) != 0
                    || (flags & PackageManager.MATCH_DIRECT_BOOT_UNAWARE) == 0)) {
                info.providers = providers(TELEPHONY + ".TelephonyProvider", TELEPHONY + ".SmsProvider");
            }
            return info;
        }

        private static ProviderInfo[] providers(String... names) {
            final ProviderInfo[] out = new ProviderInfo[names.length];
            for (int i = 0; i < names.length; i++) {
                out[i] = new ProviderInfo();
                out[i].name = names[i];
            }
            return out;
        }

        private UserInfo slot(int id) {
            return new UserInfo(id, "App Slot " + id, null, 0, UserManager.USER_TYPE_PROFILE_APP_SLOT);
        }

        private UserManagerInternal users() throws Exception {
            final UserManagerInternal users = mock(UserManagerInternal.class);
            when(users.getUsers(anyBoolean())).thenAnswer(i -> {
                if (usersFail) {
                    throw new IllegalStateException("no list");
                }
                final List<UserInfo> out = new ArrayList<>();
                for (int id : slots) {
                    out.add(slot(id));
                }
                return out;
            });
            when(users.getUserInfo(anyInt())).thenAnswer(i -> {
                final int id = i.getArgument(0);
                return slots.contains(id) ? slot(id) : null;
            });
            when(users.createProfileForUserEvenWhenDisallowed(any(), any(), anyInt(), anyInt(), any(), any(), any()))
                    .thenAnswer(i -> {
                        final int id = next++;
                        slots.add(id);
                        return slot(id);
                    });
            when(users.removeUserEvenWhenDisallowed(anyInt())).thenAnswer(i -> {
                final int id = i.getArgument(0);
                removed.add(id);
                return slots.remove(id);
            });
            return users;
        }

        private Context context() {
            final UserManager manager = mock(UserManager.class);
            org.mockito.Mockito.doAnswer(i -> {
                final UserHandle user = i.getArgument(2);
                if (user.getIdentifier() == failing && failure == Event.FAIL_RESTRICTION) {
                    throw new IllegalStateException("refused");
                }
                restricted.add(user.getIdentifier());
                if (allowed.contains(user.getIdentifier())) {
                    overruled.add(user.getIdentifier());
                }
                return null;
            }).when(manager).setUserRestriction(eq(UserManager.DISALLOW_SMS), eq(true), any(UserHandle.class));
            return new ContextWrapper(RuntimeEnvironment.getApplication()) {
                @Override
                public Object getSystemService(String name) {
                    return Context.USER_SERVICE.equals(name) ? manager : super.getSystemService(name);
                }
            };
        }

        @Override
        public boolean step(Event event) throws Exception {
            switch (event) {
                case BOOT: {
                    quit();
                    service = new AppProfilesService(context());
                    healthy.clear();
                    final Method boot = AppProfilesService.class.getDeclaredMethod("onBootReady");
                    boot.setAccessible(true);
                    boot.invoke(service);
                    if (!usersFail) {
                        healthy.addAll(slots);
                        // A mark that was written before needs no write now.
                        if (failure != Event.REFUSE_MARK || !allowed.contains(failing)) {
                            healthy.remove(failing);
                        }
                    }
                    return true;
                }
                case ALLOW_SMS: {
                    // The owner turns SMS on for a slot that runs.
                    for (int id : slots) {
                        if (service != null && !allowed.contains(id) && mayStart(id)) {
                            allowed.add(id);
                            return true;
                        }
                    }
                    return false;
                }
                case CREATE: {
                    if (service == null || slots.size() >= 4 || next > 15 || usersFail) {
                        return false;
                    }
                    final int id = next;
                    ports().createAppSlotUser("new " + id);
                    if (failing != id) {
                        healthy.add(id);
                    }
                    return true;
                }
                case REMOVE: {
                    if (service == null || slots.isEmpty()) {
                        return false;
                    }
                    final int id = slots.iterator().next();
                    ports().stopAndRemoveSlotUser(id);
                    healthy.remove(id);
                    return true;
                }
                case FAIL_COMPONENTS:
                case FAIL_COMPONENTS_UNCHECKED:
                case FAIL_RESTRICTION:
                case FAIL_SETTINGS:
                case REFUSE_MARK:
                    if (slots.isEmpty()) {
                        return false;
                    }
                    failing = slots.iterator().next();
                    failure = event;
                    UserSettings.sAway = event == Event.FAIL_SETTINGS ? failing : 0;
                    UserSettings.sRefusing = event == Event.REFUSE_MARK ? failing : 0;
                    return true;
                case FAIL_USERS:
                    usersFail = true;
                    return true;
                default:
                    if (failing == 0 && !usersFail) {
                        return false;
                    }
                    failing = 0;
                    UserSettings.sAway = 0;
                    UserSettings.sRefusing = 0;
                    usersFail = false;
                    return true;
            }
        }

        private AppProfilesController.Ports ports() throws Exception {
            final Class<?> ports = Class.forName(AppProfilesService.class.getName() + "$PlatformPorts");
            final Constructor<?> make = ports.getDeclaredConstructor(AppProfilesService.class);
            make.setAccessible(true);
            return (AppProfilesController.Ports) make.newInstance(service);
        }

        private boolean mayStart(int user) throws Exception {
            final Class<?> local = Class.forName(AppProfilesService.class.getName() + "$LocalService");
            final Constructor<?> make = local.getDeclaredConstructor(AppProfilesService.class);
            make.setAccessible(true);
            return ((AppProfilesInternal) make.newInstance(service)).mayStartSlot(user);
        }

        private void quit() throws Exception {
            if (service != null) {
                final Field worker = AppProfilesService.class.getDeclaredField("mWorker");
                worker.setAccessible(true);
                ((Handler) worker.get(service)).getLooper().quit();
            }
        }

        @Override
        public String broken() throws Exception {
            if (service == null) {
                return null;
            }
            if (!overruled.isEmpty()) {
                return "a slot lost the SMS that the owner allowed it";
            }
            for (int id : slots) {
                if (mayStart(id)) {
                    if (!disabled.getOrDefault(id, Set.of()).containsAll(CLOSED)) {
                        return "a slot may start with a part that it must not have";
                    }
                    if (!restricted.contains(id)) {
                        return "a slot may start without its SMS restriction";
                    }
                } else if (healthy.contains(id)) {
                    return "a slot that nothing failed for may not start";
                }
            }
            for (int id : removed) {
                if (mayStart(id)) {
                    return "a removed slot may start";
                }
            }
            return null;
        }
    }

    /** The orders of AP-REV-42, -47 and -48 that the random walks rarely take. Gives the slots that got SMS. */
    private static Set<Integer> after(Event... events) throws Exception {
        final Phone phone = new Phone();
        for (Event event : events) {
            phone.step(event);
            assertEquals("after " + event + " of " + Arrays.toString(events), null, phone.broken());
        }
        return phone.allowed;
    }

    /** AP-REV-42: the settings are away when the default is set, and the owner allows SMS after that. */
    @Test
    public void aFailedMarkOverrulesNoChoiceOfTheOwner() throws Exception {
        after(Event.FAIL_SETTINGS, Event.BOOT, Event.HEAL, Event.BOOT, Event.ALLOW_SMS, Event.BOOT);
        assertEquals("the slots that ran, so that the owner could allow them SMS", Set.of(11),
                after(Event.FAIL_SETTINGS, Event.BOOT, Event.ALLOW_SMS, Event.HEAL, Event.BOOT));
    }

    /** AP-REV-47: the settings are away in a boot after the owner allowed SMS. */
    @Test
    public void anUnreadableMarkOverrulesNoChoiceOfTheOwner() throws Exception {
        assertEquals(Set.of(10), after(Event.BOOT, Event.ALLOW_SMS, Event.FAIL_SETTINGS, Event.BOOT, Event.HEAL, Event.BOOT));
    }

    /** AP-REV-48: the provider refuses the mark, and the call that writes it does not tell. */
    @Test
    public void aRefusedMarkOverrulesNoChoiceOfTheOwner() throws Exception {
        assertEquals("the slots that ran, so that the owner could allow them SMS", Set.of(11),
                after(Event.REFUSE_MARK, Event.BOOT, Event.ALLOW_SMS, Event.HEAL, Event.BOOT));
    }

    @Test
    public void noSlotStartsThatIsNotClosed() throws Exception {
        // A phone that cannot be made would read as a broken promise of an empty walk: let it throw here.
        new Phone();
        // The mark of the SMS default is per user: the walk says nothing when the made up settings share it.
        final ContentResolver settings = RuntimeEnvironment.getApplication().getContentResolver();
        Settings.Secure.putIntForUser(settings, "walk_probe", 1, 10);
        assertEquals(0, Settings.Secure.getIntForUser(settings, "walk_probe", 0, 11));
        assertEquals(0, StateWalk.run(() -> {
            try {
                return new Phone();
            } catch (Exception e) {
                throw new AssertionError("no phone: " + e + " / " + e.getCause(), e);
            }
        }, Arrays.asList(Event.values()), 300, 10, Map.of()));
    }
}
