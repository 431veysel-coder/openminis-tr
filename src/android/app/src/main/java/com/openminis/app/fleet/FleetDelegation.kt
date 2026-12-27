package com.openminis.app.fleet

import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-fleet-leader-delegation] Ekip lideri → üye görev planı (saf ayrıştırma).
 *
 * Sohbetteki model ekip liderine bir hedef verir; liderin yanıtı üye
 * görevlerine bölünmüş bir JSON planıdır:
 *
 * ```json
 * [{"agent":"Araştırmacı","prompt":"..."},{"agent":"Kodlayıcı","prompt":"..."}]
 * ```
 *
 * Bu dosya yalnız metni ayrıştırır ve üye eşleştirir (Android bağımlılığı yok,
 * JVM testinde doğrulanır). Kuyruğa ekleme [FleetDelegationService] tarafında.
 */
data class MemberAssignment(val agentId: String, val agentName: String, val prompt: String)

object FleetDelegation {

    /** Model yanıtından JSON dizisini çıkarır (kod bloğu, baştaki/sondaki metin toleranslı). */
    fun parsePlan(raw: String): List<Pair<String, String>> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()
        val start = text.indexOf('[')
        val end = text.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val arr = runCatching { JSONArray(text.substring(start, end + 1)) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val who = o.optString("agent").ifBlank { o.optString("agent_id") }.trim()
            val prompt = o.optString("prompt").ifBlank { o.optString("task") }.trim()
            if (who.isNotEmpty() && prompt.isNotEmpty()) out += who to prompt
        }
        return out
    }

    /** Üye adı ya da id'siyle eşleştirir (büyük/küçük harf duyarsız). */
    fun resolve(agents: List<FleetAgent>, who: String): FleetAgent? {
        val q = who.trim().lowercase()
        if (q.isEmpty()) return null
        return agents.firstOrNull { it.id.equals(q, true) || it.name.lowercase() == q }
            ?: agents.firstOrNull { it.name.lowercase().contains(q) || it.id.lowercase().startsWith(q) }
    }

    fun toAssignments(plan: List<Pair<String, String>>, agents: List<FleetAgent>): Pair<List<MemberAssignment>, List<String>> {
        val ok = mutableListOf<MemberAssignment>()
        val unknown = mutableListOf<String>()
        for ((who, prompt) in plan) {
            val a = resolve(agents, who)
            if (a == null) unknown += who else ok += MemberAssignment(a.id, a.name, prompt)
        }
        return ok to unknown
    }

    /** Lider modeline verilecek bölme istemi. */
    fun leaderPrompt(goal: String, agents: List<FleetAgent>): String = buildString {
        append("Sen ekip liderisin. Hedefi üyeler arasında böl ve YALNIZCA JSON dizisi döndür.\n")
        append("Biçim: [{\"agent\":\"<üye adı>\",\"prompt\":\"<o üyeye net görev>\"}]\n")
        append("Üyeler: ").append(agents.joinToString(", ") { it.name + (it.role?.let { r -> " ($r)" } ?: "") }).append("\n")
        append("Hedef: ").append(goal.take(2000)).append("\n")
        append("En fazla 5 görev; açıklama ekleme, sadece JSON.")
    }
}
