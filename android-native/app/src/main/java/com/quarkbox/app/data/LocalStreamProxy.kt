package com.quarkbox.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Built-in zero-privilege localhost multi-connection HTTP Range streaming accelerator for Android / Android TV.
 * 1) Turns throttled single-connection Quark/115 direct URLs (~100 KB/s) into parallel 2MB-chunk streams (3-8+ MB/s).
 * 2) Allows external TV/Projector players (Kodi / Nova / MX Player / VLC / Dangbei) to play Quark & 115 raw streams
 *    via http://127.0.0.1:<port>/s/<token>.mkv with full Cookie/UA/Referer injection handled transparently!
 */
object LocalStreamProxy {
    private const val CHUNK_SIZE = 2 * 1024 * 1024L // 2 MB bounded Range chunks
    private const val MAX_CONCURRENCY = 6
    private const val PREFETCH_AHEAD = 6L           // 12 MB lookahead
    private const val MAX_CACHED_CHUNKS = 10        // ~20 MB RAM ceiling on mobile/TV boxes

    private class StreamEntry(
        val token: String,
        val remoteUrl: String,
        val cookie: String,
        val userAgent: String,
        val referer: String,
        val origin: String,
        @Volatile var contentType: String,
        @Volatile var totalSize: Long
    ) {
        @Volatile var lastReadChunk: Long = -1L
        val cancelled = AtomicBoolean(false)
        val lock = Any()
        val chunks = LinkedHashMap<Long, ByteArray>(16, 0.75f, true)
        val inFlight = HashMap<Long, Future<ByteArray?>>()
    }

    private val clientPool = Executors.newCachedThreadPool()
    private val fetchPool = Executors.newFixedThreadPool(MAX_CONCURRENCY)
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val entries = ConcurrentHashMap<String, StreamEntry>()
    private val startLock = Any()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var boundPort: Int = 0

    private val bytesWindow = AtomicLong(0L)
    private val windowStartMs = AtomicLong(System.currentTimeMillis())
    @Volatile private var lastSpeedBps: Double = 0.0

    val currentSpeedBytesPerSec: Double
        get() {
            val elapsed = System.currentTimeMillis() - windowStartMs.get()
            if (elapsed > 5000L) return 0.0
            return lastSpeedBps
        }

    private fun recordBytes(count: Int) {
        if (count <= 0) return
        val total = bytesWindow.addAndGet(count.toLong())
        val now = System.currentTimeMillis()
        val start = windowStartMs.get()
        val elapsed = now - start
        if (elapsed >= 1200L) {
            if (windowStartMs.compareAndSet(start, now)) {
                val snap = bytesWindow.getAndSet(0L)
                lastSpeedBps = (snap * 1000.0) / elapsed.coerceAtLeast(100L)
            }
        } else if (elapsed >= 300L) {
            lastSpeedBps = (total * 1000.0) / elapsed
        }
    }

    private fun ensureStarted(): Int {
        if (boundPort > 0 && serverSocket?.isClosed == false) return boundPort
        synchronized(startLock) {
            if (boundPort > 0 && serverSocket?.isClosed == false) return boundPort
            val ss = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
            serverSocket = ss
            boundPort = ss.localPort
            clientPool.execute { acceptLoop(ss) }
            return boundPort
        }
    }

    fun registerStream(
        remoteUrl: String,
        cookie: String,
        userAgent: String,
        referer: String,
        origin: String,
        knownSize: Long = 0L,
        ext: String = "mkv"
    ): String {
        val port = ensureStarted()
        // Keep up to 2 recent tokens (supports seamless external player handoff without killing current)
        if (entries.size >= 2) {
            for ((k, old) in entries) {
                entries.remove(k)
                old.cancelled.set(true)
                synchronized(old.lock) {
                    old.inFlight.values.forEach { it.cancel(true) }
                    old.inFlight.clear()
                    old.chunks.clear()
                }
            }
        }
        val cleanExt = ext.trim().trimStart('.').lowercase().takeIf { it.isNotEmpty() && it.length <= 6 } ?: "mkv"
        val token = UUID.randomUUID().toString().replace("-", "").take(14)
        val entry = StreamEntry(
            token = token,
            remoteUrl = remoteUrl,
            cookie = cookie,
            userAgent = userAgent.ifBlank { QuarkClient.PC_CLIENT_UA },
            referer = referer.ifBlank { "https://pan.quark.cn/" },
            origin = origin,
            contentType = guessContentType(cleanExt),
            totalSize = if (knownSize > 0L) knownSize else -1L
        )
        entries[token] = entry
        return "http://127.0.0.1:$port/s/$token.$cleanExt"
    }

    private fun guessContentType(ext: String): String = when (ext) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "ts", "m2ts" -> "video/mp2t"
        "mov" -> "video/quicktime"
        else -> "application/octet-stream"
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            try {
                val sock = ss.accept()
                sock.tcpNoDelay = true
                sock.sendBufferSize = 256 * 1024
                clientPool.execute { handleClient(sock) }
            } catch (_: Exception) {
                if (ss.isClosed) break
            }
        }
    }

    private fun handleClient(sock: Socket) {
        sock.use { s ->
            try {
                val input = BufferedInputStream(s.getInputStream(), 8192)
                val out = s.getOutputStream()
                val headerBlock = readHeaders(input)
                if (headerBlock.isBlank()) return
                val lines = headerBlock.split("\r\n").filter { it.isNotBlank() }
                if (lines.isEmpty()) return
                val parts = lines[0].split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val path = parts[1].substringBefore('?')
                if (!path.startsWith("/s/")) {
                    writeStatus(out, 404, "Not Found")
                    return
                }
                val token = path.removePrefix("/s/").substringBefore('.')
                val entry = entries[token]
                if (entry == null) {
                    writeStatus(out, 404, "Stream Expired")
                    return
                }

                var rangeHdr: String? = null
                for (i in 1 until lines.size) {
                    val colon = lines[i].indexOf(':')
                    if (colon > 0 && lines[i].substring(0, colon).trim().equals("Range", ignoreCase = true)) {
                        rangeHdr = lines[i].substring(colon + 1).trim()
                        break
                    }
                }

                if (entry.totalSize <= 0L && !probeSize(entry)) {
                    writeStatus(out, 502, "Upstream Error")
                    return
                }

                val total = entry.totalSize
                var rangeStart = 0L
                var rangeEnd = total - 1L
                var isRange = false

                if (!rangeHdr.isNullOrBlank() && rangeHdr.lowercase().startsWith("bytes=")) {
                    val spec = rangeHdr.substring(6).substringBefore(',').trim()
                    val dash = spec.indexOf('-')
                    if (dash >= 0) {
                        val sPart = spec.substring(0, dash).trim()
                        val ePart = spec.substring(dash + 1).trim()
                        if (sPart.isEmpty() && ePart.isNotEmpty()) {
                            val suf = ePart.toLongOrNull() ?: 0L
                            if (suf > 0L) {
                                rangeStart = (total - suf).coerceAtLeast(0L)
                                rangeEnd = total - 1L
                                isRange = true
                            }
                        } else {
                            val st = sPart.toLongOrNull()
                            if (st != null) {
                                rangeStart = st
                                isRange = true
                                val en = ePart.toLongOrNull()
                                rangeEnd = if (en != null) en.coerceAtMost(total - 1L) else (total - 1L)
                            }
                        }
                    }
                }

                if (rangeStart < 0L || rangeStart >= total || rangeEnd < rangeStart) {
                    out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$total\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush()
                    return
                }

                val contentLen = rangeEnd - rangeStart + 1L
                val head = buildString {
                    if (isRange) {
                        append("HTTP/1.1 206 Partial Content\r\n")
                        append("Content-Range: bytes $rangeStart-$rangeEnd/$total\r\n")
                    } else {
                        append("HTTP/1.1 200 OK\r\n")
                    }
                    append("Content-Type: ${entry.contentType}\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Content-Length: $contentLen\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(head.toByteArray(Charsets.US_ASCII))
                out.flush()
                if (method == "HEAD") return

                // Fast path for byte-0 cold header probe (<1s start) & small EOF Cues/moov seeks
                val nearEof = rangeStart > total - (2L * 1024L * 1024L) && total > 8L * 1024L * 1024L
                if (rangeStart == 0L) {
                    val has0 = synchronized(entry.lock) { entry.chunks.containsKey(0L) }
                    if (!has0) {
                        triggerPrefetch(entry, -1L)
                        val fast = fetchRange(entry, 0L, minOf(rangeEnd, 262143L))
                        if (fast != null && fast.isNotEmpty()) {
                            val n = minOf(fast.size.toLong(), contentLen).toInt()
                            out.write(fast, 0, n)
                            out.flush()
                            if (n.toLong() == contentLen) return
                            rangeStart += n
                        }
                    }
                } else if (contentLen <= 512L * 1024L || nearEof) {
                    val direct = fetchRange(entry, rangeStart, minOf(rangeEnd, rangeStart + (2L * 1024L * 1024L) - 1L))
                    if (direct != null && direct.isNotEmpty()) {
                        val n = minOf(direct.size.toLong(), contentLen).toInt()
                        out.write(direct, 0, n)
                        out.flush()
                        if (n.toLong() == contentLen) return
                        rangeStart += n
                    }
                }

                var pos = rangeStart
                while (pos <= rangeEnd && !entry.cancelled.get()) {
                    val chunkIdx = pos / CHUNK_SIZE
                    entry.lastReadChunk = chunkIdx
                    triggerPrefetch(entry, chunkIdx)
                    val data = getOrFetchChunk(entry, chunkIdx) ?: break
                    val off = (pos - chunkIdx * CHUNK_SIZE).toInt()
                    if (off >= data.size) break
                    val need = minOf((data.size - off).toLong(), rangeEnd - pos + 1L).toInt()
                    out.write(data, off, need)
                    pos += need
                }
                out.flush()
            } catch (_: Exception) {
                // Normal on player seek/close
            }
        }
    }

    private fun readHeaders(input: BufferedInputStream): String {
        val baos = ByteArrayOutputStream()
        var prev3 = 0
        var prev2 = 0
        var prev1 = 0
        while (baos.size() < 16384) {
            val b = input.read()
            if (b < 0) break
            baos.write(b)
            if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                return baos.toString("US-ASCII").dropLast(4)
            }
            prev3 = prev2
            prev2 = prev1
            prev1 = b
        }
        return ""
    }

    private fun writeStatus(out: OutputStream, code: Int, msg: String) {
        runCatching {
            out.write("HTTP/1.1 $code $msg\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            out.flush()
        }
    }

    private fun buildRequest(entry: StreamEntry, start: Long, end: Long): Request {
        val rb = Request.Builder()
            .url(entry.remoteUrl)
            .header("Range", "bytes=$start-$end")
            .get()
        if (entry.userAgent.isNotBlank()) rb.header("User-Agent", entry.userAgent)
        if (entry.referer.isNotBlank()) rb.header("Referer", entry.referer)
        if (entry.origin.isNotBlank()) rb.header("Origin", entry.origin)
        if (entry.cookie.isNotBlank()) rb.header("Cookie", entry.cookie)
        return rb.build()
    }

    private fun probeSize(entry: StreamEntry): Boolean {
        return runCatching {
            http.newCall(buildRequest(entry, 0L, 65535L)).execute().use { res ->
                if (!res.isSuccessful) return false
                val cr = res.header("Content-Range")
                if (!cr.isNullOrBlank() && cr.contains('/')) {
                    val tot = cr.substringAfterLast('/').trim().toLongOrNull() ?: 0L
                    if (tot > 0L) entry.totalSize = tot
                }
                if (entry.totalSize <= 0L) {
                    val cl = res.header("Content-Length")?.toLongOrNull() ?: 0L
                    if (cl > 0L) entry.totalSize = cl
                }
                res.header("Content-Type")?.takeIf { it.isNotBlank() }?.let { entry.contentType = it }
                entry.totalSize > 0L
            }
        }.getOrDefault(false)
    }

    private fun triggerPrefetch(entry: StreamEntry, currentChunk: Long) {
        val maxChunk = (entry.totalSize - 1L) / CHUNK_SIZE
        for (off in 1L..PREFETCH_AHEAD) {
            val idx = currentChunk + off
            if (idx > maxChunk) break
            synchronized(entry.lock) {
                if (!entry.cancelled.get() && !entry.chunks.containsKey(idx) && !entry.inFlight.containsKey(idx)) {
                    scheduleFetchLocked(entry, idx)
                }
            }
        }
    }

    private fun scheduleFetchLocked(entry: StreamEntry, idx: Long): Future<ByteArray?> {
        val start = idx * CHUNK_SIZE
        val end = minOf(entry.totalSize - 1L, start + CHUNK_SIZE - 1L)
        val fut = fetchPool.submit<ByteArray?> {
            val data = fetchRange(entry, start, end)
            synchronized(entry.lock) {
                entry.inFlight.remove(idx)
                if (data != null && data.isNotEmpty() && !entry.cancelled.get()) {
                    entry.chunks[idx] = data
                    while (entry.chunks.size > MAX_CACHED_CHUNKS) {
                        val evictKey = entry.chunks.keys.firstOrNull {
                            it < entry.lastReadChunk || it > entry.lastReadChunk + PREFETCH_AHEAD + 2L
                        } ?: entry.chunks.keys.first()
                        entry.chunks.remove(evictKey)
                    }
                }
            }
            data
        }
        entry.inFlight[idx] = fut
        return fut
    }

    private fun getOrFetchChunk(entry: StreamEntry, idx: Long): ByteArray? {
        val fut: Future<ByteArray?> = synchronized(entry.lock) {
            entry.chunks[idx]?.let { return it }
            entry.inFlight[idx] ?: scheduleFetchLocked(entry, idx)
        }
        return runCatching { fut.get(40, TimeUnit.SECONDS) }.getOrNull()
    }

    private fun fetchRange(entry: StreamEntry, start: Long, end: Long): ByteArray? {
        for (attempt in 0..1) {
            if (entry.cancelled.get()) return null
            val bytes = runCatching {
                http.newCall(buildRequest(entry, start, end)).execute().use { res ->
                    if (!res.isSuccessful) return@use null
                    val body = res.body?.byteStream() ?: return@use null
                    val out = ByteArrayOutputStream(minOf(CHUNK_SIZE, end - start + 1L).toInt().coerceAtLeast(1024))
                    val buf = ByteArray(65536)
                    while (!entry.cancelled.get()) {
                        val n = body.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        recordBytes(n)
                    }
                    out.toByteArray()
                }
            }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) return bytes
            if (attempt == 0) runCatching { Thread.sleep(150) }
        }
        return null
    }
}

/**
 * Hands off a Quark / 115 stream directly to third-party Android / TV players
 * (Kodi, Nova Video Player, MX Player, VLC, Dangbei Player) via LocalStreamProxy so
 * Cookies, PC-Client UA, and multi-connection acceleration work cleanly in external players!
 */
object ExternalPlayerLauncher {
    fun launch(
        context: Context,
        title: String,
        remoteUrl: String,
        cookie: String,
        userAgent: String,
        referer: String,
        origin: String,
        knownSize: Long = 0L,
        ext: String = "mkv",
        isDirectRaw: Boolean = true
    ): Result<Unit> = runCatching {
        val playUrl = if (isDirectRaw) {
            LocalStreamProxy.registerStream(
                remoteUrl = remoteUrl,
                cookie = cookie,
                userAgent = userAgent,
                referer = referer,
                origin = origin,
                knownSize = knownSize,
                ext = ext
            )
        } else remoteUrl

        val headersList = ArrayList<String>().apply {
            if (userAgent.isNotBlank()) { add("User-Agent"); add(userAgent) }
            if (referer.isNotBlank()) { add("Referer"); add(referer) }
            if (origin.isNotBlank()) { add("Origin"); add(origin) }
            if (cookie.isNotBlank()) { add("Cookie"); add(cookie) }
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(playUrl), "video/*")
            putExtra("title", title)
            putExtra("headers", headersList.toTypedArray())
            putExtra("secure_uri", true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, "选择外部播放器（推荐 Kodi / Nova / MX / VLC）").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
