package com.m5devs.libreshare.lite;

/** One entry in the shared text room. */
public final class LiteTextMessage {

    public enum Source {
        APP,
        BROWSER,
    }

    public final String id;
    public final String text;
    public final Source source;
    public final long at;

    LiteTextMessage(String id, String text, Source source, long at) {
        this.id = id;
        this.text = text;
        this.source = source;
        this.at = at;
    }
}
