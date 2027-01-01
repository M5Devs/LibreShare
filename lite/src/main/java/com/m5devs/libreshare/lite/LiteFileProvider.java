package com.m5devs.libreshare.lite;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;

/** Minimal FileProvider-compatible content provider for the API 14 build. */
public final class LiteFileProvider extends ContentProvider {

    static Uri uriFor(android.content.Context context, File file) {
        return new Uri.Builder()
            .scheme("content")
            .authority(context.getPackageName() + ".fileprovider")
            .appendPath("open")
            .appendQueryParameter("path", file.getAbsolutePath())
            .build();
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) {
            throw new FileNotFoundException("Only read access is supported");
        }
        File file = resolve(uri);
        if (file == null) {
            throw new FileNotFoundException("Unknown file");
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        File file = resolve(uri);
        if (file == null) {
            return "application/octet-stream";
        }
        int dot = file.getName().lastIndexOf('.');
        if (dot >= 0 && dot + 1 < file.getName().length()) {
            String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                file.getName().substring(dot + 1).toLowerCase(java.util.Locale.US));
            if (type != null) {
                return type;
            }
        }
        return "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
                        String sortOrder) {
        File file = resolve(uri);
        if (file == null) {
            return null;
        }
        String[] columns = projection == null
            ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}
            : projection;
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        Object[] row = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) {
                row[i] = file.getName();
            } else if (OpenableColumns.SIZE.equals(columns[i])) {
                row[i] = file.length();
            } else {
                row[i] = null;
            }
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }

    private File resolve(Uri uri) {
        if (getContext() == null || !"open".equals(uri.getLastPathSegment())) {
            return null;
        }
        String path = uri.getQueryParameter("path");
        if (path == null || path.length() == 0) {
            return null;
        }
        try {
            File root = new File(getContext().getFilesDir(), "share/files").getCanonicalFile();
            File file = new File(path).getCanonicalFile();
            if (!file.isFile() || !file.getPath().startsWith(root.getPath() + File.separator)) {
                return null;
            }
            return file;
        } catch (Exception e) {
            return null;
        }
    }
}
