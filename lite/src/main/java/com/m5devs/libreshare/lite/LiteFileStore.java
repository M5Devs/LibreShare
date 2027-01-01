package com.m5devs.libreshare.lite;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Pure-Java private staging store with out-of-order resumable upload ranges. */
public final class LiteFileStore {

    public interface Listener {
        void onFilesChanged();
    }

    public interface ExportHandler {
        void onCompleted(LiteFile file);
    }

    public interface TextListener {
        void onTextChanged();
    }

    public static final class AppendResult {
        public final long offset;
        public final long total;
        public final boolean completed;
        public final LiteFile file;
        public final long receivedBytes;

        AppendResult(long offset, long total, boolean completed, LiteFile file, long receivedBytes) {
            this.offset = offset;
            this.total = total;
            this.completed = completed;
            this.file = file;
            this.receivedBytes = receivedBytes;
        }
    }

    private static final class UploadSession {
        final String id;
        final String name;
        final long totalBytes;
        final File partFile;
        final File metaFile;
        final List<long[]> ranges;

        UploadSession(String id, String name, long totalBytes, File partFile, File metaFile, List<long[]> ranges) {
            this.id = id;
            this.name = name;
            this.totalBytes = totalBytes;
            this.partFile = partFile;
            this.metaFile = metaFile;
            this.ranges = ranges;
        }
    }

    private final File rootDir;
    private final File sharedDir;
    private final File uploadDir;
    private final File indexFile;
    private final Object lock = new Object();
    private final List<LiteFile> files = new ArrayList<LiteFile>();
    private final List<LiteTextMessage> messages = new ArrayList<LiteTextMessage>();
    private final Map<String, UploadSession> uploads = new LinkedHashMap<String, UploadSession>();
    private volatile String sharedText = "";
    private volatile Listener listener;
    private volatile TextListener textListener;
    private volatile ExportHandler exportHandler;

    public LiteFileStore(Context context) {
        this(new File(context.getFilesDir(), "share"));
    }

    public LiteFileStore(File rootDir) {
        this.rootDir = rootDir;
        this.sharedDir = new File(rootDir, "files");
        this.uploadDir = new File(rootDir, "uploads");
        this.indexFile = new File(rootDir, "index.json");
        sharedDir.mkdirs();
        uploadDir.mkdirs();
        synchronized (lock) {
            loadIndexLocked();
            cleanOrphanedPartsLocked();
        }
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setExportHandler(ExportHandler exportHandler) {
        this.exportHandler = exportHandler;
    }

    public void setTextListener(TextListener textListener) {
        this.textListener = textListener;
    }

    public List<LiteFile> list() {
        synchronized (lock) {
            return new ArrayList<LiteFile>(files);
        }
    }

    public LiteFile find(String id) {
        if (!isValidId(id)) {
            return null;
        }
        synchronized (lock) {
            return findLocked(id);
        }
    }

    public String getSharedText() {
        return sharedText;
    }

    public List<LiteTextMessage> getTextHistory() {
        synchronized (lock) {
            return new ArrayList<LiteTextMessage>(messages);
        }
    }

    public LiteTextMessage setSharedText(String text, LiteTextMessage.Source source) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.length() == 0) {
            return null;
        }
        LiteTextMessage message = new LiteTextMessage(
            newId(),
            trimmed,
            source == null ? LiteTextMessage.Source.BROWSER : source,
            System.currentTimeMillis()
        );
        synchronized (lock) {
            sharedText = trimmed;
            messages.add(message);
            while (messages.size() > 100) {
                messages.remove(0);
            }
        }
        TextListener current = textListener;
        if (current != null) {
            current.onTextChanged();
        }
        return message;
    }

    public String initUpload(String name, long totalBytes) throws UploadTooLargeException {
        if (totalBytes < 0 || totalBytes > MAX_UPLOAD_BYTES) {
            throw new UploadTooLargeException("File exceeds the 8 GiB limit");
        }
        String id = newId();
        File part = new File(uploadDir, id + ".part");
        File meta = new File(uploadDir, id + ".json");
        try {
            if (!part.createNewFile()) {
                throw new IOException("Could not create upload");
            }
        } catch (IOException e) {
            throw new UploadTooLargeException("Could not create upload");
        }
        String safeName = sanitizeName(name);
        UploadSession session = new UploadSession(id, safeName, totalBytes, part, meta, new ArrayList<long[]>());
        synchronized (lock) {
            uploads.put(id, session);
            saveMetaLocked(session);
        }
        return id;
    }

    public long uploadOffset(String id) {
        if (!isValidId(id)) {
            return 0L;
        }
        synchronized (lock) {
            UploadSession session = uploads.get(id);
            if (session == null) {
                session = loadSessionLocked(id);
            }
            if (session == null) {
                LiteFile completed = findLocked(id);
                return completed == null ? 0L : completed.getSize();
            }
            return committedOffset(session.ranges);
        }
    }

    public AppendResult appendChunk(String id, long offset, long declaredTotal, long length, InputStream input)
        throws IOException {
        if (!isValidId(id)) {
            throw new OffsetMismatchException(0L);
        }
        if (length < 0 || length > MAX_CHUNK_BYTES) {
            throw new UploadTooLargeException("Chunk exceeds the 64 MiB limit");
        }
        LiteFile completedFile = null;
        AppendResult result;
        synchronized (lock) {
            UploadSession session = uploads.get(id);
            if (session == null) {
                session = loadSessionLocked(id);
            }
            if (session == null) {
                throw new OffsetMismatchException(0L);
            }
            long total = session.totalBytes > 0 ? session.totalBytes : declaredTotal;
            if (offset < 0 || total <= 0 || offset > total || length > total - offset) {
                throw new OffsetMismatchException(committedOffset(session.ranges));
            }
            RandomAccessFile raf = new RandomAccessFile(session.partFile, "rw");
            try {
                raf.seek(offset);
                copyExactly(input, raf, length);
            } finally {
                raf.close();
            }
            addRange(session.ranges, offset, offset + length);
            saveMetaLocked(session);
            long committed = committedOffset(session.ranges);
            long received = receivedBytes(session.ranges);
            if (committed >= total) {
                completedFile = finalizeUploadLocked(session, total);
                result = new AppendResult(committed, total, true, completedFile, received);
            } else {
                result = new AppendResult(committed, total, false, null, received);
            }
        }
        if (completedFile != null) {
            notifyChanged();
            ExportHandler handler = exportHandler;
            if (handler != null) {
                try {
                    handler.onCompleted(completedFile);
                } catch (RuntimeException ignored) {
                    // Best-effort export; the private copy remains available.
                }
            }
        }
        return result;
    }

    public void cancelUpload(String id) {
        if (!isValidId(id)) {
            return;
        }
        synchronized (lock) {
            UploadSession session = uploads.remove(id);
            if (session != null) {
                session.partFile.delete();
                session.metaFile.delete();
            } else {
                new File(uploadDir, id + ".part").delete();
                new File(uploadDir, id + ".json").delete();
            }
        }
    }

    public LiteFile addFromStream(String displayName, String mimeType, InputStream input) {
        String safeName = sanitizeName(displayName);
        File target;
        synchronized (lock) {
            target = uniqueFileLocked(safeName);
        }
        FileOutputStream output = null;
        try {
            output = new FileOutputStream(target);
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                output.write(buffer, 0, read);
            }
        } catch (IOException e) {
            target.delete();
            return null;
        } finally {
            if (output != null) {
                try {
                    output.close();
                } catch (IOException ignored) {
                }
            }
        }
        LiteFile shared = new LiteFile(
            newId(),
            safeName,
            target.length(),
            mimeType == null || mimeType.length() == 0 ? guessMimeType(safeName) : mimeType,
            System.currentTimeMillis(),
            target.getAbsolutePath()
        );
        synchronized (lock) {
            files.add(0, shared);
            saveIndexLocked();
        }
        notifyChanged();
        return shared;
    }

    public boolean remove(String id) {
        LiteFile removed = null;
        synchronized (lock) {
            for (int i = 0; i < files.size(); i++) {
                if (files.get(i).getId().equals(id)) {
                    removed = files.remove(i);
                    saveIndexLocked();
                    break;
                }
            }
        }
        if (removed == null) {
            return false;
        }
        try {
            File root = sharedDir.getCanonicalFile();
            File target = new File(removed.getPath()).getCanonicalFile();
            if (target.getPath().startsWith(root.getPath() + File.separator)) {
                target.delete();
            }
        } catch (IOException ignored) {
        }
        notifyChanged();
        return true;
    }

    public LiteFile addFromFile(File source, String displayName, String mimeType) {
        if (source == null || !source.isFile() || !source.canRead()) {
            return null;
        }
        FileInputStream input = null;
        try {
            input = new FileInputStream(source);
            return addFromStream(displayName, mimeType, input);
        } catch (IOException e) {
            return null;
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private LiteFile finalizeUploadLocked(UploadSession session, long total) {
        LiteFile existing = findLocked(session.id);
        if (existing != null) {
            return existing;
        }
        String name = sanitizeName(session.name);
        File target = uniqueFileLocked(name);
        if (!session.partFile.renameTo(target)) {
            try {
                copyFile(session.partFile, target);
                session.partFile.delete();
            } catch (IOException e) {
                return null;
            }
        }
        session.metaFile.delete();
        uploads.remove(session.id);
        LiteFile shared = new LiteFile(
            session.id,
            name,
            target.length() > 0 ? target.length() : total,
            guessMimeType(session.name),
            System.currentTimeMillis(),
            target.getAbsolutePath(),
            LiteFile.Origin.RECEIVED
        );
        files.add(0, shared);
        saveIndexLocked();
        return shared;
    }

    private UploadSession loadSessionLocked(String id) {
        if (!isValidId(id)) {
            return null;
        }
        File meta = new File(uploadDir, id + ".json");
        File part = new File(uploadDir, id + ".part");
        if (!meta.isFile() || !part.isFile()) {
            return null;
        }
        try {
            Map<String, Object> json = LiteJson.parseObject(readText(meta));
            List<long[]> ranges = new ArrayList<long[]>();
            List<Object> rawRanges = LiteJson.array(json, "ranges");
            for (Object raw : rawRanges) {
                if (raw instanceof List) {
                    List<?> pair = (List<?>) raw;
                    if (pair.size() >= 2 && pair.get(0) instanceof Number && pair.get(1) instanceof Number) {
                        ranges.add(new long[]{
                            ((Number) pair.get(0)).longValue(),
                            ((Number) pair.get(1)).longValue(),
                        });
                    }
                }
            }
            UploadSession session = new UploadSession(
                id,
                LiteJson.string(json, "name", "upload_" + id),
                LiteJson.number(json, "total", 0L),
                part,
                meta,
                ranges
            );
            uploads.put(id, session);
            return session;
        } catch (Exception e) {
            return null;
        }
    }

    private void saveMetaLocked(UploadSession session) {
        StringBuilder ranges = new StringBuilder("[");
        for (int i = 0; i < session.ranges.size(); i++) {
            if (i > 0) {
                ranges.append(',');
            }
            long[] range = session.ranges.get(i);
            ranges.append('[').append(range[0]).append(',').append(range[1]).append(']');
        }
        ranges.append(']');
        String json = "{"
            + "\"name\":" + LiteJson.quote(session.name)
            + ",\"total\":" + session.totalBytes
            + ",\"ranges\":" + ranges
            + "}";
        atomicWrite(session.metaFile, json);
    }

    private void loadIndexLocked() {
        if (!indexFile.isFile()) {
            return;
        }
        try {
            Object parsed = LiteJson.parse(readText(indexFile));
            if (!(parsed instanceof List)) {
                return;
            }
            for (Object raw : (List<?>) parsed) {
                if (!(raw instanceof Map)) {
                    continue;
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> json = (Map<String, Object>) raw;
                String path = LiteJson.string(json, "path", "");
                File file = path.length() == 0 ? null : new File(path);
                if (file == null || !file.isFile()) {
                    continue;
                }
                String origin = LiteJson.string(json, "origin", "shared");
                files.add(new LiteFile(
                    LiteJson.string(json, "id", ""),
                    LiteJson.string(json, "name", file.getName()),
                    LiteJson.number(json, "size", file.length()),
                    LiteJson.string(json, "type", guessMimeType(file.getName())),
                    LiteJson.number(json, "uploadedAt", file.lastModified()),
                    path,
                    "received".equals(origin) ? LiteFile.Origin.RECEIVED : LiteFile.Origin.SHARED
                ));
            }
        } catch (Exception ignored) {
            // A corrupt listing must not hide files that are still on disk.
        }
    }

    private void saveIndexLocked() {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < files.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            LiteFile file = files.get(i);
            json.append('{')
                .append("\"id\":").append(LiteJson.quote(file.getId()))
                .append(",\"name\":").append(LiteJson.quote(file.getName()))
                .append(",\"size\":").append(file.getSize())
                .append(",\"type\":").append(LiteJson.quote(file.getType()))
                .append(",\"uploadedAt\":").append(file.getUploadedAt())
                .append(",\"path\":").append(LiteJson.quote(file.getPath()))
                .append(",\"origin\":").append(LiteJson.quote(
                    file.getOrigin().name().toLowerCase(Locale.US)))
                .append('}');
        }
        json.append(']');
        atomicWrite(indexFile, json.toString());
    }

    private void cleanOrphanedPartsLocked() {
        File[] children = uploadDir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            String name = child.getName();
            if (name.endsWith(".part")) {
                String metaName = name.substring(0, name.length() - ".part".length()) + ".json";
                if (!new File(uploadDir, metaName).isFile()) {
                    child.delete();
                }
            }
        }
    }

    private LiteFile findLocked(String id) {
        for (LiteFile file : files) {
            if (file.getId().equals(id)) {
                return file;
            }
        }
        return null;
    }

    private File uniqueFileLocked(String name) {
        File candidate = new File(sharedDir, name);
        if (!candidate.exists()) {
            return candidate;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        int index = 1;
        while (candidate.exists() && index < 10000) {
            candidate = new File(sharedDir, base + " (" + index + ")" + extension);
            index++;
        }
        return candidate;
    }

    private String sanitizeName(String name) {
        String value = name == null ? "" : name;
        int slash = Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\'));
        if (slash >= 0) {
            value = value.substring(slash + 1);
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length() && out.length() < 120; i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == '\\' || c == '/' || c == ':' || c == '*' || c == '?'
                || c == '"' || c == '<' || c == '>' || c == '|') {
                out.append('_');
            } else {
                out.append(c);
            }
        }
        String cleaned = out.toString().trim();
        if (cleaned.length() == 0 || ".".equals(cleaned) || "..".equals(cleaned)) {
            return "file_" + System.currentTimeMillis();
        }
        return cleaned;
    }

    private static String guessMimeType(String name) {
        int dot = name.lastIndexOf('.');
        String extension = dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.US) : "";
        if ("html".equals(extension) || "htm".equals(extension)) return "text/html";
        if ("txt".equals(extension) || "log".equals(extension)) return "text/plain";
        if ("json".equals(extension)) return "application/json";
        if ("jpg".equals(extension) || "jpeg".equals(extension)) return "image/jpeg";
        if ("png".equals(extension)) return "image/png";
        if ("gif".equals(extension)) return "image/gif";
        if ("webp".equals(extension)) return "image/webp";
        if ("svg".equals(extension)) return "image/svg+xml";
        if ("mp3".equals(extension)) return "audio/mpeg";
        if ("wav".equals(extension)) return "audio/wav";
        if ("mp4".equals(extension)) return "video/mp4";
        if ("apk".equals(extension)) return "application/vnd.android.package-archive";
        if ("pdf".equals(extension)) return "application/pdf";
        if ("zip".equals(extension)) return "application/zip";
        return "application/octet-stream";
    }

    private static void addRange(List<long[]> ranges, long start, long end) {
        ranges.add(new long[]{start, end});
        Collections.sort(ranges, new Comparator<long[]>() {
            @Override
            public int compare(long[] left, long[] right) {
                return left[0] < right[0] ? -1 : (left[0] > right[0] ? 1 : 0);
            }
        });
        List<long[]> merged = new ArrayList<long[]>();
        for (long[] range : ranges) {
            long[] last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && range[0] <= last[1]) {
                last[1] = Math.max(last[1], range[1]);
            } else {
                merged.add(new long[]{range[0], range[1]});
            }
        }
        ranges.clear();
        ranges.addAll(merged);
    }

    private static long committedOffset(List<long[]> ranges) {
        long committed = 0L;
        for (long[] range : ranges) {
            if (range[0] > committed) {
                break;
            }
            committed = Math.max(committed, range[1]);
        }
        return committed;
    }

    private static long receivedBytes(List<long[]> ranges) {
        long bytes = 0L;
        for (long[] range : ranges) {
            bytes += Math.max(0L, range[1] - range[0]);
        }
        return bytes;
    }

    private static void copyExactly(InputStream input, RandomAccessFile output, long length) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        long remaining = length;
        while (remaining > 0) {
            int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (read < 0) {
                throw new IOException("Unexpected end of chunk");
            }
            output.write(buffer, 0, read);
            remaining -= read;
        }
    }

    private static void copyFile(File source, File target) throws IOException {
        FileInputStream input = new FileInputStream(source);
        FileOutputStream output = new FileOutputStream(target);
        try {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                output.write(buffer, 0, read);
            }
        } finally {
            try {
                input.close();
            } catch (IOException ignored) {
            }
            try {
                output.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static String readText(File file) throws IOException {
        FileInputStream input = new FileInputStream(file);
        try {
            byte[] bytes = new byte[(int) file.length()];
            int offset = 0;
            while (offset < bytes.length) {
                int read = input.read(bytes, offset, bytes.length - offset);
                if (read < 0) {
                    break;
                }
                offset += read;
            }
            return new String(bytes, 0, offset, "UTF-8");
        } finally {
            input.close();
        }
    }

    private static void atomicWrite(File target, String content) {
        File temp = new File(target.getParentFile(), target.getName() + ".tmp");
        FileOutputStream output = null;
        try {
            output = new FileOutputStream(temp);
            output.write(content.getBytes("UTF-8"));
            output.flush();
            output.getFD().sync();
        } catch (IOException e) {
            temp.delete();
            return;
        } finally {
            if (output != null) {
                try {
                    output.close();
                } catch (IOException ignored) {
                }
            }
        }
        if (!temp.renameTo(target)) {
            target.delete();
            if (!temp.renameTo(target)) {
                temp.delete();
            }
        }
    }

    private void notifyChanged() {
        Listener current = listener;
        if (current != null) {
            try {
                current.onFilesChanged();
            } catch (RuntimeException ignored) {
            }
        }
    }

    private static boolean isValidId(String id) {
        if (id == null || id.length() != 32) {
            return false;
        }
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                return false;
            }
        }
        return true;
    }

    private static String newId() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        StringBuilder out = new StringBuilder(32);
        for (byte value : bytes) {
            String hex = Integer.toHexString(value & 0xFF);
            if (hex.length() < 2) {
                out.append('0');
            }
            out.append(hex);
        }
        return out.toString();
    }

    public static final class OffsetMismatchException extends IOException {
        public final long currentOffset;

        public OffsetMismatchException(long currentOffset) {
            super("Upload offset mismatch");
            this.currentOffset = currentOffset;
        }
    }

    public static final class UploadTooLargeException extends IOException {
        public UploadTooLargeException(String message) {
            super(message);
        }
    }

    private static final long MAX_CHUNK_BYTES = 64L * 1024L * 1024L;
    private static final long MAX_UPLOAD_BYTES = 8L * 1024L * 1024L * 1024L;
}
