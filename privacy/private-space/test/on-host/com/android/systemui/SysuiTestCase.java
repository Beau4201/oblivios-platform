package com.android.systemui;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageManager;
import android.content.res.Resources;

import org.robolectric.RuntimeEnvironment;

import java.util.HashMap;
import java.util.Map;

/** Stands in for the class of the tree, which needs the whole test library of SystemUI. */
public abstract class SysuiTestCase {
    protected final TestContext mContext = new TestContext(RuntimeEnvironment.getApplication());

    public TestContext getContext() {
        return mContext;
    }

    protected void overrideResource(int id, String[] value) {
        mContext.mArrays.put(id, value);
    }

    protected static class TestContext extends ContextWrapper {
        private final Map<Integer, String[]> mArrays = new HashMap<>();
        private final Map<String, Object> mServices = new HashMap<>();
        private PackageManager mPackageManager;
        private final Resources mReal = super.getResources();
        private final Resources mResources = new Resources(
                mReal.getAssets(), mReal.getDisplayMetrics(), mReal.getConfiguration()) {
            @Override
            public String[] getStringArray(int id) {
                return mArrays.containsKey(id) ? mArrays.get(id) : super.getStringArray(id);
            }

            // The resources of SystemUI are not there.
            @Override
            public int getDimensionPixelSize(int id) {
                return (id >>> 24) == 1 ? super.getDimensionPixelSize(id) : 0;
            }

            // The names of the role holders are not in the Android jar of Robolectric.
            @Override
            public CharSequence getText(int id) {
                try {
                    return super.getText(id);
                } catch (NotFoundException e) {
                    return "";
                }
            }
        };

        TestContext(Context base) {
            super(base);
        }

        public <T> void addMockSystemService(Class<T> service, T mock) {
            mServices.put(getSystemServiceName(service), mock);
        }

        public void setMockPackageManager(PackageManager mock) {
            mPackageManager = mock;
        }

        @Override
        public Object getSystemService(String name) {
            return mServices.containsKey(name) ? mServices.get(name) : super.getSystemService(name);
        }

        @Override
        public PackageManager getPackageManager() {
            return mPackageManager != null ? mPackageManager : super.getPackageManager();
        }

        @Override
        public Resources getResources() {
            return mResources;
        }
    }
}
