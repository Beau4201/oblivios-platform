// SPDX-License-Identifier: Apache-2.0
package org.oblivios.tripwire.decoy;

import android.content.ContentInterface;
import android.content.ContentProvider;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentValues;
import android.content.OperationApplicationException;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The door of a data provider (ADR-535): every call of another app comes through here, after the framework has checked its
 * permissions. A call of a served app goes on to a provider of its decoy, any other call to the real one, and both get it as
 * it came. The real provider and the decoy are the same code, so an answer cannot tell which of them gave it.
 *
 * @param <D> what is kept for one served app
 */
public final class TripwireDoor<D> implements ContentInterface {
    private final ContentProvider mReal;
    private final int mChannel;
    private final String mRead;
    /** Null where a write needs no permission: then {@link #mWriter} tells who may write. */
    private final String mWrite;
    private final Predicate<String> mWriter;
    private final Supplier<Object> mSource;
    private final TripwireDecoy.Maker<D> mMaker;
    private final Function<D, ? extends ContentProvider> mDecoy;

    private interface Question<T, E extends Exception> {
        T ask(ContentInterface provider) throws RemoteException, E;
    }

    private TripwireDoor(ContentProvider real, int channel, String read, String write, Predicate<String> writer,
            Supplier<Object> source, TripwireDecoy.Maker<D> maker, Function<D, ? extends ContentProvider> decoy) {
        mReal = real;
        mChannel = channel;
        mRead = read;
        mWrite = write;
        mWriter = writer;
        mSource = source;
        mMaker = maker;
        mDecoy = decoy;
    }

    /**
     * To call in {@link ContentProvider#onCreate}. {@code read} and {@code write} are the permissions of the provider.
     * {@code source} and {@code maker} are those of {@link TripwireDecoy#forCaller}; {@code decoy} is the provider in what the
     * maker made that stands for {@code real}. The provider of a decoy is made by the same code and gets no door.
     */
    public static <D> void hang(ContentProvider real, int channel, String read, String write, Supplier<Object> source,
            TripwireDecoy.Maker<D> maker, Function<D, ? extends ContentProvider> decoy) {
        hang(real, new TripwireDoor<>(real, channel, read, Objects.requireNonNull(write), null, source, maker, decoy));
    }

    /**
     * As above, for a provider without a write permission, whose writes the framework checks by an app op alone. A write
     * that comes to the door has passed that check, so it is not asked again (TW2-REV-52). {@code writer} tells whether a
     * package may write, for a call that the framework did not check.
     */
    public static <D> void hang(ContentProvider real, int channel, String read, Predicate<String> writer,
            Supplier<Object> source, TripwireDecoy.Maker<D> maker, Function<D, ? extends ContentProvider> decoy) {
        hang(real, new TripwireDoor<>(real, channel, read, null, Objects.requireNonNull(writer), source, maker, decoy));
    }

    private static void hang(ContentProvider real, TripwireDoor<?> door) {
        if (real.getContext() instanceof DecoyContext) {
            return;
        }
        DecoyContext.sweep(real.getContext());
        real.setTransportInterface(door);
    }

    /** Asks the provider that answers this caller, as the caller. {@code permissions}: those of the call, any of them. */
    private <T, E extends Exception> T ask(Question<T, E> question, String... permissions) throws RemoteException, E {
        // ObliviOS (ADR-470): the provider also queries itself under its own identity (TW2-REV-07)
        String app = TripwireDecoy.callingPackage(mReal);
        try (TripwireDecoy.Kept<D> served = app == null ? null
                : TripwireDecoy.forCaller(mReal.getContext(), mSource, mMaker, permissions)) {
            if (served == null) {
                return question.ask(mReal);
            }
            TripwireDecoy.report(Binder.getCallingUid(), app, mChannel);
            ContentProvider decoy = mDecoy.apply(served.decoy);
            ContentProvider.CallingIdentity caller = mReal.clearCallingIdentity();
            decoy.restoreCallingIdentity(caller);
            DecoyContext.sApp.set(app);
            try {
                return question.ask(decoy);
            } finally {
                DecoyContext.sApp.remove();
                decoy.clearCallingIdentity();
                mReal.restoreCallingIdentity(caller);
            }
        }
    }

    /** As the framework does, a mode without 'w' is a read (TW2-REV-08). */
    private String permissionOf(String mode) {
        return mode.contains("w") ? mWrite : mRead;
    }

    /** The permissions of a call that can read and write, any of them. {@code checked}: it has a write, which was let through. */
    private String[] readOrWrite(boolean checked) {
        if (mWriter != null && !checked) {
            String app = TripwireDecoy.callingPackage(mReal);
            if (app == null || !mWriter.test(app)) {
                return new String[] {mRead};
            }
        }
        return new String[] {mRead, mWrite};
    }

    @Override
    public Cursor query(Uri uri, String[] projection, Bundle queryArgs, CancellationSignal cancellationSignal)
            throws RemoteException {
        return ask(provider -> provider.query(uri, projection, queryArgs, cancellationSignal), mRead);
    }

    @Override
    public String getType(Uri uri) throws RemoteException {
        return ask(provider -> provider.getType(uri), mRead);
    }

    @Override
    public String[] getStreamTypes(Uri uri, String mimeTypeFilter) throws RemoteException {
        return ask(provider -> provider.getStreamTypes(uri, mimeTypeFilter), mRead);
    }

    @Override
    public Uri canonicalize(Uri uri) throws RemoteException {
        return ask(provider -> provider.canonicalize(uri), mRead);
    }

    @Override
    public Uri uncanonicalize(Uri uri) throws RemoteException {
        return ask(provider -> provider.uncanonicalize(uri), mRead);
    }

    @Override
    public boolean refresh(Uri uri, Bundle extras, CancellationSignal cancellationSignal) throws RemoteException {
        return ask(provider -> provider.refresh(uri, extras, cancellationSignal), mRead);
    }

    /** Asked by the system, about another app than the caller. */
    @Override
    public int checkUriPermission(Uri uri, int uid, int modeFlags) throws RemoteException {
        return mReal.checkUriPermission(uri, uid, modeFlags);
    }

    @Override
    public Uri insert(Uri uri, ContentValues initialValues, Bundle extras) throws RemoteException {
        return ask(provider -> provider.insert(uri, initialValues, extras), mWrite);
    }

    @Override
    public int bulkInsert(Uri uri, ContentValues[] initialValues) throws RemoteException {
        return ask(provider -> provider.bulkInsert(uri, initialValues), mWrite);
    }

    @Override
    public int delete(Uri uri, Bundle extras) throws RemoteException {
        return ask(provider -> provider.delete(uri, extras), mWrite);
    }

    @Override
    public int update(Uri uri, ContentValues values, Bundle extras) throws RemoteException {
        return ask(provider -> provider.update(uri, values, extras), mWrite);
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode, CancellationSignal signal)
            throws RemoteException, FileNotFoundException {
        return ask(provider -> provider.openFile(uri, mode, signal), permissionOf(mode));
    }

    @Override
    public AssetFileDescriptor openAssetFile(Uri uri, String mode, CancellationSignal signal)
            throws RemoteException, FileNotFoundException {
        return ask(provider -> provider.openAssetFile(uri, mode, signal), permissionOf(mode));
    }

    @Override
    public AssetFileDescriptor openTypedAssetFile(Uri uri, String mimeTypeFilter, Bundle opts, CancellationSignal signal)
            throws RemoteException, FileNotFoundException {
        return ask(provider -> provider.openTypedAssetFile(uri, mimeTypeFilter, opts, signal), mRead);
    }

    /** One decoy for the whole batch, whatever its operations are. */
    @Override
    public ContentProviderResult[] applyBatch(String authority, ArrayList<ContentProviderOperation> operations)
            throws RemoteException, OperationApplicationException {
        return ask(provider -> provider.applyBatch(authority, operations),
                readOrWrite(operations.stream().anyMatch(ContentProviderOperation::isWriteOperation)));
    }

    @Override
    public Bundle call(String authority, String method, String arg, Bundle extras) throws RemoteException {
        return ask(provider -> provider.call(authority, method, arg, extras), readOrWrite(false));
    }
}
