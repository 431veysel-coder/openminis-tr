package com.openminis.app.fleet

import kotlinx.serialization.Serializable

/**
 * [T-agent-fleet] Ekip Çalışma Alanı — sohbetten bağımsız ajan filosu veri modeli.
 *
 * Tasarım ilkeleri:
 *  - Bir görev, onu başlatan sohbetten ayrı yaşar: sohbet kapansa/çökse bile
 *    görev, durumu (attempts, checkpoint, nextRetryAtMs) diskte kalır.
 *  - Her ajanın kendi model ataması [FleetAgent.modelEntryId] ile sohbet
 *    penceresinden değiştirilebilir.
 *  - Bekçi kuralları [GuardianConfig] alanında taşınır; durum makinesi
 *    [FleetGuardian] saftır (JVM'de test edilir).
 */

@Serializable
enum class AgentStatus {
    IDLE,
    QUEUED,
    RUNNING,
    WAITING_INPUT,
    PAUSED,
    ERROR,
    COMPLETED,
}

@Serializable
enum class TaskStatus {
    QUEUED,
    RUNNING,
    WAITING_INPUT,
    DONE,
    FAILED,
    CANCELLED,
}

@Serializable
data class RetryPolicy(
    val maxRetries: Int = 3,
    val backoffMs: Long = 5_000L,
    val maxBackoffMs: Long = 120_000L,
)

@Serializable
data class GuardianConfig(
    val retry: RetryPolicy = RetryPolicy(),
    /** Hata sonrası görevi kaldığı yerden sürdürme otomasyonu açık mı. */
    val autoResume: Boolean = true,
    /** Hata anında durum/checkpoint'i diske yaz (true olmalı; kapatma yok). */
    val persistOnError: Boolean = true,
    /** Görev bitince kullanıcıya uyarı üret. */
    val notifyOnComplete: Boolean = true,
    /** Hata/başarısızlıkta kullanıcıya uyarı üret. */
    val notifyOnError: Boolean = true,
    /** Bir görevin çalışabileceği en uzun süre; aşılırsa bekçi stales'i keser. */
    val maxRuntimeMinutes: Int = 60,
)

@Serializable
data class FleetAgent(
    val id: String,
    val name: String,
    /** Sohbet penceresinden atanan model girdisi (null = varsayılan havuz). */
    val modelEntryId: String? = null,
    val role: String? = null,
    val status: AgentStatus = AgentStatus.IDLE,
    val currentTaskId: String? = null,
    val guardian: GuardianConfig = GuardianConfig(),
    val lastError: String? = null,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

@Serializable
data class FleetTask(
    val id: String,
    val agentId: String,
    val prompt: String,
    /** Görevi veren sohbet oturumu (bilgi amaçlı; görevin sahibi değil). */
    val originSessionId: String? = null,
    val status: TaskStatus = TaskStatus.QUEUED,
    val attempts: Int = 0,
    val createdAtMs: Long = 0L,
    val startedAtMs: Long? = null,
    val finishedAtMs: Long? = null,
    val nextRetryAtMs: Long? = null,
    val lastError: String? = null,
    val resultSummary: String? = null,
    /** Kaldığı yerden devam için guest içi checkpoint yolu. */
    val checkpointPath: String? = null,
)

@Serializable
data class FleetState(
    val version: Int = 1,
    val agents: List<FleetAgent> = emptyList(),
    val tasks: List<FleetTask> = emptyList(),
    val updatedAtMs: Long = 0L,
)

/** Kullanıcıya uyarı için üretilen olay (bildirim katmanı bunu tüketir). */
@Serializable
data class FleetEvent(
    val atMs: Long,
    val kind: String,
    val agentId: String,
    val taskId: String?,
    val message: String,
)
