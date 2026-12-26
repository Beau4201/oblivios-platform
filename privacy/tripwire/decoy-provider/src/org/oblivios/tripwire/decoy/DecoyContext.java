// SPDX-License-Identifier: Apache-2.0
package org.oblivios.tripwire.decoy;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.annotation.NonNull;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.IContentProvider;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.UserInfo;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.FileUtils;
import android.os.IUserManager;
import android.os.ServiceManager;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the providers of one decoy have around them (ADR-535). They are the providers of the phone over data of their own,
 * and this keeps them apart from the owner's: a folder of their own for files and preferences, no other provider than
 * themselves, no account but those of the app that asks, and nothing that starts or reaches another part of the phone.
 */
public final class DecoyContext extends ContextWrapper {
    // no word of ours: an app finds the path of a file that it opens
    private static final String FOLDER = "store";
    private static final Set<File> sFolders = ConcurrentHashMap.newKeySet();
    /** The app that is served on this thread; it stays when the provider goes on under its own identity. */
    static final ThreadLocal<String> sApp = new ThreadLocal<>();

    private final Map<String, ContentProvider> mProviders = new ConcurrentHashMap<>();
    private final File mFolder;
    private final ContentResolver mResolver;
    private final AccountManager mAccounts;
    private final UserManager mUsers;
    private volatile Object mShared;
    private volatile boolean mFilled;
    private boolean mRemoved;

    DecoyContext(Context phone) {
        super(phone);
        mFolder = new File(new File(phone.getNoBackupFilesDir(), FOLDER), UUID.randomUUID().toString());
        sFolders.add(mFolder);
        mResolver = new Resolver(this, phone.getContentResolver());
        mAccounts = new Accounts(phone);
        mUsers = new Users(phone);
    }

    /** Removes what the decoys of an earlier process left. Call it when a provider starts. */
    static void sweep(Context phone) {
        File[] folders = new File(phone.getNoBackupFilesDir(), FOLDER).listFiles();
        for (File folder : folders == null ? new File[0] : folders) {
            if (!sFolders.contains(folder)) {
                FileUtils.deleteContentsAndDir(folder);
            }
        }
    }

    /** From here on {@code provider} answers this decoy for its authorities. */
    public void answer(ContentProvider provider, String... authorities) {
        for (String authority : authorities) {
            mProviders.put(authority, provider);
        }
    }

    /** Sets what the providers of this decoy have together, for code that gets no more than a context. */
    public void share(Object data) {
        mShared = data;
    }

    /** Never null: such code would go on to the data of the owner. */
    public Object shared() {
        return Objects.requireNonNull(mShared);
    }

    /** The decoy has its content: a later change is one of an app. */
    void filled() {
        mFilled = true;
    }

    /** The decoy is dropped, for good, and the last call on it is over. An open file of it can still be read. */
    synchronized void remove() {
        mRemoved = true;
        // First under another name: a provider that goes on in a thread can have a path of it, and a file that comes
        // between the list and the delete would keep the folder (TW2-REV-61).
        File gone = new File(mFolder.getPath() + "~");
        sFolders.add(gone);
        // again when a file was on its way during the rename
        for (int i = 0; i < 3 && (mFolder.renameTo(gone) || gone.exists()); i++) {
            FileUtils.deleteContentsAndDir(gone);
        }
        sFolders.remove(gone);
        sFolders.remove(mFolder);
    }

    /** Work that a provider goes on with after the last call on a dropped decoy finds no folder (TW2-REV-57). */
    private synchronized File folder(String name) {
        File folder = new File(mFolder, name);
        if (!mRemoved) {
            folder.mkdirs();
        }
        return folder;
    }

    @Override
    public ContentResolver getContentResolver() {
        return mResolver;
    }

    /** No alarm, no job and no notification; the providers take a missing alarm manager. */
    @Override
    public Object getSystemService(String name) {
        switch (name) {
            case ACCOUNT_SERVICE:
                return mAccounts;
            case ALARM_SERVICE:
            case JOB_SCHEDULER_SERVICE:
            case NOTIFICATION_SERVICE:
                return null;
            case USER_SERVICE:
                return mUsers;
            default:
                return super.getSystemService(name);
        }
    }

    @Override
    public Context getApplicationContext() {
        return this;
    }

    @Override
    public Context createDeviceProtectedStorageContext() {
        return this;
    }

    @Override
    public Context createCredentialProtectedStorageContext() {
        return this;
    }

    @Override
    public File getFilesDir() {
        return folder("files");
    }

    @Override
    public File getCacheDir() {
        return folder("cache");
    }

    @Override
    public File getDir(String name, int mode) {
        return folder("app_" + name);
    }

    @Override
    public File getDatabasePath(String name) {
        return new File(folder("databases"), name);
    }

    @Override
    public SharedPreferences getSharedPreferences(String name, int mode) {
        return super.getSharedPreferences(new File(folder("shared_prefs"), name + ".xml"), mode);
    }

    /** A receiver would hold the decoy for good and act on the events of the owner. */
    @Override
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter) {
        return null;
    }

    @Override
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter, int flags) {
        return null;
    }

    @Override
    public void unregisterReceiver(BroadcastReceiver receiver) {}

    @Override
    public void sendBroadcast(Intent intent) {}

    @Override
    public void sendBroadcast(Intent intent, String receiverPermission) {}

    @Override
    public void sendBroadcast(Intent intent, String receiverPermission, Bundle options) {}

    @Override
    public void sendBroadcastAsUser(Intent intent, UserHandle user) {}

    @Override
    public void sendBroadcastAsUser(Intent intent, UserHandle user, String receiverPermission) {}

    @Override
    public ComponentName startService(Intent service) {
        return null;
    }

    @Override
    public void startActivity(Intent intent) {}

    /** The decoy asks itself, and nobody else but for the settings of the phone. */
    private static final class Resolver extends ContentResolver {
        private final DecoyContext mDecoy;
        private final ContentResolver mPhone;

        Resolver(DecoyContext decoy, ContentResolver phone) {
            super(decoy);
            mDecoy = decoy;
            mPhone = phone;
        }

        @Override
        protected IContentProvider acquireProvider(Context context, String name) {
            ContentProvider provider = name == null ? null : mDecoy.mProviders.get(name);
            if (provider != null) {
                return provider.getIContentProvider();
            }
            return Settings.AUTHORITY.equals(name) ? mPhone.acquireProvider(name) : null;
        }

        @Override
        protected IContentProvider acquireUnstableProvider(Context context, String name) {
            return acquireProvider(context, name);
        }

        private boolean isOwn(IContentProvider asked) {
            for (ContentProvider provider : mDecoy.mProviders.values()) {
                if (provider.getIContentProvider() == asked) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean releaseProvider(IContentProvider provider) {
            return isOwn(provider) || mPhone.releaseProvider(provider);
        }

        @Override
        public boolean releaseUnstableProvider(IContentProvider provider) {
            // acquired above as a stable one
            return releaseProvider(provider);
        }

        @Override
        public void unstableProviderDied(IContentProvider provider) {}

        /**
         * An app that waits for its own change hears of it, as from the real provider; every overload ends here. It says
         * that something changed and not what. No sync: the owner's data did not change.
         */
        @Override
        public void notifyChange(@NonNull Uri[] uris, ContentObserver observer, int flags, int userHandle) {
            if (mDecoy.mFilled) {
                super.notifyChange(uris, observer, flags & ~NOTIFY_SYNC_TO_NETWORK, userHandle);
            }
        }
    }

    /** No work profile and no parent: the providers ask those for more rows, which are real ones. */
    private static final class Users extends UserManager {
        Users(Context phone) {
            super(phone, IUserManager.Stub.asInterface(ServiceManager.getService(USER_SERVICE)));
        }

        @Override
        public List<UserInfo> getUsers() {
            List<UserInfo> users = new ArrayList<>(super.getUsers());
            users.removeIf(user -> user.id != UserHandle.myUserId());
            return users;
        }

        @Override
        public UserInfo getProfileParent(int userId) {
            return null;
        }
    }

    /** The accounts of the types that the app itself brings, which it knows; not that the owner has others. */
    private static final class Accounts extends AccountManager {
        private final AccountManager mPhone;

        Accounts(Context phone) {
            super(phone, null);
            mPhone = AccountManager.get(phone);
        }

        @Override
        public Account[] getAccounts() {
            String app = sApp.get();
            List<Account> own = new ArrayList<>();
            for (AuthenticatorDescription type : mPhone.getAuthenticatorTypes()) {
                if (type.packageName.equals(app)) {
                    own.addAll(Arrays.asList(mPhone.getAccountsByType(type.type)));
                }
            }
            return own.toArray(new Account[0]);
        }

        @Override
        public Account[] getAccountsByType(String type) {
            return Arrays.stream(getAccounts()).filter(account -> account.type.equals(type)).toArray(Account[]::new);
        }

        @Override
        public AuthenticatorDescription[] getAuthenticatorTypes() {
            return mPhone.getAuthenticatorTypes();
        }
    }
}
