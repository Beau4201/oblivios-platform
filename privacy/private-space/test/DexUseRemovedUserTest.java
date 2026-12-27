package com.android.server.art;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.UserHandle;

import com.android.server.art.proto.DexUseProto;
import com.android.server.art.proto.Int32Value;
import com.android.server.art.proto.PackageDexUseProto;
import com.android.server.art.proto.PrimaryDexUseProto;
import com.android.server.art.proto.PrimaryDexUseRecordProto;
import com.android.server.art.proto.SecondaryDexUseProto;
import com.android.server.art.proto.SecondaryDexUseRecordProto;
import com.android.server.art.utils.AsyncExecutor;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Host test of the real {@link DexUseManagerLocal}: what package-dex-usage.pb still names after a user was removed, and
 * after a restart that cut the removal off (PSP-006, PS-REV-120). Run by run-dex-use.sh.
 */
public class DexUseRemovedUserTest {
    private static final String OWNER = "com.example.owner";
    private static final String SPACE = "com.example.space";

    private static final Set<String> sPackages = new HashSet<>(List.of(OWNER, SPACE));
    private static final Map<String, BroadcastReceiver> sReceivers = new HashMap<>();
    private static final List<Task> sTasks = new ArrayList<>();
    private static final AsyncExecutor sExecutor = new AsyncExecutor(new FakeExecutor());
    private static long sNow = 0;
    private static File sFile;
    private static int sVisibility = FileVisibility.OTHER_READABLE;

    private record Task(Runnable run, Object token, long at) {}

    private static class FakeExecutor implements AsyncExecutor.AsyncExecutorImpl {
        @Override
        public boolean executeDelayed(Runnable run, Object token, long delayMs) {
            sTasks.add(new Task(run, token, sNow + delayMs));
            return true;
        }

        @Override
        public void cancelTask(Object token) {
            sTasks.removeIf(task -> task.token() == token);
        }

        @Override
        public void shutdown() {}

        @Override
        public void awaitTermination(long timeoutMs) {}
    }

    private static class FakeContext extends ContextWrapper {
        FakeContext() {
            super(null);
        }

        @Override
        public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter) {
            sReceivers.put(filter.getAction(0), receiver);
            return null;
        }
    }

    /** Made without its constructor, which asks the running system. */
    private static class FakeInjector extends DexUseManagerLocal.Injector {
        FakeInjector() {
            super(null);
        }

        @Override
        public IArtd getArtd() {
            return (IArtd) Proxy.newProxyInstance(IArtd.class.getClassLoader(), new Class[] {IArtd.class},
                    (proxy, method, args) ->
                            method.getName().equals("getDexFileVisibility") ? (Object) sVisibility : null);
        }

        // No @Override: the class without 0002 does not have this method.
        public List<UserHandle> getUserHandles() {
            return List.of(UserHandle.of(0));
        }

        @Override
        public String getFilename() {
            return sFile.getPath();
        }

        @Override
        public AsyncExecutor getAsyncExecutor() {
            return sExecutor;
        }

        @Override
        public Context getContext() {
            return new FakeContext();
        }

        @Override
        public Set<String> getAllPackageNames() {
            return new HashSet<>(sPackages);
        }

        @Override
        public boolean isPreReboot() {
            return false;
        }

        @Override
        public ArtManagerLocal getArtManagerLocal() {
            return new ArtManagerLocal();
        }
    }

    public static void main(String[] args) throws Exception {
        sFile = File.createTempFile("package-dex-usage", ".pb");
        sFile.deleteOnExit();
        Field unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        FakeInjector injector =
                (FakeInjector) ((sun.misc.Unsafe) unsafe.get(null)).allocateInstance(FakeInjector.class);

        // The user goes, and the package manager deletes its package after the broadcast.
        write(use(OWNER), use(SPACE));
        new DexUseManagerLocal(injector).systemReady();
        check(names().equals(List.of(OWNER, SPACE)), "setup");
        BroadcastReceiver removed = sReceivers.get(Intent.ACTION_USER_REMOVED);
        if (removed != null) {
            removed.onReceive(null, null);
        }
        advanceSeconds(1);
        sPackages.remove(SPACE);
        advanceSeconds(44);
        check(names().equals(List.of(OWNER)), "names left after the removal");
        check(sReceivers.get(Intent.ACTION_SHUTDOWN) != null, "no shutdown receiver");

        // A restart cut the removal off: the names are in the file, the packages are gone. The files of the user that
        // stays cannot be read before the unlock, and artd calls them deleted.
        sVisibility = FileVisibility.NOT_FOUND;
        PackageDexUseProto owner = use(OWNER).toBuilder()
                .setPrimaryDexUse(0, use(OWNER).getPrimaryDexUse(0).toBuilder().addRecord(primaryRecord(SPACE)))
                .build();
        List<PackageDexUseProto> left = boot(injector,
                owner.toBuilder().addSecondaryDexUse(secondary(0)).addSecondaryDexUse(secondary(10)).build(),
                use(SPACE));
        check(left.size() == 1, "names left after a restart");
        check(left.get(0).getPrimaryDexUseCount() == 1 && left.get(0).getPrimaryDexUse(0).getRecordCount() == 1,
                "a loader is left, or the record of the owner is lost, in");
        check(left.get(0).getSecondaryDexUseCount() == 1
                        && left.get(0).getSecondaryDexUse(0).getUserId().getValue() == 0,
                "wrong secondary files in");

        // One loader less and nothing else is a change that has to be saved too.
        check(boot(injector, owner).get(0).getPrimaryDexUse(0).getRecordCount() == 1,
                "the loss of a loader alone is not saved in");
        System.out.println("DexUseRemovedUserTest: OK " + names());
    }

    private static List<PackageDexUseProto> boot(FakeInjector injector, PackageDexUseProto... uses)
            throws Exception {
        sTasks.clear();
        sReceivers.clear();
        write(uses);
        new DexUseManagerLocal(injector).systemReady();
        advanceSeconds(45);
        return read();
    }

    private static void advanceSeconds(int seconds) {
        for (int i = 0; i < seconds; i++) {
            sNow += 1000;
            for (Task task = nextDue(); task != null; task = nextDue()) {
                sTasks.remove(task);
                task.run().run();
            }
        }
    }

    private static Task nextDue() {
        return sTasks.stream().filter(task -> task.at() <= sNow).findFirst().orElse(null);
    }

    private static void write(PackageDexUseProto... uses) throws Exception {
        try (OutputStream out = new FileOutputStream(sFile)) {
            DexUseProto.newBuilder().addAllPackageDexUse(List.of(uses)).build().writeTo(out);
        }
    }

    private static List<PackageDexUseProto> read() throws Exception {
        try (InputStream in = new FileInputStream(sFile)) {
            return DexUseProto.parseFrom(in).getPackageDexUseList();
        }
    }

    private static List<String> names() throws Exception {
        return read().stream().map(PackageDexUseProto::getOwningPackageName).sorted().toList();
    }

    private static void check(boolean holds, String message) throws Exception {
        if (!holds) {
            System.out.println("FAIL: " + message + " " + names());
            System.exit(1);
        }
    }

    private static PackageDexUseProto use(String name) {
        return PackageDexUseProto.newBuilder().setOwningPackageName(name)
                .addPrimaryDexUse(PrimaryDexUseProto.newBuilder()
                        .setDexFile("/data/app/" + name + "/base.apk").addRecord(primaryRecord(name)))
                .build();
    }

    private static PrimaryDexUseRecordProto primaryRecord(String loader) {
        return PrimaryDexUseRecordProto.newBuilder().setLoadingPackageName(loader).setLastUsedAtMs(1).build();
    }

    private static SecondaryDexUseProto secondary(int user) {
        return SecondaryDexUseProto.newBuilder().setDexFile("/data/user/" + user + "/" + OWNER + "/a.apk")
                .setUserId(Int32Value.newBuilder().setValue(user))
                .addRecord(SecondaryDexUseRecordProto.newBuilder().setLoadingPackageName(OWNER)
                        .setClassLoaderContext("PCL[]").setAbiName("arm64-v8a").setLastUsedAtMs(1))
                .build();
    }
}
