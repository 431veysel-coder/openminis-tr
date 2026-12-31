package com.openminis.app.data

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

/**
 * [T-oturum-baglam-00] Bağlam yöneticisi — tek orkestratör.
 *
 * İki işi var:
 *  1. **Karar:** [ContextTier] tablosundan OK/TRIM/COMPACT/EXHAUSTED.
 *  2. **Kayıt + tek uçuş:** her oturumun son ölçümü (token, pencere, karar,
 *     marker sayısı) `files/context_state.json` içinde tutulur; `context`
 *     aracı bu kayıttan okur. Compact gibi ağır işlerde tek uçuş kilidi
 *     (ikinci çağrı `BUSY` döner).
 *
 * Uygulama tarafı (ChatViewModel) gerçek sıkıştırma/trim işlemini
 * [Hooks] üzerinden yapar; bu sınıf saf mantık + durumdur, Android'siz
 * test edilebilir (`File` parametresi verilir).
 */
object ContextManager {
    private const val FILE = "context_state.json"

    /** Oturumun son ölçümü. */
    data class Snapshot(
        val sessionId: String,
        val tokens: Int,
        val window: Int,
        val percent: Int,
        val tier: String,
        val decision: String,
        val trimLevel: String,
        val markers: Int,
        val updatedAt: Long,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("sessionId", sessionId).put("tokens", tokens).put("window", window)
            .put("percent", percent).put("tier", tier).put("decision", decision)
            .put("trimLevel", trimLevel).put("markers", markers).put("updatedAt", updatedAt)

        companion object {
            fun fromJson(o: JSONObject): Snapshot = Snapshot(
                sessionId = o.optString("sessionId"),
                tokens = o.optInt("tokens"),
                window = o.optInt("window"),
                percent = o.optInt("percent"),
                tier = o.optString("tier"),
                decision = o.optString("decision", "OK"),
                trimLevel = o.optString("trimLevel", "NONE"),
                markers = o.optInt("markers"),
                updatedAt = o.optLong("updatedAt"),
            )
        }
    }

    /**
     * Uygulama kancaları: gerçek sıkıştırma/temizleme işlemini oturum bilen
     * katman (ChatViewModel) yapar. Bağlı değilse yazma eylemleri `NOT_RUNNING`
     * döner — sahte başarı asla dönmez.
     */
    interface Hooks {
        /** Sıkıştırma; dönüş: hata metni ya da null. */
        suspend fun compact(sessionId: String, throughId: String?): String?
        suspend fun undoCompact(sessionId: String, markerId: String): String?
        suspend fun clearToolResults(sessionId: String): String?
        suspend fun clearReasoning(sessionId: String): String?
        fun markerCount(sessionId: String): Int
    }

    @Volatile
    var hooks: Hooks? = null

    private val lock = AtomicBoolean(false)
    private val snapshots = ConcurrentHashMap<String, Snapshot>()

    fun isBusy(): Boolean = lock.get()

    /** Tek uçuş: `true` dönerse çağıran ağırdan almıştır, `finally { release() }`. */
    fun tryBegin(): Boolean = lock.compareAndSet(false, true)

    fun release() = lock.set(false)

    // ---- saf karar ----

    fun evaluate(tokens: Int, window: Int, compactPercent: Int = ContextTier.DEFAULT_COMPACT_PERCENT): DecisionResult {
        val tier = ContextTier.forWindow(window, compactPercent)
        val decision = tier.decide(tokens)
        val percent = if (window > 0) (tokens.toLong() * 100 / window).toInt() else 0
        return DecisionResult(tier, decision, tier.trimLevelFor(tokens), percent)
    }

    data class DecisionResult(
        val tier: ContextTier,
        val decision: ContextTier.Decision,
        val trimLevel: ContextTier.TrimLevel,
        val percent: Int,
    )

    // ---- kayıt ----

    private fun file(context: Context): File = File(context.applicationContext.filesDir, FILE)

    private fun read(context: Context): MutableMap<String, JSONObject> {
        val out = LinkedHashMap<String, JSONObject>()
        val f = file(context)
        if (!f.isFile) return out
        runCatching {
            val o = JSONObject(f.readText())
            o.keys().forEach { k -> o.optJSONObject(k)?.let { out[k] = it } }
        }
        return out
    }

    private fun write(context: Context, all: Map<String, JSONObject>) {
        val o = JSONObject()
        all.forEach { (k, v) -> o.put(k, v) }
        runCatching { file(context).writeText(o.toString()) }
    }

    /** Oturumun son ölçümünü kaydet (chat döngüsü her turda çağırır). */
    @Synchronized
    fun record(
        context: Context,
        sessionId: String,
        tokens: Int,
        window: Int,
        markers: Int = 0,
        compactPercent: Int = ContextTier.DEFAULT_COMPACT_PERCENT,
    ) {
        val r = evaluate(tokens, window, compactPercent)
        val snap = Snapshot(
            sessionId = sessionId, tokens = tokens, window = window,
            percent = r.percent, tier = r.tier.name, decision = r.decision.name,
            trimLevel = r.trimLevel.name, markers = markers,
            updatedAt = System.currentTimeMillis(),
        )
        val all = read(context)
        all[sessionId] = snap.toJson()
        write(context, all)
        snapshots[sessionId] = snap
    }

    fun snapshot(context: Context, sessionId: String): Snapshot? {
        snapshots[sessionId]?.let { return it }
        val o = read(context)[sessionId] ?: return null
        return runCatching { Snapshot.fromJson(o) }.getOrNull()?.also { snapshots[sessionId] = it }
    }

    fun clearSession(context: Context, sessionId: String) {
        snapshots.remove(sessionId)
        val all = read(context)
        if (all.remove(sessionId) != null) write(context, all)
    }

    internal fun resetForTest(context: Context? = null) {
        snapshots.clear()
        lock.set(false)
        hooks = null
        if (context != null) runCatching { file(context).delete() }
    }
}
