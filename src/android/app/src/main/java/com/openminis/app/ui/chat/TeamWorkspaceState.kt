package com.openminis.app.ui.chat

/**
 * [T-team-workspace] Ekip Çalışma Alanı'nın saf durum mantığı — Android'den
 * bağımsız, birim testte doğrudan koşar.
 *
 * Ajan listesi sıralaması, durum rozeti, kuyruk/çalışan görev sayımı, ajan
 * filtresi ve model sıralaması burada; Compose paneli (TeamWorkspacePanel)
 * yalnız bu çıktıları çizer.
 */
data class TeamAgentRow(
    val id: String,
    val name: String,
    val model: String = "",
    /** working | idle | error | paused — TeamActivityTab rozetleriyle aynı sözlük. */
    val status: String = "idle",
    val lastError: String = "",
    val queuedTasks: Int = 0,
    val runningTasks: Int = 0,
    val lastActiveAtMs: Long = 0L,
)

enum class TeamBadge(val label: String, val priority: Int) {
    WORKING("Çalışıyor", 0),
    ERROR("Hata", 1),
    QUEUED("Kuyrukta", 2),
    PAUSED("Duraklatıldı", 3),
    IDLE("Boşta", 4);

    companion object {
        fun from(status: String): TeamBadge = when (status.lowercase()) {
            "working", "running", "busy" -> WORKING
            "error", "failed" -> ERROR
            "queued", "pending" -> QUEUED
            "paused", "suspended" -> PAUSED
            else -> IDLE
        }
    }
}

/** Bir ajan satırının rozeti: satır durumu > kuyruk > hata. */
fun TeamAgentRow.badge(): TeamBadge = when {
    status.equals("error", ignoreCase = true) || lastError.isNotBlank() -> TeamBadge.ERROR
    runningTasks > 0 || status.equals("working", ignoreCase = true) -> TeamBadge.WORKING
    queuedTasks > 0 -> TeamBadge.QUEUED
    else -> TeamBadge.from(status)
}

/** Ajan seçimi: önce çalışanlar değil mi, son aktif, son ad. */
fun sortTeamAgents(rows: List<TeamAgentRow>): List<TeamAgentRow> =
    rows.sortedWith(
        compareBy<TeamAgentRow> { it.badge().priority }
            .thenByDescending { it.lastActiveAtMs }
            .thenBy { it.name.lowercase() },
    )

/** Aynı id'li satırı günceller, yoksa ekler — panel yenilemelerinde kullanılır. */
fun upsertTeamAgent(rows: List<TeamAgentRow>, row: TeamAgentRow): List<TeamAgentRow> =
    if (rows.any { it.id == row.id }) rows.map { if (it.id == row.id) row else it } else rows + row

/** Ekip özeti: çalışan/kuyruk/hata sayıları; başlıktaki sayaçlar bunu okur. */
data class TeamSummary(
    val total: Int = 0,
    val working: Int = 0,
    val queued: Int = 0,
    val errors: Int = 0,
    val idle: Int = 0,
)

fun summarizeTeam(rows: List<TeamAgentRow>): TeamSummary {
    var working = 0; var queued = 0; var errors = 0; var idle = 0
    rows.forEach { r ->
        when (r.badge()) {
            TeamBadge.WORKING -> working++
            TeamBadge.ERROR -> errors++
            TeamBadge.QUEUED -> queued++
            else -> idle++
        }
    }
    return TeamSummary(rows.size, working, queued, errors, idle)
}

/** Ajan arama + durum filtresi ("Ekip" sekmesindeki filtre satırı). */
fun filterTeamAgents(
    rows: List<TeamAgentRow>,
    query: String = "",
    badge: TeamBadge? = null,
): List<TeamAgentRow> {
    val q = query.trim().lowercase()
    return rows.filter { r ->
        (badge == null || r.badge() == badge) &&
            (q.isEmpty() || r.name.lowercase().contains(q) || r.model.lowercase().contains(q) || r.id.contains(q))
    }
}

/**
 * Görev dağıtımı: en az yüklü (çalışan + kuyruk) ve uygun durumdaki ajana
 * iş ver. Uygun aday yoksa null — panel "uygun ajan yok" der.
 */
fun pickAgentForTask(rows: List<TeamAgentRow>, allowPaused: Boolean = false): TeamAgentRow? =
    rows.filter { r -> allowPaused || r.badge() != TeamBadge.PAUSED }
        .filterNot { r -> r.badge() == TeamBadge.ERROR }
        .minWithOrNull(
            compareBy<TeamAgentRow> { it.runningTasks + it.queuedTasks }
                .thenBy { it.badge().priority }
                .thenBy { it.name.lowercase() },
        )

/** Model adı en çok kullanılanlar önce (ajan atama kısayolu için). */
fun modelRanking(rows: List<TeamAgentRow>): List<Pair<String, Int>> =
    rows.groupingBy { it.model.trim() }
        .eachCount()
        .entries
        .filter { it.key.isNotEmpty() }
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key to it.value }
