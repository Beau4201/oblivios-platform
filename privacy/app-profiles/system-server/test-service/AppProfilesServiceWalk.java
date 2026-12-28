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
import android.content.ContentResolver;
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
 * Which slot may start, on the real {@link AppProfilesService} (ADR-524, AP-REV-36): any order of boots, new and removed
 * slots, and a failure of the package manager, of the user restriction or of the list of users. What a slot has closed
 * is kept by the phone of this test and never asked of the service.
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

        @Implementation
        public static int getIntForUser(ContentResolver resolver, String name, int def, int user) {
            return sValues.getOrDefault(user + " " + name, def);
        }

        @Implementation
        public static boolean putIntForUser(ContentResolver resolver, String name, int value, int user) {
            sValues.put(user + " " + name, value);
            return true;
        }
    }

    enum Event { BOOT, CREATE, REMOVE, FAIL_COMPONENTS, FAIL_COMPONENTS_UNCHECKED, FAIL_RESTRICTION, FAIL_USERS, HEAL }

    private static final class Phone implements StateWalk.World<Event> {
        final Set<Integer> slots = new LinkedHashSet<>(Arrays.asList(10, 11));
        final Set<Integer> removed = new HashSet<>();
        /** Per slot: the components that are disabled, and whether the SMS restriction was ever set. */
        final Map<Integer, Set<String>> disabled = new HashMap<>();
        final Set<Integer> restricted = new HashSet<>();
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
            Packages.sPackages = packages();
            LocalServices.removeServiceForTest(UserManagerInternal.class);
            LocalServices.addService(UserManagerInternal.class, users());
        }

        private IPackageManager packages() {
            return (IPackageManager) Proxy.newProxyInstance(IPackageManager.class.getClassLoader(),
                    new Class<?>[] {IPackageManager.class}, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "getPackageInfo":
                                return info((String) args[0]);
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

        private static PackageInfo info(String name) {
            final PackageInfo info = new PackageInfo();
            info.packageName = name;
            info.applicationInfo = new ApplicationInfo();
            info.applicationInfo.flags = ApplicationInfo.FLAG_INSTALLED | ApplicationInfo.FLAG_SYSTEM;
            if (name.equals(SETTINGS)) {
                final ActivityInfo activity = new ActivityInfo();
                activity.name = "settings.Activity";
                info.activities = new ActivityInfo[] {activity};
            } else if (name.equals(CONTACTS)) {
                info.providers = providers(CONTACTS + ".ContactsProvider2", CONTACTS + ".CallLogProvider");
            } else if (name.equals(TELEPHONY)) {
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
                        healthy.remove(failing);
                    }
                    return true;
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
                    if (slots.isEmpty()) {
                        return false;
                    }
                    failing = slots.iterator().next();
                    failure = event;
                    return true;
                case FAIL_USERS:
                    usersFail = true;
                    return true;
                default:
                    if (failing == 0 && !usersFail) {
                        return false;
                    }
                    failing = 0;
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
