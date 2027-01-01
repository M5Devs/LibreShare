package com.m5devs.libreshare.lite;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** A file shared by the Lite host or received from a browser. */
public final class LiteFile {

    public enum Origin {
        SHARED,
        RECEIVED,
    }

    private final String id;
    private final String name;
    private final long size;
    private final String type;
    private final long uploadedAt;
    private final String path;
    private final Origin origin;

    public LiteFile(String id, String name, long size, String type, long uploadedAt, String path) {
        this(id, name, size, type, uploadedAt, path, Origin.SHARED);
    }

    public LiteFile(String id, String name, long size, String type, long uploadedAt, String path,
                    Origin origin) {
        this.id = id;
        this.name = name;
        this.size = size;
        this.type = type;
        this.uploadedAt = uploadedAt;
        this.path = path;
        this.origin = origin == null ? Origin.SHARED : origin;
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

    public Origin getOrigin() {
        return origin;
    }

    public String toJson() {
        return "{"
            + "\"id\":" + LiteJson.quote(id)
            + ",\"name\":" + LiteJson.quote(name)
            + ",\"size\":" + size
            + ",\"type\":" + LiteJson.quote(type)
            + ",\"uploadedAt\":" + LiteJson.quote(isoTime(uploadedAt))
            + ",\"origin\":" + LiteJson.quote(origin.name().toLowerCase(Locale.US))
            + ",\"ownedByApp\":false"
            + ",\"exportedPath\":null"
            + ",\"exportedUri\":null"
            + ",\"exportError\":null"
            + "}";
    }

    @Override
    public String toString() {
        String tag = origin == Origin.RECEIVED ? "  [Received]" : "";
        return name + "  (" + LiteFormat.bytes(size) + ")" + tag;
    }

    private static String isoTime(long millis) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(millis));
    }
}
