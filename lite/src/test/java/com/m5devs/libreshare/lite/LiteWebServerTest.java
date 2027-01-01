package com.m5devs.libreshare.lite;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class LiteWebServerTest {

    private File root;
    private LiteFileStore store;
    private LiteAuth auth;
    private LiteWebServer server;
    private int port;

    @Before
    public void setUp() throws Exception {
        root = new File(System.getProperty("java.io.tmpdir"),
            "libreshare-lite-test-" + System.nanoTime());
        assertTrue(root.mkdirs());
        store = new LiteFileStore(root);
        final Map<String, String> assets = new HashMap<String, String>();
        assets.put("index.html", "<!doctype html><title>LibreShare Lite</title>");
        assets.put("crc32.js", "function crc32Hex(){return 'test';}");
        LiteWebServer.Assets assetProvider = new LiteWebServer.Assets() {
            @Override
            public InputStream open(String relativePath) throws IOException {
                String value = assets.get(relativePath);
                if (value == null) {
                    throw new FileNotFoundException(relativePath);
                }
                return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
            }
        };
        auth = new LiteAuth(true, "123456");
        server = new LiteWebServer(store, 0, assetProvider, new LiteWebServer.Storage() {
            @Override
            public LiteWebServer.StorageInfo snapshot() {
                return new LiteWebServer.StorageInfo(1000L, 600L);
            }
        }, auth);
        assertTrue(server.start());
        port = server.getPort();
    }

    @After
    public void tearDown() {
        if (server != null) {
            server.stop();
        }
        deleteRecursively(root);
    }

    @Test
    public void pingReturnsAlive() throws Exception {
        Response response = get("/api/ping");
        assertEquals(200, response.status);
        assertTrue(response.body.contains("\"status\":\"alive\""));
        assertTrue(response.body.contains("LibreShare Lite"));
    }

    @Test
    public void pinLockoutReturns429WithRetryAfter() throws Exception {
        auth.setOpen(false);
        for (int i = 0; i < LiteAuth.MAX_FAILED_ATTEMPTS - 1; i++) {
            Response rejected = post("/api/auth/pin",
                "{\"pin\":\"000000\"}".getBytes(StandardCharsets.UTF_8),
                headers("Content-Type", "application/json"));
            assertEquals(rejected.body, 401, rejected.status);
        }
        Response locked = post("/api/auth/pin",
            "{\"pin\":\"000000\"}".getBytes(StandardCharsets.UTF_8),
            headers("Content-Type", "application/json"));
        assertEquals(429, locked.status);
        assertTrue(locked.body.contains("Too many failed PIN attempts"));
        assertTrue(locked.body.contains("\"retryAfter\""));
        assertEquals("60", locked.retryAfter);

        Response correctButLocked = post("/api/auth/pin",
            "{\"pin\":\"123456\"}".getBytes(StandardCharsets.UTF_8),
            headers("Content-Type", "application/json"));
        assertEquals(429, correctButLocked.status);
    }

    @Test
    public void rejectsPathTraversal() throws Exception {
        String response = raw("GET /../app/src/main/AndroidManifest.xml HTTP/1.1\r\n"
            + "Host: localhost\r\nConnection: close\r\n\r\n");
        assertTrue(response, response.startsWith("HTTP/1.1 404"));
    }

    @Test
    public void initialisesAndCompletesUploadWithValidCrc() throws Exception {
        String uploadId = initUpload("hello.txt", 5L);
        Response chunk = post("/api/upload/chunk", "hello".getBytes(StandardCharsets.UTF_8), headers(
            "X-Upload-Id", uploadId,
            "X-Chunk-Offset", "0",
            "X-Total-Bytes", "5",
            "X-File-Name", "hello.txt",
            "X-Chunk-CRC32", "3610a686"
        ));
        assertEquals(chunk.body, 200, chunk.status);
        assertTrue(chunk.body.contains("\"completed\":true"));
        assertTrue(chunk.body.contains("\"sha256\""));
        Response files = get("/api/files");
        assertEquals(200, files.status);
        assertTrue(files.body.contains("hello.txt"));

        Response download = get("/api/download/" + uploadId);
        assertEquals(200, download.status);
        assertEquals("hello", new String(download.bodyBytes, StandardCharsets.UTF_8));
    }

    @Test
    public void badCrcReturns422AndDoesNotCommit() throws Exception {
        String uploadId = initUpload("bad.txt", 5L);
        Response chunk = post("/api/upload/chunk", "hello".getBytes(StandardCharsets.UTF_8), headers(
            "X-Upload-Id", uploadId,
            "X-Chunk-Offset", "0",
            "X-Total-Bytes", "5",
            "X-Chunk-CRC32", "00000000"
        ));
        assertEquals(422, chunk.status);
        assertTrue(chunk.body.contains("CRC32 mismatch"));
        Response status = get("/api/upload/status?uploadId=" + uploadId);
        assertEquals(200, status.status);
        assertTrue(status.body.contains("\"offset\":0"));
        Response files = get("/api/files");
        assertTrue(!files.body.contains("bad.txt"));
    }

    @Test
    public void storageUsesLegacySafeFields() throws Exception {
        Response response = get("/api/storage");
        assertEquals(200, response.status);
        assertTrue(response.body.contains("\"totalBytes\":1000"));
        assertTrue(response.body.contains("\"availableBytes\":600"));
        assertTrue(response.body.contains("\"usedBytes\":400"));
    }

    @Test
    public void sharaConfigReportsLiteJavaEngine() throws Exception {
        Response response = get("/api/shara/config");
        assertEquals(200, response.status);
        assertTrue(response.body.contains("\"concurrency\":2"));
        assertTrue(response.body.contains("\"chunkSizeBytes\":2097152"));
        assertTrue(response.body.contains("\"verifyChecksums\":true"));
        assertTrue(response.body.contains("\"engine\":\"lite-java\""));
    }

    @Test
    public void servesSharedOfflineCrcHelper() throws Exception {
        Response response = get("/crc32.js");
        assertEquals(200, response.status);
        assertTrue(response.body.contains("function crc32Hex"));
        assertTrue(response.contentType.startsWith("application/javascript"));
    }

    private String initUpload(String name, long size) throws Exception {
        Response response = post("/api/upload/init",
            ("{\"name\":\"" + name + "\",\"size\":" + size + "}").getBytes(StandardCharsets.UTF_8),
            headers("Content-Type", "application/json"));
        assertEquals(response.body, 200, response.status);
        int marker = response.body.indexOf("\"uploadId\":\"");
        assertTrue(response.body, marker >= 0);
        int start = marker + "\"uploadId\":\"".length();
        int end = response.body.indexOf('"', start);
        return response.body.substring(start, end);
    }

    private static Map<String, String> headers(String... values) {
        Map<String, String> headers = new HashMap<String, String>();
        for (int i = 0; i + 1 < values.length; i += 2) {
            headers.put(values[i], values[i + 1]);
        }
        return headers;
    }

    private Response get(String path) throws Exception {
        return request("GET", path, null, null);
    }

    private Response post(String path, byte[] body, Map<String, String> headers) throws Exception {
        return request("POST", path, body, headers);
    }

    private Response request(String method, String path, byte[] body, Map<String, String> headers)
        throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:" + port + path)
            .openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                connection.setRequestProperty(entry.getKey(), entry.getValue());
            }
        }
        if (body != null) {
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            OutputStream output = connection.getOutputStream();
            output.write(body);
            output.close();
        }
        int status = connection.getResponseCode();
        InputStream input = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        byte[] responseBody = input == null ? new byte[0] : readAll(input);
        Response response = new Response();
        response.status = status;
        response.bodyBytes = responseBody;
        response.body = new String(responseBody, StandardCharsets.UTF_8);
        response.contentType = connection.getContentType() == null ? "" : connection.getContentType();
        response.retryAfter = connection.getHeaderField("Retry-After");
        connection.disconnect();
        return response;
    }

    private String raw(String request) throws Exception {
        Socket socket = new Socket("127.0.0.1", port);
        try {
            socket.setSoTimeout(5000);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
            socket.getOutputStream().flush();
            byte[] bytes = readAll(socket.getInputStream());
            return new String(bytes, StandardCharsets.ISO_8859_1);
        } finally {
            socket.close();
        }
    }

    private static byte[] readAll(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = input.read(buffer)) >= 0) {
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }

    private static final class Response {
        int status;
        String body;
        byte[] bodyBytes;
        String contentType;
        String retryAfter;
    }
}
