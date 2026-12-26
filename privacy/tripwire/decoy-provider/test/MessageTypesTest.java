package com.android.providers.telephony;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import android.Manifest;
import android.content.ContentValues;
import android.content.pm.ProviderInfo;
import android.net.Uri;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.tripwire.decoy.ServedApp;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;

/** What the real MMS provider says the parts of the owner's messages are, asked by an app and for nobody (ADR-530). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = android.app.Application.class, shadows = ServedApp.Services.class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class MessageTypesTest {
    private static final String UNUSED = "content://mms/part/99";

    private MmsProvider mProvider;
    private String mPart;

    @Before public void setUp() {
        ServedApp.install(Manifest.permission.READ_SMS);
        ReflectionHelpers.setStaticField(MmsSmsDatabaseHelper.class, "sCeInstance", null);
        ReflectionHelpers.setStaticField(MmsSmsDatabaseHelper.class, "sDeInstance", null);
        mProvider = new MmsProvider();
        ProviderInfo info = new ProviderInfo();
        info.authority = "mms";
        mProvider.attachInfo(RuntimeEnvironment.getApplication(), info);
        ContentValues part = new ContentValues();
        part.put("mid", 1);
        part.put("ct", "image/jpeg");
        mPart = "content://mms/part/" + mProvider.mOpenHelper.getWritableDatabase().insertOrThrow("part", null, part);
    }

    private String type(boolean served, String uri) throws Exception {
        return ServedApp.as(mProvider, served, () -> new ServedApp.Door(mProvider).getType(Uri.parse(uri)));
    }

    @Test public void otherAppIsToldTheRealPart() throws Exception {
        assertEquals("image/jpeg", type(false, mPart));
        assertEquals("*/*", type(false, UNUSED));
    }

    @Test public void servedAppIsToldNoRealPart() throws Exception {
        int told = ServedApp.sTold;
        assertEquals(type(true, UNUSED), type(true, mPart));
        assertEquals("the decoy told of both", told + 2, ServedApp.sTold);
    }

    /** The words of the answer to an app that opens a part as this type; without the address, which differs. */
    private String opened(boolean served, String uri, String filter) throws Exception {
        return ServedApp.as(mProvider, served, () -> {
            try {
                return "file " + new ServedApp.Door(mProvider).openTypedAssetFile(Uri.parse(uri), filter, null);
            } catch (Exception e) {
                return (e.getClass().getSimpleName() + " " + e.getMessage()).replace(uri, "part");
            }
        });
    }

    /** Attack on TW2-REV-36: the type by an open that asks for one. */
    @Test public void servedAppFindsNoTypeByOpening() throws Exception {
        for (String filter : List.of("image/jpeg", "image/*", "text/plain", "*/*")) {
            assertEquals(filter, opened(true, UNUSED, filter), opened(true, mPart, filter));
        }
        assertNotEquals("another app", opened(false, mPart, "text/plain"), opened(false, mPart, "image/jpeg"));
    }

    /** TW2-REV-38: the system asks for an intent of any app, which sees what is started; before, while and after one is served. */
    @Test public void systemIsToldNoTypeOfARealPart() throws Exception {
        for (boolean served : new boolean[] {false, true, false}) {
            assertEquals(served ? "*/*" : "image/jpeg", type(served, mPart));
            assertEquals(ServedApp.typeForSystem(mProvider, UNUSED), ServedApp.typeForSystem(mProvider, mPart));
        }
        assertEquals("vnd.android-dir/mms", ServedApp.typeForSystem(mProvider, "content://mms/inbox"));
        assertEquals("vnd.android/mms", ServedApp.typeForSystem(mProvider, "content://mms/1"));
    }

    @Test public void neighbourKeepsTheTypeOfAPart() throws Exception {
        assertEquals("image/jpeg", ServedApp.asNeighbour(mProvider, () -> new ServedApp.Door(mProvider).getType(Uri.parse(mPart))));
    }

    @Test public void nobodyIsToldNoRealPart() throws Exception {
        assertEquals(ServedApp.typeForNobody(mProvider, UNUSED), ServedApp.typeForNobody(mProvider, mPart));
        assertEquals("vnd.android-dir/mms", ServedApp.typeForNobody(mProvider, "content://mms/inbox"));
        assertEquals("vnd.android/mms", ServedApp.typeForNobody(mProvider, "content://mms/1"));
    }
}
