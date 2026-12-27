package com.openminis.app.fleet

import android.content.Context
import com.openminis.app.logging.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * [T-fleet-auto-driver] Ekip Çalışma Alanı sürücüsü — sohbetten bağımsız.
 *
 * Sorun: kuyruğa görev ekleniyordu ama kimse `FleetRunner.drainReady` /
 * `dispatchNext` çağırmadığı için görevler QUEUED'da bekliyordu; kullanıcı
 * elle "Run" / "Tick" basmak zorundaydı. Bu nesne kendi coroutine'inde
 * kuyruğu izler ve sırası gelen görevleri arka planda (headless oturumda)
 * başlatır; sohbetin turu kilitlenmez.
 *
 * - [kick]: kuyrukta iş varken hemen tetikler (enqueue sonrası çağrılır).
 * - [start]: süreç açılışında bir kez; 15 sn'de bir bekçi turu (tickOnce) +
 *   drainReady yapar, böylece yeniden denenmesi gereken görevler de kendiliğinden koşar.
 */
object FleetAutoDriver {
    private const val TAG = "FleetAutoDriver"
    private const val POLL_MS = 15_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null
    private var kickJob: Job? = null

    @Synchronized
    fun start(context: Context) {
        if (loopJob?.isActive == true) return
        val app = context.applicationContext
        loopJob = scope.launch {
            while (isActive) {
                runCatching {
                    FleetRunner.tickOnce(app)
                    val ran = FleetRunner.drainReady(app, waitForCompletion = false)
                    if (ran > 0) AppLogger.info(TAG, "auto-started $ran fleet task(s)")
                }.onFailure { AppLogger.warning(TAG, "auto loop: ${it.message}") }
                delay(POLL_MS)
            }
        }
    }

    /** Enqueue sonrası: beklemeden bir kez süremeyi dene. */
    @Synchronized
    fun kick(context: Context) {
        val app = context.applicationContext
        if (kickJob?.isActive == true) return
        kickJob = scope.launch {
            runCatching { FleetRunner.drainReady(app, waitForCompletion = false) }
                .onFailure { AppLogger.warning(TAG, "kick: ${it.message}") }
        }
    }

    internal fun stopForTest() {
        loopJob?.cancel(); loopJob = null
        kickJob?.cancel(); kickJob = null
    }
}
