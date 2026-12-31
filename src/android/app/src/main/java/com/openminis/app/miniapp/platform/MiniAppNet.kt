package com.openminis.app.miniapp.platform

import android.content.Context
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * [T-miniapp-platform] İzin denetimli HTTPS istemcisi + iptal defteri.
 *
 * `net.fetch` çağrısı `id` verirse kayıt defterine [`Call`] olarak girer;
 * `net.abort {id}` çağrısı uçuş halindeki isteği `Call.cancel()` ile keser.
 *
 * [T-miniapp-net-hardening] Host kuralı sıkılaştırıldı:
 *  - yalnız https;
 *  - `localhost`, `*.local`, çıplak IP ve özel/ayrılmış aralıklar reddedilir
 *    (IPv4: 0/8, 10/8, 100.64/10, 127/8, 169.254/16, 172.16/12, 192.168/16,
 *    198.18/15, 224/4; IPv6: ::, ::1, fc00::/7, fe80::/10);
 *  - host DNS'te çözülüp sonuç adresler de aynı kuraldan geçirilir
 *    (DNS rebinding'e karşı);
 *  - manifest `allowedHosts` doluysa yalnız o host'lar (alt alan adları dahil);
 *  - yönlendirmeler elle izlenir (en çok 3 sıçrama) ve her sıçramada host +
 *    adres kontrolü yinelenir;
 *  - yanıt gövdesi 2 MB'ta kesilir (`truncated: true`), `Content-Length`
 *    biliniyorsa okumadan önce reddedilir.
 */
object MiniAppNet {
    private const val MAX_NET_BODY = 2 * 1024 * 1024
    private const val MAX_REDIRECTS = 3

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            // [T-miniapp-net-hardening] Redirects are followed manually so the
            // host/address policy is re-checked on every hop.
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val active = ConcurrentHashMap<String, Call>()

    fun activeCount(): Int = active.size

    internal fun resetForTest() {
        for (c in active.values) runCatching { c.cancel() }
        active.clear()
    }

    /** Pure: blocked hostname literals (loopback names, mDNS). */
    fun isBlockedHostName(host: String): Boolean {
        val h = host.trim().lowercase().trimEnd('.')
        if (h.isEmpty()) return true
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
        return false
    }

    /**
     * Pure: does [addr] fall in a private / reserved range a mini app must
     * never reach? Loopback, link-local, site-local, multicast, wildcard,
     * CGNAT (100.64/10), benchmark (198.18/15) and IPv6 unique-local (fc00::/7).
     */
    fun isPrivateAddress(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress) return true
        if (addr.isLinkLocalAddress || addr.isSiteLocalAddress) return true
        if (addr.isAnyLocalAddress || addr.isMulticastAddress) return true
        val b = addr.address
        if (b.size == 4) {
            val a0 = b[0].toInt() and 0xff
            val a1 = b[1].toInt() and 0xff
            if (a0 == 0) return true
            if (a0 == 10) return true
            if (a0 == 127) return true
            if (a0 == 169 && a1 == 254) return true
            if (a0 == 172 && a1 in 16..31) return true
            if (a0 == 192 && a1 == 168) return true
            if (a0 == 100 && a1 in 64..127) return true
            if (a0 == 198 && a1 in 18..19) return true
            if (a0 >= 224) return true
            return false
        }
        if (b.size >= 2) {
            val a0 = b[0].toInt() and 0xff
            val a1 = b[1].toInt() and 0xff
            if ((a0 and 0xfe) == 0xfc) return true          // fc00::/7 unique local
            if (a0 == 0xfe && (a1 and 0xc0) == 0x80) return true // fe80::/10 link-local
        }
        return false
    }

    /** Pure: is `host` allowed by the manifest allow-list? Empty = any public host. */
    fun hostAllowed(host: String, allowedHosts: List<String>): Boolean {
        val h = host.trim().lowercase().trimEnd('.')
        if (h.isEmpty()) return false
        if (allowedHosts.isEmpty()) return true
        return allowedHosts.any { raw ->
            val a = raw.trim().lowercase().trimEnd('.').removePrefix("*.")
            a.isNotEmpty() && (h == a || h.endsWith(".$a"))
        }
    }

    /** Pure: host part of an https URL (no java.net.URI quirkiness). */
    fun hostOfHttps(url: String): String? {
        if (!url.startsWith("https://")) return null
        val authority = url.removePrefix("https://").substringBefore('/')
            .substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@').substringBefore(':')
        return host.lowercase().ifEmpty { null }
    }

    /** Resolves [host] and rejects it when ANY resolved address is private. */
    internal fun resolvesToPrivate(
        host: String,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) },
    ): Boolean =
        try {
            resolver(host).any { isPrivateAddress(it) }
        } catch (_: Exception) {
            true // resolution failure → refuse (fail closed)
        }

    /** Pure: is this redirect hop (or the first URL) acceptable under the policy? */
    internal fun redirectTargetAllowed(fromUrl: String, location: String?, allowedHosts: List<String>): String? {
        if (location.isNullOrBlank()) return null
        val next = if (location.startsWith("http://") || location.startsWith("https://")) location
        else runCatching { java.net.URL(java.net.URL(fromUrl), location).toString() }.getOrNull() ?: return null
        if (!next.startsWith("https://")) return null
        val host = hostOfHttps(next) ?: return null
        if (isBlockedHostName(host)) return null
        if (!hostAllowed(host, allowedHosts)) return null
        return next
    }

    fun abort(context: Context, appId: String, id: String): Boolean {
        val key = "$appId/$id"
        val call = active.remove(key) ?: return false
        runCatching { call.cancel() }
        MiniAppAudit.record(context, appId, "net.abort", id)
        return true
    }

    /** [MiniAppBridgeV2] için: yanıt DOĞRUDAN JSON zarfı (ok/data) döndürür. */
    fun fetch(context: Context, appId: String, args: JSONObject): String {
        try {
            val rawUrl = args.optString("url").trim()
            if (rawUrl.isEmpty()) return error("url gerekli")
            if (!rawUrl.startsWith("https://")) return error("yalnızca https:// izinli")
            val host = hostOfHttps(rawUrl) ?: return error("url geçersiz")
            if (isBlockedHostName(host)) return error("host reddedildi: $host")
            val allowed = MiniAppPlatformStore.manifest(context, appId)?.allowedHosts ?: emptyList()
            if (!hostAllowed(host, allowed)) return error("host manifest izin listesinde değil: $host")
            if (resolvesToPrivate(host)) return error("host özel/ayrılmış adrese çözülüyor: $host")

            val method = args.optString("method", "GET").uppercase()
            val timeout = args.optInt("timeoutMs", 15000).coerceIn(1000, 30000).toLong()
            val id = args.optString("id", "").trim()
            val client = http.newBuilder().callTimeout(timeout, TimeUnit.MILLISECONDS).build()

            var url = rawUrl
            var redirects = 0
            while (true) {
                val builder = Request.Builder().url(url)
                args.optJSONObject("headers")?.let { h ->
                    h.keys().forEach { k ->
                        // Sensitive hop-by-hop headers are not settable from a mini app.
                        if (!k.equals("Cookie", true) && !k.equals("Host", true) &&
                            !k.equals("Connection", true) && !k.equals("Content-Length", true)
                        ) runCatching { builder.header(k, h.optString(k)) }
                    }
                }
                val body = args.optString("body", "")
                val reqBody = when (method) {
                    "GET", "HEAD" -> null
                    else -> body.toRequestBody((args.optString("contentType", "application/json")).toMediaTypeOrNull())
                }
                builder.method(method, reqBody)
                val call = client.newCall(builder.build())
                if (id.isNotEmpty()) active["$appId/$id"] = call
                var hop: Response? = null
                try {
                    hop = call.execute()
                    val code = hop.code
                    if (code in 300..399) {
                        val next = redirectTargetAllowed(url, hop.header("Location"), allowed)
                        if (next == null) return error("yönlendirme reddedildi ($code)")
                        if (redirects >= MAX_REDIRECTS) return error("çok fazla yönlendirme")
                        val nextHost = hostOfHttps(next) ?: return error("yönlendirme url geçersiz")
                        if (resolvesToPrivate(nextHost)) return error("yönlendirme özel adrese çözülüyor: $nextHost")
                        url = next
                        redirects++
                        continue
                    }
                    val declared = hop.header("Content-Length")?.toLongOrNull()
                    if (declared != null && declared > MAX_NET_BODY) return error("yanıt çok büyük")
                    val bytes = readBounded(hop)
                    val truncated = bytes.size > MAX_NET_BODY
                    val text = String(bytes, 0, minOf(bytes.size, MAX_NET_BODY), Charsets.UTF_8)
                    val h = JSONObject()
                    hop.headers.forEach { (k, v) -> h.put(k, v) }
                    MiniAppAudit.record(context, appId, "net", "$method $host $code")
                    return ok(
                        JSONObject().put("status", code).put("body", text)
                            .put("headers", h).put("truncated", truncated),
                    )
                } catch (e: java.io.IOException) {
                    return error(
                        if (call.isCanceled()) "istek iptal edildi" else "ağ hatası: ${e.message}",
                    )
                } finally {
                    runCatching { hop?.close() }
                    if (id.isNotEmpty()) active.remove("$appId/$id")
                }
            }
        } catch (e: Exception) {
            return error(e.message ?: "ağ hatası")
        }
    }

    /** Reads at most MAX_NET_BODY + 1 bytes (the extra byte signals truncation). */
    private fun readBounded(resp: Response): ByteArray {
        val stream = resp.body?.byteStream() ?: return ByteArray(0)
        val out = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        var total = 0
        while (total <= MAX_NET_BODY) {
            val n = stream.read(chunk)
            if (n <= 0) break
            val take = minOf(n, MAX_NET_BODY + 1 - total)
            out.write(chunk, 0, take)
            total += take
            if (take < n) break
        }
        return out.toByteArray()
    }

    private fun ok(data: JSONObject): String = JSONObject().put("ok", true).put("data", data).toString()
    private fun error(msg: String): String = JSONObject().put("ok", false).put("error", msg).toString()
}
