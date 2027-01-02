package com.openminis.app.miniapp.platform

import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-miniapp-ecosystem] Uygulamalar arası sözleşme — manifestin üç ekosistem
 * bölümü: `exports`, `requires`, `contributes`.
 *
 * - **exports**: uygulamanın dışarıya açtığı çağrılabilir fonksiyonlar. Başka
 *   bir uygulama ya da ajan `minis.apps.call("<appId>.<exportId>", {...})` ile
 *   çağırır; çağrı [MiniAppPermissions] denetiminden geçer.
 * - **requires**: başka uygulamalara bağımlılık (id + en düşük sürüm, opsiyonel).
 * - **contributes**: uygulamanın ekosisteme kattıkları — komut, sohbet kartı,
 *   paylaşım hedefi, deeplink, ayar, bağlam aksiyonu.
 *
 * Bu dosya saf veri + saf fonksiyonlardır (Android bağımlılığı yok), bu yüzden
 * birim testte doğrudan koşar.
 */
data class MiniAppParam(
    val name: String,
    val type: String = "string",
    val required: Boolean = false,
    val desc: String = "",
)

data class MiniAppExport(
    val id: String,
    val title: String = "",
    val description: String = "",
    /** Bu dışa açım için ek izin (manifest izinleriyle kesişmek zorunda). */
    val permission: String = "",
    /** true ise çağrı Promise döner (async JS fonksiyonu). */
    val async: Boolean = false,
    /** [FIX-export-toggle] Manifest varsayılanı: bu dışa açım kapalı mı? */
    val enabled: Boolean = true,
    val params: List<MiniAppParam> = emptyList(),
)

data class MiniAppRequirement(
    val id: String,
    val minVersion: String = "1.0.0",
    val optional: Boolean = false,
)

data class MiniAppContribution(
    /** command | chatCard | share | deeplink | settings | contextAction */
    val kind: String,
    val id: String,
    val title: String = "",
    val description: String = "",
    val deeplink: String = "",
    /** command için çalıştırılacak export id (boşsa `main`). */
    val action: String = "",
    val icon: String = "",
)

/** Ekosistem sözleşmesi ayrıştırma + doğrulama + sorgulama. */
object MiniAppEcosystem {

    val CONTRIBUTION_KINDS = listOf("command", "chatCard", "share", "deeplink", "settings", "contextAction")
    private val EXPORT_ID_RE = Regex("^[a-zA-Z][a-zA-Z0-9_-]{0,47}$")
    private val PARAM_TYPES = listOf("string", "number", "boolean", "object", "array")

    // ---------------------------------------------------------------- parse

    fun parseExports(o: JSONObject?): Pair<List<MiniAppExport>, List<String>> {
        if (o == null) return emptyList<MiniAppExport>() to emptyList()
        val a = o.optJSONArray("exports") ?: return emptyList<MiniAppExport>() to emptyList()
        val out = ArrayList<MiniAppExport>()
        val errs = ArrayList<String>()
        val seen = HashSet<String>()
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: continue
            val id = e.optString("id")
            if (!EXPORT_ID_RE.matches(id)) { errs += "exports[$i]: id geçersiz (harf ile başla, 2-48 karakter)"; continue }
            if (!seen.add(id)) { errs += "exports[$i]: yinelenen id: $id"; continue }
            val perm = e.optString("permission", "")
            if (perm.isNotEmpty() && perm !in MiniAppPermissions.catalog.keys) {
                errs += "exports[$i]: bilinmeyen izin: $perm"
            }
            val params = ArrayList<MiniAppParam>()
            e.optJSONArray("params")?.let { pa ->
                for (j in 0 until pa.length()) {
                    val p = pa.optJSONObject(j) ?: continue
                    val name = p.optString("name")
                    if (name.isBlank()) { errs += "exports[$i]: params[$j] adı boş"; continue }
                    val type = p.optString("type", "string")
                    if (type !in PARAM_TYPES) errs += "exports[$i].$name: bilinmeyen tür: $type"
                    params += MiniAppParam(name, type, p.optBoolean("required", false), p.optString("desc", ""))
                }
            }
            out += MiniAppExport(
                id = id,
                title = e.optString("title", ""),
                description = e.optString("description", ""),
                permission = perm,
                async = e.optBoolean("async", false),
                enabled = e.optBoolean("enabled", true),
                params = params,
            )
        }
        return out to errs
    }

    fun parseRequires(o: JSONObject?): Pair<List<MiniAppRequirement>, List<String>> {
        if (o == null) return emptyList<MiniAppRequirement>() to emptyList()
        val a = o.optJSONArray("requires") ?: return emptyList<MiniAppRequirement>() to emptyList()
        val out = ArrayList<MiniAppRequirement>()
        val errs = ArrayList<String>()
        for (i in 0 until a.length()) {
            val r = a.optJSONObject(i) ?: continue
            val id = r.optString("id")
            if (!MiniAppManifest.ID_RE.matches(id)) { errs += "requires[$i]: id geçersiz: $id"; continue }
            val min = r.optString("minVersion", "1.0.0")
            if (!MiniAppManifest.VERSION_RE.matches(min)) errs += "requires[$i]: minVersion semver olmalı: $min"
            out += MiniAppRequirement(id, min, r.optBoolean("optional", false))
        }
        if (out.size > 16) errs += "requires: en fazla 16 bağımlılık"
        return out to errs
    }

    fun parseContributes(o: JSONObject?): Pair<List<MiniAppContribution>, List<String>> {
        if (o == null) return emptyList<MiniAppContribution>() to emptyList()
        val a = o.optJSONArray("contributes") ?: return emptyList<MiniAppContribution>() to emptyList()
        val out = ArrayList<MiniAppContribution>()
        val errs = ArrayList<String>()
        val seen = HashSet<String>()
        for (i in 0 until a.length()) {
            val c = a.optJSONObject(i) ?: continue
            val kind = c.optString("kind")
            if (kind !in CONTRIBUTION_KINDS) { errs += "contributes[$i]: bilinmeyen tür: $kind"; continue }
            val id = c.optString("id", kind + "-" + i)
            if (!seen.add(kind + ":" + id)) { errs += "contributes[$i]: yinelenen katkı: $kind:$id"; continue }
            out += MiniAppContribution(
                kind = kind,
                id = id,
                title = c.optString("title", ""),
                description = c.optString("description", ""),
                deeplink = c.optString("deeplink", ""),
                action = c.optString("action", ""),
                icon = c.optString("icon", ""),
            )
        }
        if (out.size > 32) errs += "contributes: en fazla 32 katkı"
        return out to errs
    }

    // ------------------------------------------------------------- semver

    /** "1.2.3" → [1,2,3]; geçersizse [0,0,0]. */
    fun semver(v: String): List<Int> = v.split('.').map { it.toIntOrNull() ?: 0 }.let {
        List(3) { i -> it.getOrElse(i) { 0 } }
    }

    fun compareVersions(a: String, b: String): Int {
        val x = semver(a); val y = semver(b)
        for (i in 0 until 3) if (x[i] != y[i]) return x[i].compareTo(y[i])
        return 0
    }

    fun satisfies(version: String, minVersion: String): Boolean = compareVersions(version, minVersion) >= 0

    // ------------------------------------------------------------ sorgular

    /** [FIX-export-toggle] Export etkin mi? Kayıt override'ı manifest varsayılanını ezer. */
    fun isExportEnabled(
        rec: MiniAppPlatformStore.Record,
        export: MiniAppExport,
    ): Boolean = rec.exportOverrides[export.id] ?: export.enabled

    /** Kurulu uygulamalarda bir export'u sağlayanlar. */
    fun providers(
        apps: List<MiniAppPlatformStore.Record>,
        exportId: String,
    ): List<Pair<MiniAppPlatformStore.Record, MiniAppExport>> {
        val out = ArrayList<Pair<MiniAppPlatformStore.Record, MiniAppExport>>()
        apps.forEach { r ->
            if (!r.enabled || r.suspended) return@forEach
            r.manifest.ecoExports.firstOrNull { it.id == exportId && isExportEnabled(r, it) }?.let { out += r to it }
        }
        return out
    }

    /**
     * Bir kaydın karşılanmayan bağımlılıkları. Zorunlu bağımlılıklar için
     * kurulu + etkin + sürüm yeterli olmalı; opsiyoneller listeye girmez.
     */
    fun missingRequirements(
        rec: MiniAppPlatformStore.Record,
        apps: List<MiniAppPlatformStore.Record>,
    ): List<MiniAppRequirement> = rec.manifest.ecoRequires.filter { req ->
        if (req.optional) return@filter false
        val dep = apps.firstOrNull { it.manifest.id == req.id }
        dep == null || !dep.enabled || dep.suspended || !satisfies(dep.manifest.version, req.minVersion)
    }

    /** Tüm katkılar: (uygulama, katkı) çiftleri; yalnız etkin uygulamalar. */
    fun contributions(
        apps: List<MiniAppPlatformStore.Record>,
        kind: String? = null,
    ): List<Pair<MiniAppPlatformStore.Record, MiniAppContribution>> {
        val out = ArrayList<Pair<MiniAppPlatformStore.Record, MiniAppContribution>>()
        apps.forEach { r ->
            if (!r.enabled || r.suspended) return@forEach
            r.manifest.ecoContributes.forEach { c -> if (kind == null || c.kind == kind) out += r to c }
        }
        return out
    }

    // --------------------------------------------------------------- hub

    enum class Sort { RECENT, NAME, INSTALLED, VERSION }

    /** "Uygulamalarım" arama + kategori + sıralama; favoriler her zaman üstte. */
    fun query(
        apps: List<MiniAppPlatformStore.Record>,
        text: String = "",
        category: String? = null,
        sort: Sort = Sort.RECENT,
    ): List<MiniAppPlatformStore.Record> {
        val q = text.trim().lowercase()
        val filtered = apps.filter { r ->
            (category.isNullOrBlank() || r.manifest.category.equals(category, ignoreCase = true)) &&
                (q.isEmpty() || listOf(
                    r.manifest.name, r.manifest.id, r.manifest.description,
                    r.manifest.category, r.manifest.author,
                ).any { it.lowercase().contains(q) })
        }
        val base: Comparator<MiniAppPlatformStore.Record> = when (sort) {
            Sort.NAME -> compareBy<MiniAppPlatformStore.Record> { it.manifest.name.lowercase() }
            Sort.INSTALLED -> compareByDescending<MiniAppPlatformStore.Record> { it.installedAtMs }
            Sort.VERSION -> compareByDescending<MiniAppPlatformStore.Record> { semver(it.manifest.version)[0] }
                .thenByDescending { semver(it.manifest.version)[1] }
                .thenByDescending { semver(it.manifest.version)[2] }
            Sort.RECENT -> compareByDescending<MiniAppPlatformStore.Record> { it.lastOpenedAtMs }.thenByDescending { it.updatedAtMs }
        }
        return filtered.sortedWith(compareByDescending<MiniAppPlatformStore.Record> { it.favoriteAtMs > 0L }.then(base))
    }

    /** Kategoriler: "Genel" dahil, kullanım sıklığına göre azalan. */
    fun categories(apps: List<MiniAppPlatformStore.Record>): List<String> =
        apps.groupingBy { it.manifest.category }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }

    /** Bir uygulama için "açılabilir mi" kararı + neden listesi. */
    fun openBlockers(
        rec: MiniAppPlatformStore.Record,
        apps: List<MiniAppPlatformStore.Record>,
        grantedPermissions: Set<String>,
    ): List<String> {
        val out = ArrayList<String>()
        if (!rec.enabled) out += "uygulama kapalı"
        if (rec.suspended) out += "uygulama askıda (hata sınırı)"
        missingRequirements(rec, apps).forEach { out += "eksik bağımlılık: ${it.id} >= ${it.minVersion}" }
        rec.manifest.permissions.filter { it !in grantedPermissions && it != "background" }
            .forEach { out += "onay bekleyen izin: $it" }
        return out
    }
}


/** [T-ecosystem-call] Uygulamalar arası çağrı kararı. */
enum class CallDecision { OK, NOT_FOUND, SELF, SUSPENDED, PERMISSION, CYCLE, DEPTH, DISABLED }

object MiniAppCallGuard {
    const val MAX_DEPTH = 4

    /**
     * [T-ecosystem-call] Saf karar: çağıran uygulama [exportId]'yi çağırabilir mi?
     * - sağlayıcı yok → NOT_FOUND; kendini çağırma → SELF; askıda → SUSPENDED
     * - çağrı yığınında döngü → CYCLE; derinlik > [MAX_DEPTH] → DEPTH
     * - export'un izni verilmemişse → PERMISSION
     */
    fun decide(
        callerId: String,
        exportId: String,
        apps: List<MiniAppPlatformStore.Record>,
        granted: Set<String>,
        stack: List<String> = emptyList(),
        depth: Int = 0,
    ): Pair<CallDecision, MiniAppExport?> {
        // [FIX-export-toggle] "Var ama kapalı" hâli en önce: sağlayıcı açık olsa da
        // export manifestte enabled:false ise ya da kayıdın override'ı false ise
        // çağrı DISABLED ile engellenir (SUSPENDED/NOT_FOUND demek yanlış olurdu).
        val anyRec = apps.firstOrNull { it.manifest.ecoExports.any { e -> e.id == exportId } }
        val anyExport = anyRec?.manifest?.ecoExports?.firstOrNull { it.id == exportId }
        if (anyRec != null && anyExport != null && !MiniAppEcosystem.isExportEnabled(anyRec, anyExport)) {
            return CallDecision.DISABLED to anyExport
        }
        val provider = MiniAppEcosystem.providers(apps, exportId).firstOrNull()
        if (provider == null) {
            // askıda/etkin olmayan sağlayıcı varsa SUSPENDED ayırt et
            val any = apps.firstOrNull { it.manifest.ecoExports.any { e -> e.id == exportId } }
            if (any != null) return CallDecision.SUSPENDED to null
            return CallDecision.NOT_FOUND to null
        }
        val (rec, export) = provider
        if (rec.manifest.id == callerId) return CallDecision.SELF to export
        if (depth >= MAX_DEPTH) return CallDecision.DEPTH to export
        if (stack.contains(exportId)) return CallDecision.CYCLE to export
        if (export.permission.isNotEmpty() && export.permission !in granted) return CallDecision.PERMISSION to export
        return CallDecision.OK to export
    }
}
