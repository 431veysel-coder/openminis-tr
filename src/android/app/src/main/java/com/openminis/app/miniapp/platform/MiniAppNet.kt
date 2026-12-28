package com.openminis.app.miniapp.platform

import android.content.Context
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * [T-miniapp-platform] İzin denetimli HTTPS istemcisi + iptal defteri.
 *
 * `net.fetch` çağrısı `id` verirse kayıt defterine [`Call`] olarak girer;
 * `net.abort {id}` çağrısı uçuş halindeki isteği `Call.cancel()` ile keser.
 * Host kuralı: yalnız https; localhost/.local reddi; manifest `allowedHosts`
 * doluysa yalnız o host'lar (alt alan adları dahil). Yanıt tavanı 2 MB.
 */
object MiniAppNet {
<<<<<<< HEAD
=======
    private const val MAX_NET_BODY = 2 * 1024 * 1024
>>>>>>> origin/main

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private val active = ConcurrentHashMap<String, Call>()

    fun activeCount(): Int = active.size

    internal fun resetForTest() {
        for (c in active.values) runCatching { c.cancel() }
        active.clear()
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
            val url = args.optString("url").trim()
            if (url.isEmpty()) return error("url gerekli")
            if (!url.startsWith("https://")) return error("yalnızca https:// izinli")
            val host = url.removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore('#')
                .substringAfterLast('@').substringBefore(':')
            if (host.isEmpty() || host == "localhost" || host == "127.0.0.1" || host.endsWith(".local")) {
                return error("host reddedildi: $host")
            }
            val allowed = MiniAppPlatformStore.manifest(context, appId)?.allowedHosts ?: emptyList()
            if (allowed.isNotEmpty() && allowed.none { host == it || host.endsWith(".$it") }) {
                return error("host manifest izin listesinde değil: $host")
            }
            val method = args.optString("method", "GET").uppercase()
            val timeout = args.optInt("timeoutMs", 15000).coerceIn(1000, 30000).toLong()
            val builder = Request.Builder().url(url)
            args.optJSONObject("headers")?.let { h ->
                h.keys().forEach { k -> runCatching { builder.header(k, h.optString(k)) } }
            }
            val body = args.optString("body", "")
            val reqBody = when (method) {
                "GET", "HEAD" -> null
                else -> body.toRequestBody((args.optString("contentType", "application/json")).toMediaTypeOrNull())
            }
            builder.method(method, reqBody)
            val client = http.newBuilder().callTimeout(timeout, TimeUnit.MILLISECONDS).build()
            val call = client.newCall(builder.build())
            val id = args.optString("id", "").trim()
            if (id.isNotEmpty()) active["$appId/$id"] = call
            try {
                call.execute().use { resp ->
                    val text = resp.body?.string() ?: ""
<<<<<<< HEAD
                    val netCap = MiniAppQuota.of(context, appId).netKB * 1024
                    if (text.length > netCap) return error("yanıt çok büyük (kota: ${MiniAppQuota.of(context, appId).netKB}KB — manifest quota.netKB)")
=======
                    if (text.length > MAX_NET_BODY) return error("yanıt çok büyük")
>>>>>>> origin/main
                    val h = JSONObject()
                    resp.headers.forEach { (k, v) -> h.put(k, v) }
                    MiniAppAudit.record(context, appId, "net", "$method $host ${resp.code}")
                    return ok(JSONObject().put("status", resp.code).put("body", text).put("headers", h))
                }
            } catch (e: java.io.IOException) {
                return error(if (call.isCanceled()) "istek iptal edildi" else "ağ hatası: ${e.message}")
            } finally {
                if (id.isNotEmpty()) active.remove("$appId/$id")
            }
        } catch (e: Exception) {
            return error(e.message ?: "ağ hatası")
        }
    }

    private fun ok(data: JSONObject): String = JSONObject().put("ok", true).put("data", data).toString()
    private fun error(msg: String): String = JSONObject().put("ok", false).put("error", msg).toString()
}
