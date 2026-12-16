package com.android.server.pm;

import com.android.modules.utils.TypedXmlPullParser;
import com.android.modules.utils.TypedXmlSerializer;

import java.io.IOException;

/**
 * Stub of the writer that DomainVerificationLegacySettings uses: every closed or finished section is appended to
 * {@link #OUT} as {@code tag{key=value,...}}, so a test can read what would have been written to packages.xml.
 */
public final class SettingsXml {
    public static final StringBuilder OUT = new StringBuilder();

    public static Serializer serializer(TypedXmlSerializer xml) {
        return new Serializer();
    }

    public static ReadSection parser(TypedXmlPullParser xml) {
        throw new UnsupportedOperationException("the host test does not read settings");
    }

    public static final class Serializer implements AutoCloseable {
        public WriteSection startSection(String tag) {
            return new WriteSection(tag);
        }

        @Override
        public void close() throws IOException {}
    }

    public static final class WriteSection implements AutoCloseable {
        private final String mTag;
        private final StringBuilder mAttrs = new StringBuilder();
        private boolean mDone;

        WriteSection(String tag) {
            mTag = tag;
        }

        public WriteSection attribute(String name, String value) {
            mAttrs.append(mAttrs.length() == 0 ? "" : ",").append(name).append('=').append(value);
            return this;
        }

        public WriteSection attribute(String name, int value) {
            return attribute(name, String.valueOf(value));
        }

        public WriteSection startSection(String tag) {
            return new WriteSection(tag);
        }

        public void finish() {
            if (!mDone) {
                mDone = true;
                OUT.append(mTag).append('{').append(mAttrs).append("}\n");
            }
        }

        @Override
        public void close() throws IOException {
            finish();
        }
    }

    /** Read side: present so that the file compiles; the host test never reads. */
    public interface ReadSection {
        String getString(String name);

        int getInt(String name);

        ChildSection children();
    }

    public interface ChildSection extends ReadSection {
        boolean moveToNext();

        String getName();
    }
}
