package com.openminis.app.data.repository

/**
 * [T-role-model-assignment] Üye/ekip → model ataması ve sağlayıcı başına
 * eşzamanlılık sınırı için saf yardımcılar.
 *
 * Çakışma kuralı (kritik): aynı URL, aynı sağlayıcı, aynı model adı bile
 * FARKLI ANAHTAR demektir. Bu yüzden kimlik olarak model ADI değil
 * [MultiAgentSettings.ModelEntryId] (model kaydının uuid'si — kayıt sağlayıcı
 * örneğine bağlıdır) kullanılır. Aynı sağlayıcıya eklenmiş 3 NVIDIA anahtarı
 * = 3 ayrı ProviderInstance; her birinin model kayıtları ayrı uuid taşır,
 * aynı "llama-3-70b" adıyla çakışmazlar.
 */
object MultiAgentModelAssignment {

    /** Ekip/rol adı → model kaydı uuid. Anahtar küçük harfe duyarsız normalize edilir. */
    fun normalizeRole(raw: String?): String = raw?.trim()?.lowercase().orEmpty()

    /**
     * Bir rol için nihai model kaydı uuid'si:
     *  1. Açık istek (spawn_agent `model`) kazanır,
     *  2. rol/ekip ataması ([roleModels]: önce rol adı, sonra ekibi),
     *  3. yuvaya bırakılırsa null (çağıran slot havuzuna düşer).
     * Atama canlı değilse (silinmiş model kaydı) yok sayılır.
     */
    fun resolveRoleModelId(
        role: String?,
        teamName: String?,
        roleModels: Map<String, String>,
        liveIds: Set<String>,
        requested: String?,
    ): String? {
        requested?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val keys = listOfNotNull(
            normalizeRole(role).takeIf { it.isNotEmpty() },
            normalizeRole(teamName).takeIf { it.isNotEmpty() },
        )
        for (k in keys) {
            val id = roleModels[k]?.trim().orEmpty()
            if (id.isNotEmpty() && id in liveIds) return id
        }
        return null
    }

    /**
     * Sağlayıcı örneği başına eşzamanlı lane sınırı.
     * Atama yoksa ya da geçersizse (<=0) genel [fallback] kullanılır.
     */
    fun providerCap(caps: Map<String, Int>, providerInstanceId: String?, fallback: Int): Int {
        val raw = providerInstanceId?.let { caps[it] } ?: return fallback
        return if (raw <= 0) fallback else raw
    }

    /**
     * Sağlayıcı sınırı dolmuş mu? [inFlightByProvider] o anda çalışan lane
     * sayısıdır (sağlayıcı örneği kimliğine göre — model adına göre değil).
     */
    fun providerSaturated(
        inFlightByProvider: Map<String, Int>,
        providerInstanceId: String?,
        caps: Map<String, Int>,
        fallbackCap: Int,
    ): Boolean {
        if (providerInstanceId.isNullOrBlank()) return false
        val cap = providerCap(caps, providerInstanceId, fallbackCap)
        val used = inFlightByProvider[providerInstanceId] ?: 0
        return used >= cap
    }

    /**
     * Slot havuzundan sıradaki uygun yuvayı seç: sağlayıcısı doymuş olan
     * yuvaları atlar. Hiçbiri uygun değilse sıradaki yuvayı (doymuş olanı)
     * döndürür — kapasite beklemesi üst katmanın işi, lane'i tümden
     * reddetmek değil.
     */
    fun pickSlotSkippingSaturated(
        slots: List<String>,
        roundRobinIndex: Int,
        providerOf: (String) -> String?,
        inFlightByProvider: Map<String, Int>,
        caps: Map<String, Int>,
        fallbackCap: Int,
    ): String? {
        if (slots.isEmpty()) return null
        val n = slots.size
        val start = Math.floorMod(roundRobinIndex, n)
        for (i in 0 until n) {
            val id = slots[(start + i) % n]
            if (id.isBlank()) return id
            if (!providerSaturated(inFlightByProvider, providerOf(id), caps, fallbackCap)) return id
        }
        return slots[start].takeIf { it.isNotBlank() }
    }

    /** Serileştirme: Map<String,String> → JSON nesnesi (kotlinx yok, org.json kullanılıyor). */
    fun toJson(map: Map<String, String>): String {
        val o = org.json.JSONObject()
        map.forEach { (k, v) -> if (k.isNotBlank()) o.put(k, v) }
        return o.toString()
    }

    fun fromJson(raw: String?): Map<String, String> = try {
        if (raw.isNullOrBlank()) emptyMap()
        else {
            val o = org.json.JSONObject(raw)
            o.keys().asSequence().associateWith { k -> o.optString(k, "") }
                .filterValues { it.isNotBlank() }
        }
    } catch (_: Exception) {
        emptyMap()
    }

    fun intMapToJson(map: Map<String, Int>): String {
        val o = org.json.JSONObject()
        map.forEach { (k, v) -> if (k.isNotBlank()) o.put(k, v) }
        return o.toString()
    }

    fun intMapFromJson(raw: String?): Map<String, Int> = try {
        if (raw.isNullOrBlank()) emptyMap()
        else {
            val o = org.json.JSONObject(raw)
            o.keys().asSequence().associateWith { k -> o.optInt(k, 0) }.filterValues { it > 0 }
        }
    } catch (_: Exception) {
        emptyMap()
    }
}
