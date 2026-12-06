package com.quarkbox.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

class QuarkAuthException(message: String) : Exception(message)

class QuarkClient(private val store: AppStore) {

    companion object {
        const val WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val PC_CLIENT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) quark-cloud-drive/3.12.1 Chrome/112.0.5615.165 Electron/24.1.3.8 Safari/537.36 Channel/pckk_other_ch"
        private const val PC_API = "https://drive-pc.quark.cn/1/clouddrive"
        private const val PAN_API = "https://pan.quark.cn"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val noRedirectClient: OkHttpClient = httpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val cacheLock = Any()
    private val streamCache = HashMap<String, PlayStreamInfo>()
    private val dlCache = HashMap<String, Pair<String, Long>>()

    @Volatile
    var cookie: String = store.config.cookies
        private set

    fun hasCookie(): Boolean = cookie.contains("__puus=") || cookie.contains("__pus=")

    fun setCookie(newCookie: String, persist: Boolean = true) {
        cookie = newCookie.trim()
        synchronized(cacheLock) {
            streamCache.clear()
            dlCache.clear()
        }
        if (persist) {
            store.updateConfig { it.copy(cookies = cookie) }
        }
    }

    fun clearAuth() {
        setCookie("", persist = true)
        store.updateConfig {
            it.copy(
                cookies = "",
                user = null,
                member = null,
                scanRoots = it.scanRoots.filter { r -> r.provider.equals("115", ignoreCase = true) }
            )
        }
    }

    fun playerHeaders(variant: VideoVariant? = null): Map<String, String> = buildMap {
        val ua = variant?.userAgent?.takeIf { it.isNotBlank() } ?: WEB_UA
        val ref = variant?.referer?.takeIf { it.isNotBlank() } ?: "https://pan.quark.cn/"
        put("User-Agent", ua)
        put("Referer", ref)
        put("Origin", "https://pan.quark.cn")
        if (cookie.isNotBlank()) put("Cookie", cookie)
    }

    private fun parseCookieMap(raw: String): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        if (raw.isBlank()) return map
        for (part in raw.split(';')) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            val k = part.substring(0, idx).trim()
            val v = part.substring(idx + 1).trim()
            if (k.isNotEmpty()) map[k] = v
        }
        return map
    }

    private fun stringifyCookieMap(map: Map<String, String>): String =
        map.entries.joinToString("; ") { "${it.key}=${it.value}" }

    private fun captureSetCookies(headers: List<String>) {
        if (headers.isEmpty()) return
        val map = parseCookieMap(cookie)
        var changed = false
        for (raw in headers) {
            val first = raw.substringBefore(';')
            val idx = first.indexOf('=')
            if (idx <= 0) continue
            val k = first.substring(0, idx).trim()
            val v = first.substring(idx + 1).trim()
            if (k.isEmpty() || v.isEmpty() || v == "deleted") continue
            if (map[k] != v) {
                map[k] = v
                changed = true
            }
        }
        if (changed) {
            cookie = stringifyCookieMap(map)
            store.updateConfig { it.copy(cookies = cookie) }
        }
    }

    private fun unescapeHtml(s: String): String {
        if (s.isEmpty()) return ""
        val basic = s
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
        return Regex("""&#(\d+);""").replace(basic) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null) runCatching { String(Character.toChars(cp)) }.getOrDefault(m.value) else m.value
        }
    }

    private suspend fun requestJson(
        url: String,
        method: String = "GET",
        query: Map<String, String> = emptyMap(),
        bodyJson: JSONObject? = null,
        userAgent: String = WEB_UA
    ): JSONObject = withContext(Dispatchers.IO) {
        val urlBuilder = url.toHttpUrl().newBuilder()
        val merged = linkedMapOf("pr" to "ucpro", "fr" to "pc", "uc_param_str" to "")
        merged.putAll(query)
        merged.forEach { (k, v) -> urlBuilder.setQueryParameter(k, v) }

        val reqBuilder = Request.Builder()
            .url(urlBuilder.build())
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Referer", "https://pan.quark.cn/")
            .header("Origin", "https://pan.quark.cn")
            .header("User-Agent", userAgent)
        if (cookie.isNotBlank()) reqBuilder.header("Cookie", cookie)

        if (method == "POST") {
            val payload = (bodyJson?.toString() ?: "{}").toRequestBody(JSON_MEDIA_TYPE)
            reqBuilder.post(payload)
        } else {
            reqBuilder.get()
        }

        val response = try {
            httpClient.newCall(reqBuilder.build()).execute()
        } catch (e: Exception) {
            throw Exception("网络请求失败：${e.message ?: "请检查网络连接"}", e)
        }

        response.use { res ->
            captureSetCookies(res.headers("Set-Cookie"))
            val text = res.body?.string().orEmpty()
            val json = runCatching {
                if (text.isBlank()) JSONObject() else JSONObject(text)
            }.getOrElse {
                throw Exception("夸克接口返回异常（HTTP ${res.code}）")
            }

            val code = json.optInt("code", 0)
            if (res.code == 401 || code == 31001 || code == 20002 || code == 31023) {
                val msg = unescapeHtml(json.optString("message", json.optString("msg", "登录已失效，请重新登录")))
                throw QuarkAuthException(msg)
            }

            val hasCode = json.has("code") && !json.isNull("code") && json.optString("code").isNotEmpty()
            val successFalse = json.has("success") && !json.optBoolean("success", true)
            if (res.code >= 400 || successFalse || (hasCode && code != 0)) {
                val msg = unescapeHtml(json.optString("message", json.optString("msg", "接口错误 $code")))
                throw Exception(msg)
            }
            json
        }
    }

    suspend fun getAccountInfo(): QuarkUser {
        val json = requestJson(
            "$PAN_API/account/info",
            "GET",
            mapOf("fr" to "pc", "platform" to "pc")
        )
        val data = json.optJSONObject("data")
        if (data == null || data.length() == 0) {
            throw QuarkAuthException("登录状态无效，请重新登录")
        }
        val avatar = data.optString("avatar")
            .ifBlank { data.optString("avatar_url") }
            .ifBlank { data.optString("avatarUri") }
            .ifBlank { data.optString("head_image") }
        return QuarkUser(
            nickname = data.optString("nickname").ifBlank { data.optString("nick_name", "夸克用户") },
            avatar = avatar,
            mobile = data.optString("mobile").ifBlank { data.optString("phone") },
            memberType = data.optString("member_type")
        )
    }

    suspend fun getMemberInfo(): QuarkMember? = runCatching {
        val json = requestJson("$PAN_API/1/clouddrive/member", "GET")
        val data = json.optJSONObject("data") ?: return null
        QuarkMember(
            memberType = data.optString("member_type"),
            totalCapacity = data.optLong("total_capacity", 0L),
            useCapacity = data.optLong("use_capacity", 0L)
        )
    }.getOrNull()

    suspend fun validateAndSave(): Pair<QuarkUser, QuarkMember?> {
        val user = getAccountInfo()
        val member = getMemberInfo()
        store.updateConfig {
            it.copy(cookies = cookie, user = user, member = member)
        }
        return user to member
    }

    suspend fun listDir(fid: String = "0"): List<QuarkFileEntry> {
        val out = ArrayList<QuarkFileEntry>()
        var page = 1
        val pageSize = 100
        while (page <= 200) {
            val json = requestJson(
                "$PC_API/file/sort",
                "GET",
                mapOf(
                    "pdir_fid" to fid.ifBlank { "0" },
                    "_page" to page.toString(),
                    "_size" to pageSize.toString(),
                    "_fetch_total" to "1",
                    "_fetch_sub_dirs" to "0",
                    "_sort" to "file_type:asc,file_name:asc",
                    "fetch_all_file" to "1",
                    "fetch_risk_file_name" to "1"
                )
            )
            val data = json.optJSONObject("data")
            val meta = json.optJSONObject("metadata")
            val arr = data?.optJSONArray("list") ?: JSONArray()
            val total = meta?.optInt("_total", arr.length()) ?: arr.length()

            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                val isFile = f.optBoolean("file", false)
                out.add(
                    QuarkFileEntry(
                        fid = f.optString("fid"),
                        name = unescapeHtml(f.optString("file_name")),
                        size = f.optLong("size", 0L),
                        isDir = !isFile,
                        category = f.optInt("category", 0),
                        updatedAt = f.optLong("updated_at", f.optLong("l_updated_at", 0L))
                    )
                )
            }
            if (out.size >= total || arr.length() == 0) break
            page++
        }
        return out
    }

    suspend fun getPlayStream(
        fid: String,
        prefer: String = "auto",
        forceRefresh: Boolean = false
    ): PlayStreamInfo {
        val effectivePreferForKey = if (prefer.isBlank() || prefer.equals("auto", ignoreCase = true)) {
            if (store.config.preferOriginalStream) "original" else "auto"
        } else prefer
        val cacheKey = "$fid:$effectivePreferForKey"
        synchronized(cacheLock) {
            val cached = streamCache[cacheKey]
            if (!forceRefresh && cached != null && cached.expiresAt > System.currentTimeMillis()) {
                return cached
            }
        }

        val variants = ArrayList<VideoVariant>()
        var defaultRes = ""

        // 1. Transcode variants (4K / 2K / 超清 / 高清 / 标清 / 流畅)
        runCatching {
            val body = JSONObject().apply {
                put("fid", fid)
                put("resolutions", "low,normal,high,super,2k,4k")
                put("supports", "fmp4,m3u8")
            }
            val json = requestJson("$PC_API/file/v2/play", "POST", bodyJson = body)
            val data = json.optJSONObject("data")
            defaultRes = data?.optString("default_resolution").orEmpty()
            val vlist = data?.optJSONArray("video_list") ?: JSONArray()
            for (i in 0 until vlist.length()) {
                val v = vlist.optJSONObject(i) ?: continue
                val vi = v.optJSONObject("video_info") ?: continue
                val url = vi.optString("url")
                if (url.isBlank()) continue
                val audio = vi.optJSONObject("audio")
                variants.add(
                    VideoVariant(
                        resolution = v.optString("resolution").ifBlank { vi.optString("resolution") },
                        url = url,
                        width = vi.optInt("width", 0),
                        height = vi.optInt("height", 0),
                        durationSec = vi.optDouble("duration", 0.0),
                        size = vi.optLong("size", 0L),
                        format = vi.optString("format"),
                        codec = vi.optString("codec"),
                        audioCodec = audio?.optString("codec").orEmpty(),
                        bitrate = vi.optLong("bitrate", 0L)
                    )
                )
            }
        }

        // 2. Also attempt direct download URL ("原画直链") using Quark PC Client UA (required for large video files)
        val directUrl = runCatching { getDownloadUrl(fid, forceRefresh) }.getOrNull()
        if (!directUrl.isNullOrBlank()) {
            variants.add(
                VideoVariant(
                    resolution = "original",
                    url = directUrl,
                    format = "direct",
                    userAgent = PC_CLIENT_UA,
                    referer = "https://pan.quark.cn/"
                )
            )
        }

        if (variants.isEmpty()) {
            throw Exception("无法获取视频播放地址，请检查夸克网盘权限或稍后重试")
        }

        val rank = mapOf(
            "original" to 8, "raw" to 8, "4k" to 7, "2k" to 6, "super" to 5, "high" to 4, "normal" to 3, "low" to 2
        )
        variants.sortByDescending { rank[it.resolution.lowercase()] ?: 0 }

        val effectivePrefer = if (prefer.isBlank() || prefer.equals("auto", ignoreCase = true)) {
            if (store.config.preferOriginalStream) "original" else "auto"
        } else prefer

        val picked = when {
            effectivePrefer.equals("auto", ignoreCase = true) -> {
                variants.firstOrNull { it.resolution.equals("4k", true) }
                    ?: variants.firstOrNull { it.resolution.equals("2k", true) }
                    ?: variants.firstOrNull { it.resolution.equals("super", true) }
                    ?: variants.firstOrNull { !it.resolution.equals("original", true) }
                    ?: variants.first()
            }
            else -> {
                variants.firstOrNull { it.resolution.equals(effectivePrefer, ignoreCase = true) } ?: variants.first()
            }
        }

        val info = PlayStreamInfo(
            fid = fid,
            selected = picked,
            all = variants,
            defaultResolution = defaultRes,
            expiresAt = System.currentTimeMillis() + 6 * 60 * 1000L
        )
        synchronized(cacheLock) { streamCache[cacheKey] = info }
        return info
    }

    suspend fun getDownloadUrl(fid: String, force: Boolean = false): String {
        synchronized(cacheLock) {
            val cached = dlCache[fid]
            if (!force && cached != null && cached.second > System.currentTimeMillis()) {
                return cached.first
            }
        }
        val body = JSONObject().apply {
            put("fids", JSONArray().apply { put(fid) })
        }
        // Quark rejects /file/download for large movies (code 23018: download file size limit) unless PC Client UA is used!
        val json = requestJson("$PC_API/file/download", "POST", bodyJson = body, userAgent = PC_CLIENT_UA)
        val arr = json.optJSONArray("data")
        val url = if (arr != null && arr.length() > 0) {
            arr.optJSONObject(0)?.optString("download_url").orEmpty()
        } else ""
        if (url.isBlank()) throw Exception("无法获取文件直链地址")
        synchronized(cacheLock) {
            dlCache[fid] = url to (System.currentTimeMillis() + 10 * 60 * 1000L)
        }
        return url
    }

    suspend fun downloadSubtitleToLocal(sub: SubtitleTrack): File = withContext(Dispatchers.IO) {
        if (sub.localPath.isNotBlank()) {
            val existing = File(sub.localPath)
            if (existing.exists() && existing.length() > 0) return@withContext existing
        }
        store.getCachedSubtitleFile(sub.fid, sub.name)?.let { cached ->
            val raw = cached.readBytes()
            val decoded = SubtitleDecoder.decodeBytes(raw)
            if (decoded != cached.readText(Charsets.UTF_8)) {
                cached.writeText(decoded, Charsets.UTF_8)
            }
            return@withContext cached
        }
        val url = getDownloadUrl(sub.fid, false)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", PC_CLIENT_UA)
            .header("Referer", "https://pan.quark.cn/")
            .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
            .get()
            .build()
        httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw Exception("字幕下载失败（HTTP ${res.code}）")
            val bytes = res.body?.bytes() ?: ByteArray(0)
            store.saveSubtitleUtf8(sub.fid, sub.name, bytes)
        }
    }

    /* ==================== QR Code Login ==================== */

    suspend fun startQrLogin(): QrSessionInfo = withContext(Dispatchers.IO) {
        val reqId = UUID.randomUUID().toString()
        val url = "https://uop.quark.cn/cas/ajax/getTokenForQrcodeLogin?client_id=532&v=1.2&request_id=${enc(reqId)}"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_UA)
            .header("Referer", "https://pan.quark.cn/")
            .header("Origin", "https://pan.quark.cn")
            .get()
            .build()
        httpClient.newCall(req).execute().use { res ->
            val txt = res.body?.string().orEmpty()
            val json = JSONObject(txt)
            val status = json.optInt("status", 0)
            if (status != 2000000) {
                throw Exception(json.optString("message", "获取二维码失败"))
            }
            val token = json.optJSONObject("data")?.optJSONObject("members")?.optString("token").orEmpty()
            if (token.isBlank()) throw Exception("响应中缺少二维码 token")
            val biz = enc("S:custom|OPT:SAREA@0|OPT:IMMERSIVE@1|OPT:BACK_BTN_STYLE@0")
            val qrUrl = "https://su.quark.cn/4_eMHBJ?token=${enc(token)}&client_id=532&ssb=weblogin&uc_param_str=&uc_biz_str=$biz"
            QrSessionInfo(
                token = token,
                qrUrl = qrUrl,
                expiresAt = System.currentTimeMillis() + 5 * 60 * 1000L
            )
        }
    }

    suspend fun pollQrLogin(token: String): QrPollResult = withContext(Dispatchers.IO) {
        val reqId = UUID.randomUUID().toString()
        val url = "https://uop.quark.cn/cas/ajax/getServiceTicketByQrcodeToken?client_id=532&v=1.2&token=${enc(token)}&request_id=${enc(reqId)}"
        val json = try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", WEB_UA)
                .header("Referer", "https://pan.quark.cn/")
                .get()
                .build()
            httpClient.newCall(req).execute().use { res ->
                JSONObject(res.body?.string().orEmpty())
            }
        } catch (_: Exception) {
            return@withContext QrPollResult("waiting", "等待扫码…")
        }

        val status = json.optInt("status", 0)
        val ticket = json.optJSONObject("data")?.optJSONObject("members")?.optString("service_ticket").orEmpty()
        if (status == 2000000 && ticket.isNotBlank()) {
            val newCookie = exchangeTicket(ticket)
            if (newCookie.isBlank() || (!newCookie.contains("__puus=") && !newCookie.contains("__pus="))) {
                return@withContext QrPollResult("failed", "获取登录凭据失败，请重试或改用网页登录")
            }
            setCookie(newCookie, persist = true)
            return@withContext try {
                validateAndSave()
                QrPollResult("success", "登录成功")
            } catch (e: Exception) {
                QrPollResult("failed", "校验失败：${e.message}")
            }
        }

        when (status) {
            50004001 -> QrPollResult("waiting", "等待扫码确认…")
            50004002, 50004003, 50004004 -> QrPollResult("expired", "二维码已失效，请点击刷新")
            else -> QrPollResult("waiting", json.optString("message", "等待扫码…"))
        }
    }

    private fun exchangeTicket(ticket: String): String {
        val map = LinkedHashMap<String, String>()
        var url = "https://pan.quark.cn/account/info?st=${enc(ticket)}&lw=scan"
        for (i in 0 until 6) {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", WEB_UA)
                .header("Referer", "https://pan.quark.cn/")
            val c = stringifyCookieMap(map)
            if (c.isNotEmpty()) reqBuilder.header("Cookie", c)

            noRedirectClient.newCall(reqBuilder.build()).execute().use { res ->
                absorbCookies(res.headers("Set-Cookie"), map)
                val loc = res.header("Location")
                if (res.code in 300..399 && !loc.isNullOrBlank()) {
                    url = res.request.url.resolve(loc)?.toString() ?: loc
                } else {
                    return finalizeCookieWarmup(map)
                }
            }
        }
        return finalizeCookieWarmup(map)
    }

    private fun finalizeCookieWarmup(map: LinkedHashMap<String, String>): String {
        var result = stringifyCookieMap(map)
        if (!result.contains("__puus=") && !result.contains("__pus=")) {
            runCatching {
                val reqBuilder = Request.Builder()
                    .url("https://pan.quark.cn/")
                    .header("User-Agent", WEB_UA)
                if (result.isNotEmpty()) reqBuilder.header("Cookie", result)
                httpClient.newCall(reqBuilder.build()).execute().use { res ->
                    absorbCookies(res.headers("Set-Cookie"), map)
                }
            }
            result = stringifyCookieMap(map)
        }
        return result
    }

    private fun absorbCookies(headers: List<String>, map: LinkedHashMap<String, String>) {
        for (raw in headers) {
            val first = raw.substringBefore(';')
            val idx = first.indexOf('=')
            if (idx <= 0) continue
            val k = first.substring(0, idx).trim()
            val v = first.substring(idx + 1).trim()
            if (k.isNotEmpty() && v.isNotEmpty() && v != "deleted") map[k] = v
        }
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")
}
