package com.m5devs.libreshare.lite;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.io.File;

/** Opens a completed Lite file with the best matching external app. */
public final class LiteFileOpener {

    private LiteFileOpener() {
    }

    public static boolean open(Context context, LiteFile shared) {
        if (shared == null) {
            return false;
        }
        File file = new File(shared.getPath());
        if (!file.isFile() || !file.canRead()) {
            return false;
        }
        try {
            Uri uri = LiteFileProvider.uriFor(context, file);
            String mime = shared.getType();
            if (mime == null || mime.length() == 0) {
                mime = context.getContentResolver().getType(uri);
            }
            Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mime == null ? "application/octet-stream" : mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
