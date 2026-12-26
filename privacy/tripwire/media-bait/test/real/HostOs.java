package com.android.providers.media;

import android.system.ErrnoException;
import android.system.OsConstants;
import android.system.StructStat;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The system calls of MediaProvider on the disk of the host: file numbers, sizes and refusals are the real ones. */
@Implements(android.system.Os.class)
public final class HostOs {
    private static final Map<String, byte[]> ATTRIBUTES = new ConcurrentHashMap<>();
    /** The errno that each look at this path gives, for a failure that a file mode cannot make. */
    public static final Map<String, Integer> FAILS = new ConcurrentHashMap<>();
    /** The file number of this path, when a run needs one that the disk of the host does not give out again. */
    public static final Map<String, Long> NUMBERS = new ConcurrentHashMap<>();

    /**
     * What another thread does while a method (an expression) looks at a file or renames one, once: a moment that a race
     * would have to hit. With after, right after the call instead of right before it.
     */
    public record Meanwhile(String method, boolean after, Runnable run) {
        public Meanwhile(String method, Runnable run) {
            this(method, false, run);
        }

        boolean isIn(String running) {
            // Robolectric puts "$$robo$$..$" before the name.
            return running.matches("(.*\\$)?(" + method + ")");
        }
    }

    public static volatile Meanwhile sMeanwhile;

    private static void meanwhile(boolean after) {
        Meanwhile task = sMeanwhile;
        if (task == null || task.after != after
                || Arrays.stream(new Throwable().getStackTrace()).noneMatch(f -> task.isIn(f.getMethodName()))) {
            return;
        }
        sMeanwhile = null;
        Thread thread = new Thread(task.run);
        thread.start();
        try {
            thread.join(10_000);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @Implementation
    protected static StructStat lstat(String path) throws ErrnoException {
        meanwhile(false);
        StructStat stat = read("lstat", path, LinkOption.NOFOLLOW_LINKS);
        meanwhile(true);
        return stat;
    }

    @Implementation
    protected static StructStat stat(String path) throws ErrnoException {
        return read("stat", path);
    }

    private static StructStat read(String call, String path, LinkOption... options) throws ErrnoException {
        Integer fails = FAILS.get(path);
        if (fails != null) {
            throw new ErrnoException(call, fails);
        }
        try {
            Map<String, Object> a = Files.readAttributes(Path.of(path), "unix:*", options);
            return new StructStat((Long) a.get("dev"), NUMBERS.getOrDefault(path, (Long) a.get("ino")), (Integer) a.get("mode"),
                    (Integer) a.get("nlink"), (Integer) a.get("uid"), (Integer) a.get("gid"), 0L, (Long) a.get("size"),
                    seconds(a, "lastAccessTime"), seconds(a, "lastModifiedTime"), seconds(a, "ctime"), 4096L,
                    ((Long) a.get("size") + 511) / 512);
        } catch (IOException e) {
            throw errno(call, e);
        }
    }

    private static long seconds(Map<String, Object> attributes, String name) {
        return ((FileTime) attributes.get(name)).toMillis() / 1000;
    }

    @Implementation
    protected static void rename(String from, String to) throws ErrnoException {
        try {
            Files.move(Path.of(from), Path.of(to), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw errno("rename", e);
        }
        meanwhile(true);
    }

    @Implementation
    protected static byte[] getxattr(String path, String name) throws ErrnoException {
        byte[] value = ATTRIBUTES.get(path + "\0" + name);
        if (value == null) {
            throw new ErrnoException("getxattr", OsConstants.ENODATA);
        }
        return value;
    }

    @Implementation
    protected static void setxattr(String path, String name, byte[] value, int flags) {
        ATTRIBUTES.put(path + "\0" + name, value);
    }

    private static ErrnoException errno(String call, IOException e) {
        int errno = e instanceof NoSuchFileException ? OsConstants.ENOENT
                : e instanceof AccessDeniedException ? OsConstants.EACCES
                : String.valueOf(e.getMessage()).contains("Not a directory") ? OsConstants.ENOTDIR : OsConstants.EIO;
        return new ErrnoException(call, errno, e);
    }
}
