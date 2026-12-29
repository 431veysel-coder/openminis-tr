package com.openminis.app.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-model-connection-09] "Model ve Bağlantı" panosunun saf hesap katmanı:
 * sağlayıcı test sonucu → sağlık özeti, "Tümünü test et" sırası/özeti, model
 * listesi süzgeci ve endpoint uyarıları. UI yalnız gösterir.
 */
data class ProviderTestOutcome(
    val providerId: String,
    val ok: Boolean,
    val latencyMs: Long,
    val atMs: Long,
    val error: String = "",
    val detail: String = "",
) {
    fun toProbe(): ConnectionProbe =
        ConnectionProbe(providerId = providerId, ok = ok, latencyMs = latencyMs, atMs = atMs, error = error)

    fun toJson(): JSONObject = JSONObject()
        .put("providerId", providerId).put("ok", ok).put("latencyMs", latencyMs)
        .put("atMs", atMs).put("error", error).put("detail", detail)
}

object ProviderHealthBoard {
    const val MAX_PROBES = 50

    /** Sonuç kartı metni: "12:34 · 820 ms · ✓/✗". */
    fun cardLine(outcome: ProviderTestOutcome): String {
        val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(outcome.atMs))
        val mark = if (outcome.ok) "✓" else "✗"
        return "$clock · ${ModelConnection.formatLatency(outcome.latencyMs)} · $mark"
    }

    /** Sağlayıcı başına sağlık: geçmiş süzülür, son pencere özetlenir. */
    fun healthFor(providerId: String, probes: List<ConnectionProbe>, window: Int = 10): ConnectionHealth =
        ModelConnection.summarize(providerId, probes.filter { it.providerId == providerId }, window)

    /** "Tümünü test et" sırası: kötü → bilinmeyen → dikkat → iyi, yavaşlar önce. */
    fun testAllOrder(providerIds: List<String>, probes: List<ConnectionProbe>): List<String> {
        val health = providerIds.map { healthFor(it, probes) }
        val ordered = ModelConnection.probeOrder(health)
        // sağlığı bilinmeyen kimlikler de sona eklenir (tekrar yok)
        return (ordered + providerIds.filter { id -> ordered.none { it == id } }).distinct()
    }

    /** Özet satır: "3/5 iyi, 1 kötü" + test edilmemişler. */
    fun summaryLine(providerIds: List<String>, probes: List<ConnectionProbe>): String {
        val health = providerIds.map { healthFor(it, probes) }
        val tested = health.filter { it.total > 0 }
        val base = if (tested.isEmpty()) "Henüz test yok" else ModelConnection.summarizeAll(tested)
        val untested = providerIds.size - tested.size
        return if (untested > 0) "$base · $untested test edilmedi" else base
    }

    /** Model süzgeci: arama + "yalnız etkin" + sıralama (ad | bağlam). */
    fun filterModelList(
        models: List<Pair<String, Int?>>,
        query: String,
        enabledOnly: Boolean,
        enabled: Set<String>,
        sortByContext: Boolean = false,
    ): List<Pair<String, Int?>> {
        val ids = ModelConnection.filterModels(models.map { it.first }, query)
        val byId = models.associateBy { it.first }
        var out = ids.mapNotNull { byId[it] }
        if (enabledOnly) out = out.filter { it.first in enabled }
        return if (sortByContext) out.sortedByDescending { it.second ?: 0 } else out
    }

    /** Endpoint uyarı listesi (kaydetme öncesi). Güçlü uyarı = http + uzak host. */
    fun endpointWarnings(baseUrl: String, apiKey: String, requiresKey: Boolean = true): ConnectionCheck =
        ModelConnection.checkEndpoint(baseUrl, apiKey, requiresKey)

    /** Güçlü uyarı mı: şifrelenmemiş http + uzak host. */
    fun isStrongWarning(check: ConnectionCheck): Boolean =
        check.problems.any { it.contains("Şifrelenmemiş http") }

    internal fun probesToJson(probes: List<ConnectionProbe>): String {
        val arr = JSONArray()
        probes.takeLast(MAX_PROBES).forEach { p ->
            arr.put(JSONObject().put("providerId", p.providerId).put("ok", p.ok)
                .put("latencyMs", p.latencyMs).put("atMs", p.atMs).put("error", p.error))
        }
        return arr.toString()
    }

    internal fun probesFromJson(raw: String): List<ConnectionProbe> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("providerId").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ConnectionProbe(id, o.optBoolean("ok"), o.optLong("latencyMs"), o.optLong("atMs"), o.optString("error"))
        }
    }
}
