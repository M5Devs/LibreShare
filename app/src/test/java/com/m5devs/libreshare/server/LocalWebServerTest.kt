package com.m5devs.libreshare.server

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.m5devs.libreshare.auth.AuthManager
import com.m5devs.libreshare.auth.AuthMode
import com.m5devs.libreshare.auth.InMemoryAuthSettings
import com.m5devs.libreshare.shara.SharaServerConfig
import com.m5devs.libreshare.storage.StorageInfo
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalWebServerTest {

    private lateinit var context: Context
    private lateinit var server: LocalWebServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.filesDir.deleteRecursively()
        context.filesDir.mkdirs()
        val auth = AuthManager(InMemoryAuthSettings(AuthMode.OPEN))
        server = LocalWebServer(
            context = context,
            store = SharedFileStore(context),
            requestedPort = 0,
            hostName = { "test-host" },
            storageInfoProvider = { StorageInfo(totalBytes = 1_000L, availableBytes = 400L) },
            auth = auth,
        )
        assertTrue(server.start())
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun openModeNeedsNoAuthentication() {
        assertEquals(200, call("/api/files").code)
        assertEquals(200, call("/api/storage").code)
    }

    @Test
    fun pinModeProtectsApiButLeavesStaticAndPingPublic() {
        startServer(AuthManager(InMemoryAuthSettings(AuthMode.PIN)))

        assertEquals(401, call("/api/files").code)
        assertEquals(401, call("/api/storage").code)
        assertEquals(401, call("/api/text").code)
        assertEquals(200, call("/").code)
        assertEquals(200, call("/api/ping").code)
    }


    @Test
    fun pairingTokenRedirectsAndAuthenticatesSession() {
        val pinAuth = AuthManager(InMemoryAuthSettings(AuthMode.PIN))
        startServer(pinAuth)
        val ticket = pinAuth.issuePairingToken()

        val response = call("/?t=${ticket.token}")
        assertEquals(302, response.code)
        assertEquals("/", response.location)
        val cookie = response.setCookie?.substringBefore(';')
        assertTrue(cookie != null)

        assertEquals(200, call("/api/files", headers = mapOf("Cookie" to cookie!!)).code)
    }

    @Test
    fun invalidPairingTokenRedirectsWithoutSession() {
        startServer(AuthManager(InMemoryAuthSettings(AuthMode.PIN)))

        val response = call("/?t=not-a-token")
        assertEquals(302, response.code)
        assertEquals("/", response.location)
        assertNull(response.setCookie)
        assertEquals(401, call("/api/files").code)
    }

    @Test
    fun servesOfflineCrc32Helper() {
        val response = call("/crc32.js")
        assertEquals(200, response.code)
        assertTrue(String(response.body, Charsets.UTF_8).contains("crc32Hex"))
    }

    @Test
    fun pinLockoutReturnsTooManyRequests() {
        val pinAuth = AuthManager(InMemoryAuthSettings(AuthMode.PIN))
        startServer(pinAuth)
        val wrongPin = if (pinAuth.pin == "000000") "000001" else "000000"

        var response = call(
            "/api/auth/pin",
            method = "POST",
            body = JSONObject().put("pin", wrongPin).toString().toByteArray(),
            headers = mapOf("Content-Type" to "application/json"),
        )
        repeat(4) {
            response = call(
                "/api/auth/pin",
                method = "POST",
                body = JSONObject().put("pin", wrongPin).toString().toByteArray(),
                headers = mapOf("Content-Type" to "application/json"),
            )
        }

        assertEquals(429, response.code)
        assertTrue(JSONObject(String(response.body, Charsets.UTF_8)).getInt("retryAfter") > 0)
    }

    @Test
    fun pinLoginUnlocksStorageUploadDownloadAndText() {
        val pinAuth = AuthManager(InMemoryAuthSettings(AuthMode.PIN))
        startServer(pinAuth)

        val login = loginWithPin(pinAuth.pin)
        val cookieHeaders = mapOf("Cookie" to login.cookie)
        assertEquals(200, call("/api/storage", headers = cookieHeaders).code)
        assertEquals(
            200,
            call(
                "/api/files",
                headers = mapOf("Authorization" to "Bearer ${login.token}"),
            ).code,
        )

        val init = call(
            "/api/upload/init",
            method = "POST",
            body = JSONObject().put("name", "authed.txt").put("size", 5).toString().toByteArray(),
            headers = cookieHeaders + mapOf("Content-Type" to "application/json"),
        )
        assertEquals(200, init.code)
        val uploadId = JSONObject(String(init.body, Charsets.UTF_8)).getString("uploadId")

        val chunk = call(
            "/api/upload/chunk",
            method = "POST",
            body = "hello".toByteArray(),
            headers = cookieHeaders + mapOf(
                "X-Upload-Id" to uploadId,
                "X-Chunk-Offset" to "0",
                "X-Total-Bytes" to "5",
            ),
        )
        assertEquals(200, chunk.code)

        val files = JSONArray(String(call("/api/files", headers = cookieHeaders).body, Charsets.UTF_8))
        assertEquals(1, files.length())
        val fileId = files.getJSONObject(0).getString("id")
        val download = call("/api/download/$fileId", headers = cookieHeaders)
        assertEquals(200, download.code)
        assertEquals("hello", String(download.body, Charsets.UTF_8))

        val textPost = call(
            "/api/text",
            method = "POST",
            body = """{"text":"authed text"}""".toByteArray(),
            headers = cookieHeaders + mapOf("Content-Type" to "application/json"),
        )
        assertEquals(200, textPost.code)
        assertEquals(
            "authed text",
            JSONObject(String(call("/api/text", headers = cookieHeaders).body, Charsets.UTF_8))
                .getString("text"),
        )
    }

    @Test
    fun approvalRequestCreatesSessionAfterHostApproves() {
        val approvalAuth = AuthManager(InMemoryAuthSettings(AuthMode.APPROVAL))
        startServer(approvalAuth)

        val request = call(
            "/api/auth/request-approval",
            method = "POST",
            body = """{"deviceLabel":"Test browser"}""".toByteArray(),
            headers = mapOf("Content-Type" to "application/json"),
        )
        assertEquals(200, request.code)
        val requestId = JSONObject(String(request.body, Charsets.UTF_8)).getString("requestId")

        val pending = call("/api/auth/poll-approval?requestId=$requestId")
        assertEquals("pending", JSONObject(String(pending.body, Charsets.UTF_8)).getString("status"))

        assertTrue(approvalAuth.approve(requestId))
        val approved = call("/api/auth/poll-approval?requestId=$requestId")
        assertEquals("approved", JSONObject(String(approved.body, Charsets.UTF_8)).getString("status"))
        val cookie = approved.setCookie?.substringBefore(';')
        assertTrue(cookie != null)

        assertEquals(200, call("/api/files", headers = mapOf("Cookie" to cookie!!)).code)
    }

    @Test
    fun exposesStorageInfo() {
        val response = call("/api/storage")

        assertEquals(200, response.code)
        val json = JSONObject(String(response.body, Charsets.UTF_8))
        assertEquals(1_000L, json.getLong("totalBytes"))
        assertEquals(400L, json.getLong("availableBytes"))
        assertEquals(600L, json.getLong("usedBytes"))
    }

    @Test
    fun servesBundledWebUi() {
        val response = call("/")
        assertEquals(200, response.code)
        assertTrue(response.contentType.orEmpty().startsWith("text/html"))
        assertTrue(String(response.body, Charsets.UTF_8).contains("LibreShare"))
    }

    @Test
    fun rejectsAssetPathTraversal() {
        val response = call("/%2e%2e/%2e%2e/AndroidManifest.xml")
        assertEquals(404, response.code)
    }

    @Test
    fun reportsHostOnPing() {
        val response = call("/api/ping")
        assertEquals(200, response.code)
        val json = JSONObject(String(response.body, Charsets.UTF_8))
        assertEquals("alive", json.getString("status"))
        assertEquals("test-host", json.getString("host"))
    }

    @Test
    fun acceptsChunksOutOfOrderAndServesTheFile() {
        val uploadId = initUpload("hello.txt", 11)

        val second = sendChunk(uploadId, offset = 6, total = 11, data = "world")
        assertEquals(200, second.code)
        assertEquals(0, statusOffset(uploadId))

        val first = sendChunk(uploadId, offset = 0, total = 11, data = "hello ")
        assertEquals(200, first.code)
        val completion = JSONObject(String(first.body, Charsets.UTF_8))
        assertEquals(11, completion.getLong("offset"))
        assertTrue(completion.getBoolean("completed"))
        assertEquals(11, statusOffset(uploadId))

        val files = JSONArray(String(call("/api/files").body, Charsets.UTF_8))
        assertEquals(1, files.length())
        val file = files.getJSONObject(0)
        assertEquals("hello.txt", file.getString("name"))
        assertEquals(11, file.getLong("size"))

        val download = call("/api/download/${file.getString("id")}")
        assertEquals(200, download.code)
        assertEquals("hello world", String(download.body, Charsets.UTF_8))
    }

    @Test
    fun resumesFromCommittedOffset() {
        val uploadId = initUpload("resume.bin", 10)

        val first = sendChunk(uploadId, offset = 0, total = 10, data = "0123")
        assertEquals(200, first.code)
        assertEquals(4, statusOffset(uploadId))

        val second = sendChunk(uploadId, offset = 4, total = 10, data = "456789")
        assertEquals(200, second.code)
        assertTrue(JSONObject(String(second.body, Charsets.UTF_8)).getBoolean("completed"))
    }

    @Test
    fun rejectsChunkBeyondDeclaredSize() {
        val uploadId = initUpload("small.bin", 4)
        val response = sendChunk(uploadId, offset = 2, total = 4, data = "12345")
        assertEquals(409, response.code)
    }

    @Test
    fun supportsRangeDownloads() {
        val uploadId = initUpload("range.txt", 11)
        sendChunk(uploadId, offset = 0, total = 11, data = "hello world")
        val id = JSONArray(String(call("/api/files").body, Charsets.UTF_8))
            .getJSONObject(0)
            .getString("id")

        val response = call("/api/download/$id", headers = mapOf("Range" to "bytes=6-10"))
        assertEquals(206, response.code)
        assertEquals("world", String(response.body, Charsets.UTF_8))
        assertEquals("bytes 6-10/11", response.contentRange)
    }

    @Test
    fun rangeDownloadIncludesChunkCrcWhenVerificationIsEnabled() {
        startSharaServer()
        val uploadId = initUpload("range-crc.txt", 11)
        sendChunk(uploadId, offset = 0, total = 11, data = "hello world")
        val id = JSONArray(String(call("/api/files").body, Charsets.UTF_8))
            .getJSONObject(0)
            .getString("id")

        val response = call("/api/download/$id", headers = mapOf("Range" to "bytes=6-10"))
        assertEquals(206, response.code)
        assertEquals(crc32Hex("world".toByteArray()), response.chunkCrc)
        assertTrue(response.etag != null && response.etag!!.isNotBlank())
    }

    @Test
    fun streamsAllFilesAsZip() {
        val uploadId = initUpload("zipped.txt", 5)
        sendChunk(uploadId, offset = 0, total = 5, data = "hello")

        val response = call("/api/download-all")
        assertEquals(200, response.code)
        assertEquals("application/zip", response.contentType)

        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(response.body)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = String(zip.readBytes(), Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        assertEquals("hello", entries["zipped.txt"])
    }

    @Test
    fun sharesTextBothWays() {
        val post = call(
            "/api/text",
            method = "POST",
            body = """{"text":"from the browser"}""".toByteArray(),
            headers = mapOf("Content-Type" to "application/json"),
        )
        assertEquals(200, post.code)

        val json = JSONObject(String(call("/api/text").body, Charsets.UTF_8))
        assertEquals("from the browser", json.getString("text"))
    }

    @Test
    fun rejectsUnknownFile() {
        val response = call("/api/download/deadbeef")
        assertEquals(404, response.code)
    }

    @Test
    fun exposesSharaConfig() {
        startSharaServer()
        val response = call("/api/shara/config")
        assertEquals(200, response.code)
        val json = JSONObject(String(response.body, Charsets.UTF_8))
        assertEquals("CUSTOM", json.getString("preset"))
        assertEquals(4, json.getInt("concurrency"))
        assertEquals(4L * 1024L * 1024L, json.getLong("chunkSizeBytes"))
        assertTrue(json.getBoolean("verifyChecksums"))
        assertEquals("shara-core-cpp", json.getString("engine"))
    }

    @Test
    fun acceptsChunkWithMatchingCrc32() {
        startSharaServer()
        val uploadId = initUpload("crc.txt", 5)
        val chunk = sendChunk(
            uploadId,
            offset = 0,
            total = 5,
            data = "hello",
            extraHeaders = mapOf("X-Chunk-CRC32" to crc32Hex("hello".toByteArray())),
        )
        assertEquals(200, chunk.code)
        assertTrue(JSONObject(String(chunk.body, Charsets.UTF_8)).getBoolean("completed"))

        val id = JSONArray(String(call("/api/files").body, Charsets.UTF_8))
            .getJSONObject(0)
            .getString("id")
        assertEquals("hello", String(call("/api/download/$id").body, Charsets.UTF_8))
    }

    @Test
    fun rejectsChunkWithBadCrc32WithoutCommitting() {
        startSharaServer()
        val uploadId = initUpload("bad-crc.txt", 5)
        val chunk = sendChunk(
            uploadId,
            offset = 0,
            total = 5,
            data = "hello",
            extraHeaders = mapOf("X-Chunk-CRC32" to "00000000"),
        )
        assertEquals(422, chunk.code)
        assertEquals(0, statusOffset(uploadId))
        assertEquals(0, JSONArray(String(call("/api/files").body, Charsets.UTF_8)).length())
    }

    @Test
    fun returnsSha256WhenVerificationIsEnabled() {
        startSharaServer()
        val uploadId = initUpload("hashed.txt", 5)
        val chunk = sendChunk(uploadId, offset = 0, total = 5, data = "hello")
        assertEquals(200, chunk.code)
        val json = JSONObject(String(chunk.body, Charsets.UTF_8))
        assertTrue(json.getBoolean("completed"))
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            json.getString("sha256"),
        )
    }

    private fun startServer(newAuth: AuthManager) {
        server.stop()
        server = LocalWebServer(
            context = context,
            store = SharedFileStore(context),
            requestedPort = 0,
            hostName = { "test-host" },
            storageInfoProvider = { StorageInfo(totalBytes = 1_000L, availableBytes = 400L) },
            auth = newAuth,
        )
        assertTrue(server.start())
    }

    private fun startSharaServer() {
        server.stop()
        server = LocalWebServer(
            context = context,
            store = SharedFileStore(context),
            requestedPort = 0,
            hostName = { "test-host" },
            storageInfoProvider = { StorageInfo(totalBytes = 1_000L, availableBytes = 400L) },
            auth = AuthManager(InMemoryAuthSettings(AuthMode.OPEN)),
            sharaConfigProvider = {
                SharaServerConfig(
                    preset = "CUSTOM",
                    concurrency = 4,
                    chunkSizeBytes = 4L * 1024L * 1024L,
                    verifyChecksums = true,
                )
            },
            crc32Provider = { bytes ->
                CRC32().apply { update(bytes) }.value
            },
            sha256FileProvider = { file ->
                MessageDigest.getInstance("SHA-256")
                    .digest(file.readBytes())
                    .joinToString("") { "%02x".format(it) }
            },
        )
        assertTrue(server.start())
    }

    private fun crc32Hex(data: ByteArray): String =
        "%08x".format(CRC32().apply { update(data) }.value)

    private fun loginWithPin(pin: String): LoginResponse {
        val response = call(
            "/api/auth/pin",
            method = "POST",
            body = JSONObject().put("pin", pin).toString().toByteArray(),
            headers = mapOf("Content-Type" to "application/json"),
        )
        assertEquals(200, response.code)
        val json = JSONObject(String(response.body, Charsets.UTF_8))
        val cookieHeader = response.setCookie
        assertTrue(cookieHeader != null)
        assertTrue(cookieHeader!!.contains("HttpOnly"))
        assertTrue(cookieHeader.contains("SameSite=Lax"))
        return LoginResponse(cookieHeader.substringBefore(';'), json.getString("token"))
    }

    private data class LoginResponse(val cookie: String, val token: String)

    private fun initUpload(name: String, size: Long): String {
        val response = call(
            "/api/upload/init",
            method = "POST",
            body = JSONObject().put("name", name).put("size", size).toString().toByteArray(),
            headers = mapOf("Content-Type" to "application/json"),
        )
        assertEquals(200, response.code)
        return JSONObject(String(response.body, Charsets.UTF_8)).getString("uploadId")
    }

    private fun sendChunk(
        uploadId: String,
        offset: Long,
        total: Long,
        data: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Response = call(
        "/api/upload/chunk",
        method = "POST",
        body = data.toByteArray(),
        headers = mapOf(
            "X-Upload-Id" to uploadId,
            "X-Chunk-Offset" to offset.toString(),
            "X-Total-Bytes" to total.toString(),
        ) + extraHeaders,
    )

    private fun statusOffset(uploadId: String): Long {
        val response = call("/api/upload/status?uploadId=$uploadId")
        assertEquals(200, response.code)
        return JSONObject(String(response.body, Charsets.UTF_8)).getLong("offset")
    }

    private data class Response(
        val code: Int,
        val body: ByteArray,
        val contentType: String?,
        val contentRange: String?,
        val setCookie: String?,
        val chunkCrc: String?,
        val etag: String?,
        val location: String?,
    )

    private fun call(
        path: String,
        method: String = "GET",
        body: ByteArray? = null,
        headers: Map<String, String> = emptyMap(),
    ): Response {
        val connection = URL("http://127.0.0.1:${server.port}$path").openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.requestMethod = method
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        if (body != null) {
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val responseBody = stream?.use { it.readBytes() } ?: ByteArray(0)
        val response = Response(
            code = code,
            body = responseBody,
            contentType = connection.contentType,
            contentRange = connection.getHeaderField("Content-Range"),
            setCookie = connection.getHeaderField("Set-Cookie"),
            chunkCrc = connection.getHeaderField("X-Chunk-CRC32"),
            etag = connection.getHeaderField("ETag"),
            location = connection.getHeaderField("Location"),
        )
        connection.disconnect()
        return response
    }
}
