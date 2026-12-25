package com.quarkbox.app.data

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.math.BigInteger
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

class Netdisk115AuthException(message: String) : Exception(message)

data class Qr115SessionInfo(
    val uid: String,
    val sign: String,
    val time: Long,
    val qrUrl: String,
    val expiresAt: Long,
    val app: String = "web"
)

/**
 * Standard 115 M115 payload cipher (1024-bit RSA PKCS#1 v1.5 + custom XOR transform)
 * matching the open-source 115driver specification for proapi.115.com/app/chrome/downurl.
 */
object M115Crypto {
    private val xorKeySeed = byteArrayOf(
        0xf0.toByte(), 0xe5.toByte(), 0x69.toByte(), 0xae.toByte(), 0xbf.toByte(), 0xdc.toByte(), 0xbf.toByte(), 0x8a.toByte(),
        0x1a.toByte(), 0x45.toByte(), 0xe8.toByte(), 0xbe.toByte(), 0x7d.toByte(), 0xa6.toByte(), 0x73.toByte(), 0xb8.toByte(),
        0xde.toByte(), 0x8f.toByte(), 0xe7.toByte(), 0xc4.toByte(), 0x45.toByte(), 0xda.toByte(), 0x86.toByte(), 0xc4.toByte(),
        0x9b.toByte(), 0x64.toByte(), 0x8b.toByte(), 0x14.toByte(), 0x6a.toByte(), 0xb4.toByte(), 0xf1.toByte(), 0xaa.toByte(),
        0x38.toByte(), 0x01.toByte(), 0x35.toByte(), 0x9e.toByte(), 0x26.toByte(), 0x69.toByte(), 0x2c.toByte(), 0x86.toByte(),
        0x00.toByte(), 0x6b.toByte(), 0x4f.toByte(), 0xa5.toByte(), 0x36.toByte(), 0x34.toByte(), 0x62.toByte(), 0xa6.toByte(),
        0x2a.toByte(), 0x96.toByte(), 0x68.toByte(), 0x18.toByte(), 0xf2.toByte(), 0x4a.toByte(), 0xfd.toByte(), 0xbd.toByte(),
        0x6b.toByte(), 0x97.toByte(), 0x8f.toByte(), 0x4d.toByte(), 0x8f.toByte(), 0x89.toByte(), 0x13.toByte(), 0xb7.toByte(),
        0x6c.toByte(), 0x8e.toByte(), 0x93.toByte(), 0xed.toByte(), 0x0e.toByte(), 0x0d.toByte(), 0x48.toByte(), 0x3e.toByte(),
        0xd7.toByte(), 0x2f.toByte(), 0x88.toByte(), 0xd8.toByte(), 0xfe.toByte(), 0xfe.toByte(), 0x7e.toByte(), 0x86.toByte(),
        0x50.toByte(), 0x95.toByte(), 0x4f.toByte(), 0xd1.toByte(), 0xeb.toByte(), 0x83.toByte(), 0x26.toByte(), 0x34.toByte(),
        0xdb.toByte(), 0x66.toByte(), 0x7b.toByte(), 0x9c.toByte(), 0x7e.toByte(), 0x9d.toByte(), 0x7a.toByte(), 0x81.toByte(),
        0x32.toByte(), 0xea.toByte(), 0xb6.toByte(), 0x33.toByte(), 0xde.toByte(), 0x3a.toByte(), 0xa9.toByte(), 0x59.toByte(),
        0x34.toByte(), 0x66.toByte(), 0x3b.toByte(), 0xaa.toByte(), 0xba.toByte(), 0x81.toByte(), 0x60.toByte(), 0x48.toByte(),
        0xb9.toByte(), 0xd5.toByte(), 0x81.toByte(), 0x9c.toByte(), 0xf8.toByte(), 0x6c.toByte(), 0x84.toByte(), 0x77.toByte(),
        0xff.toByte(), 0x54.toByte(), 0x78.toByte(), 0x26.toByte(), 0x5f.toByte(), 0xbe.toByte(), 0xe8.toByte(), 0x1e.toByte(),
        0x36.toByte(), 0x9f.toByte(), 0x34.toByte(), 0x80.toByte(), 0x5c.toByte(), 0x45.toByte(), 0x2c.toByte(), 0x9b.toByte(),
        0x76.toByte(), 0xd5.toByte(), 0x1b.toByte(), 0x8f.toByte(), 0xcc.toByte(), 0xc3.toByte(), 0xb8.toByte(), 0xf5.toByte()
    )

    private val xorClientKey = byteArrayOf(
        0x78.toByte(), 0x06.toByte(), 0xad.toByte(), 0x4c.toByte(), 0x33.toByte(), 0x86.toByte(), 0x5d.toByte(), 0x18.toByte(),
        0x4c.toByte(), 0x01.toByte(), 0x3f.toByte(), 0x46.toByte()
    )

    private val rsaN = BigInteger(
        "8686980c0f5a24c4b9d43020cd2c22703ff3f450756529058b1cf88f09b86021" +
            "36477198a6e2683149659bd122c33592fdb5ad47944ad1ea4d36c6b172aad633" +
            "8c3bb6ac6227502d010993ac967d1aef00f0c8e038de2e4d3bc2ec368af2e9f1" +
            "0a6f1eda4f7262f136420c07c331b871bf139f74f3010e3c4fe57df3afb71683",
        16
    )
    private val rsaE = BigInteger.valueOf(0x10001L)
    private const val KEY_LENGTH = 128
    private val rng = SecureRandom()

    fun generateKey(): ByteArray = ByteArray(16).also { rng.nextBytes(it) }

    private fun toUnsignedBigEndian(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        return if (raw.size > 1 && raw[0] == 0.toByte()) {
            raw.copyOfRange(1, raw.size)
        } else {
            raw
        }
    }

    private fun xorDeriveKey(seed: ByteArray, size: Int): ByteArray {
        val key = ByteArray(size)
        for (i in 0 until size) {
            val a = ((seed[i].toInt() and 0xff) + (xorKeySeed[size * i].toInt() and 0xff)) and 0xff
            val b = xorKeySeed[size * (size - i - 1)].toInt() and 0xff
            key[i] = (a xor b).toByte()
        }
        return key
    }

    private fun xorTransform(data: ByteArray, offset: Int, length: Int, key: ByteArray) {
        val keySize = key.size
        val mod = length % 4
        for (i in 0 until mod) {
            data[offset + i] = ((data[offset + i].toInt() and 0xff) xor (key[i % keySize].toInt() and 0xff)).toByte()
        }
        for (i in mod until length) {
            data[offset + i] = ((data[offset + i].toInt() and 0xff) xor (key[(i - mod) % keySize].toInt() and 0xff)).toByte()
        }
    }

    private fun reverseRange(data: ByteArray, offset: Int, length: Int) {
        var i = offset
        var j = offset + length - 1
        while (i < j) {
            val t = data[i]
            data[i] = data[j]
            data[j] = t
            i++
            j--
        }
    }

    private fun rsaEncrypt(input: ByteArray): ByteArray {
        val out = ArrayList<Byte>((input.size / (KEY_LENGTH - 11) + 1) * KEY_LENGTH)
        var pos = 0
        while (pos < input.size) {
            val sliceSize = minOf(KEY_LENGTH - 11, input.size - pos)
            val padSize = KEY_LENGTH - sliceSize - 3
            val padData = ByteArray(padSize).also { rng.nextBytes(it) }

            val block = ByteArray(KEY_LENGTH)
            block[0] = 0
            block[1] = 2
            for (i in 0 until padSize) {
                block[2 + i] = (((padData[i].toInt() and 0xff) % 0xff) + 0x01).toByte()
            }
            block[padSize + 2] = 0
            System.arraycopy(input, pos, block, padSize + 3, sliceSize)

            val enc = toUnsignedBigEndian(BigInteger(1, block).modPow(rsaE, rsaN))
            val zeros = KEY_LENGTH - enc.size
            for (z in 0 until zeros) out.add(0)
            for (b in enc) out.add(b)
            pos += sliceSize
        }
        return out.toByteArray()
    }

    private fun rsaDecrypt(input: ByteArray): ByteArray {
        val out = ArrayList<Byte>(input.size)
        var pos = 0
        while (pos < input.size) {
            val sliceSize = minOf(KEY_LENGTH, input.size - pos)
            val chunk = input.copyOfRange(pos, pos + sliceSize)
            val dec = toUnsignedBigEndian(BigInteger(1, chunk).modPow(rsaE, rsaN))
            for (i in 1 until dec.size) {
                if (dec[i] == 0.toByte()) {
                    for (j in i + 1 until dec.size) out.add(dec[j])
                    break
                }
            }
            pos += sliceSize
        }
        return out.toByteArray()
    }

    fun encode(input: ByteArray, key: ByteArray): String {
        val buf = ByteArray(16 + input.size)
        System.arraycopy(key, 0, buf, 0, 16)
        System.arraycopy(input, 0, buf, 16, input.size)
        xorTransform(buf, 16, input.size, xorDeriveKey(key, 4))
        reverseRange(buf, 16, input.size)
        xorTransform(buf, 16, input.size, xorClientKey)
        return Base64.encodeToString(rsaEncrypt(buf), Base64.NO_WRAP)
    }

    fun decode(b64Input: String, key: ByteArray): ByteArray {
        val raw = Base64.decode(b64Input, Base64.DEFAULT)
        val dec = rsaDecrypt(raw)
        if (dec.size <= 16) throw Exception("115 解密响应长度无效")
        val seed = dec.copyOfRange(0, 16)
        val output = dec.copyOfRange(16, dec.size)
        xorTransform(output, 0, output.size, xorDeriveKey(seed, 12))
        reverseRange(output, 0, output.size)
        xorTransform(output, 0, output.size, xorDeriveKey(key, 4))
        return output
    }
}

/**
 * Native 115 Cloud Drive client:
 *  - QR login (115 App scan) + Web/Cookie login
 *  - Directory listing (with gentle throttle + aps fallback)
 *  - M115 encrypted original direct links (115Browser UA-bound) + cloud M3U8 multi-res streaming
 *  - Cloud subtitle downloading
 */
class Netdisk115Client(private val store: AppStore) {

    companion object {
        const val UA_115_BROWSER = "Mozilla/5.0 115Browser/27.0.5.7"
        const val UA_CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val REFERER_115 = "https://115.com/"
        const val ORIGIN_115 = "https://115.com"

        fun normalizeQrApp(app: String): String = when (val a = app.trim().lowercase()) {
            "tv", "alipaymini", "wechatmini", "qandroid", "android", "ios", "linux", "mac" -> a
            else -> "web"
        }
    }

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val qrPollHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Volatile
    var cookie: String = normalizeCookie(store.config.cookies115)
        private set

    private val cacheLock = Any()
    private val streamCache = HashMap<String, PlayStreamInfo>()
    private val dlCache = HashMap<String, Triple<String, String, Long>>()
    private val rateMutex = Mutex()
    private var lastReqMs = 0L

    fun hasAuth(): Boolean = hasEssential115Cookies(cookie)

    fun setCookie(raw: String, persist: Boolean = true) {
        cookie = normalizeCookie(raw)
        synchronized(cacheLock) {
            streamCache.clear()
            dlCache.clear()
        }
        if (persist) {
            store.updateConfig { it.copy(cookies115 = cookie) }
        }
    }

    fun clearAuth() {
        cookie = ""
        synchronized(cacheLock) {
            streamCache.clear()
            dlCache.clear()
        }
        store.updateConfig {
            it.copy(
                cookies115 = "",
                user115 = null,
                member115 = null,
                scanRoots = it.scanRoots.filter { r -> !r.provider.equals("115", ignoreCase = true) }
            )
        }
    }

    fun playerHeaders(variant: VideoVariant? = null): Map<String, String> = mapOf(
        "User-Agent" to (variant?.userAgent?.takeIf { it.isNotBlank() } ?: UA_115_BROWSER),
        "Referer" to (variant?.referer?.takeIf { it.isNotBlank() } ?: REFERER_115),
        "Origin" to ORIGIN_115,
        "Cookie" to (variant?.cookie?.takeIf { it.isNotBlank() } ?: cookie)
    )

    private suspend fun throttle(minGapMs: Long = 260L) {
        rateMutex.withLock {
            val now = System.currentTimeMillis()
            val wait = lastReqMs + minGapMs - now
            if (wait > 0L) delay(wait)
            lastReqMs = System.currentTimeMillis()
        }
    }

    /* ==================== QR Code Login (115 App) ==================== */

    suspend fun startQrLogin(app: String = "web"): Qr115SessionInfo = withContext(Dispatchers.IO) {
        val channel = normalizeQrApp(app)
        val req = Request.Builder()
            .url("https://qrcodeapi.115.com/api/1.0/$channel/1.0/token")
            .header("User-Agent", UA_CHROME)
            .header("Referer", REFERER_115)
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val root = JSONObject(body)
            val ok = root.optBoolean("state", false) || root.optInt("state", 0) == 1
            if (!ok) throw Exception(root.optString("message").ifBlank { root.optString("error", "115 二维码令牌获取失败") })
            val data = root.optJSONObject("data") ?: throw Exception("115 二维码令牌获取失败")
            val uid = data.optString("uid")
            val sign = data.optString("sign")
            val time = data.optLong("time", 0L)
            val qr = data.optString("qrcode").ifBlank { "https://115.com/scan/dg-$uid" }
            if (uid.isBlank() || sign.isBlank()) throw Exception("115 二维码数据不完整")
            Qr115SessionInfo(
                uid = uid,
                sign = sign,
                time = time,
                qrUrl = qr,
                expiresAt = System.currentTimeMillis() + 5 * 60 * 1000L,
                app = channel
            )
        }
    }

    suspend fun pollQrLogin(session: Qr115SessionInfo): QrPollResult = withContext(Dispatchers.IO) {
        val url = "https://qrcodeapi.115.com/get/status/".toHttpUrl().newBuilder()
            .addQueryParameter("uid", session.uid)
            .addQueryParameter("time", session.time.toString())
            .addQueryParameter("sign", session.sign)
            .addQueryParameter("_", (System.currentTimeMillis() / 1000L).toString())
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA_CHROME)
            .header("Referer", REFERER_115)
            .get()
            .build()
        val text = try {
            qrPollHttpClient.newCall(req).execute().use { resp -> resp.body?.string().orEmpty() }
        } catch (_: java.io.IOException) {
            return@withContext QrPollResult("waiting", "等待手机 115 App 扫码…")
        }
        val root = runCatching { JSONObject(text) }.getOrNull()
            ?: return@withContext QrPollResult("waiting", "等待手机 115 App 扫码…")
        val stateOk = root.optBoolean("state", false) || root.optInt("state", 0) == 1
        if (!stateOk) {
            val code = root.optInt("code", root.optInt("errno", 0))
            return@withContext if (code == 40199002) {
                QrPollResult("expired", "二维码已过期，请点击刷新")
            } else {
                QrPollResult("waiting", "等待扫码确认…")
            }
        }
        val data = root.optJSONObject("data")
            ?: return@withContext QrPollResult("waiting", "请打开手机「115 App」扫一扫")
        when (data.optInt("status", 0)) {
            0 -> QrPollResult("waiting", "请打开手机「115 App」扫一扫")
            1 -> QrPollResult("waiting", "已扫码，请在 115 App 中点击「确认登录」")
            2 -> {
                try {
                    val c = exchangeQrLoginCookie(session.uid, session.app)
                    setCookie(c, persist = true)
                    validateAndSave()
                    QrPollResult("success", "115 网盘登录成功！")
                } catch (e: Exception) {
                    QrPollResult("failed", "115 登录校验失败：${e.message ?: "请切换通道或改用 Cookie"}")
                }
            }
            -1 -> QrPollResult("expired", "二维码已过期，请点击刷新")
            -2 -> QrPollResult("expired", "已取消扫码登录，请刷新重试")
            else -> QrPollResult("waiting", "等待扫码确认…")
        }
    }

    private fun exchangeQrLoginCookie(uid: String, app: String = "web"): String {
        val channel = normalizeQrApp(app)
        val form = FormBody.Builder()
            .add("account", uid)
            .add("app", channel)
            .build()
        val req = Request.Builder()
            .url("https://passportapi.115.com/app/1.0/$channel/1.0/login/qrcode")
            .header("User-Agent", UA_CHROME)
            .header("Referer", REFERER_115)
            .post(form)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val map = LinkedHashMap<String, String>()
            for (sc in resp.headers("Set-Cookie")) {
                val first = sc.substringBefore(';').trim()
                val eq = first.indexOf('=')
                if (eq > 0) {
                    val k = first.substring(0, eq).trim()
                    val v = first.substring(eq + 1).trim()
                    if (k.isNotEmpty() && v.isNotEmpty() && v != "deleted") map[k] = v
                }
            }
            val body = resp.body?.string().orEmpty()
            val root = runCatching { JSONObject(body) }.getOrNull()
            val ok = root != null && (root.optBoolean("state", false) || root.optInt("state", 0) == 1)
            if (!ok) {
                val msg = root?.optString("message").orEmpty()
                    .ifBlank { root?.optString("error").orEmpty() }
                    .ifBlank { "115 登录确认失败（可尝试切换上方登录通道）" }
                throw Exception(msg)
            }
            val ck = root?.optJSONObject("data")?.optJSONObject("cookie")
            if (ck != null) {
                val keys = ck.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = ck.optString(k, "").trim()
                    if (v.isNotEmpty()) map[k] = v
                }
            }
            val merged = map.entries.joinToString("; ") { "${it.key}=${it.value}" }
            if (!hasEssential115Cookies(merged)) {
                val msg = root?.optString("message").orEmpty().ifBlank { "未获取到 115 登录凭据（UID/CID/SEID）" }
                throw Exception(msg)
            }
            return merged
        }
    }

    /* ==================== Auth Validation & Space Info ==================== */

    suspend fun validateAndSave(): Pair<QuarkUser, QuarkMember> = withContext(Dispatchers.IO) {
        if (!hasAuth()) throw Netdisk115AuthException("请先登录 115 网盘账号（Cookie 需包含 UID/CID/SEID）")

        var nickname = "115 用户"
        var avatar = ""
        var memberType = ""
        var ok = false

        runCatching {
            val navReq = Request.Builder()
                .url("https://my.115.com/?ct=ajax&ac=nav&_=${System.currentTimeMillis() / 1000L}")
                .header("User-Agent", UA_115_BROWSER)
                .header("Referer", REFERER_115)
                .header("Cookie", cookie)
                .get()
                .build()
            httpClient.newCall(navReq).execute().use { resp ->
                val root = JSONObject(resp.body?.string().orEmpty())
                val state = root.optBoolean("state", false) || root.optInt("state", 0) == 1
                if (state) {
                    val data = root.optJSONObject("data")
                    if (data != null) {
                        nickname = data.optString("user_name").ifBlank { data.optString("nickname", nickname) }
                        avatar = data.optString("face")
                        if (data.optInt("vip", 0) > 0) memberType = "115 VIP"
                    }
                    ok = true
                }
            }
        }

        if (!ok) {
            runCatching {
                val uReq = Request.Builder()
                    .url("https://webapi.115.com/user/info?_=${System.currentTimeMillis() / 1000L}")
                    .header("User-Agent", UA_115_BROWSER)
                    .header("Referer", REFERER_115)
                    .header("Cookie", cookie)
                    .get()
                    .build()
                httpClient.newCall(uReq).execute().use { resp ->
                    val root = JSONObject(resp.body?.string().orEmpty())
                    val state = root.optBoolean("state", false) || root.optInt("state", 0) == 1
                    if (state) {
                        val data = root.optJSONObject("data")
                        if (data != null) {
                            nickname = data.optString("user_name").ifBlank { nickname }
                            avatar = data.optString("user_face_m").ifBlank { data.optString("user_face_l") }
                            if (data.optInt("vip", 0) > 0) memberType = "115 VIP"
                        }
                        ok = true
                    }
                }
            }
        }

        var totalCap = 0L
        var usedCap = 0L
        runCatching {
            val idxReq = Request.Builder()
                .url("https://webapi.115.com/files/index_info")
                .header("User-Agent", UA_115_BROWSER)
                .header("Referer", REFERER_115)
                .header("Cookie", cookie)
                .get()
                .build()
            httpClient.newCall(idxReq).execute().use { resp ->
                val root = JSONObject(resp.body?.string().orEmpty())
                if (!ok && (root.optBoolean("state", false) || root.optInt("state", 0) == 1)) ok = true
                val data = root.optJSONObject("data")
                val sp = data?.optJSONObject("space_info")
                totalCap = sp?.optJSONObject("all_total")?.optLong("size", 0L) ?: 0L
                usedCap = sp?.optJSONObject("all_use")?.optLong("size", 0L) ?: 0L
            }
        }

        if (!ok) throw Netdisk115AuthException("115 登录已失效或 Cookie 无效，请重新登录")

        val user = QuarkUser(nickname = nickname, avatar = avatar, memberType = memberType)
        val member = QuarkMember(memberType = memberType, totalCapacity = totalCap, useCapacity = usedCap)
        store.updateConfig { it.copy(cookies115 = cookie, user115 = user, member115 = member) }
        user to member
    }

    /* ==================== Directory Listing ==================== */

    suspend fun listDir(cid: String = "0"): List<QuarkFileEntry> = withContext(Dispatchers.IO) {
        if (!hasAuth()) throw Netdisk115AuthException("请先登录 115 网盘")
        val out = ArrayList<QuarkFileEntry>()
        var offset = 0
        val limit = 200
        var useAps = false

        while (true) {
            throttle(260L)
            val baseUrl = if (useAps) "https://aps.115.com/natsort/files.php" else "https://webapi.115.com/files"
            val url = baseUrl.toHttpUrl().newBuilder()
                .addQueryParameter("aid", "1")
                .addQueryParameter("cid", cid.ifBlank { "0" })
                .addQueryParameter("o", "user_ptime")
                .addQueryParameter("asc", "0")
                .addQueryParameter("offset", offset.toString())
                .addQueryParameter("show_dir", "1")
                .addQueryParameter("limit", limit.toString())
                .addQueryParameter("natsort", "1")
                .addQueryParameter("format", "json")
                .build()

            val req = Request.Builder()
                .url(url)
                .header("User-Agent", UA_115_BROWSER)
                .header("Referer", REFERER_115)
                .header("Origin", ORIGIN_115)
                .header("Cookie", cookie)
                .get()
                .build()

            val root = httpClient.newCall(req).execute().use { resp ->
                JSONObject(resp.body?.string().orEmpty())
            }

            val errNo = root.optInt("errNo", root.optInt("errno", 0))
            if (!useAps && errNo == 20130827) {
                useAps = true
                continue
            }
            val state = root.optBoolean("state", false) || root.optInt("state", 0) == 1
            if (!state) {
                if (errNo == 99 || errNo == 990001) {
                    throw Netdisk115AuthException("115 登录已过期，请重新扫码或更新 Cookie")
                }
                val errMsg = root.optString("error").ifBlank { root.optString("message", "115 目录读取失败 ($errNo)") }
                throw Exception(errMsg)
            }

            val arr = root.optJSONArray("data") ?: JSONArray()
            val count = root.optInt("count", arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val fid = item.optString("fid")
                val cidVal = item.optString("cid")
                val isDir = fid.isBlank() && cidVal.isNotBlank()
                val id = if (isDir) cidVal else fid
                val name = item.optString("n")
                if (id.isBlank() || name.isBlank()) continue
                out.add(
                    QuarkFileEntry(
                        provider = "115",
                        fid = id,
                        pickCode = item.optString("pc"),
                        name = name,
                        size = item.optLong("s", 0L),
                        isDir = isDir,
                        updatedAt = item.optLong("te", item.optLong("t", 0L)) * 1000L
                    )
                )
            }
            offset += arr.length()
            if (arr.length() < limit || offset >= count || arr.length() == 0) break
        }
        out
    }

    /* ==================== M115 Direct Download + Cloud HLS Playback ==================== */

    suspend fun getDownloadUrlWithCookie(pickCode: String, force: Boolean = false): Pair<String, String> = withContext(Dispatchers.IO) {
        if (!hasAuth()) throw Netdisk115AuthException("请先登录 115 网盘")
        if (pickCode.isBlank()) throw Exception("缺少 115 文件 pickcode")

        synchronized(cacheLock) {
            val cached = dlCache[pickCode]
            if (!force && cached != null && cached.third > System.currentTimeMillis()) {
                return@withContext cached.first to cached.second
            }
        }

        val chromeResult = runCatching { fetchM115ChromeDownloadUrl(pickCode) }.getOrNull()
        val result = chromeResult ?: fetchM115AndroidDownloadUrl(pickCode)
        synchronized(cacheLock) {
            dlCache[pickCode] = Triple(result.first, result.second, System.currentTimeMillis() + 5 * 60 * 1000L)
        }
        result
    }

    private suspend fun fetchM115ChromeDownloadUrl(pickCode: String): Pair<String, String> {
        throttle(220L)
        val key = M115Crypto.generateKey()
        val payload = JSONObject().put("pickcode", pickCode).toString().toByteArray(Charsets.UTF_8)
        val encoded = M115Crypto.encode(payload, key)
        val t = System.currentTimeMillis() / 1000L

        val req = Request.Builder()
            .url("https://proapi.115.com/app/chrome/downurl?t=$t")
            .header("User-Agent", UA_115_BROWSER)
            .header("Referer", REFERER_115)
            .header("Origin", ORIGIN_115)
            .header("Cookie", cookie)
            .post(FormBody.Builder().add("data", encoded).build())
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val mergedCookie = mergeCookies(cookie, resp.headers("Set-Cookie"))
            val root = JSONObject(resp.body?.string().orEmpty())
            val state = root.optBoolean("state", false) || root.optInt("state", 0) == 1
            if (!state) {
                val errNo = root.optInt("errno", root.optInt("errNo", 0))
                if (errNo == 99 || errNo == 990001) throw Netdisk115AuthException("115 登录已过期，请重新登录")
                throw Exception(root.optString("msg").ifBlank { root.optString("message", "115 获取原画直链失败") })
            }
            val encData = root.optString("data")
            if (encData.isBlank()) throw Exception("115 返回的加密直链数据为空")
            val decBytes = M115Crypto.decode(encData, key)
            val decObj = JSONObject(String(decBytes, Charsets.UTF_8))
            val keys = decObj.keys()
            while (keys.hasNext()) {
                val entry = decObj.optJSONObject(keys.next()) ?: continue
                val urlObj = entry.optJSONObject("url")
                val u = urlObj?.optString("url").orEmpty().ifBlank { entry.optString("url") }
                if (u.startsWith("http://") || u.startsWith("https://")) {
                    return u to mergedCookie
                }
            }
            throw Exception("115 原画直链地址解析为空")
        }
    }

    private suspend fun fetchM115AndroidDownloadUrl(pickCode: String): Pair<String, String> {
        throttle(220L)
        val key = M115Crypto.generateKey()
        val payload = JSONObject().put("pick_code", pickCode).toString().toByteArray(Charsets.UTF_8)
        val encoded = M115Crypto.encode(payload, key)

        val req = Request.Builder()
            .url("https://proapi.115.com/android/2.0/ufile/download")
            .header("User-Agent", UA_115_BROWSER)
            .header("Referer", REFERER_115)
            .header("Cookie", cookie)
            .post(FormBody.Builder().add("data", encoded).build())
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val mergedCookie = mergeCookies(cookie, resp.headers("Set-Cookie"))
            val root = JSONObject(resp.body?.string().orEmpty())
            val state = root.optBoolean("state", false) || root.optInt("state", 0) == 1
            if (!state) throw Exception(root.optString("msg").ifBlank { "115 下载接口请求失败" })
            val encData = root.optString("data")
            val decObj = JSONObject(String(M115Crypto.decode(encData, key), Charsets.UTF_8))
            val u = decObj.optString("url").ifBlank { decObj.optJSONObject("url")?.optString("url").orEmpty() }
            if (u.startsWith("http://") || u.startsWith("https://")) return u to mergedCookie
            throw Exception("115 备用直链为空")
        }
    }

    suspend fun getPlayStream(
        pickCode: String,
        prefer: String = "auto",
        forceRefresh: Boolean = false
    ): PlayStreamInfo = withContext(Dispatchers.IO) {
        if (!hasAuth()) throw Netdisk115AuthException("请先登录 115 网盘")
        val effectivePrefer = if (prefer.isBlank() || prefer.equals("auto", ignoreCase = true)) {
            if (store.config.preferOriginalStream) "original" else "auto"
        } else prefer

        val cacheKey = "$pickCode:$effectivePrefer"
        synchronized(cacheLock) {
            val cached = streamCache[cacheKey]
            if (!forceRefresh && cached != null && cached.expiresAt > System.currentTimeMillis()) {
                return@withContext cached
            }
        }

        val variants = ArrayList<VideoVariant>()

        // 1. Original direct stream (preserves MKV embedded subs, multi-audio, Dolby Vision / HDR)
        runCatching {
            val (directUrl, mergedCookie) = getDownloadUrlWithCookie(pickCode, forceRefresh)
            variants.add(
                VideoVariant(
                    resolution = "original",
                    url = directUrl,
                    format = "direct",
                    userAgent = UA_115_BROWSER,
                    cookie = mergedCookie,
                    referer = REFERER_115
                )
            )
        }.onFailure { if (it is Netdisk115AuthException) throw it }

        // 2. Cloud HLS M3U8 transcode variants
        runCatching {
            throttle(200L)
            val url = "https://webapi.115.com/files/video".toHttpUrl().newBuilder()
                .addQueryParameter("pickcode", pickCode)
                .addQueryParameter("share_id", "0")
                .addQueryParameter("local", "1")
                .build()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", UA_115_BROWSER)
                .header("Referer", REFERER_115)
                .header("Cookie", cookie)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val root = JSONObject(resp.body?.string().orEmpty())
                val list = root.optJSONArray("video_url")
                    ?: root.optJSONArray("video_url_list")
                    ?: root.optJSONArray("list")
                if (list != null && list.length() > 0) {
                    for (i in 0 until list.length()) {
                        val vo = list.optJSONObject(i) ?: continue
                        val u = vo.optString("url")
                        if (!u.startsWith("http")) continue
                        val def = vo.optInt("definition", 0)
                        val h = vo.optInt("height", 0)
                        val w = vo.optInt("width", 0)
                        val res = map115Definition(def, h)
                        if (variants.none { it.resolution == res }) {
                            variants.add(
                                VideoVariant(
                                    resolution = res,
                                    url = u,
                                    width = w,
                                    height = h,
                                    format = "m3u8",
                                    userAgent = UA_115_BROWSER,
                                    cookie = cookie,
                                    referer = REFERER_115
                                )
                            )
                        }
                    }
                } else {
                    val single = root.optString("video_url")
                    if (single.startsWith("http")) {
                        val h = root.optInt("height", 0)
                        val w = root.optInt("width", 0)
                        val res = map115Definition(0, h)
                        if (variants.none { it.resolution == res }) {
                            variants.add(
                                VideoVariant(
                                    resolution = res,
                                    url = single,
                                    width = w,
                                    height = h,
                                    format = "m3u8",
                                    userAgent = UA_115_BROWSER,
                                    cookie = cookie,
                                    referer = REFERER_115
                                )
                            )
                        }
                    }
                }
            }
        }.onFailure { if (it is Netdisk115AuthException) throw it }

        if (variants.isEmpty()) {
            throw Exception("无法获取 115 视频播放地址，请确认已登录且具备原画/在线播放权限")
        }

        val rank = mapOf(
            "original" to 8, "raw" to 8, "4k" to 7, "2k" to 6, "super" to 5, "high" to 4, "normal" to 3, "low" to 2
        )
        variants.sortByDescending { rank[it.resolution.lowercase()] ?: 0 }

        val picked = when {
            effectivePrefer.equals("original", true) || effectivePrefer.equals("raw", true) ->
                variants.firstOrNull { it.resolution == "original" } ?: variants.first()
            effectivePrefer.equals("auto", true) ->
                // 115 original direct stream is usually best & fastest for 115 VIP, fall back to highest HLS
                variants.firstOrNull { it.resolution == "original" }
                    ?: variants.firstOrNull { it.resolution == "4k" }
                    ?: variants.firstOrNull { it.resolution == "2k" }
                    ?: variants.firstOrNull { it.resolution == "super" }
                    ?: variants.first()
            else ->
                variants.firstOrNull { it.resolution.equals(effectivePrefer, ignoreCase = true) } ?: variants.first()
        }

        val info = PlayStreamInfo(
            fid = pickCode,
            selected = picked,
            all = variants,
            defaultResolution = picked.resolution,
            expiresAt = System.currentTimeMillis() + 5 * 60 * 1000L
        )
        synchronized(cacheLock) { streamCache[cacheKey] = info }
        info
    }

    suspend fun downloadSubtitleToLocal(track: SubtitleTrack): File = withContext(Dispatchers.IO) {
        val cacheKey = "115_${track.fid}"
        store.getCachedSubtitleFile(cacheKey, track.name)?.let { return@withContext it }
        val pc = track.pickCode.ifBlank { track.fid }
        var lastCode = 0
        for (attempt in 0..1) {
            val (url, mergedCookie) = getDownloadUrlWithCookie(pc, force = attempt > 0)
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", UA_115_BROWSER)
                .header("Referer", REFERER_115)
                .header("Cookie", mergedCookie)
                .get()
                .build()
            val result = runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        lastCode = resp.code
                        throw Exception("115 字幕下载失败 (${resp.code})")
                    }
                    val bytes = resp.body?.bytes() ?: throw Exception("115 字幕内容为空")
                    store.saveSubtitleUtf8(cacheKey, track.name, bytes)
                }
            }
            result.getOrNull()?.let { return@withContext it }
            if (attempt == 0 && (lastCode == 401 || lastCode == 403 || lastCode == 410)) continue
            throw result.exceptionOrNull() ?: Exception("115 字幕下载失败 ($lastCode)")
        }
        throw Exception("115 字幕下载失败 ($lastCode)")
    }

    private fun map115Definition(def: Int, height: Int): String = when {
        def == 100 -> "4k"
        def == 5 -> "2k"
        def == 4 || def == 3 -> "super"
        def == 2 -> "high"
        def == 1 -> "normal"
        height >= 2000 -> "4k"
        height >= 1400 -> "2k"
        height >= 1000 -> "super"
        height >= 700 -> "high"
        else -> "high"
    }

    private fun normalizeCookie(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.replace('\r', ' ').replace('\n', ' ').trim().removePrefix("Cookie:").removePrefix("cookie:").trim()
    }

    private fun hasEssential115Cookies(c: String): Boolean =
        c.contains("UID=") && (c.contains("CID=") || c.contains("SEID=") || c.contains("KID="))

    private fun mergeCookies(base: String, setCookies: List<String>): String {
        val map = LinkedHashMap<String, String>()
        for (part in base.split(';')) {
            val idx = part.indexOf('=')
            if (idx > 0) {
                val k = part.substring(0, idx).trim()
                val v = part.substring(idx + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
            }
        }
        for (sc in setCookies) {
            val first = sc.substringBefore(';').trim()
            val idx = first.indexOf('=')
            if (idx > 0) {
                val k = first.substring(0, idx).trim()
                val v = first.substring(idx + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }
}
