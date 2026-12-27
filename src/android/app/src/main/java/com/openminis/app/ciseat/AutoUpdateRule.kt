package com.openminis.app.ciseat

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.openminis.app.MinisApp
import com.openminis.app.ProjectRepo
import com.openminis.app.R
import com.openminis.app.data.UpdateChecker
import com.openminis.app.data.UpdateDownloadManager
import com.openminis.app.logging.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * [T-auto-update-rule] KURAL TABANLI otomatik güncelleme — zamana değil olaya bağlı.
 *
 * Kural: "GitHub'da `main` için Android APK derlemesi BAŞARIYLA bittiyse ve
 * uygulama bu derlemeden eskiyse → güncellemeyi indir, kurulumu başlat."
 *
 * - BuildSeat bir koşunun bittiğini görürse [onBuildFinished] çağrılır.
 * - İzleyici yoksa (git paneli kapalı) [start] ile başlatılan hafif döngü
 *   `actions/runs?branch=main` sorgusunu 60 sn'de bir yoklar; yeni bir başarılı
 *   koşu görürse aynı kuralı işletir. Bu bir zamanlayıcı değil, olayın
 *   kendisini (derleme bitti) algılayan bir bekçidir.
 * - İndirme bitince: "bilinmeyen kaynaklardan yükleme" izni varsa sistem
 *   yükleyicisi açılır ([UpdateChecker.installStagedApk]); yoksa bildirim
 *   düşer — kullanıcı Hakkında ekranından tek dokunuşla tamamlar.
 */
object AutoUpdateRule {

    private const val TAG = "AutoUpdateRule"
    private const val PREFS = "minis_auto_update_rule"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST_RUN = "lastTriggeredRunId"
    private const val POLL_MS = 60_000L
    private const val CHANNEL_ID = "minis_auto_update"
    private const val BRANCH = "main"

    enum class Phase { IDLE, WATCHING, CHECKING, DOWNLOADING, READY, ERROR }

    data class State(
        val phase: Phase = Phase.IDLE,
        val message: String = "",
        val runId: Long = 0L,
        val versionName: String = "",
        val progress: Float = -1f,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null
    @Volatile private var working = false

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, true)
    fun setEnabled(ctx: Context, on: Boolean) =
        prefs(ctx).edit().putBoolean(KEY_ENABLED, on).apply()

    private fun lastRunId(ctx: Context): Long = prefs(ctx).getLong(KEY_LAST_RUN, 0L)
    private fun setLastRunId(ctx: Context, id: Long) =
        prefs(ctx).edit().putLong(KEY_LAST_RUN, id).apply()

    private fun token(ctx: Context): String? {
        val app = ctx.applicationContext as? MinisApp ?: return null
        return runCatching { app.envVarRepository.getActiveValue("GITHUB_TOKEN") }.getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    /** Uygulama açılışında bir kez: kural döngüsünü başlatır (idempotent). */
    @Synchronized
    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            while (isActive) {
                runCatching { pollOnce(app) }.onFailure {
                    AppLogger.warning(TAG, "poll: ${it.message}")
                }
                delay(POLL_MS)
            }
        }
    }

    internal fun stopForTest() {
        loopJob?.cancel(); loopJob = null
    }

    /** BuildSeat bir koşuyu tamamladığında çağırır. */
    fun onBuildFinished(ctx: Context, runId: Long, ok: Boolean) {
        if (!ok) return
        val app = ctx.applicationContext
        scope.launch {
            runCatching { reactIfNew(app, runId) }.onFailure { AppLogger.warning(TAG, "onBuildFinished: ${it.message}") }
        }
    }

    private suspend fun pollOnce(ctx: Context) {
        if (!isEnabled(ctx)) return
        val tok = token(ctx) ?: return
        val runs = runCatching {
            CiActionsClient(tok).runs(ProjectRepo.OWNER, ProjectRepo.REPO, BRANCH, perPage = 5)
        }.getOrNull().orEmpty()
        val newestOk = runs.firstOrNull { it.status == "completed" && it.ok } ?: return
        reactIfNew(ctx, newestOk.id)
    }

    private suspend fun reactIfNew(ctx: Context, runId: Long) {
        if (!isEnabled(ctx) || working) return
        if (lastRunId(ctx) == runId) return
        working = true
        try {
            _state.value = State(phase = Phase.CHECKING, runId = runId, message = "Derleme tamamlandı — güncelleme denetleniyor…")
            when (val res = UpdateChecker.check(ctx, includeRolling = true)) {
                is UpdateChecker.CheckResult.UpdateAvailable -> {
                    setLastRunId(ctx, runId)
                    downloadAndInstall(ctx, res)
                }
                UpdateChecker.CheckResult.UpToDate -> {
                    setLastRunId(ctx, runId)
                    _state.value = State(phase = Phase.IDLE, runId = runId, message = "Güncel — yeni derleme aynı sürüm.")
                }
                else -> {
                    _state.value = State(phase = Phase.IDLE, runId = runId, message = "Denetim: ${res::class.simpleName}")
                }
            }
        } finally {
            working = false
        }
    }

    private suspend fun downloadAndInstall(ctx: Context, up: UpdateChecker.CheckResult.UpdateAvailable) {
        _state.value = State(
            phase = Phase.DOWNLOADING, runId = _state.value.runId,
            versionName = up.versionName, message = "Güncelleme indiriliyor: ${up.versionName}",
        )
        UpdateDownloadManager.start(
            context = ctx,
            apkUrl = up.apkUrl,
            versionName = up.versionName,
            expectedSizeBytes = up.apkSizeBytes,
            expectedSha256 = up.apkSha256,
            allowMetered = false,
        )
        val done = runCatching {
            withTimeout(15 * 60_000L) {
                UpdateDownloadManager.state.first { it.doneFile != null || it.error != null || it.needsMeteredConfirm }
            }
        }.getOrNull()
        when {
            done == null -> _state.value = State(phase = Phase.ERROR, message = "İndirme zaman aşımı")
            done.needsMeteredConfirm -> _state.value = State(
                phase = Phase.IDLE, versionName = up.versionName,
                message = "Kotalı ağda — wifi bekleniyor (Hakkında → Güncellemeleri Denetle)",
            )
            done.error != null -> _state.value = State(phase = Phase.ERROR, message = "İndirme hatası: ${done.error}")
            done.doneFile != null -> {
                _state.value = State(
                    phase = Phase.READY, versionName = up.versionName,
                    message = "Güncelleme hazır: ${up.versionName}",
                )
                if (UpdateChecker.canInstall(ctx)) {
                    UpdateChecker.installStagedApk(ctx)
                } else {
                    notifyReady(ctx, up.versionName)
                }
            }
        }
    }

    private fun notifyReady(ctx: Context, versionName: String) {
        runCatching {
            val nm = NotificationManagerCompat.from(ctx)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !nm.areNotificationsEnabled()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val mgr = ctx.getSystemService(NotificationManager::class.java)
                if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                    mgr.createNotificationChannel(
                        NotificationChannel(CHANNEL_ID, "Otomatik güncelleme", NotificationManager.IMPORTANCE_DEFAULT),
                    )
                }
            }
            val intent = Intent().setClassName(ctx.packageName, "com.openminis.app.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pi = PendingIntent.getActivity(ctx, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_status)
                .setContentTitle("Güncelleme hazır: $versionName")
                .setContentText("Kurulum için Hakkında → Güncellemeleri Denetle'ye dokun")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(19_001, n)
        }
    }
}
