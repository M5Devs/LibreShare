package com.m5devs.libreshare.lite;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Thread-safe, UI-agnostic transfer metrics for the Lite server. */
public final class LiteTransferTracker {

    public enum Direction {
        INCOMING,
        OUTGOING,
    }

    public enum Status {
        ACTIVE,
        COMPLETED,
        FAILED,
    }

    public static final class Transfer {
        public final String id;
        public final String fileName;
        public final Direction direction;
        public final long bytesTransferred;
        public final long totalBytes;
        public final long speedBytesPerSec;
        public final long etaSeconds;
        public final Status status;
        public final boolean crcVerified;
        public final String error;

        Transfer(String id, String fileName, Direction direction, long bytesTransferred,
                 long totalBytes, long speedBytesPerSec, long etaSeconds, Status status,
                 boolean crcVerified, String error) {
            this.id = id;
            this.fileName = fileName;
            this.direction = direction;
            this.bytesTransferred = bytesTransferred;
            this.totalBytes = totalBytes;
            this.speedBytesPerSec = speedBytesPerSec;
            this.etaSeconds = etaSeconds;
            this.status = status;
            this.crcVerified = crcVerified;
            this.error = error;
        }

        public float getFraction() {
            if (totalBytes <= 0L) {
                return 0f;
            }
            return Math.max(0f, Math.min(1f, (float) bytesTransferred / (float) totalBytes));
        }
    }

    public interface Listener {
        void onTransfersChanged();
    }

    private static final class Sample {
        long lastBytes;
        long lastAt;
        double speed;

        Sample(long lastBytes, long lastAt) {
            this.lastBytes = lastBytes;
            this.lastAt = lastAt;
        }
    }

    private final Object lock = new Object();
    private final LinkedHashMap<String, Transfer> entries = new LinkedHashMap<String, Transfer>();
    private final Map<String, Sample> samples = new LinkedHashMap<String, Sample>();
    private volatile Listener listener;

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public List<Transfer> snapshot() {
        synchronized (lock) {
            return new ArrayList<Transfer>(entries.values());
        }
    }

    public void start(String id, String fileName, Direction direction, long totalBytes) {
        synchronized (lock) {
            long now = System.currentTimeMillis();
            entries.put(id, new Transfer(
                id,
                fileName,
                direction,
                0L,
                Math.max(0L, totalBytes),
                0L,
                0L,
                Status.ACTIVE,
                false,
                null
            ));
            samples.put(id, new Sample(0L, now));
            trimLocked();
        }
        notifyChanged();
    }

    public void update(String id, long bytesTransferred, long totalBytes, boolean crcVerified) {
        synchronized (lock) {
            Transfer existing = entries.get(id);
            if (existing == null) {
                return;
            }
            long now = System.currentTimeMillis();
            long total = totalBytes > 0L ? totalBytes : existing.totalBytes;
            long bytes = Math.max(0L, bytesTransferred);
            if (total > 0L) {
                bytes = Math.min(bytes, total);
            }
            Sample sample = samples.get(id);
            if (sample == null) {
                sample = new Sample(bytes, now);
                samples.put(id, sample);
            }
            long elapsed = now - sample.lastAt;
            long delta = bytes - sample.lastBytes;
            if (elapsed > 0L && delta > 0L) {
                double instant = delta * 1000.0 / elapsed;
                sample.speed = sample.speed <= 0.0
                    ? instant
                    : sample.speed * 0.65 + instant * 0.35;
                sample.lastAt = now;
                sample.lastBytes = bytes;
            }
            long speed = Math.max(0L, (long) sample.speed);
            long eta = speed > 0L && total > bytes
                ? (long) Math.ceil((total - bytes) / (double) speed)
                : 0L;
            entries.put(id, new Transfer(
                existing.id,
                existing.fileName,
                existing.direction,
                Math.max(existing.bytesTransferred, bytes),
                total,
                speed,
                eta,
                existing.status == Status.COMPLETED ? Status.COMPLETED : Status.ACTIVE,
                crcVerified || existing.crcVerified,
                null
            ));
        }
        notifyChanged();
    }

    public void complete(String id) {
        synchronized (lock) {
            Transfer existing = entries.get(id);
            if (existing == null) {
                return;
            }
            entries.put(id, new Transfer(
                existing.id,
                existing.fileName,
                existing.direction,
                existing.totalBytes > 0L ? existing.totalBytes : existing.bytesTransferred,
                existing.totalBytes,
                0L,
                0L,
                Status.COMPLETED,
                existing.crcVerified,
                null
            ));
            samples.remove(id);
        }
        notifyChanged();
    }

    public void fail(String id, String message) {
        synchronized (lock) {
            Transfer existing = entries.get(id);
            if (existing == null) {
                return;
            }
            entries.put(id, new Transfer(
                existing.id,
                existing.fileName,
                existing.direction,
                existing.bytesTransferred,
                existing.totalBytes,
                0L,
                0L,
                Status.FAILED,
                existing.crcVerified,
                message
            ));
            samples.remove(id);
        }
        notifyChanged();
    }

    private void trimLocked() {
        while (entries.size() > 48) {
            String oldest = entries.keySet().iterator().next();
            entries.remove(oldest);
            samples.remove(oldest);
        }
    }

    private void notifyChanged() {
        Listener current = listener;
        if (current != null) {
            current.onTransfersChanged();
        }
    }
}
