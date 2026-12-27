package com.openminis.app.sandbox

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * [T-tmux-lanes] tmux benzeri TERMİNAL LANES'i — çoklu terminal ekranı/oturumu.
 *
 * Sorun: `ExecutionCoordinator` aynı oturumda komutları sıraya sokar (session
 * Mutex) ve tek bir PersistentShell vardır. Yani "aynı anda üç terminalde üç
 * iş" yapılamaz; ikinci komut birincinin bitmesini bekler.
 *
 * Çözüm: her "lane" kendi ExecutionCoordinator oturum kimliğiyle çalışır
 * (`tmux:<owner>:<laneId>`), böylece **farklı lane'ler paralel koşar**, aynı
 * lane içindeki komutlar ise sırayla gider (tmux penceresi gibi). Lane'ler
 * adlandırılır, listelenir, etiketlenir, komut geçmişi tutulur; her birinin
 * kendi Mutex'i vardır. Uygulamanın herhangi bir yeri (ajan aracı, mini
 * uygulama betiği, kullanıcı) aynı lane'i kullanabilir.
 *
 * Komutlar `ExecutionCoordinator.execute(laneSessionId, ...)` ile koşar; bu
 * yüzden bind-mount / izin / Stop semantiği aynen korunur.
 */
object TerminalLanes {

    /** Uygulamanın mevcut lane biçimi: `subagent:<owner>:tmux-<id>` →
     *  SessionWorkspace/ExecutionCoordinator.ownerSessionId bunu tanır, her lane
     *  kendi oturum Mutex'ine sahip olduğu için paralel koşar. */
    const val PREFIX = "subagent:"
    private const val LANE_TAG = "tmux-"
    private const val MAX_LANES = 12
    private const val MAX_HISTORY = 50

    data class LaneRun(
        val id: Int,
        val command: String,
        val startedAtMs: Long,
        val finishedAtMs: Long = 0L,
        val exitCode: Int? = null,
        val outputTail: String = "",
        val running: Boolean = true,
    )

    data class Lane(
        val id: String,
        val label: String,
        val ownerSessionId: String,
        val createdAtMs: Long,
        val runs: List<LaneRun> = emptyList(),
    ) {
        val running: Boolean get() = runs.any { it.running }
        val lastExit: Int? get() = runs.lastOrNull { !it.running }?.exitCode
    }

    private val _lanes = MutableStateFlow<List<Lane>>(emptyList())
    val lanes: StateFlow<List<Lane>> = _lanes.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutexes = ConcurrentHashMap<String, Mutex>()
    private val runIds = AtomicInteger(0)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<LaneRun>>()

    // [T-tmux-lanes-persist] Lane listesi süreç ölümünden sonra geri yüklenir:
    // metadata + çıktı kuyruğu `filesDir/terminal_lanes.json` içinde tutulur.
    // Çalışırken süreç ölürse restore "running" koşuları bitmiş sayar (exit=null).
    @Volatile private var appContext: Context? = null
    @Volatile private var restored = false

    private const val PERSIST_FILE = "terminal_lanes.json"

    /** Uygulama bağlamını bağlar ve (ilk çağrıda) diskteki lane'leri geri yükler. */
    @Synchronized
    fun attach(context: Context) {
        val app = context.applicationContext ?: context
        appContext = app
        if (restored) return
        restored = true
        val f = File(app.filesDir, PERSIST_FILE)
        if (!f.isFile) return
        val loaded = runCatching { decodeLanes(f.readText()) }.getOrDefault(emptyList())
        if (loaded.isNotEmpty()) _lanes.value = loaded
    }

    private fun persistLocked(list: List<Lane>) {
        val ctx = appContext ?: return
        runCatching {
            val f = File(ctx.filesDir, PERSIST_FILE)
            f.parentFile?.mkdirs()
            f.writeText(encodeLanes(list))
        }
    }

    internal fun encodeLanes(list: List<Lane>): String {
        val arr = JSONArray()
        list.forEach { l ->
            val runs = JSONArray()
            l.runs.forEach { r ->
                runs.put(
                    JSONObject()
                        .put("id", r.id).put("command", r.command)
                        .put("startedAtMs", r.startedAtMs).put("finishedAtMs", r.finishedAtMs)
                        .put("exitCode", r.exitCode ?: JSONObject.NULL)
                        .put("outputTail", r.outputTail).put("running", r.running),
                )
            }
            arr.put(
                JSONObject()
                    .put("id", l.id).put("label", l.label)
                    .put("ownerSessionId", l.ownerSessionId)
                    .put("createdAtMs", l.createdAtMs).put("runs", runs),
            )
        }
        return arr.toString()
    }

    internal fun decodeLanes(json: String): List<Lane> {
        val arr = JSONArray(json)
        val out = ArrayList<Lane>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val runsArr = o.optJSONArray("runs") ?: JSONArray()
            val runs = ArrayList<LaneRun>(runsArr.length())
            for (j in 0 until runsArr.length()) {
                val r = runsArr.optJSONObject(j) ?: continue
                val exit = if (r.isNull("exitCode")) null else r.optInt("exitCode")
                runs.add(
                    LaneRun(
                        id = r.optInt("id"),
                        command = r.optString("command"),
                        startedAtMs = r.optLong("startedAtMs"),
                        finishedAtMs = r.optLong("finishedAtMs"),
                        exitCode = exit,
                        outputTail = r.optString("outputTail"),
                        // [T-tmux-lanes-persist] süreç öldüyse koşu bitmiştir.
                        running = false,
                    ),
                )
            }
            out.add(
                Lane(
                    id = o.optString("id"),
                    label = o.optString("label"),
                    ownerSessionId = o.optString("ownerSessionId"),
                    createdAtMs = o.optLong("createdAtMs"),
                    runs = runs.takeLast(MAX_HISTORY),
                ),
            )
        }
        return out.take(MAX_LANES)
    }

    /** Lane için ExecutionCoordinator oturum kimliği: subagent:<owner>:tmux-<id>. */
    fun laneSessionId(ownerSessionId: String, laneId: String): String =
        "$PREFIX$ownerSessionId:$LANE_TAG$laneId"

    fun isLaneSession(sessionId: String): Boolean = sessionId.startsWith(PREFIX)

    /** Lane oturum kimliğinden asıl sahip oturumu çıkarır. */
    fun ownerOf(laneSessionId: String): String? {
        if (!laneSessionId.startsWith(PREFIX)) return null
        val rest = laneSessionId.removePrefix(PREFIX)
        val cut = rest.lastIndexOf(':')
        return if (cut > 0) rest.substring(0, cut) else null
    }

    fun laneIdOf(laneSessionId: String): String? {
        if (!laneSessionId.startsWith(PREFIX)) return null
        val rest = laneSessionId.removePrefix(PREFIX)
        val cut = rest.lastIndexOf(':')
        if (cut <= 0) return null
        val tail = rest.substring(cut + 1)
        return if (tail.startsWith(LANE_TAG)) tail.removePrefix(LANE_TAG) else null
    }

    /** Yeni lane açar. */
    @Synchronized
    fun create(owner: String, label: String = ""): Lane? {
        val cur = _lanes.value
        if (cur.size >= MAX_LANES) return null
        val id = "l" + (cur.size + 1).toString().padStart(2, '0')
        if (cur.any { it.ownerSessionId == owner && it.id == id }) return cur.first { it.ownerSessionId == owner && it.id == id }
        val lane = Lane(id = id, label = label.ifBlank { "terminal $id" }, ownerSessionId = owner, createdAtMs = System.currentTimeMillis())
        _lanes.value = cur + lane
        persistLocked(_lanes.value)
        return lane
    }

    @Synchronized
    fun close(owner: String, id: String): Boolean {
        val cur = _lanes.value
        val next = cur.filterNot { it.ownerSessionId == owner && it.id == id }
        if (next.size == cur.size) return false
        _lanes.value = next
        mutexes.remove(laneSessionId(owner, id))
        persistLocked(next)
        return true
    }

    @Synchronized
    fun rename(owner: String, id: String, label: String): Boolean {
        val cur = _lanes.value
        if (cur.none { it.ownerSessionId == owner && it.id == id }) return false
        _lanes.value = cur.map { if (it.ownerSessionId == owner && it.id == id) it.copy(label = label.take(40)) else it }
        persistLocked(_lanes.value)
        return true
    }

    fun list(owner: String? = null): List<Lane> =
        if (owner == null) _lanes.value else _lanes.value.filter { it.ownerSessionId == owner }

    /** Bir lane'de komut çalıştırır; lane yoksa oluşturur. Sonucu döner (bloklar). */
    suspend fun run(
        context: Context,
        owner: String,
        id: String,
        command: String,
        timeoutMs: Long = 600_000L,
        wait: Boolean = true,
    ): LaneRun {
        attach(context)
        val sid = laneSessionId(owner, id)
        val mutex = mutexes.computeIfAbsent(sid) { Mutex() }
        val runId = runIds.incrementAndGet()
        val run = LaneRun(id = runId, command = command, startedAtMs = System.currentTimeMillis())
        updateLane(owner, id) { lane -> lane.copy(runs = (lane.runs + run).takeLast(MAX_HISTORY)) }

        val work = suspend {
            mutex.withLock {
                val res = ExecutionCoordinator.execute(sid, command, timeout = timeoutMs)
                val done = run.copy(
                    finishedAtMs = System.currentTimeMillis(),
                    exitCode = res.exitCode,
                    outputTail = res.output.takeLast(4000),
                    running = false,
                )
                updateLane(owner, id) { lane ->
                    lane.copy(runs = lane.runs.map { if (it.id == runId) done else it })
                }
                done
            }
        }
        return if (wait) work() else {
            scope.launch {
                val deferred = CompletableDeferred<LaneRun>()
                pending[sid + ":" + runId] = deferred
                deferred.complete(work())
                pending.remove(sid + ":" + runId)
            }
            run
        }
    }

    /** Hiç beklemeden arka planda başlatır (tmux penceresi gibi). */
    fun runDetached(context: Context, owner: String, id: String, command: String): LaneRun {
        attach(context)
        val runId = runIds.incrementAndGet()
        val placeholder = LaneRun(id = runId, command = command, startedAtMs = System.currentTimeMillis())
        updateLane(owner, id) { lane -> lane.copy(runs = (lane.runs + placeholder).takeLast(MAX_HISTORY)) }
        scope.launch {
            val sid = laneSessionId(owner, id)
            val mutex = mutexes.computeIfAbsent(sid) { Mutex() }
            mutex.withLock {
                val res = ExecutionCoordinator.execute(sid, command, timeout = 600_000L)
                val done = placeholder.copy(
                    finishedAtMs = System.currentTimeMillis(),
                    exitCode = res.exitCode,
                    outputTail = res.output.takeLast(4000),
                    running = false,
                )
                updateLane(owner, id) { lane ->
                    lane.copy(runs = lane.runs.map { if (it.id == runId) done else it })
                }
            }
        }
        return placeholder
    }

    /** Çalışan son komutu durdurur (o lane'in shell'ini keser). */
    fun interrupt(owner: String, id: String) {
        runCatching { ExecutionCoordinator.stopCurrentCommand(laneSessionId(owner, id)) }
    }

    private fun updateLane(owner: String, id: String, block: (Lane) -> Lane) {
        synchronized(this) {
            _lanes.value = _lanes.value.map { if (it.ownerSessionId == owner && it.id == id) block(it) else it }
            persistLocked(_lanes.value)
        }
    }

    internal fun resetForTest() {
        _lanes.value = emptyList()
        appContext = null
        restored = false
        mutexes.clear()
        pending.clear()
    }
}
