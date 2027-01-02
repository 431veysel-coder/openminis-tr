package com.openminis.app.miniapp.platform

import com.openminis.app.miniapp.MiniAppStorage

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [T-miniapp-platform] Kurulu MiniApp kayıt defteri.
 *
 * Her kayıt: manifest + yaşam döngüsü bayrakları (enabled/suspended) +
 * kaynak + paket özeti. Uygulama dosyaları [MiniAppStorage] klasöründe
 * (`files/miniapps/web/<id>/`), veri aynı klasörün `data/` altındadır; silme
 * verisini de siler, güncelleme verisini korur.
 */
object MiniAppPlatformStore {

    data class Record(
        val manifest: MiniAppManifest,
        val enabled: Boolean = true,
        val suspended: Boolean = false,
        val installedAtMs: Long = 0L,
        val updatedAtMs: Long = 0L,
        val source: String = "agent",
        val packageHash: String = "",
        /** Uygulanmayı bekleyen migration versionCode'ları. */
        val migratedTo: Int = 0,
        /** Favori işaretleme zamanı; 0 = favori değil. */
        val favoriteAtMs: Long = 0L,
        /** En son açılma zamanı (sıralama "son kullanılan"). */
        val lastOpenedAtMs: Long = 0L,
        /**
         * [FIX-export-toggle] Dışa açım başına kullanıcı override'ı: exportId → açık mı.
         * Manifest varsayılanı (MiniAppExport.enabled) yoksa bu geçerlidir;
         * giriş yoksa manifest varsayılanı kullanılır.
         */
        val exportOverrides: Map<String, Boolean> = emptyMap(),
    )

    private const val REGISTRY_FILE = "miniapp_platform/apps.json"

    /** [FIX-export-toggle] Global ekosistem anahtarı (varsayılan açıık). */
    private const val PREFS = "miniapp_platform_prefs"
    private const val KEY_ECOSYSTEM_CALL = "ecosystem_call_enabled"

    private val _apps = MutableStateFlow<List<Record>>(emptyList())
    val apps: StateFlow<List<Record>> = _apps.asStateFlow()

    @Volatile private var loaded = false

    private fun registryFile(context: Context) =
        File(File(context.applicationContext.filesDir, "miniapp_platform").apply { mkdirs() }, "apps.json")

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        val f = registryFile(context)
        val list = ArrayList<Record>()
        if (f.isFile) {
            runCatching {
                val a = JSONArray(f.readText())
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    val m = runCatching { MiniAppManifest.parse(o.optJSONObject("manifest") ?: JSONObject()) }.getOrNull() ?: continue
                    list += Record(
                        manifest = m,
                        enabled = o.optBoolean("enabled", true),
                        suspended = o.optBoolean("suspended", false),
                        installedAtMs = o.optLong("installedAtMs"),
                        updatedAtMs = o.optLong("updatedAtMs"),
                        source = o.optString("source", "agent"),
                        packageHash = o.optString("packageHash", ""),
                        migratedTo = o.optInt("migratedTo", m.versionCode),
                        favoriteAtMs = o.optLong("favoriteAtMs", 0L),
                        lastOpenedAtMs = o.optLong("lastOpenedAtMs", 0L),
                        exportOverrides = exportOverridesFrom(o.optJSONObject("exportOverrides")),
                    )
                }
            }
        }
        _apps.value = list
        loaded = true
    }

    private fun persist(context: Context) {
        val a = JSONArray()
        _apps.value.forEach { r ->
            a.put(JSONObject()
                .put("manifest", r.manifest.toJson())
                .put("enabled", r.enabled).put("suspended", r.suspended)
                .put("installedAtMs", r.installedAtMs).put("updatedAtMs", r.updatedAtMs)
                .put("source", r.source).put("packageHash", r.packageHash)
                .put("favoriteAtMs", r.favoriteAtMs).put("lastOpenedAtMs", r.lastOpenedAtMs)
                .put("migratedTo", r.migratedTo)
                .put("exportOverrides", JSONObject().also { o ->
                    r.exportOverrides.forEach { (k, v) -> o.put(k, v) }
                }))
        }
        registryFile(context).writeText(a.toString())
    }

    /** [FIX-export-toggle] JSON nesnesi → export override haritası. */
    private fun exportOverridesFrom(o: JSONObject?): Map<String, Boolean> {
        if (o == null) return emptyMap()
        val out = HashMap<String, Boolean>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = o.optBoolean(k, true)
        }
        return out
    }

    /** [FIX-export-toggle] Dışa açımı kullanıcı düzeyinde açıp kapatır (manifest varsayılanını ezer). */
    @Synchronized
    fun setExportEnabled(context: Context, appId: String, exportId: String, enabled: Boolean) {
        ensureLoaded(context)
        _apps.value = _apps.value.map {
            if (it.manifest.id == appId) it.copy(exportOverrides = it.exportOverrides + (exportId to enabled)) else it
        }
        persist(context)
    }

    /** [FIX-export-toggle] Uygulamalar arası çağrı genel anahtarı. Kapalıysa apps.call E_ECOSYSTEM_OFF döner. */
    fun isEcosystemCallEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ECOSYSTEM_CALL, true)

    /** [FIX-export-toggle] Genel ekosistem çağrı anahtarını açıp kapatır. */
    fun setEcosystemCallEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ECOSYSTEM_CALL, enabled).apply()
    }

    fun all(context: Context): List<Record> { ensureLoaded(context); return _apps.value }

    fun get(context: Context, appId: String): Record? { ensureLoaded(context); return _apps.value.firstOrNull { it.manifest.id == appId } }

    fun manifest(context: Context, appId: String): MiniAppManifest? {
        get(context, appId)?.let { return it.manifest }
        // Kayıt defterinde yoksa diske (kurulu klasör) bak — eski/örnek uygulamalar.
        val f = File(MiniAppStorage.appDir(context, appId), "manifest.json")
        if (!f.isFile) return null
        return runCatching { MiniAppManifest.parse(f.readText()) }.getOrNull()
    }

    /** Yeni kurulum: dosyaları yazar, manifesti kaydeder, onaylı izinleri işler. */
    @Synchronized
    fun install(
        context: Context,
        manifest: MiniAppManifest,
        files: Map<String, String> = emptyMap(),
        source: String = "agent",
        packageHash: String = "",
        approvePermissions: Boolean = false,
    ): Record {
        ensureLoaded(context)
        val dir = MiniAppStorage.ensure(context, manifest.id)
        files.forEach { (rel, body) ->
            if (rel == "manifest.json") return@forEach
            // [T-miniapp-04-kalan] kod dosyaları `code/` altına (v2);
            // kökte kalmış eski kopya silinir ki okuma eskiyi görmesin.
            val target = if (MiniAppStorage.isCodeRel(rel)) MiniAppStorage.codeRel(rel) else rel
            MiniAppStorage.write(context, manifest.id, target, body)
            if (target != rel) runCatching { java.io.File(MiniAppStorage.appDir(context, manifest.id), rel).delete() }
        }
        dir.resolve("manifest.json").writeText(manifest.toJson().toString())
        val now = System.currentTimeMillis()
        val prev = get(context, manifest.id)
        val rec = Record(
            manifest = manifest,
            enabled = prev?.enabled ?: true,
            suspended = prev?.suspended ?: false,
            installedAtMs = prev?.installedAtMs ?: now,
            updatedAtMs = now,
            source = source,
            packageHash = packageHash,
            favoriteAtMs = prev?.favoriteAtMs ?: 0L,
            lastOpenedAtMs = prev?.lastOpenedAtMs ?: 0L,
            migratedTo = prev?.migratedTo ?: manifest.versionCode,
            // [FIX-export-toggle] güncelleme kullanıcı override'larını silmez
            exportOverrides = prev?.exportOverrides ?: emptyMap(),
        )
        _apps.value = _apps.value.filter { it.manifest.id != manifest.id } + rec
        persist(context)
        if (approvePermissions) MiniAppPermissionStore.grant(context, manifest.id, manifest.permissions)
        return rec
    }

    /**
     * Güncelleme: veri korunur, dosyalar değişir, izinler önceki onaylarla
     * kesişir (yeni izin kullanıcı onayı bekler), migration'lar kaydedilir.
     */
    @Synchronized
    fun update(
        context: Context,
        manifest: MiniAppManifest,
        files: Map<String, String> = emptyMap(),
        approvePermissions: Boolean = false,
        // [T-miniapp-04-kalan] yeni içerik imzası; boşsa önceki kalır.
        packageHash: String = "",
    ): Record {
        ensureLoaded(context)
        val prev = get(context, manifest.id) ?: return install(context, manifest, files, "update", packageHash, approvePermissions = approvePermissions)
        // [T-miniapp-v2-versions] Güncelleme öncesi mevcut kodun anlık görüntüsünü al;
        // geri dönüş (rollback) bu snapshot'tan yapılır. Veri (data/) kopyalanmaz.
        MiniAppVersions.snapshot(context, manifest.id, prev.manifest)
        files.forEach { (rel, body) ->
            if (rel == "manifest.json") return@forEach
            // [T-miniapp-04-kalan] kod dosyaları `code/` altına (v2);
            // kökte kalmış eski kopya silinir ki okuma eskiyi görmesin.
            val target = if (MiniAppStorage.isCodeRel(rel)) MiniAppStorage.codeRel(rel) else rel
            MiniAppStorage.write(context, manifest.id, target, body)
            if (target != rel) runCatching { java.io.File(MiniAppStorage.appDir(context, manifest.id), rel).delete() }
        }
        MiniAppStorage.appDir(context, manifest.id).resolve("manifest.json").writeText(manifest.toJson().toString())
        val rec = prev.copy(
            manifest = manifest,
            updatedAtMs = System.currentTimeMillis(),
            migratedTo = if (manifest.versionCode > prev.manifest.versionCode) prev.manifest.versionCode else prev.migratedTo,
            suspended = false,
            packageHash = packageHash.ifEmpty { prev.packageHash },
        )
        _apps.value = _apps.value.filter { it.manifest.id != manifest.id } + rec
        persist(context)
        if (approvePermissions) MiniAppPermissionStore.grant(context, manifest.id, manifest.permissions)
        return rec
    }

    /** Sıradaki migration kodları (versionCode > migratedTo). */
    fun pendingMigrations(context: Context, appId: String): List<Pair<Int, String>> {
        val r = get(context, appId) ?: return emptyList()
        return r.manifest.migrations.filterKeys { it > r.migratedTo }.toSortedMap().map { it.key to it.value }
    }

    fun markMigrated(context: Context, appId: String, versionCode: Int) {
        ensureLoaded(context)
        val r = get(context, appId) ?: return
        _apps.value = _apps.value.map { if (it.manifest.id == appId) it.copy(migratedTo = maxOf(it.migratedTo, versionCode)) else it }
        persist(context)
    }

    /** [T-miniapp-v2-versions] Snapshot listesi (versionCode, version, atMs). */
    fun versions(context: Context, appId: String): List<MiniAppVersions.Snapshot> =
        MiniAppVersions.list(context, appId)

    /** Favori aç/kapat; favori zamanı sıralamada öncelik verir. */
    @Synchronized
    fun setFavorite(context: Context, appId: String, favorite: Boolean) {
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        _apps.value = _apps.value.map {
            if (it.manifest.id == appId) it.copy(favoriteAtMs = if (favorite) (it.favoriteAtMs.takeIf { t -> t > 0 } ?: now) else 0L) else it
        }
        persist(context)
    }

    /** Uygulama açıldığında çağrılır — "son kullanılan" sıralamasını besler. */
    @Synchronized
    fun markOpened(context: Context, appId: String) {
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        _apps.value = _apps.value.map { if (it.manifest.id == appId) it.copy(lastOpenedAtMs = now) else it }
        persist(context)
    }

    /**
     * [T-miniapp-v2-versions] Son (veya [versionCode]) snapshot'a geri döner.
     * Kayıt defterini geri yüklenen manifestle günceller; veri ve ayarlar korunur.
     * Dönüş: yeni kayıt ya da null (snapshot yok / manifest bozuk).
     */
    @Synchronized
    fun rollback(context: Context, appId: String, versionCode: Int? = null): Record? {
        ensureLoaded(context)
        val cur = get(context, appId) ?: return null
        val target = versionCode ?: MiniAppVersions.latest(context, appId)?.versionCode ?: return null
        val restored = MiniAppVersions.restore(context, appId, target) ?: return null
        val rec = cur.copy(manifest = restored, updatedAtMs = System.currentTimeMillis(), suspended = false)
        _apps.value = _apps.value.filter { it.manifest.id != appId } + rec
        persist(context)
        MiniAppAudit.record(context, appId, "rollback", "v${cur.manifest.versionCode} → v${restored.versionCode}")
        return rec
    }

    @Synchronized
    fun setEnabled(context: Context, appId: String, enabled: Boolean) {
        ensureLoaded(context)
        _apps.value = _apps.value.map { if (it.manifest.id == appId) it.copy(enabled = enabled, suspended = if (enabled) false else it.suspended) else it }
        persist(context)
    }

    @Synchronized
    fun setSuspended(context: Context, appId: String, suspended: Boolean) {
        ensureLoaded(context)
        _apps.value = _apps.value.map { if (it.manifest.id == appId) it.copy(suspended = suspended) else it }
        persist(context)
    }

    @Synchronized
    fun uninstall(context: Context, appId: String) {
        ensureLoaded(context)
        _apps.value = _apps.value.filter { it.manifest.id != appId }
        persist(context)
        MiniAppPermissionStore.clear(context, appId)
        MiniAppEventBus.forget(appId)
        MiniAppLayoutStore.clear(appId)
        MiniAppStorage.remove(context, appId)
    }

    /** Tüm verileri sıfırla (uygulama silinmeden): data/ ve kv dosyaları silinir. */
    fun clearData(context: Context, appId: String) {
        val dir = MiniAppStorage.dataDir(context, appId)
        dir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
    }

    internal fun resetForTest() {
        loaded = false
        _apps.value = emptyList()
    }
}
