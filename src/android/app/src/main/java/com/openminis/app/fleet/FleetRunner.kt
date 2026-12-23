package com.openminis.app.fleet

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.openminis.app.MinisApp
import com.openminis.app.debug.HeadlessChatRunner
import com.openminis.app.logging.AppLogger
import com.openminis.app.scheduled.ScheduledAgentRunner
import com.openminis.app.scheduled.ScheduledTaskManager

/**
 * [T-agent-fleet] Ekip Çalışma Alanı koşucusu — görevi sohbetten bağımsız,
 * kendi başına bir "Fleet" oturumunda yürütür.
 *
 * Akış:
 *  1. [AgentFleetStore.claimNext] → görev RUNNING, attempts++
 *  2. [ScheduledAgentRunner.runUnattended] → yeni (ya da yeniden kullanılan)
 *     headless oturum + ajanın model ataması ([FleetAgent.modelEntryId])
 *  3. Sonuç: başarı → [AgentFleetStore.complete], hata/timeout →
 *     [AgentFleetStore.fail] (bekçi kararı: yeniden dene / vazgeç)
 *
 * Sohbetle bağ yalnızca `originSessionId` bilgisidir; oturum kapatılsa da
 * görev [AgentFleetStore] içinde kalır ve [tickOnce]/[dispatchNext] ile
 * kaldığı yerden devam eder.
 */
object FleetRunner {

    private const val TAG = "FleetRunner"
    const val SOURCE_FLEET = "fleet"
    const val RUN_TIMEOUT_MS = 10 * 60 * 1000L

    fun store(context: Context): AgentFleetStore =
        AgentFleetStore(AgentFleetStore.defaultDir(context.applicationContext.filesDir))

    /**
     * [agentId] için sıradaki hazır görevi alıp çalıştırır.
     * @param waitForCompletion true → çağıran coroutine ajan döngüsü bitene
     *   kadar bekler; false → arka planda başlatıp hemen döner.
     * @return alınan (ve çalıştırılan) görev, hazır görev yoksa null.
     */
    suspend fun dispatchNext(
        context: Context,
        agentId: String,
        waitForCompletion: Boolean = false,
        timeoutMs: Long = RUN_TIMEOUT_MS,
    ): FleetTask? {
        val app = context.applicationContext as? MinisApp ?: return null
        val store = store(app)
        val agent = store.load().agents.firstOrNull { it.id == agentId } ?: return null
        val task = store.claimNext(agentId) ?: return null

        AppLogger.info(TAG, "dispatching task ${task.id} → agent ${agent.name} (attempt ${task.attempts})")

        runCatching {
            ScheduledAgentRunner.runUnattended(
                context = app,
                logTag = TAG,
                abortSuffix = "skipping fleet task ${task.id}",
                subject = "fleet task ${task.id}",
                sessionTitle = "Ekip · ${agent.name}",
                source = SOURCE_FLEET,
                prompt = task.prompt,
                timeoutMs = timeoutMs,
                // Görev, verildiği sohbetten bağımsız kendi oturumunda koşar.
                reuseSession = { null },
                allowFreshRow = true,
                dispatchOverride = { a, sid ->
                    agent.modelEntryId?.takeIf { it.isNotBlank() }?.let { entry ->
                        runCatching { HeadlessChatRunner.applyModelOverride(a, sid, entry, null) }
                            .onFailure { AppLogger.warning(TAG, "model override failed: ${it.message}") }
                    }
                    HeadlessChatRunner.prompt(
                        context = a,
                        sessionId = sid,
                        text = task.prompt,
                        attachments = emptyList(),
                        thinkingLevel = null,
                        wait = true,
                        timeoutMs = timeoutMs,
                    )
                },
                waitForCompletion = waitForCompletion,
                onReady = { _ -> },
                onCompleted = { a, sid, res ->
                    onTaskFinished(a, task, agent, sid, res, store)
                },
            )
        }.onFailure { t ->
            AppLogger.error(TAG, "dispatch crashed for ${task.id}: ${t.message}")
            store.fail(task.id, t.message ?: "dispatch crashed", System.currentTimeMillis())
        }
        return task
    }

    private fun onTaskFinished(
        app: MinisApp,
        task: FleetTask,
        agent: FleetAgent,
        sessionId: String,
        res: HeadlessChatRunner.PromptResult,
        store: AgentFleetStore,
    ) {
        val err: String? = when {
            res.timedOut || res.status == "Timeout" -> "timeout"
            res.status == "Error" -> res.responseText ?: "error"
            res.status == "Completed" -> null
            else -> if (res.responseText.isNullOrBlank()) "durum: ${res.status}" else null
        }
        val now = System.currentTimeMillis()
        if (err == null) {
            store.complete(task.id, res.responseText?.take(400), now)
            FleetNotifier.notify(
                context = app,
                title = "Ekip · ${agent.name}",
                text = "Görev tamamlandı: ${res.responseText.orEmpty().replace("\n", " ").take(180)}",
                sessionId = sessionId,
            )
        } else {
            val decision = store.fail(task.id, err, now)
            val text = if (decision?.verdict == FleetGuardian.Verdict.RETRY) {
                "Görev yeniden denenecek (hatta: $err)"
            } else {
                "Görev başarısız: $err"
            }
            FleetNotifier.notify(
                context = app,
                title = "Ekip · ${agent.name}",
                text = text,
                sessionId = sessionId,
            )
        }
    }

    /**
     * Bekçi turu: süresi dolan çalışmaları keser (bekçi kararıyla yeniden
     * dener), olayları bildirim olarak iletir. Periyodik çağrılabilir.
     */
    fun tickOnce(context: Context, nowMs: Long = System.currentTimeMillis()): List<FleetEvent> {
        val store = store(context)
        val events = store.tick(nowMs)
        for (ev in events) {
            FleetNotifier.notify(
                context = context,
                title = "Ekip",
                text = ev.message,
                sessionId = null,
            )
        }
        return events
    }

    /**
     * [T-fleet-crash-recovery] Süreç açılışı: önceki süreçte RUNNING kalıp
     * yarım kalan görevleri yeniden kuyruğa al, sonra bekçi turunu çalıştır.
     * @return yeniden kuyruğa alınan görev sayısı.
     */
    fun recoverOnStartup(context: Context, nowMs: Long = System.currentTimeMillis()): Int {
        val store = store(context)
        val recovered = store.recoverInterrupted(nowMs)
        if (recovered > 0) {
            AppLogger.info(TAG, "recovered $recovered interrupted fleet task(s) back to queued")
        }
        runCatching { store.tick(nowMs) }
            .onFailure { AppLogger.warning(TAG, "startup guardian tick failed: ${it.message}") }
        return recovered
    }

    /** Hazır (zamanı gelmiş) görevleri olan ajanlara sırayla bakar; kaç görev koştu döner. */
    suspend fun drainReady(context: Context, waitForCompletion: Boolean = false): Int {
        val store = store(context)
        val now = System.currentTimeMillis()
        val state = store.load()
        val readyAgents = state.agents
            .filter { it.status != AgentStatus.PAUSED }
            .filter { a ->
                state.tasks.any { t ->
                    t.agentId == a.id && t.status == TaskStatus.QUEUED &&
                        (t.nextRetryAtMs == null || t.nextRetryAtMs <= now)
                }
            }
            .map { it.id }
        var ran = 0
        for (agentId in readyAgents) {
            if (dispatchNext(context, agentId, waitForCompletion) != null) ran++
        }
        return ran
    }
}

/** [T-agent-fleet] Ekip olayları için basit bildirim köprüsü. */
object FleetNotifier {

    fun notify(context: Context, title: String, text: String, sessionId: String?) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val openIntent = sessionId?.takeIf { it.isNotBlank() }?.let { sid ->
                Intent(Intent.ACTION_VIEW, Uri.parse("minis://session/$sid")).apply {
                    setPackage(context.packageName)
                }
            }
            val pi = openIntent?.let {
                PendingIntent.getActivity(
                    context,
                    (sessionId ?: title).hashCode(),
                    it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
            val builder = NotificationCompat.Builder(context, ScheduledTaskManager.CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_agenda)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            if (pi != null) builder.setContentIntent(pi)
            nm.notify(text.hashCode(), builder.build())
        }.onFailure { AppLogger.warning("FleetNotifier", "notify failed: ${it.message}") }
    }
}
