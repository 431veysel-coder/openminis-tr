package com.openminis.app.service

import android.content.Context
import com.openminis.app.sandbox.SessionWorkspace
import com.openminis.app.util.SecretMasking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.Executors

/**
 * [T-team-roster] Kalıcı ekip listesi: alt ajanlar bittiğinde de izlenebilsin.
 *
 * Neden: [SubAgentActivityTracker] yalnız ÇALIŞAN üyeleri tutar — üye bitince
 * listeden düşer, panel de boş görünür. Kullanıcı paneli sonradan açtığında
 * "hiçbir üye görünmüyor" diyordu. Bu depo her üyenin son hâlini (adım dökümü,
 * son çıktı, süre, hata) oturumun kendi dizinine (`team-roster.json`) yazar ve
 * panel canlı listeyle birleştirerek geçmiş üyeleri de gösterir; biten üyenin
 * sohbeti salt okunur olarak açılabilir.
 *
 * Sınırlar: oturum başına en fazla [MAX_PER_SESSION] üye, üye başına
 * [MAX_STEPS] adım, transcript [MAX_TRANSCRIPT] karakter. Disk yazımı tek
 * iş parçacıklı bir yürütücüde ve [DISK_INTERVAL_MS] aralığında yapılır —
 * akış sırasında her token'da dosya yazılmaz.
 */
object TeamRosterStore {

    private const val FILE_NAME = "team-roster.json"
    private const val MAX_PER_SESSION = 60
    private const val MAX_STEPS = 60
    private const val MAX_TRANSCRIPT = 8_000
    /** [T-ekip-00-guvenlik] Diske yazılan özet uzunluğu — tam transcript diske inmez. */
    private const val PREVIEW_CHARS = 500
    private const val DISK_INTERVAL_MS = 500L

    @Serializable
    data class StepLite(
        val id: String = "",
        val kind: String = "",
        val title: String = "",
        val body: String = "",
        val toolName: String = "",
        val status: String = "",
        val startedAt: Long = 0L,
        val durationMs: Long = 0L,
    )

    @Serializable
    data class Entry(
        val id: String,
        val parentSessionId: String,
        val parentToolId: String = "",
        val title: String = "",
        val role: String? = null,
        val model: String? = null,
        val kind: String? = null,
        /** running | done | failed | stopped */
        val status: String = "running",
        val turns: Int = 0,
        val turnCap: Int = 0,
        val index: Int = 0,
        val total: Int = 0,
        val startedAt: Long = 0L,
        val endedAt: Long = 0L,
        val lastStep: String = "",
        val error: String? = null,
        val transcript: String = "",
        /** [T-ekip-00-guvenlik] Diske yazılan kısa özet — 500 karakter, maskeli. */
        val transcriptPreview: String = "",
        val currentTool: String = "",
        val steps: List<StepLite> = emptyList(),
    ) {
        val finished: Boolean get() = status != "running"

        /** [T-ekip-00-guvenlik] Süre (bitmemişse şimdiye kadar). */
        val durationMs: Long
            get() = if (endedAt > 0L && startedAt > 0L) (endedAt - startedAt).coerceAtLeast(0L) else 0L

        fun toMember(): SubAgentActivityTracker.Member = SubAgentActivityTracker.Member(
            id = id,
            parentSessionId = parentSessionId,
            parentToolId = parentToolId,
            title = title,
            role = role,
            model = model,
            lastStep = lastStep,
            error = error ?: if (status == "stopped") "stopped" else null,
            kind = kind,
            index = index,
            total = total,
            turnIndex = turns,
            turnCap = turnCap,
            currentTool = currentTool,
            transcript = transcript,
            startedAt = startedAt,
            steps = steps.map {
                SubAgentActivityTracker.Step(
                    id = it.id, kind = it.kind, title = it.title, body = it.body,
                    toolName = it.toolName, status = it.status,
                    startedAt = it.startedAt, durationMs = it.durationMs,
                )
            },
        )
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "team-roster-io").apply { isDaemon = true }
    }

    @Volatile private var filesDir: File? = null
    @Volatile private var lastDiskAt: Long = 0L

    /** Açık oturumların listesi: sessionId → üyeler (başlatma sırasıyla). */
    private val _bySession = MutableStateFlow<Map<String, List<Entry>>>(emptyMap())
    val bySession: StateFlow<Map<String, List<Entry>>> = _bySession.asStateFlow()

    private val loaded = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** MinisApp.onCreate'dan bir kez çağrılır (AutoCompactPrefs kalıbı). */
    fun prime(context: Context) {
        filesDir = context.applicationContext.filesDir
    }

    internal fun fileFor(sessionId: String): File? {
        val dir = filesDir ?: return null
        val owner = SessionWorkspace.ownerSessionId(sessionId)
        return File(SessionWorkspace.base(dir, owner), FILE_NAME)
    }

    fun entries(sessionId: String): List<Entry> = _bySession.value[sessionId].orEmpty()

    /** Panel açılınca diskten bir kez yükler; yoksa oturum için boş liste kurar. */
    fun ensureLoaded(sessionId: String) {
        if (!loaded.add(sessionId)) return
        val f = fileFor(sessionId) ?: run { loaded.remove(sessionId); return }
        io.execute {
            val list = runCatching {
                if (f.isFile) json.decodeFromString<List<Entry>>(f.readText(Charsets.UTF_8)) else emptyList()
            }.getOrDefault(emptyList())
            _bySession.update { it + (sessionId to list) }
        }
    }

    /** Canlı üyenin anlık hâlini kaydeder (başlatma ve her ilerleme). */
    fun record(member: SubAgentActivityTracker.Member) {
        val sid = member.parentSessionId
        var changed = false
        _bySession.update { map ->
            val list = map[sid] ?: emptyList()
            val idx = list.indexOfFirst { it.id == member.id }
            val prev = if (idx >= 0) list[idx] else null
            val next = Entry(
                id = member.id,
                parentSessionId = sid,
                parentToolId = member.parentToolId,
                title = member.title,
                role = member.role,
                model = member.model,
                kind = member.kind,
                status = prev?.status ?: "running",
                turns = member.turnIndex,
                turnCap = member.turnCap,
                index = member.index,
                total = member.total,
                startedAt = prev?.startedAt?.takeIf { it > 0L } ?: member.startedAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                endedAt = prev?.endedAt ?: 0L,
                lastStep = member.lastStep,
                error = member.error,
                transcript = member.transcript.takeLast(MAX_TRANSCRIPT),
                transcriptPreview = SecretMasking.mask(member.transcript).take(PREVIEW_CHARS),
                currentTool = member.currentTool,
                steps = member.steps.takeLast(MAX_STEPS).map {
                    StepLite(it.id, it.kind, it.title, it.body.take(1500), it.toolName, it.status, it.startedAt, it.durationMs)
                },
            )
            if (next == prev) return@update map
            changed = true
            val updated = if (idx >= 0) list.toMutableList().also { it[idx] = next } else (list + next)
            map + (sid to updated.takeLast(MAX_PER_SESSION))
        }
        if (changed) scheduleDisk(sid, force = false)
    }

    /** Üye bitince durum + hata + son çıktı mühürlenir; kayıt silinmez. */
    fun end(id: String, status: String, error: String? = null) {
        var sid: String? = null
        _bySession.update { map ->
            val out = LinkedHashMap<String, List<Entry>>()
            for ((k, list) in map) {
                var touched = false
                val next = list.map { e ->
                    if (e.id != id) e else {
                        touched = true
                        val st = if (e.status == "stopped" && status == "failed") "stopped" else status
                        e.copy(status = st, endedAt = System.currentTimeMillis(), error = error ?: e.error)
                    }
                }
                if (touched) sid = k
                out[k] = next
            }
            out
        }
        sid?.let { scheduleDisk(it, force = true) }
    }

    private fun scheduleDisk(sessionId: String, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastDiskAt < DISK_INTERVAL_MS) return
        lastDiskAt = now
        val snapshot = _bySession.value[sessionId] ?: return
        val f = fileFor(sessionId) ?: return
        // [T-ekip-00-guvenlik] Diske YAZILAN kopya maskeli + kırpılmıştır:
        // tam transcript yalnız bellekte kalır, diskte 500 karakterlik
        // transcriptPreview ve maskeli adım gövdeleri bulunur.
        val safe = snapshot.map { e ->
            e.copy(
                transcript = "",
                transcriptPreview = e.transcriptPreview.ifBlank {
                    SecretMasking.mask(e.transcript).take(PREVIEW_CHARS)
                },
                steps = e.steps.map { st -> st.copy(body = SecretMasking.mask(st.body).take(200)) },
            )
        }
        io.execute {
            runCatching {
                f.parentFile?.mkdirs()
                val tmp = File(f.parentFile, "$FILE_NAME.tmp")
                tmp.writeText(json.encodeToString(safe), Charsets.UTF_8)
                if (!tmp.renameTo(f)) {
                    f.writeText(json.encodeToString(safe), Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
    }

    /** Yalnız testler için: bellek durumunu sıfırlar. */
    internal fun resetForTest() {
        loaded.clear()
        _bySession.value = emptyMap()
        lastDiskAt = 0L
    }

    /** Yalnız testler için: filesDir'i doğrudan bağlar (Android Context olmadan). */
    internal fun setFilesDirForTest(dir: File) {
        filesDir = dir
    }

    /** Yalnız testler için: disk yazımlarının bitmesini bekler. */
    internal fun flushForTest() {
        io.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS)
    }

    /** Yalnız testler için: oturumun kaydını eşzamanlı diskten okur. */
    internal fun loadNowForTest(sessionId: String): List<Entry> {
        val f = fileFor(sessionId) ?: return emptyList()
        val list = runCatching {
            if (f.isFile) json.decodeFromString<List<Entry>>(f.readText(Charsets.UTF_8)) else emptyList()
        }.getOrDefault(emptyList())
        _bySession.update { it + (sessionId to list) }
        loaded.add(sessionId)
        return list
    }
}
