package com.openminis.app.miniapp.platform

import android.content.Context
import org.json.JSONObject

/**
 * [T-miniapp-platform] Uygulamaya göre ölçeklenen kaynak kotası.
 *
 * MiniApp "mini" olmak zorunda değil: manifest `quota` alanıyla kendi
 * ihtiyacını bildirir; kullanıcı manifesti onaylarken bu değerleri de görür.
 * Varsayılanlar küçüktür (klasik mini uygulama), üst sınırlar kötü niyetli
 * bir manifestin cihazı boğmasını engeller.
 *
 * Alanlar (KB):
 *  - `storageKB`  anahtar-değer deposu (değer başına ve toplam)  — varsayılan 256, en çok 16384 (16 MB)
 *  - `fileKB`     tek dosya okuma/yazma                           — varsayılan 512, en çok 16384 (16 MB)
 *  - `netKB`      tek ağ yanıtı                                   — varsayılan 2048, en çok 16384 (16 MB)
 *  - `totalKB`    uygulama klasörünün tümü (veri + varlık)       — varsayılan 8192 (8 MB), en çok 262144 (256 MB)
 *  - `keys`       anahtar sayısı                                  — varsayılan 500, en çok 5000
 */
data class MiniAppQuota(
    val storageKB: Int = DEFAULT_STORAGE_KB,
    val fileKB: Int = DEFAULT_FILE_KB,
    val netKB: Int = DEFAULT_NET_KB,
    val totalKB: Int = DEFAULT_TOTAL_KB,
    val keys: Int = DEFAULT_KEYS,
) {
    val storageBytes: Long get() = storageKB.toLong() * 1024L
    val fileBytes: Long get() = fileKB.toLong() * 1024L
    val netBytes: Long get() = netKB.toLong() * 1024L
    val totalBytes: Long get() = totalKB.toLong() * 1024L

    fun validate(): List<String> {
        val errs = ArrayList<String>()
        if (storageKB < DEFAULT_STORAGE_KB || storageKB > MAX_STORAGE_KB) errs += "quota.storageKB ${DEFAULT_STORAGE_KB}..$MAX_STORAGE_KB aralığında olmalı"
        if (fileKB < DEFAULT_FILE_KB || fileKB > MAX_FILE_KB) errs += "quota.fileKB ${DEFAULT_FILE_KB}..$MAX_FILE_KB aralığında olmalı"
        if (netKB < DEFAULT_NET_KB || netKB > MAX_NET_KB) errs += "quota.netKB ${DEFAULT_NET_KB}..$MAX_NET_KB aralığında olmalı"
        if (totalKB < DEFAULT_TOTAL_KB || totalKB > MAX_TOTAL_KB) errs += "quota.totalKB ${DEFAULT_TOTAL_KB}..$MAX_TOTAL_KB aralığında olmalı"
        if (keys < DEFAULT_KEYS || keys > MAX_KEYS) errs += "quota.keys ${DEFAULT_KEYS}..$MAX_KEYS aralığında olmalı"
        if (totalKB < fileKB) errs += "quota.totalKB >= quota.fileKB olmalı"
        return errs
    }

    fun isValid(): Boolean = validate().isEmpty()

    fun isDefault(): Boolean =
        storageKB == DEFAULT_STORAGE_KB && fileKB == DEFAULT_FILE_KB && netKB == DEFAULT_NET_KB &&
            totalKB == DEFAULT_TOTAL_KB && keys == DEFAULT_KEYS

    fun toJson(): JSONObject = JSONObject()
        .put("storageKB", storageKB).put("fileKB", fileKB).put("netKB", netKB)
        .put("totalKB", totalKB).put("keys", keys)

    fun describe(): String =
        "depo ${storageKB}KB · dosya ${fileKB}KB · ağ ${netKB}KB · toplam ${totalKB}KB · ${keys} anahtar"

    companion object {
        const val DEFAULT_STORAGE_KB = 256
        const val DEFAULT_FILE_KB = 512
        const val DEFAULT_NET_KB = 2048
        const val DEFAULT_TOTAL_KB = 8192
        const val DEFAULT_KEYS = 500
        const val MAX_STORAGE_KB = 16384
        const val MAX_FILE_KB = 16384
        const val MAX_NET_KB = 16384
        const val MAX_TOTAL_KB = 262144
        const val MAX_KEYS = 5000
        val FIELDS = listOf("storageKB", "fileKB", "netKB", "totalKB", "keys")

        fun parse(o: JSONObject?): Pair<MiniAppQuota, List<String>> {
            if (o == null) return MiniAppQuota() to emptyList()
            val errs = ArrayList<String>()
            o.keys().forEach { k -> if (k !in FIELDS) errs += "quota: bilinmeyen alan: $k" }
            val q = MiniAppQuota(
                storageKB = o.optInt("storageKB", DEFAULT_STORAGE_KB),
                fileKB = o.optInt("fileKB", DEFAULT_FILE_KB),
                netKB = o.optInt("netKB", DEFAULT_NET_KB),
                totalKB = o.optInt("totalKB", DEFAULT_TOTAL_KB),
                keys = o.optInt("keys", DEFAULT_KEYS),
            )
            errs += q.validate()
            return q to errs
        }

        /** Kurulu uygulamanın kotası (manifest yoksa varsayılan). */
        fun of(context: Context, appId: String): MiniAppQuota =
            MiniAppPlatformStore.manifest(context, appId)?.quota ?: MiniAppQuota()
    }
}
