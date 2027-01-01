package com.m5devs.libreshare.lite;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** A file shared by the Lite host or received from a browser. */
public final class LiteFile {

    private final String id;
    private final String name;
    private final long size;
    private final String type;
    private final long uploadedAt;
    private final String path;

    public LiteFile(String id, String name, long size, String type, long uploadedAt, String path) {
        this.id = id;
        this.name = name;
        this.size = size;
        this.type = type;
        this.uploadedAt = uploadedAt;
        this.path = path;
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public long getSize() {
        return size;
    }

    public String getType() {
        return type;
    }

    public long getUploadedAt() {
        return uploadedAt;
    }

    public String getPath() {
        return path;
    }

    public String toJson() {
        return "{"
            + "\"id\":" + LiteJson.quote(id)
            + ",\"name\":" + LiteJson.quote(name)
            + ",\"size\":" + size
            + ",\"type\":" + LiteJson.quote(type)
            + ",\"uploadedAt\":" + LiteJson.quote(isoTime(uploadedAt))
            + ",\"ownedByApp\":false"
            + ",\"exportedPath\":null"
            + ",\"exportedUri\":null"
            + ",\"exportError\":null"
            + "}";
    }

    @Override
    public String toString() {
        return name + "  (" + LiteFormat.bytes(size) + ")";
    }

    private static String isoTime(long millis) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(millis));
    }
}
