package com.openminis.app.ciseat

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.data.repository.requestCredential
import com.openminis.app.gitprep.GitPrepGate
import com.openminis.app.gitprep.GitPrepStore
import com.openminis.app.logging.AppLogger
import com.openminis.app.provider.ProviderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * [T-git-task-desk] Git paneli modeline görev devri + takip döngüsü.
 *
 * - Sohbet ajanı `git_task` aracıyla görev bırakır (başlık, brief, dosyalar, dal).
 * - [worker] kuyruğu kendi coroutine'inde işler: görevi git panelinin
 *   modeline (`BuildSeatStore.config.modelEntryUuid`) verir, sonucu yazar.
 * - Model hatası ya da CI kırmızısı görürse logla birlikte tekrar dener
 *   (maxAttempts). Böylece "hazırla → gönder → hata gör → düzelt → devam"
 *   döngüsü sohbetten bağımsız yürür.
 */
object GitTaskDesk {
    private const val TAG = "GitTaskDesk"
    private const val PREFS = "minis_git_task_desk"
    private const val KEY = "tasks_json"
    private const val MAX_TASKS = 20
    private const val CALL_TIMEOUT_MS = 120_000L
    private const val MAX_TOKENS = 900

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _tasks = MutableStateFlow<List<GitTask>>(emptyList())
    val tasks: StateFlow<List<GitTask>> = _tasks.asStateFlow()

    @Volatile private var appContext: Context? = null
    @Volatile private var loaded = false
    private var workerJob: Job? = null

    private fun appCtx(ctx: Context): Context = ctx.applicationContext

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun ensureLoaded(ctx: Context) {
        val app = ctx.applicationContext
        appContext = app
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            _tasks.value = GitTaskCodec.decode(prefs(app).getString(KEY, "") ?: "")
            loaded = true
        }
        // [T-ci-event-loop] Uygulama yeniden açıldı: yarıda kalmış (RUNNING) görev
        // varsa ajan kesilmiş demektir — otomatik yeniden kuyruğa al (döngü).
        runCatching { recoverStalled(app) }
    }

    /**
     * [T-ci-event-loop] İşçi yokken RUNNING görünen görevler kesilmiş ajanlardır:
     * deneme hakkı varsa QUEUED'a geri alınır, yoksa FAILED. Dönüş: kurtarılan id'ler.
     */
    fun recoverStalled(ctx: Context): List<String> {
        val now = System.currentTimeMillis()
        val stalled = _tasks.value.filter { it.status == GitTaskStatus.RUNNING }
        if (stalled.isEmpty()) return emptyList()
        val recovered = ArrayList<String>()
        val next = _tasks.value.map { t ->
            if (t.status != GitTaskStatus.RUNNING) t
            else {
                recovered += t.id
                if (t.attempt < t.maxAttempts) t.copy(status = GitTaskStatus.QUEUED, lastError = "kesildi: yeniden deneme", updatedAtMs = now)
                else t.copy(status = GitTaskStatus.FAILED, lastError = "kesildi: deneme sınırı", updatedAtMs = now)
            }
        }
        persist(next)
        if (recovered.isNotEmpty()) {
            AppLogger.info(TAG, "recoverStalled: ${recovered.size} görev yeniden kuyruğa alındı")
            // [T-ci-event-loop] Kesilme bir OLAYDIR: dal döngüsüne bildir, yeniden dene.
            stalled.map { it.branch }.filter { it.isNotBlank() }.distinct().forEach { br ->
                runCatching { CiLoopStore.onAgentInterrupted(appCtx(ctx), br, reason = "yeniden başlatma") }
            }
            kick(ctx)
        }
        return recovered
    }

    private fun persist(list: List<GitTask>) {
        val sorted = list.sortedByDescending { it.createdAtMs }.take(MAX_TASKS)
        _tasks.value = sorted
        appContext?.let { prefs(it).edit().putString(KEY, GitTaskCodec.encode(sorted)).apply() }
    }

    private fun update(id: String, block: (GitTask) -> GitTask): GitTask? {
        var out: GitTask? = null
        val next = _tasks.value.map { t ->
            if (t.id == id) block(t).also { out = it } else t
        }
        if (out != null) persist(next)
        return out
    }

    /** Yeni görev bırakır ve işçiyi uyandırır. */
    fun submit(
        ctx: Context,
        title: String,
        brief: String,
        files: List<String> = emptyList(),
        branch: String = "",
        maxAttempts: Int = 3,
    ): GitTask? {
        ensureLoaded(ctx)
        if (title.isBlank() || brief.isBlank()) return null
        // [T-git-prep-status] Derleme kapisi: dosyalar HAZIR degilse gorev kuyruga girmez.
        GitPrepStore.ensureLoaded(ctx)
        val verdict = GitPrepGate.check(files, GitPrepStore.items.value)
        if (!verdict.canStart) {
            AppLogger.info(TAG, "submit rejected: ${verdict.reason}")
            return null
        }
        val task = GitTask(
            id = "t" + System.currentTimeMillis().toString(36),
            title = title.trim().take(80),
            brief = brief.trim().take(4000),
            files = files.map { it.trim() }.filter { it.isNotEmpty() }.take(20),
            branch = branch.trim(),
            maxAttempts = maxAttempts.coerceIn(1, 5),
        )
        persist(listOf(task) + _tasks.value)
        kick(ctx)
        return task
    }

    fun cancel(ctx: Context, id: String): Boolean {
        ensureLoaded(ctx)
        val t = update(id) { it.copy(status = GitTaskStatus.CANCELLED, updatedAtMs = System.currentTimeMillis()) }
        return t != null
    }

    fun retry(ctx: Context, id: String): Boolean {
        ensureLoaded(ctx)
        val t = update(id) { it.copy(status = GitTaskStatus.QUEUED, attempt = 0, lastError = null, updatedAtMs = System.currentTimeMillis()) }
        if (t != null) kick(ctx)
        return t != null
    }

    /** BuildSeat bir CI kırmızısı bildirdi: açık görevi düzeltme turuna al. */
    fun feedCiFailure(ctx: Context, logTail: String) {
        ensureLoaded(ctx)
        val target = _tasks.value.firstOrNull { it.status == GitTaskStatus.RUNNING || it.status == GitTaskStatus.DONE || it.status == GitTaskStatus.NEEDS_FIX }
            ?: return
        feedTarget(ctx, target, logTail)
    }

    /**
     * [T-ci-event-loop] Dal bazlı kırmızı besleme: yalnız o dala ait açık görev
     * düzeltme turuna alınır. Birden çok dalda iş varken diğerleri karışmaz.
     */
    fun feedCiFailure(ctx: Context, branch: String, runId: Long, logTail: String) {
        ensureLoaded(ctx)
        val target = _tasks.value.firstOrNull {
            it.branch.equals(branch, ignoreCase = true) &&
                (it.status == GitTaskStatus.RUNNING || it.status == GitTaskStatus.DONE || it.status == GitTaskStatus.NEEDS_FIX)
        } ?: _tasks.value.firstOrNull {
            it.branch.isBlank() &&
                (it.status == GitTaskStatus.RUNNING || it.status == GitTaskStatus.DONE || it.status == GitTaskStatus.NEEDS_FIX)
        } ?: return
        feedTarget(ctx, target, "[$branch #$runId] $logTail")
    }

    private fun feedTarget(ctx: Context, target: GitTask, logTail: String) {
        val now = System.currentTimeMillis()
        val next = GitTaskFlow.needsFix(target, logTail, now) ?: return
        update(target.id) { next }
        kick(ctx)
    }

    /** [T-ci-event-loop] Kesilen ajanın dalındaki görevleri yeniden kuyruğa al. */
    fun rekickBranch(ctx: Context, branch: String): Int {
        ensureLoaded(ctx)
        val now = System.currentTimeMillis()
        var changed = 0
        val next = _tasks.value.map { t ->
            val mine = t.branch.equals(branch, ignoreCase = true) ||
                (t.branch.isBlank() && t.status == GitTaskStatus.RUNNING)
            if (mine && (t.status == GitTaskStatus.NEEDS_FIX || t.status == GitTaskStatus.RUNNING || t.status == GitTaskStatus.FAILED)) {
                if (t.attempt < t.maxAttempts) {
                    changed++
                    t.copy(status = GitTaskStatus.QUEUED, lastError = "kesildi: yeniden deneme", updatedAtMs = now)
                } else t
            } else t
        }
        if (changed > 0) {
            persist(next)
            kick(ctx)
        }
        return changed
    }

    /** İşçiyi başlat (zaten çalışıyorsa dokunmaz). */
    fun kick(ctx: Context) {
        ensureLoaded(ctx)
        val app = ctx.applicationContext
        appContext = app
        if (workerJob?.isActive == true) return
        workerJob = scope.launch {
            while (isActive) {
                val queued = _tasks.value.filter { it.status == GitTaskStatus.QUEUED || it.status == GitTaskStatus.NEEDS_FIX }
                    .minByOrNull { it.updatedAtMs } ?: break
                runTask(app, queued)
                delay(200)
            }
        }
    }

    private suspend fun runTask(ctx: Context, task: GitTask) {
        update(task.id) { GitTaskFlow.start(it, System.currentTimeMillis()) }
        val app = ctx.applicationContext as? MinisApp
        val repo = app?.providerRepositoryOrNull
        if (repo == null) {
            update(task.id) { GitTaskFlow.onFailure(it, "Sağlayıcı deposu hazır değil", System.currentTimeMillis()) }
            return
        }
        val outcome = runCatching { askSeatModel(ctx, repo, buildPrompt(task)) }.getOrElse { t ->
            Result.failure<String>(t)
        }
        val now = System.currentTimeMillis()
        outcome.fold(
            onSuccess = { text ->
                if (text.startsWith("ERROR:")) {
                    update(task.id) { GitTaskFlow.onFailure(it, text.removePrefix("ERROR:").trim(), now) }
                } else {
                    update(task.id) { GitTaskFlow.onSuccess(it, text, now) }
                }
            },
            onFailure = { t ->
                AppLogger.warning(TAG, "task ${task.id} failed: ${t.message}")
                update(task.id) { GitTaskFlow.onFailure(it, t.message ?: "bilinmeyen hata", now) }
            },
        )
        // [T-ci-event-loop] Ajan turu bitti: dal döngüsüne OLAY olarak bildir.
        val after = _tasks.value.firstOrNull { it.id == task.id }
        if (task.branch.isNotBlank() && after != null) {
            runCatching {
                if (after.status == GitTaskStatus.DONE) {
                    CiLoopStore.onAgentDone(appCtx(ctx), task.branch)
                }
            }
        }
        // Başarısız görev hak varsa QUEUED'a döndü → döngü tekrar alır; sabit bekleme.
        if (after?.status == GitTaskStatus.QUEUED) delay(1_500)
    }

    internal fun buildPrompt(t: GitTask): String {
        val filesBlock = if (t.files.isEmpty()) "-" else t.files.joinToString("\n") { "• $it" }
        val fixBlock = t.lastError?.takeIf { it.isNotBlank() }?.let {
            "\nÖnceki denemenin hatası:\n${it.takeLast(1500)}\n"
        }.orEmpty()
        return buildString {
            append("GÖREV: ${t.title}\n")
            if (t.branch.isNotBlank()) append("DAL: ${t.branch}\n")
            append("HAZIRLANAN DOSYALAR:\n$filesBlock\n")
            append("AÇIKLAMA:\n${t.brief.take(3000)}\n")
            append(fixBlock)
            append("\nDeneme ${t.attempt}/${t.maxAttempts}. ")
            append("Yapılacakları adım adım ve uygulanabilir yaz. Hata varsa önce kök nedenini, sonra düzeltmeyi belirt. Kısa yaz.")
        }
    }

    private suspend fun askSeatModel(context: Context, repo: ProviderRepository, prompt: String): Result<String> {
        val cfg = repo.config.value
        val enabled = cfg.instances.filter { it.isEnabled }.associateBy { it.id }
        val wanted = BuildSeatStore.config.value.modelEntryUuid
        val entry = wanted?.let { id -> cfg.modelEntries.firstOrNull { it.uuid == id } }
            ?: cfg.modelEntries.firstOrNull { e -> !e.isHidden && enabled.containsKey(e.providerInstanceId) }
            ?: return Result.failure(IllegalStateException("Git paneli için model seçili değil."))
        val instance = enabled[entry.providerInstanceId]
            ?: return Result.failure(IllegalStateException("Model sağlayıcısı etkin değil."))
        val key = repo.requestCredential(instance)?.first
            ?: return Result.failure(IllegalStateException("Sağlayıcı anahtarı yok."))
        val provider = ProviderFactory.create(instance, key, entry.baseModel, context)
        val resp = withTimeout(CALL_TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                provider.sendMessage(
                    messages = listOf(LLMMessage(role = LLMMessage.Role.USER, content = prompt)),
                    systemPrompt = "Sen git panelinin görev modelisin. Sana verilen görevi yalnızca verilen bilgiye dayanarak yanıtla; uydurma.",
                    maxTokens = MAX_TOKENS,
                    temperature = entry.overrides.temperature ?: 0.2,
                    thinkingLevel = ThinkingLevel.OFF,
                )
            }
        }
        val text = resp.text.trim()
        return if (text.isBlank()) Result.failure(IllegalStateException("Model boş yanıt döndü.")) else Result.success(text)
    }

    internal fun resetForTest() {
        workerJob?.cancel()
        workerJob = null
        loaded = false
        _tasks.value = emptyList()
    }
}
