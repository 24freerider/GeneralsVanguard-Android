package org.generalsvanguard.android;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/** Grants Android's installer read access to a single verified APK in the private cache. */
public final class UpdateFileProvider extends ContentProvider {
    static Uri uri(Context context) {
        return Uri.parse("content://" + context.getPackageName() + ".updates/" + AppUpdate.FILE_NAME);
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public String getType(Uri uri) {
        return uri.equals(uri(getContext())) ? AppUpdate.APK_MIME : null;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        if (getType(uri) == null) return null;
        if (projection == null) projection = new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        File apk = AppUpdate.updateFile(getContext()).toFile();
        MatrixCursor cursor = new MatrixCursor(projection, 1);
        if (apk.isFile()) {
            MatrixCursor.RowBuilder row = cursor.newRow();
            for (String column : projection) {
                if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(AppUpdate.FILE_NAME);
                else if (OpenableColumns.SIZE.equals(column)) row.add(apk.length());
                else row.add(null);
            }
        }
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode) || getType(uri) == null) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(AppUpdate.updateFile(getContext()).toFile(),
            ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
