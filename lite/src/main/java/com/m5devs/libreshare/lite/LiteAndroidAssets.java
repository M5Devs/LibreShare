package com.m5devs.libreshare.lite;

import android.content.Context;

import java.io.IOException;
import java.io.InputStream;

/** Serves the shared app/src/main/assets/web directory. */
public final class LiteAndroidAssets implements LiteWebServer.Assets {

    private final Context context;

    public LiteAndroidAssets(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public InputStream open(String relativePath) throws IOException {
        return context.getAssets().open("web/" + relativePath);
    }
}
