// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.os.IBinder;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Lightweight reader for {@code oblivios_app_profiles} (ADR-371, AP-02, AP-20) over reflection so
 * {@code ExitApp} stays on {@code sdk_version: "module_current"} without duplicating hidden AIDL.
 * Holds {@code READ_APP_PROFILES} and is listed in {@code hidden-api-whitelisted-app-org.oblivios.exit.xml}.
 */
final class AppProfilesClient {
    private static final String SERVICE_NAME = "oblivios_app_profiles";

    static final class Profile {
        final String packageName;
        final int slotUserId;
        final String label;

        Profile(String packageName, int slotUserId, String label) {
            this.packageName = packageName;
            this.slotUserId = slotUserId;
            this.label = label;
        }
    }

    private AppProfilesClient() {}

    private static Object service() {
        try {
            Method get = Class.forName("android.os.ServiceManager").getMethod("getService", String.class);
            IBinder binder = (IBinder) get.invoke(null, SERVICE_NAME);
            if (binder == null) {
                return null;
            }
            Class<?> stub = Class.forName("android.app.appprofiles.IAppProfilesService$Stub");
            return stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Returns the App Profile label for {@code (userId, pkg)}, or null if not an App Profile or unavailable. */
    static String profileLabel(int userId, String pkg) {
        if (userId <= 0 || pkg == null) {
            return null;
        }
        try {
            Object svc = service();
            if (svc == null) {
                return null;
            }
            Object info = svc.getClass().getMethod("getProfile", String.class, int.class).invoke(svc, pkg, userId);
            if (info == null) {
                return null;
            }
            Field labelField = info.getClass().getField("label");
            Object val = labelField.get(info);
            return val instanceof String && !((String) val).isEmpty() ? (String) val : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Lists all App Profiles in User 0, or an empty list if unavailable. */
    static List<Profile> listProfiles() {
        try {
            Object svc = service();
            if (svc == null) {
                return Collections.emptyList();
            }
            Object raw = svc.getClass().getMethod("listProfiles").invoke(svc);
            if (!(raw instanceof List<?>)) {
                return Collections.emptyList();
            }
            List<?> items = (List<?>) raw;
            List<Profile> out = new ArrayList<>(items.size());
            for (Object item : items) {
                if (item == null) {
                    continue;
                }
                Class<?> cls = item.getClass();
                String pkg = (String) cls.getField("packageName").get(item);
                int slot = cls.getField("slotUserId").getInt(item);
                String lbl = (String) cls.getField("label").get(item);
                if (pkg != null && slot > 0 && lbl != null && !lbl.isEmpty()) {
                    out.add(new Profile(pkg, slot, lbl));
                }
            }
            return out;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return Collections.emptyList();
        }
    }

    /** Checks {@code UserManager.isAppSlotProfile()} via reflection (SystemApi, not module_lib stub). */
    static boolean isAppSlotProfile(android.os.UserManager um) {
        if (um == null) {
            return false;
        }
        try {
            Object res = um.getClass().getMethod("isAppSlotProfile").invoke(um);
            return Boolean.TRUE.equals(res);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /** Formats a profile copy name as "<Profile> <App>" (ADR-456, no interpunct). */
    static String formatDisplayName(String appLabel, String profileLabel) {
        return profileLabel != null && !profileLabel.isEmpty()
                ? profileLabel + " " + appLabel
                : appLabel;
    }
}
