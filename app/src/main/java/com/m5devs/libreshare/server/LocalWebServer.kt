package com.m5devs.libreshare.server

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import com.m5devs.libreshare.BuildConfig
import com.m5devs.libreshare.auth.ApprovalPollResult
import com.m5devs.libreshare.auth.ApprovalRequestResult
import com.m5devs.libreshare.auth.AuthManager
import com.m5devs.libreshare.auth.PairingResult
import com.m5devs.libreshare.auth.PinResult
import com.m5devs.libreshare.auth.SharedPreferencesAuthSettings
import com.m5devs.libreshare.shara.SharaNative
import com.m5devs.libreshare.shara.SharaServerConfig
import com.m5devs.libreshare.storage.StorageInfo
import com.m5devs.libreshare.storage.StorageInfoProvider
import com.m5devs.libreshare.transfer.TransferDirection
import com.m5devs.libreshare.transfer.TransferTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Minimal HTTP/1.1 server that serves the bundled web UI and the JSON API the
 * page expects. One request per connection keeps the implementation small.
 */
class LocalWebServer(
    private val context: Context,
    private val store: SharedFileStore,
    private val requestedPort: Int = DEFAULT_PORT,
    private val hostName: () -> String = { "LibreShare" },
    private val storageInfoProvider: () -> StorageInfo = {
        StorageInfoProvider(context).snapshot()
    },
    private val auth: AuthManager = AuthManager(SharedPreferencesAuthSettings(context)),
    private val sharaConfigProvider: () -> SharaServerConfig = {
        SharaServerConfig(
            preset = "AUTO",
            concurrency = 4,
            chunkSizeBytes = 4L * 1024L * 1024L,
            verifyChecksums = false,
        )
    },
    private val crc32Provider: (ByteArray) -> Long = { SharaNative.crc32(it) },
    private val sha256FileProvider: (File) -> String? = { SharaNative.sha256File(it) },
    private val transferTracker: TransferTracker = TransferTracker(),
) {

    private var serverSocket: ServerSocket? = null
    private var scope: CoroutineScope? = null
    private val connectionLimit = Semaphore(MAX_CONNECTIONS)

    val isRunning: Boolean
        @Synchronized get() = serverSocket != null

    val port: Int
        @Synchronized get() = serverSocket?.localPort ?: requestedPort

    @Synchronized
    fun start(): Boolean {
        if (serverSocket != null) return true
        return try {
            val socket = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(requestedPort))
            }
            serverSocket = socket
            val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope = serverScope
            serverScope.launch {
                while (isActive) {
                    val client = try {
                        socket.accept()
                    } catch (e: IOException) {
                        break
                    }
                    launch {
                        connectionLimit.withPermit { handle(client) }
                    }
                }
            }
            true
        } catch (e: IOException) {
            Log.e(TAG, "Could not start web server on port $requestedPort", e)
            serverSocket = null
            false
        }
    }

    @Synchronized
    fun stop() {
        scope?.cancel()
        scope = null
        try {
            serverSocket?.close()
        } catch (_: IOException) {
            // Socket already closed.
        }
        serverSocket = null
    }

    private class Exchange(
        val input: BufferedInputStream,
        val output: BufferedOutputStream,
    ) {
        var responded = false
    }

    private fun handle(socket: Socket) {
        socket.use {
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val exchange = Exchange(
                BufferedInputStream(socket.getInputStream()),
                BufferedOutputStream(socket.getOutputStream()),
            )
            val request = try {
                readRequest(exchange.input, socket.inetAddress?.hostAddress ?: "unknown")
            } catch (e: IOException) {
                null
            }
            if (request == null) {
                sendJson(exchange, 400, JSONObject().put("error", "Bad request"))
                exchange.output.flush()
                return
            }
            try {
                route(request, exchange)
            } catch (e: Exception) {
                Log.w(TAG, "Request failed: ${request.method} ${request.path}", e)
                if (!exchange.responded) {
                    runCatching {
                        sendJson(exchange, 500, JSONObject().put("error", "Internal server error"))
                    }
                }
            } finally {
                runCatching { exchange.output.flush() }
            }
        }
    }

    private fun route(request: Request, exchange: Exchange) {
        val path = request.path
        if ((request.method == "GET" || request.method == "HEAD") &&
            (path == "/" || path == "/index.html") &&
            !request.query["t"].isNullOrEmpty()
        ) {
            handlePairingLogin(request, exchange)
            return
        }
        if (requiresAuthentication(path) && !auth.isOpen) {
            val token = extractSessionToken(request)
            if (token == null || auth.validateSession(token) == null) {
                drain(exchange.input, request.contentLength ?: 0)
                sendJson(exchange, 401, JSONObject().put("error", "Authentication required"))
                return
            }
        }
        when {
            request.method == "GET" || request.method == "HEAD" -> when {
                path == "/" || path == "/index.html" -> serveAsset("index.html", request, exchange)
                path == "/manifest.json" -> serveAsset(
                    "manifest.json",
                    request,
                    exchange,
                    "application/manifest+json; charset=utf-8",
                )
                path == "/crc32.js" -> serveAsset(
                    "crc32.js",
                    request,
                    exchange,
                    "application/javascript; charset=utf-8",
                )
                path == "/eruda.min.js" -> {
                    if (BuildConfig.DEBUG) {
                        serveAsset("eruda.min.js", request, exchange, "application/javascript; charset=utf-8")
                    } else {
                        sendJson(exchange, 404, JSONObject().put("error", "Not found"))
                    }
                }
                path == "/api/ping" -> sendJson(
                    exchange,
                    200,
                    JSONObject()
                        .put("status", "alive")
                        .put("app", "LibreShare")
                        .put("host", hostName()),
                )
                path == "/api/files" -> {
                    val files = JSONArray()
                    store.list().forEach { files.put(it.toJson()) }
                    sendJson(exchange, 200, files)
                }
                path == "/api/text" -> sendJson(
                    exchange,
                    200,
                    JSONObject().put("text", store.sharedText),
                )
                path == "/api/storage" -> sendJson(
                    exchange,
                    200,
                    storageInfoProvider().toJson(),
                )
                path == "/api/shara/config" -> {
                    val config = sharaConfigProvider()
                    sendJson(
                        exchange,
                        200,
                        JSONObject()
                            .put("preset", config.preset)
                            .put("concurrency", config.concurrency)
                            .put("chunkSizeBytes", config.chunkSizeBytes)
                            .put("verifyChecksums", config.verifyChecksums)
                            .put("engine", "shara-core-cpp"),
                    )
                }
                path == "/api/download-all" -> sendDownloadAll(request, exchange)
                path.startsWith("/api/download/") -> {
                    val id = Uri.decode(path.removePrefix("/api/download/"))
                    sendFileDownload(id, request, exchange)
                }
                path == "/api/upload/status" -> {
                    val uploadId = request.query["uploadId"] ?: request.query["filename"].orEmpty()
                    sendJson(
                        exchange,
                        200,
                        JSONObject().put("offset", store.uploadOffset(uploadId)),
                    )
                }
                path == "/api/auth/poll-approval" -> handleApprovalPoll(request, exchange)
                else -> serveAsset(path.removePrefix("/"), request, exchange)
            }

            request.method == "POST" -> when (path) {
                "/api/upload/init" -> handleUploadInit(request, exchange)
                "/api/upload/chunk" -> handleUploadChunk(request, exchange)
                "/api/upload/cancel" -> {
                    val uploadId = request.header("x-upload-id")
                        ?: request.query["uploadId"]
                        ?: Uri.decode(request.header("x-file-name").orEmpty())
                    drain(exchange.input, request.contentLength ?: 0)
                    store.cancelUpload(uploadId)
                    sendJson(exchange, 200, JSONObject().put("status", "cancelled"))
                }
                "/api/text" -> {
                    val body = readJsonBody(request.contentLength, exchange.input)
                    val text = body?.optString("text").orEmpty()
                    val message = store.setSharedText(text, TextSource.BROWSER)
                    sendJson(
                        exchange,
                        200,
                        JSONObject()
                            .put("message", "Text updated")
                            .put("text", message?.text ?: text),
                    )
                }
                "/api/auth/pin" -> handlePinAuthentication(request, exchange)
                "/api/auth/request-approval" -> handleApprovalRequest(request, exchange)
                "/api/auth/logout" -> handleLogout(request, exchange)
                else -> {
                    drain(exchange.input, request.contentLength ?: 0)
                    sendJson(exchange, 404, JSONObject().put("error", "Not found"))
                }
            }

            else -> sendJson(exchange, 405, JSONObject().put("error", "Method not allowed"))
        }
    }

    private fun handlePairingLogin(request: Request, exchange: Exchange) {
        val token = request.query["t"].orEmpty()
        when (val result = auth.consumePairingToken(
            token = token,
            clientIp = request.remoteAddress,
            userAgent = request.header("user-agent").orEmpty(),
        )) {
            is PairingResult.Success -> sendRedirect(
                exchange,
                location = "/",
                extraHeaders = mapOf("Set-Cookie" to sessionCookie(result.sessionToken)),
            )
            PairingResult.Invalid -> sendRedirect(exchange, location = "/")
        }
    }

    private fun sendRedirect(
        exchange: Exchange,
        location: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val headers = linkedMapOf(
            "Location" to location,
            "Content-Length" to "0",
            "Cache-Control" to "no-store",
            "X-Content-Type-Options" to "nosniff",
        )
        headers.putAll(extraHeaders)
        writeHead(exchange, 302, headers)
        exchange.responded = true
    }

    private fun handlePinAuthentication(request: Request, exchange: Exchange) {
        val body = readJsonBody(request.contentLength, exchange.input)
        if (body == null) {
            drain(exchange.input, request.contentLength ?: 0)
            sendJson(exchange, 400, JSONObject().put("error", "Invalid PIN request"))
            return
        }
        when (val result = auth.validatePin(body.optString("pin"), request.remoteAddress)) {
            is PinResult.Success -> sendJson(
                exchange,
                200,
                JSONObject()
                    .put("message", "Authenticated")
                    .put("token", result.token),
                mapOf("Set-Cookie" to sessionCookie(result.token)),
            )
            PinResult.Invalid -> sendJson(
                exchange,
                401,
                JSONObject().put("error", "Invalid PIN"),
            )
            is PinResult.Locked -> sendJson(
                exchange,
                429,
                JSONObject()
                    .put("error", "Too many failed attempts")
                    .put("retryAfter", result.retryAfterSeconds),
                mapOf("Retry-After" to result.retryAfterSeconds.toString()),
            )
            PinResult.Disabled -> sendJson(
                exchange,
                403,
                JSONObject().put("error", "PIN authentication is disabled"),
            )
        }
    }

    private fun handleApprovalRequest(request: Request, exchange: Exchange) {
        val body = readJsonBody(request.contentLength, exchange.input)
        if (body == null) {
            drain(exchange.input, request.contentLength ?: 0)
            sendJson(exchange, 400, JSONObject().put("error", "Invalid approval request"))
            return
        }
        val result = auth.requestApproval(
            deviceLabel = body.optString("deviceLabel"),
            clientIp = request.remoteAddress,
            userAgent = request.header("user-agent").orEmpty(),
        )
        when (result) {
            is ApprovalRequestResult.Pending -> sendJson(
                exchange,
                200,
                JSONObject().put("requestId", result.requestId),
            )
            ApprovalRequestResult.TooMany -> sendJson(
                exchange,
                429,
                JSONObject().put("error", "Too many pending requests"),
            )
            ApprovalRequestResult.Disabled -> sendJson(
                exchange,
                403,
                JSONObject().put("error", "Approval mode is disabled"),
            )
        }
    }

    private fun handleApprovalPoll(request: Request, exchange: Exchange) {
        val requestId = request.query["requestId"].orEmpty()
        if (requestId.isEmpty()) {
            sendJson(exchange, 200, JSONObject().put("status", "rejected"))
            return
        }
        when (val result = auth.pollApproval(requestId)) {
            ApprovalPollResult.Pending -> sendJson(
                exchange,
                200,
                JSONObject().put("status", "pending"),
            )
            is ApprovalPollResult.Approved -> sendJson(
                exchange,
                200,
                JSONObject()
                    .put("status", "approved")
                    .put("token", result.token),
                mapOf("Set-Cookie" to sessionCookie(result.token)),
            )
            ApprovalPollResult.Rejected -> sendJson(
                exchange,
                200,
                JSONObject().put("status", "rejected"),
            )
        }
    }

    private fun handleLogout(request: Request, exchange: Exchange) {
        extractSessionToken(request)?.let { auth.revokeSession(it) }
        sendJson(
            exchange,
            200,
            JSONObject().put("message", "Signed out"),
            mapOf("Set-Cookie" to clearSessionCookie()),
        )
    }

    private fun requiresAuthentication(path: String): Boolean =
        path.startsWith("/api/") &&
            path != "/api/ping" &&
            !path.startsWith("/api/auth/")

    private fun extractSessionToken(request: Request): String? {
        val authorization = request.header("authorization")
        if (authorization != null && authorization.startsWith("Bearer ", ignoreCase = true)) {
            val token = authorization.substringAfter(' ').trim()
            if (token.isNotEmpty()) return token
        }
        val headerToken = request.header("x-auth-token")?.trim()
        if (!headerToken.isNullOrEmpty()) return headerToken
        return cookieValue(request.header("cookie"), SESSION_COOKIE)
    }

    private fun cookieValue(header: String?, name: String): String? {
        header?.split(';')?.forEach { part ->
            val separator = part.indexOf('=')
            if (separator > 0 && part.substring(0, separator).trim() == name) {
                return part.substring(separator + 1).trim()
            }
        }
        return null
    }

    private fun sessionCookie(token: String): String =
        "$SESSION_COOKIE=$token; Path=/; HttpOnly; SameSite=Lax; Max-Age=$SESSION_MAX_AGE_SECONDS"

    private fun clearSessionCookie(): String =
        "$SESSION_COOKIE=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0"

    private fun handleUploadInit(request: Request, exchange: Exchange) {
        val body = readJsonBody(request.contentLength, exchange.input)
        if (body == null) {
            if ((request.contentLength ?: 0) > MAX_JSON_BODY_BYTES) {
                drain(exchange.input, request.contentLength ?: 0)
            }
            sendJson(exchange, 400, JSONObject().put("error", "Invalid init upload request"))
            return
        }
        val name = body.optString("name").ifEmpty { "upload_${System.currentTimeMillis()}.bin" }
        val total = body.optLong("size", 0)
        try {
            val uploadId = store.initUpload(name, total)
            transferTracker.start(uploadId, name, TransferDirection.INCOMING, total)
            sendJson(exchange, 200, JSONObject().put("uploadId", uploadId))
        } catch (e: UploadTooLargeException) {
            sendJson(exchange, 400, JSONObject().put("error", e.message))
        }
    }

    private fun handleUploadChunk(request: Request, exchange: Exchange) {
        val uploadId = request.header("x-upload-id")
            ?: Uri.decode(request.header("x-file-name").orEmpty()).ifEmpty {
                request.query["uploadId"] ?: request.query["filename"].orEmpty()
            }
        val offset = request.header("x-chunk-offset")?.toLongOrNull() ?: 0L
        val total = request.header("x-total-bytes")?.toLongOrNull() ?: 0L
        val length = request.contentLength

        if (uploadId.isEmpty()) {
            drain(exchange.input, length ?: 0)
            sendJson(exchange, 400, JSONObject().put("error", "Missing X-Upload-Id header"))
            return
        }
        if (length == null) {
            sendJson(exchange, 411, JSONObject().put("error", "Content-Length required"))
            return
        }

        val crcHeader = request.header("x-chunk-crc32")
        val expectedCrc = crcHeader?.trim()?.removePrefix("0x")?.removePrefix("0X")?.toLongOrNull(16)
        if (crcHeader != null && expectedCrc == null) {
            drain(exchange.input, length)
            sendJson(exchange, 400, JSONObject().put("error", "Invalid X-Chunk-CRC32 header"))
            return
        }
        if (expectedCrc != null && length > MAX_CRC_CHUNK_BYTES) {
            drain(exchange.input, length)
            sendJson(exchange, 413, JSONObject().put("error", "CRC-verified chunk is too large"))
            return
        }

        var bodyConsumed = false
        try {
            val result = if (expectedCrc != null) {
                bodyConsumed = true
                val bytes = readExactBytes(exchange.input, length)
                val actual = crc32Provider(bytes) and 0xFFFFFFFFL
                if (actual != expectedCrc) {
                    transferTracker.fail(uploadId, "CRC32 mismatch")
                    sendJson(
                        exchange,
                        422,
                        JSONObject()
                            .put("error", "CRC32 mismatch")
                            .put("expected", expectedCrc)
                            .put("actual", actual),
                    )
                    return
                }
                store.appendChunk(
                    uploadId,
                    offset,
                    total,
                    length,
                    ByteArrayInputStream(bytes),
                )
            } else {
                store.appendChunk(uploadId, offset, total, length, exchange.input)
            }
            transferTracker.update(
                uploadId,
                result.receivedBytes,
                result.total,
                crcVerified = expectedCrc != null,
            )
            if (result.completed) {
                transferTracker.complete(uploadId, crcVerified = expectedCrc != null)
            }
            val json = JSONObject()
                .put("offset", result.offset)
                .put("total", result.total)
                .put("completed", result.completed)
            if (result.completed) {
                val verify = runCatching { sharaConfigProvider().verifyChecksums }.getOrDefault(false)
                if (verify) {
                    val completedFile = result.file?.let { File(it.path) }
                    val sha256 = completedFile?.let {
                        runCatching { sha256FileProvider(it) }.getOrNull()
                    }
                    if (!sha256.isNullOrEmpty()) json.put("sha256", sha256)
                }
            }
            sendJson(exchange, 200, json)
        } catch (e: OffsetMismatchException) {
            if (!bodyConsumed) drain(exchange.input, length)
            transferTracker.fail(uploadId, e.message)
            sendJson(exchange, 409, JSONObject().put("offset", e.currentOffset))
        } catch (e: UploadTooLargeException) {
            if (!bodyConsumed) drain(exchange.input, length)
            transferTracker.fail(uploadId, e.message)
            sendJson(exchange, 413, JSONObject().put("error", e.message))
        } catch (e: IOException) {
            if (!bodyConsumed) drain(exchange.input, length)
            transferTracker.fail(uploadId, e.message)
            sendJson(exchange, 400, JSONObject().put("error", "Could not read chunk"))
        }
    }

    private fun sendFileDownload(id: String, request: Request, exchange: Exchange) {
        val shared = store.find(id)
        if (shared == null) {
            sendJson(exchange, 404, JSONObject().put("error", "File not found"))
            return
        }
        val file = File(shared.path)
        if (!file.exists()) {
            sendJson(exchange, 404, JSONObject().put("error", "File not found on disk"))
            return
        }
        val total = file.length()
        val range = parseRange(request.header("range"), total)
        val start = range?.first ?: 0L
        val end = range?.second ?: (total - 1)
        val length = if (total == 0L) 0L else end - start + 1
        val status = if (range != null) 206 else 200

        val headers = linkedMapOf(
            "Content-Type" to (shared.type.ifEmpty { mimeTypeFor(shared.name) }),
            "Content-Length" to length.toString(),
            "Content-Disposition" to contentDisposition(shared.name),
            "Accept-Ranges" to "bytes",
            "ETag" to "\"${shared.id}-${shared.size}-${shared.uploadedAt}\"",
            "X-Content-Type-Options" to "nosniff",
        )
        if (range != null) {
            headers["Content-Range"] = "bytes $start-$end/$total"
            val verify = runCatching { sharaConfigProvider().verifyChecksums }.getOrDefault(false)
            if (verify) {
                crc32ForRange(file, start, length)?.let { crc ->
                    headers["X-Chunk-CRC32"] = "%08x".format(crc)
                }
            }
        }
        writeHead(exchange, status, headers)
        exchange.responded = true
        if (request.method == "HEAD" || length == 0L) return

        val trackingId = "download-${shared.id}-${System.nanoTime()}"
        transferTracker.start(trackingId, shared.name, TransferDirection.OUTGOING, total)
        if (start > 0L) transferTracker.update(trackingId, start, total)
        try {
            file.inputStream().use { input ->
                if (start > 0) input.skipFully(start)
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var remaining = length
                var sent = start
                while (remaining > 0L) {
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) throw IOException("Unexpected end of file")
                    exchange.output.write(buffer, 0, read)
                    remaining -= read
                    sent += read
                    transferTracker.update(trackingId, sent, total)
                }
            }
            transferTracker.complete(trackingId)
        } catch (e: IOException) {
            transferTracker.fail(trackingId, e.message)
            throw e
        }
    }

    private fun crc32ForRange(file: File, start: Long, length: Long): Long? {
        if (length <= 0L || length > MAX_CRC_HEADER_BYTES) return null
        return runCatching {
            file.inputStream().use { input ->
                if (start > 0L) input.skipFully(start)
                val bytes = ByteArray(length.toInt())
                var offset = 0
                while (offset < bytes.size) {
                    val read = input.read(bytes, offset, bytes.size - offset)
                    if (read < 0) break
                    offset += read
                }
                crc32Provider(bytes.copyOf(offset)) and 0xFFFFFFFFL
            }
        }.getOrNull()
    }

    private fun sendDownloadAll(request: Request, exchange: Exchange) {
        val available = store.list().mapNotNull { shared ->
            File(shared.path).takeIf { it.exists() }?.let { shared to it }
        }
        if (available.isEmpty()) {
            sendJson(exchange, 400, JSONObject().put("error", "No files available to download"))
            return
        }

        if (request.method == "HEAD") {
            writeHead(
                exchange,
                200,
                linkedMapOf(
                    "Content-Type" to "application/zip",
                    "Content-Length" to "0",
                ),
            )
            exchange.responded = true
            return
        }

        writeHead(
            exchange,
            200,
            linkedMapOf(
                "Content-Type" to "application/zip",
                "Content-Disposition" to "attachment; filename=\"LibreShare_Files.zip\"",
                "Transfer-Encoding" to "chunked",
                "X-Content-Type-Options" to "nosniff",
            ),
        )
        exchange.responded = true

        val zip = ZipOutputStream(ChunkedOutputStream(exchange.output))
        zip.use { output ->
            val used = mutableSetOf<String>()
            available.forEachIndexed { index, (shared, file) ->
                var entryName = shared.name.replace('/', '_').replace('\\', '_').ifEmpty { "file_$index" }
                while (!used.add(entryName)) entryName = "${index}_$entryName"
                output.putNextEntry(ZipEntry(entryName))
                file.inputStream().use { input -> input.copyTo(output) }
                output.closeEntry()
            }
        }
    }

    private fun serveAsset(
        relativePath: String,
        request: Request,
        exchange: Exchange,
        contentType: String? = null,
    ) {
        if (!isSafeAssetPath(relativePath)) {
            sendJson(exchange, 404, JSONObject().put("error", "Not found"))
            return
        }
        val bytes = try {
            context.assets.open("$ASSET_ROOT/$relativePath").use { it.readBytes() }
        } catch (e: IOException) {
            sendJson(exchange, 404, JSONObject().put("error", "Not found"))
            return
        }
        writeHead(
            exchange,
            200,
            linkedMapOf(
                "Content-Type" to (contentType ?: mimeTypeFor(relativePath)),
                "Content-Length" to bytes.size.toString(),
                "Cache-Control" to "no-cache",
                "X-Content-Type-Options" to "nosniff",
            ),
        )
        exchange.responded = true
        if (request.method != "HEAD") exchange.output.write(bytes)
    }

    private fun sendJson(
        exchange: Exchange,
        status: Int,
        body: Any,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val bytes = body.toString().toByteArray(StandardCharsets.UTF_8)
        val headers = linkedMapOf(
            "Content-Type" to "application/json; charset=utf-8",
            "Content-Length" to bytes.size.toString(),
            "Cache-Control" to "no-store",
            "X-Content-Type-Options" to "nosniff",
        )
        headers.putAll(extraHeaders)
        writeHead(exchange, status, headers)
        exchange.responded = true
        exchange.output.write(bytes)
    }

    private fun writeHead(exchange: Exchange, status: Int, headers: Map<String, String>) {
        val builder = StringBuilder()
        builder.append("HTTP/1.1 ").append(status).append(' ').append(statusText(status)).append("\r\n")
        builder.append("Connection: close\r\n")
        headers.forEach { (name, value) -> builder.append(name).append(": ").append(value).append("\r\n") }
        builder.append("\r\n")
        exchange.output.write(builder.toString().toByteArray(StandardCharsets.ISO_8859_1))
    }

    private fun readRequest(input: InputStream, remoteAddress: String): Request? {
        val headerBytes = ByteArrayOutputStream()
        var tail = 0
        while (true) {
            val byte = input.read()
            if (byte < 0) return null
            headerBytes.write(byte)
            if (headerBytes.size() > MAX_HEADER_BYTES) return null
            tail = (tail shl 8) or byte
            if (tail == 0x0D0A0D0A) break
        }
        val lines = String(headerBytes.toByteArray(), StandardCharsets.ISO_8859_1)
            .split("\r\n")
            .filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null

        val parts = lines.first().split(' ', limit = 3)
        if (parts.size < 2) return null
        val method = parts[0].uppercase(Locale.US)
        val target = parts[1]

        val headers = mutableMapOf<String, String>()
        for (line in lines.drop(1)) {
            val separator = line.indexOf(':')
            if (separator <= 0) continue
            headers[line.substring(0, separator).trim().lowercase(Locale.US)] =
                line.substring(separator + 1).trim()
        }

        val rawPath = target.substringBefore('?')
        val query = mutableMapOf<String, String>()
        target.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.forEach { pair ->
            val key = pair.substringBefore('=')
            val value = pair.substringAfter('=', "")
            query[Uri.decode(key)] = Uri.decode(value)
        }

        return Request(
            method = method,
            path = Uri.decode(rawPath).ifEmpty { "/" },
            query = query,
            headers = headers,
            remoteAddress = remoteAddress,
        )
    }

    private fun readExactBytes(input: InputStream, length: Long): ByteArray {
        if (length < 0L || length > Int.MAX_VALUE) {
            throw IOException("Invalid chunk length")
        }
        val bytes = ByteArray(length.toInt())
        var offset = 0
        while (offset < bytes.size) {
            val read = input.read(bytes, offset, bytes.size - offset)
            if (read < 0) throw IOException("Unexpected end of chunk")
            offset += read
        }
        return bytes
    }

    private fun readJsonBody(length: Long?, input: InputStream): JSONObject? {
        if (length == null || length <= 0 || length > MAX_JSON_BODY_BYTES) return null
        val bytes = ByteArray(length.toInt())
        var read = 0
        while (read < bytes.size) {
            val count = input.read(bytes, read, bytes.size - read)
            if (count < 0) return null
            read += count
        }
        return try {
            JSONObject(String(bytes, StandardCharsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    private fun drain(input: InputStream, length: Long) {
        var remaining = length
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        try {
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read < 0) break
                remaining -= read
            }
        } catch (_: IOException) {
            // Client went away; nothing left to drain.
        }
    }

    private fun copyStream(input: InputStream, output: OutputStream, length: Long) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var remaining = length
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) break
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun InputStream.skipFully(count: Long) {
        var remaining = count
        while (remaining > 0) {
            val skipped = skip(remaining)
            if (skipped <= 0) {
                if (read() < 0) return
                remaining--
            } else {
                remaining -= skipped
            }
        }
    }

    private fun parseRange(header: String?, total: Long): Pair<Long, Long>? {
        if (header == null || !header.startsWith("bytes=") || total <= 0) return null
        val spec = header.removePrefix("bytes=").substringBefore(',')
        val startText = spec.substringBefore('-').trim()
        val endText = spec.substringAfter('-', "").trim()
        return try {
            when {
                startText.isEmpty() -> {
                    val suffix = endText.toLong()
                    if (suffix <= 0) return null
                    val start = maxOf(0, total - suffix)
                    start to (total - 1)
                }
                endText.isEmpty() -> {
                    val start = startText.toLong()
                    if (start >= total) return null
                    start to (total - 1)
                }
                else -> {
                    val start = startText.toLong()
                    val end = minOf(endText.toLong(), total - 1)
                    if (start > end) return null
                    start to end
                }
            }
        } catch (_: NumberFormatException) {
            null
        }
    }

    private fun isSafeAssetPath(relativePath: String): Boolean {
        if (relativePath.isEmpty() || relativePath.contains('\\') || relativePath.contains('\u0000')) {
            return false
        }
        val segments = relativePath.split('/')
        return segments.none { it.isEmpty() || it == "." || it == ".." }
    }

    private fun mimeTypeFor(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase(Locale.US)
        return when (extension) {
            "html", "htm" -> "text/html; charset=utf-8"
            "js" -> "application/javascript; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "json" -> "application/json; charset=utf-8"
            "webmanifest" -> "application/manifest+json; charset=utf-8"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "ico" -> "image/x-icon"
            "txt" -> "text/plain; charset=utf-8"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                ?: "application/octet-stream"
        }
    }

    private fun contentDisposition(name: String): String {
        val ascii = name.map { char ->
            if (char.code in 0x20..0x7E && char != '"' && char != '\\') char else '_'
        }.joinToString("")
        val encoded = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        return "attachment; filename=\"$ascii\"; filename*=UTF-8''$encoded"
    }

    private fun statusText(status: Int): String = when (status) {
        200 -> "OK"
        206 -> "Partial Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        409 -> "Conflict"
        411 -> "Length Required"
        413 -> "Payload Too Large"
        416 -> "Range Not Satisfiable"
        422 -> "Unprocessable Entity"
        429 -> "Too Many Requests"
        else -> "Internal Server Error"
    }

    private class ChunkedOutputStream(private val output: OutputStream) : OutputStream() {
        override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            if (length == 0) return
            output.write(Integer.toHexString(length).toByteArray(StandardCharsets.US_ASCII))
            output.write(CRLF)
            output.write(bytes, offset, length)
            output.write(CRLF)
        }

        override fun close() {
            output.write(END_CHUNK)
            output.flush()
        }

        companion object {
            private val CRLF = "\r\n".toByteArray(StandardCharsets.US_ASCII)
            private val END_CHUNK = "0\r\n\r\n".toByteArray(StandardCharsets.US_ASCII)
        }
    }

    private data class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val remoteAddress: String,
    ) {
        val contentLength: Long?
            get() = headers["content-length"]?.toLongOrNull()

        fun header(name: String): String? = headers[name.lowercase(Locale.US)]
    }

    companion object {
        const val DEFAULT_PORT = 8080
        private const val TAG = "LocalWebServer"
        private const val ASSET_ROOT = "web"
        private const val MAX_CONNECTIONS = 16
        private const val MAX_HEADER_BYTES = 16 * 1024
        private const val MAX_JSON_BODY_BYTES = 1024L * 1024L
        private const val MAX_CRC_CHUNK_BYTES = 64L * 1024L * 1024L
        private const val MAX_CRC_HEADER_BYTES = 32L * 1024L * 1024L
        private const val SOCKET_TIMEOUT_MS = 30_000
        private const val SESSION_COOKIE = "libreshare_session"
        private const val SESSION_MAX_AGE_SECONDS = 24 * 60 * 60
    }
}
