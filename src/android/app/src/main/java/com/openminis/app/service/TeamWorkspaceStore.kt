package com.openminis.app.service

import android.content.Context
import com.openminis.app.tools.AgentPlanStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [T-ekip-01-depo] Ekip çalışma alanının **tek okuma deposu**.
 *
 * Önceden `team` aracı dört ayrı kaynağı tek tek çağırıyordu: canlı üyeler
 * ([SubAgentActivityTracker]), kâhya listesi ([TeamRosterStore]), görev panosu
 * (AgentPlanStore) ve handoff'lar ([TeamHandoffStore]). Bu dosya dördünü tek
 * anlık görüntüde toplar; `team status` ve `team stats` buradan okur, yazma
 * yolları değişmez.
 *
 * Geriye uyum: eski handoff kayıtları `files/teamwork/handoffs/<sid>.json`
 * altında da olabilir — [handoffs] iki yolu birleştirir (aynı id iki kez
 * sayılmaz).
 */
object TeamWorkspaceStore {
    /** Çıktı kısaltma tavanları — team aracının tüm eylemlerinde ortak. */
    const val TITLE_MAX = 60
    const val TASK_MAX = 50
    const val LAST_STEP_MAX = 50
    const val PREVIEW_MAX = 500

    data class Snapshot(
        val sessionId: String,
        val live: Int,
        val members: Int,
        val running: Int,
        val tasks: Int,
        val tasksDone: Int,
        val handoffs: Int,
        val handoffIds: List<String>,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("members", members).put("live", live).put("running", running)
            .put("tasks", tasks).put("tasksDone", tasksDone).put("handoffs", handoffs)
            .put("decision", if (live > 0) "active" else if (members == 0) "empty" else "idle")
    }

    /** Oturumun ekip anlık görüntüsü — canlı + kâhya + pano + handoff. */
    fun snapshot(ctx: Context, sessionId: String): Snapshot {
        val roster = runCatching {
            TeamRosterStore.ensureLoaded(sessionId)
            TeamRosterStore.entries(sessionId)
        }.getOrDefault(emptyList())
        val live = runCatching { SubAgentActivityTracker.membersFor(sessionId) }.getOrDefault(emptyList())
        val plans = runCatching { AgentPlanStore.list(sessionId, ctx) }.getOrDefault(emptyList())
        val hs = handoffs(ctx, sessionId)
        return Snapshot(
            sessionId = sessionId,
            live = live.size,
            members = roster.size,
            // SubAgentActivityTracker.Member canlı listedir (status alanı yok) → hepsi koşuyor sayılır.
            running = roster.count { it.status == "running" } + live.size,
            tasks = plans.size,
            tasksDone = plans.count { it.status == "done" },
            handoffs = hs.size,
            handoffIds = hs.map { it.id },
        )
    }

    /**
     * Handoff listesi: yeni yol `files/team-handoff/<sid>.json`, eski yol
     * `files/teamwork/handoffs/<sid>.json`. İki yoldan aynı id gelirse yeni yol
     * kazanır (sıra: yeni → eski).
     */
    fun handoffs(ctx: Context, sessionId: String): List<TeamHandoffStore.Handoff> {
        val fresh = runCatching { TeamHandoffStore.list(ctx, sessionId) }.getOrDefault(emptyList())
        val legacy = legacyHandoffs(ctx, sessionId)
        if (legacy.isEmpty()) return fresh
        val seen = fresh.mapTo(HashSet()) { it.id }
        return fresh + legacy.filter { it.id !in seen }
    }

    /** Eski `teamwork/handoffs/<sid>.json` kayıtları (yalnız okuma, geriye uyum). */
    private fun legacyHandoffs(ctx: Context, sessionId: String): List<TeamHandoffStore.Handoff> {
        val safeId = sessionId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        val dir = File(ctx.applicationContext.filesDir, "teamwork/handoffs")
        val f = File(dir, "$safeId.json")
        if (!f.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                TeamHandoffStore.Handoff(
                    id = o.optString("id"),
                    from = o.optString("from"),
                    to = o.optString("to").takeIf { it.isNotBlank() && it != "null" },
                    task = o.optString("task"),
                    summary = o.optString("summary"),
                    createdAt = o.optLong("createdAt", 0L),
                )
            }
        }.getOrDefault(emptyList())
    }

    /** `transcriptPreview` eski kayıtlarda boş olabilir → transcript'ten türet. */
    fun previewOf(entry: TeamRosterStore.Entry): String =
        entry.transcriptPreview.ifBlank {
            com.openminis.app.util.SecretMasking.mask(entry.transcript).take(PREVIEW_MAX)
        }

    fun clip(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max)
}
