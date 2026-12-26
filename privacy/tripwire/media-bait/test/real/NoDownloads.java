package com.android.providers.media;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/** The app Downloads, which is told of each delete and has nothing to say. */
final class NoDownloads extends ContentProvider {
    @Override public boolean onCreate() { return true; }
    @Override public Bundle call(String method, String arg, Bundle extras) { return null; }
    @Override public Cursor query(Uri uri, String[] a, String b, String[] c, String d) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String a, String[] b) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String a, String[] b) { return 0; }
}
