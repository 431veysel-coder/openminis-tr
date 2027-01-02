package com.openminis.app.miniapp.platform

import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-miniapp-platform] MiniApp manifest — bir mini uygulamanın kimlik kartı.
 *
 * Kaynak: uygulama klasöründeki `manifest.json` (veya `.mpkg` paketindeki
 * aynı adlı giriş). Alanlar bilinçli olarak küçük ve doğrulanabilir tutulur:
 * id/name/version zorunlu; izinler [MiniAppPermissions] kataloğuyla sınırlı;
 * yaşam döngüsü kancaları ve testler main.js içinde tanımlı JS fonksiyonlarıdır.
 */
data class MiniAppManifest(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val versionCode: Int = 1,
    val description: String = "",
    val author: String = "",
    /** "layout" (JSON→Compose) | "web" (HTML/WebView) */
    val ui: String = UI_LAYOUT,
    /** Uygulama kökündeki giriş dosyası (JS mantık dosyası). */
    val entry: String = "main.js",
    /** Web UI ise HTML girişi; layout ise boş. */
    val html: String = "index.html",
    val icon: String = "widgets",
    val category: String = "Genel",
    val permissions: List<String> = emptyList(),
    /** Arka planda çalışma izni (izin listesinde "background" da olmalı). */
    val background: Boolean = false,
    /** Uygulamaya göre kaynak kotası (varsayılan: klasik mini uygulama). */
    val quota: MiniAppQuota = MiniAppQuota(),
    /** Manifestteki tanınmayan quota alanları (yazım hatası koruması). */
    val quotaUnknown: List<String> = emptyList(),
    /** Olay tabanlı arka plan tetikleyicileri (ör. "screen.on", "power.connected", "boot", "time.tick", "network.change"). */
    val backgroundTriggers: List<String> = emptyList(),
    /** versionCode artışında sırayla çalışacak JS migration parçaları. */
    val migrations: Map<Int, String> = emptyMap(),
    /** Uygulama içi testler: ad → JS kodu (Rhino ile headless koşar). */
    val tests: List<MiniAppTestCase> = emptyList(),
    /** Ağ isteklerinde izin verilen host listesi (boş = tüm https). */
    val allowedHosts: List<String> = emptyList(),
    /** Asset dosyaları (paket içindeki göreli yollar). */
    val assets: List<String> = emptyList(),
    /** Dil kodu → anahtar/değer sözlüğü (i18n). */
    val i18n: JSONObject = JSONObject(),
    /** [T-miniapp-v2-settings] Ayar şeması: anahtar/tip/varsayılan/aralık. */
    val settings: List<MiniAppSettingDef> = emptyList(),
    val createdAtMs: Long = 0L,
    /** Ekosistem sözleşmesi: dışa açılan fonksiyonlar (`exports`). */
    val ecoExports: List<MiniAppExport> = emptyList(),
    /** Ekosistem sözleşmesi: başka uygulamalara bağımlılıklar (`requires`). */
    val ecoRequires: List<MiniAppRequirement> = emptyList(),
    /** Ekosistem sözleşmesi: ekosisteme katkılar (`contributes`). */
    val ecoContributes: List<MiniAppContribution> = emptyList(),
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
            .put("id", id).put("name", name).put("version", version)
            .put("versionCode", versionCode).put("description", description)
            .put("author", author).put("ui", ui).put("entry", entry)
            .put("html", html).put("icon", icon).put("category", category)
            .put("permissions", JSONArray(permissions))
            .put("background", background)
            .put("backgroundTriggers", JSONArray(backgroundTriggers))
            .put("allowedHosts", JSONArray(allowedHosts))
            .put("assets", JSONArray(assets))
            .put("createdAtMs", createdAtMs)
        if (i18n.length() > 0) o.put("i18n", i18n)
        if (!quota.isDefault()) o.put("quota", quota.toJson())
        if (migrations.isNotEmpty()) {
            val m = JSONObject()
            migrations.toSortedMap().forEach { (k, v) -> m.put(k.toString(), v) }
            o.put("migrations", m)
        }
        if (tests.isNotEmpty()) {
            val t = JSONArray()
            tests.forEach { t.put(JSONObject().put("name", it.name).put("code", it.code)) }
            o.put("tests", t)
        }
        if (ecoExports.isNotEmpty()) {
            val a = JSONArray()
            ecoExports.forEach { e ->
                val p = JSONArray()
                e.params.forEach { x -> p.put(JSONObject().put("name", x.name).put("type", x.type).put("required", x.required).put("desc", x.desc)) }
                a.put(JSONObject().put("id", e.id).put("title", e.title).put("description", e.description)
                    .put("permission", e.permission).put("async", e.async).put("params", p))
            }
            o.put("exports", a)
        }
        if (ecoRequires.isNotEmpty()) {
            val a = JSONArray()
            ecoRequires.forEach { r -> a.put(JSONObject().put("id", r.id).put("minVersion", r.minVersion).put("optional", r.optional)) }
            o.put("requires", a)
        }
        if (ecoContributes.isNotEmpty()) {
            val a = JSONArray()
            ecoContributes.forEach { c -> a.put(JSONObject().put("kind", c.kind).put("id", c.id).put("title", c.title)
                .put("description", c.description).put("deeplink", c.deeplink).put("action", c.action).put("icon", c.icon)) }
            o.put("contributes", a)
        }
        if (settings.isNotEmpty()) o.put("settings", MiniAppSettings.toJsonArray(settings))
        return o
    }

    fun validate(): List<String> {
        val errs = ArrayList<String>()
        if (!ID_RE.matches(id)) errs += "id geçersiz (küçük harf, rakam, nokta, tire; 2-48 karakter)"
        if (name.isBlank() || name.length > 64) errs += "name boş veya 64 karakterden uzun"
        if (!VERSION_RE.matches(version)) errs += "version semver olmalı (ör. 1.0.0)"
        if (versionCode < 1) errs += "versionCode >= 1 olmalı"
        if (ui !in UIS) errs += "ui 'layout' veya 'web' olmalı"
        if (entry.isBlank() || entry.contains("..")) errs += "entry geçersiz"
        if (permissions.size > 64) errs += "izin sayısı 64'ü aşamaz"
        permissions.firstOrNull { it !in MiniAppPermissions.catalog.keys }?.let {
            errs += "bilinmeyen izin: $it"
        }
        if (background && "background" !in permissions) errs += "background=true için 'background' izni gerekli"
        backgroundTriggers.firstOrNull { it !in TRIGGERS }?.let { errs += "bilinmeyen arka plan tetikleyicisi: $it" }
        if (backgroundTriggers.isNotEmpty() && !background) errs += "backgroundTriggers için background=true gerekli"
        if (backgroundTriggers.size > 8) errs += "en fazla 8 tetikleyici"
        if (ui == UI_WEB && html.isBlank()) errs += "web ui için html girişi gerekli"
        if (description.length > 500) errs += "description 500 karakteri aşamaz"
        if (tests.size > 50) errs += "test sayısı 50'yi aşamaz"
        if (i18n.length() > 20) errs += "i18n dil sayısı 20'yi aşamaz"
        errs += MiniAppQuota.parse(if (quota.isDefault()) null else quota.toJson()).second
        quotaUnknown.forEach { errs += "quota: bilinmeyen alan: $it" }
        errs += MiniAppEcosystem.parseExports(JSONObject().put("exports", exportJson())).second
        errs += MiniAppEcosystem.parseRequires(JSONObject().put("requires", requireJson())).second
        errs += MiniAppEcosystem.parseContributes(JSONObject().put("contributes", contributeJson())).second
        errs += ecoExports.filter { it.permission.isNotEmpty() && it.permission !in permissions }
            .map { "exports: '${it.id}' izni manifestte yok: ${it.permission}" }
        errs += ecoRequires.filter { it.id == id }.map { "requires: uygulama kendisine bağımlı olamaz" }
        // [T-miniapp-v2-settings] Ayar şeması doğrulaması.
        errs += MiniAppSettings.validateDefs(settings)
        // [T-miniapp-v2-vhosts] Host listesi sınırlı ve biçimli olmalı.
        if (allowedHosts.size > MiniAppLimits.ALLOWED_HOSTS) {
            errs += "allowedHosts en fazla ${MiniAppLimits.ALLOWED_HOSTS} olabilir"
        }
        allowedHosts.firstOrNull { !HOST_RE.matches(it) }?.let {
            errs += "allowedHosts geçersiz host: $it"
        }
        return errs
    }

    fun isValid(): Boolean = validate().isEmpty()

    private fun exportJson(): JSONArray = JSONArray().apply {
        ecoExports.forEach { e ->
            val p = JSONArray()
            e.params.forEach { x -> p.put(JSONObject().put("name", x.name).put("type", x.type)) }
            put(JSONObject().put("id", e.id).put("permission", e.permission).put("params", p)
                .put("enabled", e.enabled))
        }
    }

    private fun requireJson(): JSONArray = JSONArray().apply {
        ecoRequires.forEach { r -> put(JSONObject().put("id", r.id).put("minVersion", r.minVersion)) }
    }

    private fun contributeJson(): JSONArray = JSONArray().apply {
        ecoContributes.forEach { c -> put(JSONObject().put("kind", c.kind).put("id", c.id)) }
    }

    companion object {
        const val UI_LAYOUT = "layout"
        const val UI_WEB = "web"
        val UIS = listOf(UI_LAYOUT, UI_WEB)
        /** Olay tabanlı arka plan tetikleyicileri (manifest `backgroundTriggers`). */
        val TRIGGERS = listOf(
            "boot", "screen.on", "screen.off", "power.connected", "power.disconnected",
            "time.tick", "network.change",
        )
        internal val ID_RE = Regex("^[a-z0-9][a-z0-9._-]{1,47}$")
        internal val VERSION_RE = Regex("^\\d+\\.\\d+\\.\\d+$")
        /** `example.com`, `api.example.com` ya da `*.example.com`. */
        private val HOST_RE = Regex("^(\\*\\.)?[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")
        private val SHARED_VOCAB = listOf("mini", "app")

        fun parse(raw: String): MiniAppManifest? = runCatching { parse(JSONObject(raw)) }.getOrNull()

        fun parse(o: JSONObject): MiniAppManifest {
            val perms = ArrayList<String>()
            o.optJSONArray("permissions")?.let { a -> for (i in 0 until a.length()) perms += a.optString(i) }
            val hosts = ArrayList<String>()
            o.optJSONArray("allowedHosts")?.let { a -> for (i in 0 until a.length()) hosts += a.optString(i) }
            val assets = ArrayList<String>()
            o.optJSONArray("assets")?.let { a -> for (i in 0 until a.length()) assets += a.optString(i) }
            val triggers = ArrayList<String>()
            o.optJSONArray("backgroundTriggers")?.let { a -> for (i in 0 until a.length()) triggers += a.optString(i) }
            val tests = ArrayList<MiniAppTestCase>()
            o.optJSONArray("tests")?.let { a ->
                for (i in 0 until a.length()) {
                    val t = a.optJSONObject(i) ?: continue
                    tests += MiniAppTestCase(t.optString("name"), t.optString("code"))
                }
            }
            val migrations = LinkedHashMap<Int, String>()
            o.optJSONObject("migrations")?.let { m ->
                m.keys().forEach { k -> k.toIntOrNull()?.let { migrations[it] = m.optString(k) } }
            }
            return MiniAppManifest(
                id = o.optString("id"),
                name = o.optString("name"),
                version = o.optString("version", "1.0.0"),
                versionCode = o.optInt("versionCode", 1),
                description = o.optString("description", ""),
                author = o.optString("author", ""),
                ui = o.optString("ui", UI_LAYOUT),
                entry = o.optString("entry", "main.js"),
                html = o.optString("html", "index.html"),
                icon = o.optString("icon", "widgets"),
                category = o.optString("category", "Genel"),
                permissions = perms,
                background = o.optBoolean("background", false),
                backgroundTriggers = triggers,
                migrations = migrations,
                tests = tests,
                allowedHosts = hosts,
                assets = assets,
                i18n = o.optJSONObject("i18n") ?: JSONObject(),
                quota = MiniAppQuota.parse(o.optJSONObject("quota")).first,
                quotaUnknown = MiniAppQuota.parse(o.optJSONObject("quota")).second.filter { it.startsWith("quota: bilinmeyen") }
                    .map { it.removePrefix("quota: bilinmeyen alan: ") },
                settings = MiniAppSettings.parseArray(o.optJSONArray("settings")),
                createdAtMs = o.optLong("createdAtMs", 0L),
                ecoExports = MiniAppEcosystem.parseExports(JSONObject().put("exports", o.optJSONArray("exports") ?: JSONArray())).first,
                ecoRequires = MiniAppEcosystem.parseRequires(JSONObject().put("requires", o.optJSONArray("requires") ?: JSONArray())).first,
                ecoContributes = MiniAppEcosystem.parseContributes(JSONObject().put("contributes", o.optJSONArray("contributes") ?: JSONArray())).first,
            )
        }
    }
}

data class MiniAppTestCase(val name: String, val code: String)
