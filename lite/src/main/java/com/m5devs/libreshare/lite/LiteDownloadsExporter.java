package com.m5devs.libreshare.lite;

import android.annotation.TargetApi;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Best-effort copy of completed files to Downloads/LibreShare. */
public final class LiteDownloadsExporter {

    private LiteDownloadsExporter() {
    }

    public static String export(Context context, LiteFile file) {
        if (Build.VERSION.SDK_INT >= 29) {
            return exportModern(context, file);
        }
        return exportLegacy(context, file);
    }

    private static String exportLegacy(Context context, LiteFile file) {
        try {
            File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            File directory = new File(downloads, "LibreShare");
            if (!directory.exists() && !directory.mkdirs()) {
                return null;
            }
            File target = uniqueTarget(directory, file.getName());
            copyFile(new File(file.getPath()), target);
            MediaScannerConnection.scanFile(context,
                new String[]{target.getAbsolutePath()},
                new String[]{file.getType()}, null);
            return target.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    @TargetApi(29)
    private static String exportModern(Context context, LiteFile file) {
        return ModernExport.export(context, file);
    }

    @TargetApi(29)
    private static final class ModernExport {
        static String export(Context context, LiteFile file) {
            ContentResolver resolver = context.getContentResolver();
            Uri uri = null;
            try {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, file.getName());
                values.put(MediaStore.MediaColumns.MIME_TYPE, file.getType());
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/LibreShare");
                values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    return null;
                }
                InputStream input = new FileInputStream(new File(file.getPath()));
                OutputStream output = resolver.openOutputStream(uri);
                if (output == null) {
                    input.close();
                    resolver.delete(uri, null, null);
                    return null;
                }
                try {
                    copy(input, output);
                } finally {
                    try {
                        input.close();
                    } catch (Exception ignored) {
                    }
                    try {
                        output.close();
                    } catch (Exception ignored) {
                    }
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                resolver.update(uri, done, null, null);
                return uri.toString();
            } catch (Exception e) {
                if (uri != null) {
                    try {
                        resolver.delete(uri, null, null);
                    } catch (Exception ignored) {
                    }
                }
                return null;
            }
        }
    }

    private static File uniqueTarget(File directory, String name) {
        String safe = name == null || name.length() == 0 ? "file" : name;
        File candidate = new File(directory, safe);
        if (!candidate.exists()) {
            return candidate;
        }
        int dot = safe.lastIndexOf('.');
        String base = dot > 0 ? safe.substring(0, dot) : safe;
        String extension = dot > 0 ? safe.substring(dot) : "";
        for (int i = 1; i < 10000; i++) {
            candidate = new File(directory, base + " (" + i + ")" + extension);
            if (!candidate.exists()) {
                return candidate;
            }
        }
        return candidate;
    }

    private static void copyFile(File source, File target) throws Exception {
        InputStream input = new FileInputStream(source);
        OutputStream output = new FileOutputStream(target);
        try {
            copy(input, output);
        } finally {
            try {
                input.close();
            } catch (Exception ignored) {
            }
            try {
                output.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static void copy(InputStream input, OutputStream output) throws Exception {
        byte[] buffer = new byte[16 * 1024];
        int read;
        while ((read = input.read(buffer)) >= 0) {
            output.write(buffer, 0, read);
        }
    }
}
