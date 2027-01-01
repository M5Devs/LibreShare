package com.m5devs.libreshare.lite;

import android.annotation.TargetApi;
import android.content.Context;
import android.os.Build;
import android.os.StatFs;

/** API-14-safe storage snapshot for /api/storage. */
public final class LiteStorage implements LiteWebServer.Storage {

    private final Context context;

    public LiteStorage(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public LiteWebServer.StorageInfo snapshot() {
        try {
            StatFs stat = new StatFs(context.getFilesDir().getAbsolutePath());
            long total;
            long available;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2) {
                total = statLongBlockSize(stat) * statLongBlockCount(stat);
                available = statLongBlockSize(stat) * statLongAvailableBlocks(stat);
            } else {
                total = (long) stat.getBlockSize() * (long) stat.getBlockCount();
                available = (long) stat.getBlockSize() * (long) stat.getAvailableBlocks();
            }
            return new LiteWebServer.StorageInfo(total, available);
        } catch (RuntimeException e) {
            return new LiteWebServer.StorageInfo(0L, 0L);
        }
    }

    @TargetApi(18)
    private static long statLongBlockSize(StatFs stat) {
        return stat.getBlockSizeLong();
    }

    @TargetApi(18)
    private static long statLongBlockCount(StatFs stat) {
        return stat.getBlockCountLong();
    }

    @TargetApi(18)
    private static long statLongAvailableBlocks(StatFs stat) {
        return stat.getAvailableBlocksLong();
    }
}
