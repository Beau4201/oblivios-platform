package com.android.providers.media;

import android.database.ContentObserver;
import android.net.Uri;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/** A gallery looks once, when it is told of a change: what it is answered then has to be right already. */
final class Watch extends ContentObserver {
    private static final Uri FILES = Uri.parse("content://media/external/file");

    private final RealProvider mHost;
    /** The file number of the photo before the step, its content, and whether the step brings that content back. */
    private volatile Object mNumber;
    private volatile byte[] mContent;
    private volatile boolean mBack;
    private final List<String> mWrong = Collections.synchronizedList(new ArrayList<>());
    static volatile int sTold;

    Watch(RealProvider host) {
        super(null);
        mHost = host;
        host.context.getContentResolver().registerContentObserver(Uri.parse("content://media"), true, this);
    }

    void before(Object number, byte[] content) {
        mWrong.clear();
        mNumber = number;
        mContent = content;
        mBack = false;
    }

    void back() {
        mBack = true;
    }

    void check() {
        if (!mWrong.isEmpty()) {
            throw new AssertionError(mWrong.get(0));
        }
    }

    @Override
    public void onChange(boolean self) {
        sTold++;
        mWrong.clear(); // the list of the last word is the one that stays on the screen
        try {
            look();
        } catch (Exception | AssertionError e) {
            mWrong.add(e.toString());
        }
    }

    private void look() throws Exception {
        TreeSet<String> hidden = new TreeSet<>(mHost.rows(RealProvider.SPY, "org.spy", FILES, "_data"));
        List<String> shown = mHost.all();
        hidden.removeAll(shown);
        for (String file : shown) {
            Path path = Path.of(file);
            if (!Files.isRegularFile(path)) {
                continue;
            }
            if (mNumber != null && mNumber.equals(Files.getAttribute(path, "unix:ino"))) {
                mWrong.add("told, and shown the photo at " + file);
            }
            if (mBack && Arrays.equals(mContent, Files.readAllBytes(path))) {
                mWrong.add("told, and shown the photo that is back at " + file);
            }
        }
        for (String file : hidden) {
            Path path = Path.of(file);
            if (Files.isRegularFile(path) && !Files.getAttribute(path, "unix:ino").equals(mNumber)
                    && !Arrays.equals(mContent, Files.readAllBytes(path))) {
                mWrong.add("told, and not shown " + file + " while told " + mHost.told() + " all " + shown);
            }
        }
    }
}
