package com.m5devs.libreshare.lite;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Small HTTP/1.1 server for API 14 devices: one request per connection. */
public final class LiteWebServer {

    public interface Assets {
        InputStream open(String relativePath) throws IOException;
    }

    public interface Storage {
        StorageInfo snapshot();
    }

    public static final class StorageInfo {
        public final long totalBytes;
        public final long availableBytes;

        public StorageInfo(long totalBytes, long availableBytes) {
            this.totalBytes = Math.max(0L, totalBytes);
            this.availableBytes = Math.max(0L, Math.min(availableBytes, totalBytes));
        }

        public long getUsedBytes() {
            return Math.max(0L, totalBytes - availableBytes);
        }

        public String toJson() {
            return "{\"totalBytes\":" + totalBytes
                + ",\"availableBytes\":" + availableBytes
                + ",\"usedBytes\":" + getUsedBytes() + "}";
        }
    }

    private final LiteFileStore store;
    private final int requestedPort;
    private final Assets assets;
    private final Storage storage;
    private final LiteAuth auth;
    private final String hostName;
    private final LiteTransferTracker transferTracker = new LiteTransferTracker();
    private final Object lifecycleLock = new Object();
    private volatile ServerSocket serverSocket;
    private volatile ExecutorService executor;
    private volatile Thread acceptThread;
    private volatile boolean running;

    public LiteWebServer(LiteFileStore store, int requestedPort, Assets assets, Storage storage, LiteAuth auth) {
        this(store, requestedPort, assets, storage, auth, "LibreShare Lite");
    }

    public LiteWebServer(LiteFileStore store, int requestedPort, Assets assets, Storage storage,
                         LiteAuth auth, String hostName) {
        this.store = store;
        this.requestedPort = requestedPort;
        this.assets = assets;
        this.storage = storage;
        this.auth = auth;
        this.hostName = hostName == null ? "LibreShare Lite" : hostName;
    }

    public boolean start() {
        synchronized (lifecycleLock) {
            if (running) {
                return true;
            }
            try {
                ServerSocket socket = new ServerSocket();
                socket.setReuseAddress(true);
                socket.bind(new InetSocketAddress(requestedPort));
                serverSocket = socket;
                running = true;
                executor = new ThreadPoolExecutor(
                    2, 4, 30L, TimeUnit.SECONDS,
                    new ArrayBlockingQueue<Runnable>(32),
                    new ThreadPoolExecutor.CallerRunsPolicy());
                acceptThread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        acceptLoop();
                    }
                }, "LiteWebServer-accept");
                acceptThread.start();
                return true;
            } catch (IOException e) {
                running = false;
                serverSocket = null;
                return false;
            }
        }
    }

    public void stop() {
        ServerSocket socket;
        ExecutorService workers;
        Thread thread;
        synchronized (lifecycleLock) {
            running = false;
            socket = serverSocket;
            workers = executor;
            thread = acceptThread;
            serverSocket = null;
            executor = null;
            acceptThread = null;
        }
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
        if (workers != null) {
            workers.shutdownNow();
        }
        if (thread != null) {
            thread.interrupt();
        }
    }

    public boolean isRunning() {
        return running;
    }

    public int getPort() {
        ServerSocket socket = serverSocket;
        return socket == null ? requestedPort : socket.getLocalPort();
    }

    public LiteTransferTracker getTransferTracker() {
        return transferTracker;
    }

    private void acceptLoop() {
        while (running) {
            ServerSocket socket = serverSocket;
            if (socket == null) {
                return;
            }
            try {
                final Socket client = socket.accept();
                ExecutorService workers = executor;
                if (workers != null) {
                    try {
                        workers.execute(new Runnable() {
                            @Override
                            public void run() {
                                handle(client);
                            }
                        });
                    } catch (RuntimeException e) {
                        closeQuietly(client);
                    }
                } else {
                    closeQuietly(client);
                }
            } catch (IOException e) {
                return;
            }
        }
    }

    private void handle(Socket socket) {
        try {
            socket.setSoTimeout(30_000);
            BufferedInputStream input = new BufferedInputStream(socket.getInputStream());
            BufferedOutputStream output = new BufferedOutputStream(socket.getOutputStream());
            Request request = null;
            try {
                request = readRequest(input, socket.getInetAddress() == null
                    ? "unknown" : socket.getInetAddress().getHostAddress());
            } catch (IOException ignored) {
            }
            if (request == null) {
                sendJson(output, 400, "{\"error\":\"Bad request\"}", null);
                output.flush();
                return;
            }
            try {
                route(request, input, output);
            } catch (Exception e) {
                if (!request.responded) {
                    sendJson(output, 500, "{\"error\":\"Internal server error\"}", null);
                }
            } finally {
                try {
                    output.flush();
                } catch (IOException ignored) {
                }
            }
        } catch (IOException ignored) {
        } finally {
            closeQuietly(socket);
        }
    }

    private void route(Request request, BufferedInputStream input, BufferedOutputStream output) throws IOException {
        String path = request.path;
        if (requiresAuth(path) && !auth.isOpen()) {
            String token = extractToken(request);
            if (token == null || !auth.validateSession(token)) {
                drain(input, request.contentLength());
                sendJson(output, 401, "{\"error\":\"Authentication required\"}", null);
                return;
            }
        }
        if ("GET".equals(request.method) || "HEAD".equals(request.method)) {
            handleGet(request, input, output, path);
            return;
        }
        if ("POST".equals(request.method)) {
            handlePost(request, input, output, path);
            return;
        }
        drain(input, request.contentLength());
        sendJson(output, 405, "{\"error\":\"Method not allowed\"}", null);
    }

    private void handleGet(Request request, BufferedInputStream input, BufferedOutputStream output, String path)
        throws IOException {
        if ("/".equals(path) || "/index.html".equals(path)) {
            serveAsset("index.html", request, output);
        } else if ("/manifest.json".equals(path)) {
            serveAsset("manifest.json", request, output);
        } else if ("/crc32.js".equals(path)) {
            serveAsset("crc32.js", request, output);
        } else if ("/eruda.min.js".equals(path)) {
            serveAsset("eruda.min.js", request, output);
        } else if ("/api/ping".equals(path)) {
            sendJson(output, 200, "{\"status\":\"alive\",\"app\":\"LibreShare Lite\",\"host\":"
                + LiteJson.quote(hostName) + "}", null);
        } else if ("/api/files".equals(path)) {
            sendJson(output, 200, filesJson(), null);
        } else if ("/api/text".equals(path)) {
            sendJson(output, 200, "{\"text\":" + LiteJson.quote(store.getSharedText()) + "}", null);
        } else if ("/api/storage".equals(path)) {
            sendJson(output, 200, storage.snapshot().toJson(), null);
        } else if ("/api/shara/config".equals(path)) {
            sendJson(output, 200,
                "{\"preset\":\"LITE\",\"concurrency\":2,\"chunkSizeBytes\":2097152,"
                    + "\"verifyChecksums\":true,\"engine\":\"lite-java\"}", null);
        } else if ("/api/download-all".equals(path)) {
            sendDownloadAll(request, output);
        } else if (path.startsWith("/api/download/")) {
            sendFileDownload(decode(path.substring("/api/download/".length())), request, output);
        } else if ("/api/upload/status".equals(path)) {
            String uploadId = request.query.get("uploadId");
            sendJson(output, 200, "{\"offset\":" + store.uploadOffset(uploadId == null ? "" : uploadId) + "}", null);
        } else if ("/api/auth/poll-approval".equals(path)) {
            sendJson(output, 200, "{\"status\":\"rejected\"}", null);
        } else {
            serveAsset(path.startsWith("/") ? path.substring(1) : path, request, output);
        }
    }

    private void handlePost(Request request, BufferedInputStream input, BufferedOutputStream output, String path)
        throws IOException {
        if ("/api/upload/init".equals(path)) {
            handleUploadInit(request, input, output);
        } else if ("/api/upload/chunk".equals(path)) {
            handleUploadChunk(request, input, output);
        } else if ("/api/upload/cancel".equals(path)) {
            String uploadId = request.header("x-upload-id");
            if (uploadId == null) {
                uploadId = request.query.get("uploadId");
            }
            if (uploadId == null) {
                uploadId = decode(request.header("x-file-name"));
            }
            drain(input, request.contentLength());
            store.cancelUpload(uploadId == null ? "" : uploadId);
            sendJson(output, 200, "{\"status\":\"cancelled\"}", null);
        } else if ("/api/text".equals(path)) {
            Map<String, Object> body = readJsonBody(request, input);
            if (body == null) {
                sendJson(output, 400, "{\"error\":\"Invalid text request\"}", null);
                return;
            }
            String text = LiteJson.string(body, "text", "");
            LiteTextMessage message = store.setSharedText(text, LiteTextMessage.Source.BROWSER);
            sendJson(output, 200,
                "{\"message\":\"Text updated\",\"text\":"
                    + LiteJson.quote(message == null ? text : message.text) + "}", null);
        } else if ("/api/auth/pin".equals(path)) {
            handlePin(request, input, output);
        } else if ("/api/auth/request-approval".equals(path)) {
            drain(input, request.contentLength());
            sendJson(output, 403, "{\"error\":\"Approval mode is disabled\"}", null);
        } else if ("/api/auth/logout".equals(path)) {
            auth.revokeSession(extractToken(request));
            sendJson(output, 200, "{\"message\":\"Signed out\"}",
                "Set-Cookie: libreshare_session=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0");
        } else {
            drain(input, request.contentLength());
            sendJson(output, 404, "{\"error\":\"Not found\"}", null);
        }
    }

    private void handlePin(Request request, BufferedInputStream input, BufferedOutputStream output) throws IOException {
        Map<String, Object> body = readJsonBody(request, input);
        if (body == null) {
            sendJson(output, 400, "{\"error\":\"Invalid PIN request\"}", null);
            return;
        }
        LiteAuth.PinResult result = auth.validatePin(
            LiteJson.string(body, "pin", ""), request.remoteAddress);
        if (result == LiteAuth.PinResult.DISABLED) {
            sendJson(output, 403, "{\"error\":\"PIN authentication is disabled\"}", null);
        } else if (result == LiteAuth.PinResult.LOCKED) {
            int retryAfter = auth.retryAfterSeconds(request.remoteAddress);
            if (retryAfter <= 0) {
                retryAfter = (int) (LiteAuth.LOCKOUT_MS / 1000L);
            }
            sendJson(output, 429,
                "{\"error\":\"Too many failed PIN attempts\",\"retryAfter\":" + retryAfter + "}",
                "Retry-After: " + retryAfter);
        } else if (result == LiteAuth.PinResult.INVALID) {
            sendJson(output, 401, "{\"error\":\"Invalid PIN\"}", null);
        } else {
            String token = auth.newSession();
            sendJson(output, 200,
                "{\"message\":\"Authenticated\",\"token\":" + LiteJson.quote(token) + "}",
                "Set-Cookie: libreshare_session=" + token + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=86400");
        }
    }

    private void handleUploadInit(Request request, BufferedInputStream input, BufferedOutputStream output)
        throws IOException {
        Map<String, Object> body = readJsonBody(request, input);
        if (body == null) {
            sendJson(output, 400, "{\"error\":\"Invalid init upload request\"}", null);
            return;
        }
        String name = LiteJson.string(body, "name", "upload_" + System.currentTimeMillis() + ".bin");
        long size = LiteJson.number(body, "size", 0L);
        try {
            String uploadId = store.initUpload(name, size);
            transferTracker.start(uploadId, name, LiteTransferTracker.Direction.INCOMING, size);
            sendJson(output, 200, "{\"uploadId\":" + LiteJson.quote(uploadId) + "}", null);
        } catch (LiteFileStore.UploadTooLargeException e) {
            sendJson(output, 400, "{\"error\":" + LiteJson.quote(e.getMessage()) + "}", null);
        }
    }

    private void handleUploadChunk(Request request, BufferedInputStream input, BufferedOutputStream output)
        throws IOException {
        String uploadId = request.header("x-upload-id");
        if (uploadId == null || uploadId.length() == 0) {
            uploadId = decode(request.header("x-file-name"));
        }
        if (uploadId == null || uploadId.length() == 0) {
            uploadId = request.query.get("uploadId");
        }
        long offset = parseLong(request.header("x-chunk-offset"), 0L);
        long total = parseLong(request.header("x-total-bytes"), 0L);
        Long contentLength = request.contentLength();
        if (uploadId == null || uploadId.length() == 0) {
            drain(input, contentLength);
            sendJson(output, 400, "{\"error\":\"Missing X-Upload-Id header\"}", null);
            return;
        }
        if (contentLength == null) {
            sendJson(output, 411, "{\"error\":\"Content-Length required\"}", null);
            return;
        }
        long length = contentLength;
        String crcHeader = request.header("x-chunk-crc32");
        Long expectedCrc = null;
        if (crcHeader != null) {
            String text = crcHeader.trim();
            if (text.startsWith("0x") || text.startsWith("0X")) {
                text = text.substring(2);
            }
            try {
                expectedCrc = Long.valueOf(Long.parseLong(text, 16) & 0xFFFFFFFFL);
            } catch (NumberFormatException e) {
                drain(input, length);
                sendJson(output, 400, "{\"error\":\"Invalid X-Chunk-CRC32 header\"}", null);
                return;
            }
        }
        if (expectedCrc != null && length > MAX_CRC_CHUNK_BYTES) {
            drain(input, length);
            sendJson(output, 413, "{\"error\":\"CRC-verified chunk is too large\"}", null);
            return;
        }
        boolean consumed = false;
        try {
            LiteFileStore.AppendResult result;
            if (expectedCrc != null) {
                consumed = true;
                byte[] bytes = readExact(input, length);
                long actual = LiteCrc32.compute(bytes);
                if (actual != expectedCrc.longValue()) {
                    transferTracker.fail(uploadId, "CRC32 mismatch");
                    sendJson(output, 422,
                        "{\"error\":\"CRC32 mismatch\",\"expected\":" + expectedCrc
                            + ",\"actual\":" + actual + "}", null);
                    return;
                }
                result = store.appendChunk(uploadId, offset, total, length,
                    new ByteArrayInputStream(bytes));
            } else {
                consumed = true;
                result = store.appendChunk(uploadId, offset, total, length, input);
            }
            transferTracker.update(uploadId, result.receivedBytes, result.total,
                expectedCrc != null);
            if (result.completed) {
                transferTracker.complete(uploadId);
            }
            StringBuilder json = new StringBuilder();
            json.append("{\"offset\":").append(result.offset)
                .append(",\"total\":").append(result.total)
                .append(",\"completed\":").append(result.completed);
            if (result.completed && result.file != null) {
                String sha = sha256File(new File(result.file.getPath()));
                if (sha != null) {
                    json.append(",\"sha256\":").append(LiteJson.quote(sha));
                }
            }
            json.append('}');
            sendJson(output, 200, json.toString(), null);
        } catch (LiteFileStore.OffsetMismatchException e) {
            if (!consumed) {
                drain(input, length);
            }
            transferTracker.fail(uploadId, e.getMessage());
            sendJson(output, 409, "{\"offset\":" + e.currentOffset + "}", null);
        } catch (LiteFileStore.UploadTooLargeException e) {
            if (!consumed) {
                drain(input, length);
            }
            transferTracker.fail(uploadId, e.getMessage());
            sendJson(output, 413, "{\"error\":" + LiteJson.quote(e.getMessage()) + "}", null);
        } catch (IOException e) {
            if (!consumed) {
                drain(input, length);
            }
            transferTracker.fail(uploadId, e.getMessage());
            sendJson(output, 400, "{\"error\":\"Could not read chunk\"}", null);
        }
    }

    private void sendFileDownload(String id, Request request, BufferedOutputStream output) throws IOException {
        LiteFile shared = store.find(id);
        if (shared == null) {
            sendJson(output, 404, "{\"error\":\"File not found\"}", null);
            return;
        }
        File file = new File(shared.getPath());
        if (!file.isFile()) {
            sendJson(output, 404, "{\"error\":\"File not found on disk\"}", null);
            return;
        }
        long total = file.length();
        long[] range = parseRange(request.header("range"), total);
        long start = range == null ? 0L : range[0];
        long end = range == null ? total - 1 : range[1];
        long length = total == 0L ? 0L : end - start + 1;
        int status = range == null ? 200 : 206;
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", shared.getType());
        headers.put("Content-Length", Long.toString(length));
        headers.put("Content-Disposition", contentDisposition(shared.getName()));
        headers.put("Accept-Ranges", "bytes");
        headers.put("ETag", "\"" + shared.getId() + "-" + shared.getSize() + "-" + shared.getUploadedAt() + "\"");
        headers.put("X-Content-Type-Options", "nosniff");
        if (range != null) {
            headers.put("Content-Range", "bytes " + start + "-" + end + "/" + total);
            if (length <= MAX_CRC_HEADER_BYTES) {
                Long crc = crc32ForRange(file, start, length);
                if (crc != null) {
                    headers.put("X-Chunk-CRC32", LiteCrc32.toHex(crc.longValue()));
                }
            }
        }
        writeHead(output, status, headers);
        request.responded = true;
        if ("HEAD".equals(request.method) || length == 0L) {
            return;
        }
        String trackingId = "download-" + shared.getId() + "-" + System.nanoTime();
        transferTracker.start(trackingId, shared.getName(), LiteTransferTracker.Direction.OUTGOING, total);
        if (start > 0L) {
            transferTracker.update(trackingId, start, total, false);
        }
        FileInputStream input = new FileInputStream(file);
        try {
            skipFully(input, start);
            byte[] buffer = new byte[16 * 1024];
            long remaining = length;
            long sent = start;
            while (remaining > 0L) {
                int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read < 0) {
                    throw new IOException("Unexpected end of file");
                }
                output.write(buffer, 0, read);
                remaining -= read;
                sent += read;
                transferTracker.update(trackingId, sent, total, false);
            }
            transferTracker.complete(trackingId);
        } catch (IOException e) {
            transferTracker.fail(trackingId, e.getMessage());
            throw e;
        } finally {
            input.close();
        }
    }

    private void sendDownloadAll(Request request, BufferedOutputStream output) throws IOException {
        List<LiteFile> available = new ArrayList<LiteFile>();
        for (LiteFile file : store.list()) {
            if (new File(file.getPath()).isFile()) {
                available.add(file);
            }
        }
        if (available.isEmpty()) {
            sendJson(output, 400, "{\"error\":\"No files available to download\"}", null);
            return;
        }
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/zip");
        headers.put("Content-Disposition", "attachment; filename=\"LibreShare_Files.zip\"");
        headers.put("Transfer-Encoding", "chunked");
        writeHead(output, 200, headers);
        request.responded = true;
        ZipOutputStream zip = new ZipOutputStream(new ChunkedOutputStream(output));
        try {
            for (int i = 0; i < available.size(); i++) {
                LiteFile file = available.get(i);
                String entryName = file.getName().replace('/', '_').replace('\\', '_');
                if (entryName.length() == 0) {
                    entryName = "file_" + i;
                }
                zip.putNextEntry(new ZipEntry(entryName));
                FileInputStream input = new FileInputStream(new File(file.getPath()));
                try {
                    copy(input, zip, Long.MAX_VALUE);
                } finally {
                    input.close();
                }
                zip.closeEntry();
            }
        } finally {
            zip.close();
        }
    }

    private void serveAsset(String relativePath, Request request, BufferedOutputStream output) throws IOException {
        if (!isSafeAssetPath(relativePath)) {
            sendJson(output, 404, "{\"error\":\"Not found\"}", null);
            return;
        }
        InputStream input = null;
        byte[] bytes;
        try {
            input = assets.open(relativePath);
            if (input == null) {
                throw new IOException("Missing asset");
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[16 * 1024];
            int read;
            while ((read = input.read(chunk)) >= 0) {
                buffer.write(chunk, 0, read);
            }
            bytes = buffer.toByteArray();
        } catch (IOException e) {
            sendJson(output, 404, "{\"error\":\"Not found\"}", null);
            return;
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                }
            }
        }
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", mimeType(relativePath));
        headers.put("Content-Length", Integer.toString(bytes.length));
        headers.put("Cache-Control", "no-cache");
        headers.put("X-Content-Type-Options", "nosniff");
        writeHead(output, 200, headers);
        request.responded = true;
        if (!"HEAD".equals(request.method)) {
            output.write(bytes);
        }
    }

    private void sendJson(BufferedOutputStream output, int status, String body, String extraHeader)
        throws IOException {
        byte[] bytes = body.getBytes("UTF-8");
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/json; charset=utf-8");
        headers.put("Content-Length", Integer.toString(bytes.length));
        headers.put("Cache-Control", "no-store");
        headers.put("X-Content-Type-Options", "nosniff");
        if (extraHeader != null) {
            int separator = extraHeader.indexOf(':');
            if (separator > 0) {
                headers.put(extraHeader.substring(0, separator), extraHeader.substring(separator + 1).trim());
            }
        }
        writeHead(output, status, headers);
        output.write(bytes);
    }

    private void writeHead(BufferedOutputStream output, int status, Map<String, String> headers) throws IOException {
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(status).append(' ').append(statusText(status)).append("\r\n");
        head.append("Connection: close\r\n");
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            head.append(entry.getKey()).append(": ").append(entry.getValue()).append("\r\n");
        }
        head.append("\r\n");
        output.write(head.toString().getBytes("ISO-8859-1"));
    }

    private Request readRequest(InputStream input, String remoteAddress) throws IOException {
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        int tail = 0;
        while (true) {
            int value = input.read();
            if (value < 0) {
                return null;
            }
            header.write(value);
            if (header.size() > MAX_HEADER_BYTES) {
                return null;
            }
            tail = (tail << 8) | value;
            if (tail == 0x0D0A0D0A) {
                break;
            }
        }
        String[] lines = new String(header.toByteArray(), "ISO-8859-1").split("\r\n");
        if (lines.length == 0) {
            return null;
        }
        String[] parts = lines[0].split(" ", 3);
        if (parts.length < 2) {
            return null;
        }
        Map<String, String> headers = new LinkedHashMap<String, String>();
        for (int i = 1; i < lines.length; i++) {
            int separator = lines[i].indexOf(':');
            if (separator > 0) {
                headers.put(lines[i].substring(0, separator).trim().toLowerCase(Locale.US),
                    lines[i].substring(separator + 1).trim());
            }
        }
        String target = parts[1];
        String rawPath = target;
        int queryIndex = target.indexOf('?');
        if (queryIndex >= 0) {
            rawPath = target.substring(0, queryIndex);
        }
        Map<String, String> query = new LinkedHashMap<String, String>();
        if (queryIndex >= 0) {
            String[] pairs = target.substring(queryIndex + 1).split("&");
            for (String pair : pairs) {
                if (pair.length() == 0) {
                    continue;
                }
                int equals = pair.indexOf('=');
                String key = equals >= 0 ? pair.substring(0, equals) : pair;
                String value = equals >= 0 ? pair.substring(equals + 1) : "";
                query.put(decode(key), decode(value));
            }
        }
        return new Request(parts[0].toUpperCase(Locale.US), decode(rawPath), query, headers, remoteAddress);
    }

    private Map<String, Object> readJsonBody(Request request, InputStream input) throws IOException {
        Long length = request.contentLength();
        if (length == null || length.longValue() <= 0 || length.longValue() > MAX_JSON_BODY_BYTES) {
            drain(input, length);
            return null;
        }
        byte[] bytes = readExact(input, length.longValue());
        try {
            return LiteJson.parseObject(new String(bytes, "UTF-8"));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static byte[] readExact(InputStream input, long length) throws IOException {
        if (length < 0 || length > Integer.MAX_VALUE) {
            throw new IOException("Invalid body length");
        }
        byte[] bytes = new byte[(int) length];
        int offset = 0;
        while (offset < bytes.length) {
            int read = input.read(bytes, offset, bytes.length - offset);
            if (read < 0) {
                throw new IOException("Unexpected end of body");
            }
            offset += read;
        }
        return bytes;
    }

    private static void drain(InputStream input, Long length) {
        if (length == null || length.longValue() <= 0) {
            return;
        }
        byte[] buffer = new byte[16 * 1024];
        long remaining = length.longValue();
        try {
            while (remaining > 0) {
                int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read < 0) {
                    return;
                }
                remaining -= read;
            }
        } catch (IOException ignored) {
        }
    }

    private String filesJson() {
        StringBuilder json = new StringBuilder("[");
        List<LiteFile> files = store.list();
        for (int i = 0; i < files.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append(files.get(i).toJson());
        }
        json.append(']');
        return json.toString();
    }

    private static boolean requiresAuth(String path) {
        return path.startsWith("/api/")
            && !"/api/ping".equals(path)
            && !path.startsWith("/api/auth/");
    }

    private static String extractToken(Request request) {
        String authorization = request.header("authorization");
        if (authorization != null && authorization.length() > 7
            && authorization.substring(0, 7).equalsIgnoreCase("Bearer ")) {
            String token = authorization.substring(7).trim();
            if (token.length() > 0) {
                return token;
            }
        }
        String headerToken = request.header("x-auth-token");
        if (headerToken != null && headerToken.trim().length() > 0) {
            return headerToken.trim();
        }
        String cookie = request.header("cookie");
        if (cookie != null) {
            String[] parts = cookie.split(";");
            for (String part : parts) {
                int separator = part.indexOf('=');
                if (separator > 0 && "libreshare_session".equals(part.substring(0, separator).trim())) {
                    return part.substring(separator + 1).trim();
                }
            }
        }
        return null;
    }

    private static boolean isSafeAssetPath(String path) {
        if (path == null || path.length() == 0 || path.indexOf('\\') >= 0 || path.indexOf('\u0000') >= 0) {
            return false;
        }
        String[] segments = path.split("/");
        for (String segment : segments) {
            if (segment.length() == 0 || ".".equals(segment) || "..".equals(segment)) {
                return false;
            }
        }
        return true;
    }

    private static String mimeType(String name) {
        int dot = name.lastIndexOf('.');
        String extension = dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.US) : "";
        if ("manifest.json".equals(name)) return "application/manifest+json; charset=utf-8";
        if ("html".equals(extension) || "htm".equals(extension)) return "text/html; charset=utf-8";
        if ("js".equals(extension)) return "application/javascript; charset=utf-8";
        if ("css".equals(extension)) return "text/css; charset=utf-8";
        if ("json".equals(extension)) return "application/json; charset=utf-8";
        if ("webmanifest".equals(extension)) return "application/manifest+json; charset=utf-8";
        if ("svg".equals(extension)) return "image/svg+xml";
        if ("png".equals(extension)) return "image/png";
        if ("jpg".equals(extension) || "jpeg".equals(extension)) return "image/jpeg";
        if ("gif".equals(extension)) return "image/gif";
        if ("webp".equals(extension)) return "image/webp";
        if ("ico".equals(extension)) return "image/x-icon";
        if ("txt".equals(extension)) return "text/plain; charset=utf-8";
        if ("woff".equals(extension)) return "font/woff";
        if ("woff2".equals(extension)) return "font/woff2";
        return "application/octet-stream";
    }

    private static String contentDisposition(String name) {
        StringBuilder ascii = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            ascii.append(c >= 0x20 && c <= 0x7E && c != '"' && c != '\\' ? c : '_');
        }
        String encoded;
        try {
            encoded = URLEncoder.encode(name, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            encoded = ascii.toString();
        }
        return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
    }

    private static String decode(String value) {
        if (value == null) {
            return null;
        }
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }

    private static long parseLong(String value, long fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long[] parseRange(String header, long total) {
        if (header == null || !header.startsWith("bytes=") || total <= 0) {
            return null;
        }
        String spec = header.substring("bytes=".length());
        int comma = spec.indexOf(',');
        if (comma >= 0) {
            spec = spec.substring(0, comma);
        }
        int dash = spec.indexOf('-');
        if (dash < 0) {
            return null;
        }
        try {
            String startText = spec.substring(0, dash).trim();
            String endText = spec.substring(dash + 1).trim();
            if (startText.length() == 0) {
                long suffix = Long.parseLong(endText);
                if (suffix <= 0) {
                    return null;
                }
                return new long[]{Math.max(0L, total - suffix), total - 1};
            }
            long start = Long.parseLong(startText);
            if (start >= total) {
                return null;
            }
            long end = endText.length() == 0 ? total - 1 : Math.min(Long.parseLong(endText), total - 1);
            return start <= end ? new long[]{start, end} : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long crc32ForRange(File file, long start, long length) {
        if (length <= 0 || length > Integer.MAX_VALUE) {
            return null;
        }
        FileInputStream input = null;
        try {
            input = new FileInputStream(file);
            skipFully(input, start);
            byte[] bytes = new byte[(int) length];
            int offset = 0;
            while (offset < bytes.length) {
                int read = input.read(bytes, offset, bytes.length - offset);
                if (read < 0) {
                    break;
                }
                offset += read;
            }
            byte[] actual = new byte[offset];
            System.arraycopy(bytes, 0, actual, 0, offset);
            return Long.valueOf(LiteCrc32.compute(actual));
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

    private static String sha256File(File file) {
        FileInputStream input = null;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            input = new FileInputStream(file);
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                digest.update(buffer, 0, read);
            }
            byte[] hash = digest.digest();
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                String hex = Integer.toHexString(value & 0xFF);
                if (hex.length() < 2) {
                    out.append('0');
                }
                out.append(hex);
            }
            return out.toString();
        } catch (Exception e) {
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

    private static void copy(InputStream input, OutputStream output, long length) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        long remaining = length;
        while (remaining > 0) {
            int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (read < 0) {
                return;
            }
            output.write(buffer, 0, read);
            remaining -= read;
        }
    }

    private static void skipFully(InputStream input, long count) throws IOException {
        long remaining = count;
        while (remaining > 0) {
            long skipped = input.skip(remaining);
            if (skipped <= 0) {
                if (input.read() < 0) {
                    return;
                }
                remaining--;
            } else {
                remaining -= skipped;
            }
        }
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static String statusText(int status) {
        if (status == 200) return "OK";
        if (status == 206) return "Partial Content";
        if (status == 400) return "Bad Request";
        if (status == 401) return "Unauthorized";
        if (status == 403) return "Forbidden";
        if (status == 404) return "Not Found";
        if (status == 405) return "Method Not Allowed";
        if (status == 409) return "Conflict";
        if (status == 411) return "Length Required";
        if (status == 413) return "Payload Too Large";
        if (status == 416) return "Range Not Satisfiable";
        if (status == 422) return "Unprocessable Entity";
        if (status == 429) return "Too Many Requests";
        return "Internal Server Error";
    }

    private static final class Request {
        final String method;
        final String path;
        final Map<String, String> query;
        final Map<String, String> headers;
        final String remoteAddress;
        boolean responded;

        Request(String method, String path, Map<String, String> query, Map<String, String> headers,
                String remoteAddress) {
            this.method = method;
            this.path = path;
            this.query = query;
            this.headers = headers;
            this.remoteAddress = remoteAddress;
        }

        String header(String name) {
            return headers.get(name.toLowerCase(Locale.US));
        }

        Long contentLength() {
            String value = header("content-length");
            if (value == null) {
                return null;
            }
            try {
                return Long.valueOf(Long.parseLong(value.trim()));
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    private static final class ChunkedOutputStream extends OutputStream {
        private final OutputStream output;
        private static final byte[] CRLF = "\r\n".getBytes(Charset.forName("US-ASCII"));
        private static final byte[] END = "0\r\n\r\n".getBytes(Charset.forName("US-ASCII"));

        ChunkedOutputStream(OutputStream output) {
            this.output = output;
        }

        @Override
        public void write(int value) throws IOException {
            write(new byte[]{(byte) value}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            if (length == 0) {
                return;
            }
            output.write(Integer.toHexString(length).getBytes("US-ASCII"));
            output.write(CRLF);
            output.write(bytes, offset, length);
            output.write(CRLF);
        }

        @Override
        public void close() throws IOException {
            output.write(END);
            output.flush();
        }
    }

    private static final int MAX_HEADER_BYTES = 16 * 1024;
    private static final long MAX_JSON_BODY_BYTES = 1024L * 1024L;
    private static final long MAX_CRC_CHUNK_BYTES = 64L * 1024L * 1024L;
    private static final long MAX_CRC_HEADER_BYTES = 32L * 1024L * 1024L;
}
