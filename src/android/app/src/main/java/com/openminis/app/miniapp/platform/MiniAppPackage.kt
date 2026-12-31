package com.openminis.app.miniapp.platform

import com.openminis.app.miniapp.MiniAppStorage

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * [T-miniapp-platform] MiniApp paketi (`.mpkg`) — cihazlar arası taşınabilir
 * tek dosya ZIP.
 *
 * İçerik:
 *  - `manifest.json`
 *  - `main.js`, `index.html` (varsa)
 *  - `assets/…` (resim, ses, veri)
 *  - `tests/…` (varsa)
 *  - `PACKAGE.json`: her dosyanın sha256'sı + `contentHash` + isteğe bağlı
 *    `sig` (cihaz anahtarıyla HmacSHA256).
 *
 * Doğrulama: içerik özeti kendinden tutarlı mı (kurcalama) + imza bu cihazın
 * anahtarıyla mı imzalanmış; imzasız paket yalnız kullanıcı onayıyla
 * [allowUnsigned] yüklenir.
 */
object MiniAppPackage {

    const val EXT = ".mpkg"
    /** URL'den indirilen .mpkg için tavan (uygulama verisi/sınırı ayrı kota ile denetlenir). */
    const val MAX_PACKAGE_BYTES = 16 * 1024 * 1024
    private const val MANIFEST = "manifest.json"
    private const val PKG_META = "PACKAGE.json"
    private const val PREFS = "miniapp_pkg_secret"
    private const val ALGO = "HmacSHA256"

    /** [T-miniapp-pkg-hardening] Hard caps applied before anything is written. */
    const val MAX_ENTRY_BYTES = 20L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 100L * 1024 * 1024
    const val MAX_ENTRIES = 2000
    private val ALLOWED_EXT = setOf(
        "json", "js", "html", "htm", "css", "md", "txt", "svg", "png", "jpg", "jpeg",
        "webp", "gif", "woff2", "wav", "mp3", "ico",
    )

    /** Pure: reject absolute paths, dot-dot segments, backslashes and empty names. */
    fun isSafeEntryName(name: String): Boolean {
        if (name.isBlank()) return false
        if (name.startsWith("/") || name.contains('\\')) return false
        if (name.contains('\u0000')) return false
        val parts = name.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return false
        return true
    }

    /** Pure: allow-list on the file suffix (no extension → rejected). */
    fun isAllowedExtension(name: String): Boolean {
        if (name == PKG_META || name == MANIFEST) return true
        val ext = name.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        return ext in ALLOWED_EXT
    }

    /** Pure: compressed/uncompressed ratio ceiling (zip-bomb guard). */
    fun ratioOverLimit(uncompressed: Long, compressed: Long): Boolean =
        compressed > 0 && uncompressed > 1024 * 1024 && uncompressed / compressed > 100

    data class Inspect(
        val manifest: MiniAppManifest? = null,
        val contentHash: String = "",
        val signed: Boolean = false,
        val signatureValid: Boolean = false,
        val integrityOk: Boolean = false,
        val fileCount: Int = 0,
        val error: String? = null,
    ) {
        val acceptable: Boolean get() = error == null && integrityOk && manifest?.isValid() == true &&
            (!signed || signatureValid)
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun deviceSecret(context: Context): ByteArray {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var s = p.getString("secret", null)
        if (s.isNullOrEmpty()) {
            val rnd = ByteArray(32)
            java.security.SecureRandom().nextBytes(rnd)
            s = Base64.encodeToString(rnd, Base64.NO_WRAP)
            p.edit().putString("secret", s).apply()
        }
        return Base64.decode(s, Base64.NO_WRAP)
    }

    private fun hmac(context: Context, contentHash: String): String {
        val mac = Mac.getInstance(ALGO)
        mac.init(SecretKeySpec(deviceSecret(context), ALGO))
        return Base64.encodeToString(mac.doFinal(contentHash.toByteArray()), Base64.NO_WRAP)
    }

    /**
     * [T-miniapp-04-kalan] Sözlü içerik özeti: ad+bayt sıralı SHA-256
     * (`export` ile aynı kural). Mağaza imza durumu bu özeti imzalar.
     */
    fun contentHashOf(files: Map<String, String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        files.keys.sorted().forEach { n ->
            md.update(n.toByteArray())
            md.update((files[n] ?: "").toByteArray())
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** [T-miniapp-04-kalan] Dosya kümesinin cihaz imzası (HMAC-SHA256, base64). */
    fun signFiles(context: Context, files: Map<String, String>): String =
        hmac(context, contentHashOf(files))

    /** [T-miniapp-04-kalan] İmza doğrulama — sabit zamanlı karşılaştırma. */
    fun verifyFiles(context: Context, files: Map<String, String>, sig: String): Boolean {
        if (sig.isBlank()) return false
        val want = hmac(context, contentHashOf(files)).toByteArray()
        return MessageDigest.isEqual(want, sig.toByteArray())
    }

    /** Kurulu uygulamadan .mpkg üretir (veri/ dahil edilmez). */
    fun export(context: Context, appId: String, outFile: File? = null): File {
        val manifest = MiniAppPlatformStore.manifest(context, appId)
            ?: throw IllegalArgumentException("uygulama bulunamadı: $appId")
        val root = MiniAppStorage.appDir(context, appId)
        val dest = outFile ?: File(
            File(context.applicationContext.filesDir, "miniapp_exports").apply { mkdirs() },
            "${manifest.id}-${manifest.version}$EXT",
        )
        dest.parentFile?.mkdirs()
        val entries = LinkedHashMap<String, ByteArray>()
        entries[MANIFEST] = manifest.toJson().toString().toByteArray()
        val skipDirs = setOf("data")
        root.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = f.relativeTo(root).path.replace('\\', '/')
            if (rel == MANIFEST || rel == PKG_META) return@forEach
            if (rel.substringBefore('/') in skipDirs) return@forEach
            entries[rel] = f.readBytes()
        }
        val hashes = JSONObject()
        val names = entries.keys.sorted()
        val digest = MessageDigest.getInstance("SHA-256")
        names.forEach { name ->
            hashes.put(name, sha256(entries[name]!!))
            digest.update(name.toByteArray()); digest.update(entries[name]!!)
        }
        val contentHash = digest.digest().joinToString("") { "%02x".format(it) }
        val meta = JSONObject()
            .put("format", 1)
            .put("contentHash", contentHash)
            .put("files", hashes)
            .put("sigAlgo", ALGO)
            .put("sig", hmac(context, contentHash))
            .put("createdAtMs", System.currentTimeMillis())
        ZipOutputStream(FileOutputStream(dest)).use { z ->
            names.forEach { name ->
                z.putNextEntry(ZipEntry(name)); z.write(entries[name]!!); z.closeEntry()
            }
            z.putNextEntry(ZipEntry(PKG_META)); z.write(meta.toString().toByteArray()); z.closeEntry()
        }
        return dest
    }

    /** Paketi açar ve doğrular (kurulum yapmaz). */
    fun inspect(context: Context, file: File): Inspect {
        return runCatching {
            ZipFile(file).use { zip ->
                val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
                val names = entries.map { it.name }
                // [T-miniapp-pkg-hardening] Structural guards first: nothing is
                // read or inflated until every name, the count and the declared
                // sizes pass the caps.
                if (names.size > MAX_ENTRIES) return Inspect(error = "paket çok fazla dosya içeriyor (en fazla $MAX_ENTRIES)")
                if (names.any { !isSafeEntryName(it) }) return Inspect(error = "paket yolu güvenli değil")
                if (names.any { !isAllowedExtension(it) }) return Inspect(error = "izin verilmeyen dosya türü var")
                var declaredTotal = 0L
                for (e in entries) {
                    if (e.size > MAX_ENTRY_BYTES) return Inspect(error = "dosya çok büyük: ${e.name}")
                    if (ratioOverLimit(e.size, e.compressedSize)) return Inspect(error = "sıkıştırma oranı anormal: ${e.name}")
                    if (e.size > 0) declaredTotal += e.size
                }
                if (declaredTotal > MAX_TOTAL_BYTES) return Inspect(error = "paket açılmış boyutu çok büyük")
                if (PKG_META !in names) return Inspect(error = "PACKAGE.json yok — geçerli bir .mpkg değil")
                val meta = JSONObject(zip.getInputStream(zip.getEntry(PKG_META)).readBytes().toString(Charsets.UTF_8))
                val hashes = meta.optJSONObject("files") ?: JSONObject()
                val contentFiles = names.filter { it != PKG_META }
                if (contentFiles.any { it !in hashes.keys().asSequence().toList() }) return Inspect(error = "özetlenmemiş dosya var")
                val digest = MessageDigest.getInstance("SHA-256")
                var ok = true
                var actualTotal = 0L
                for (n in contentFiles.sorted()) {
                    val bytes = zip.getInputStream(zip.getEntry(n)).readBytes()
                    actualTotal += bytes.size
                    if (bytes.size > MAX_ENTRY_BYTES || actualTotal > MAX_TOTAL_BYTES) {
                        return Inspect(error = "paket açılmış boyutu çok büyük")
                    }
                    val h = sha256(bytes)
                    if (h != hashes.optString(n)) ok = false
                    digest.update(n.toByteArray()); digest.update(bytes)
                }
                val contentHash = digest.digest().joinToString("") { "%02x".format(it) }
                if (contentHash != meta.optString("contentHash")) ok = false
                val manifestRaw = if (MANIFEST in contentFiles)
                    zip.getInputStream(zip.getEntry(MANIFEST)).readBytes().toString(Charsets.UTF_8) else null
                val manifest = manifestRaw?.let { MiniAppManifest.parse(it) }
                val sig = meta.optString("sig", "")
                val signed = sig.isNotEmpty()
                val sigOk = signed && sig == hmac(context, contentHash)
                Inspect(
                    manifest = manifest,
                    contentHash = contentHash,
                    signed = signed,
                    signatureValid = sigOk,
                    integrityOk = ok,
                    fileCount = contentFiles.size,
                    error = if (manifest == null) "manifest.json eksik/geçersiz" else null,
                )
            }
        }.getOrElse { Inspect(error = "paket okunamadı: ${it.message}") }
    }

    /**
     * Paketi kurar/günceller. İmza yoksa [allowUnsigned] true olmadan reddedilir.
     * İzinler kullanıcı onayıyla ([approvePermissions]) verilir.
     */
    fun install(
        context: Context,
        file: File,
        source: String = "import",
        allowUnsigned: Boolean = false,
        approvePermissions: Boolean = false,
    ): RecordOrError {
        val ins = inspect(context, file)
        if (ins.error != null) return RecordOrError(error = ins.error)
        if (!ins.integrityOk) return RecordOrError(error = "bütünlük hatası: paket içeriği özetle uyuşmuyor")
        if (ins.signed && !ins.signatureValid) return RecordOrError(error = "imza bu cihaza ait değil")
        if (!ins.signed && !allowUnsigned) return RecordOrError(error = "imzasız paket — kullanıcı onayı gerekli")
        val manifest = ins.manifest ?: return RecordOrError(error = "manifest yok")
        val errs = manifest.validate()
        if (errs.isNotEmpty()) return RecordOrError(error = errs.joinToString("; "))
        val files = runCatching {
            ZipFile(file).use { zip ->
                val out = LinkedHashMap<String, String>()
                zip.entries().asSequence().filter { !it.isDirectory }.forEach { e ->
                    if (e.name == PKG_META) return@forEach
                    val bytes = zip.getInputStream(zip.getEntry(e.name)).readBytes()
                    out[e.name] = bytes.toString(Charsets.UTF_8)
                }
                out
            }
        }.getOrElse { return RecordOrError(error = "paket dosyaları okunamadı") }
        val existing = MiniAppPlatformStore.get(context, manifest.id)
        val rec = if (existing != null) MiniAppPlatformStore.update(context, manifest, files, approvePermissions)
        else MiniAppPlatformStore.install(context, manifest, files, source, ins.contentHash, approvePermissions)
        return RecordOrError(record = rec)
    }

    /**
     * Paketi URL'den indirip kurar (yalnız https, en çok 2 MB, 20 sn zaman aşımı).
     * İndirilen dosya doğrulama için önce diske yazılır; imza/bütünlük kuralları
     * [install] ile aynıdır (`allowUnsigned` kullanıcı onayı ister).
     */
    fun installFromUrl(
        context: Context,
        url: String,
        source: String = "url",
        allowUnsigned: Boolean = false,
        approvePermissions: Boolean = false,
    ): RecordOrError {
        val u = url.trim()
        if (!u.startsWith("https://")) return RecordOrError(error = "yalnızca https:// URL'den kurulum yapılabilir")
        val host = u.removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').substringBefore(':')
        // [T-miniapp-pkg-hardening] Same host policy as net.fetch: no
        // loopback/mDNS names and no private/reserved address after DNS.
        if (host.isEmpty() || MiniAppNet.isBlockedHostName(host)) {
            return RecordOrError(error = "host reddedildi: $host")
        }
        if (MiniAppNet.resolvesToPrivate(host)) {
            return RecordOrError(error = "host özel/ayrılmış adrese çözülüyor: $host")
        }
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val bytes = try {
            client.newCall(okhttp3.Request.Builder().url(u).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return RecordOrError(error = "indirme başarısız: HTTP ${resp.code}")
                val body = resp.body?.bytes() ?: ByteArray(0)
                if (body.size > MAX_PACKAGE_BYTES) return RecordOrError(error = "paket çok büyük (en fazla ${MAX_PACKAGE_BYTES / (1024 * 1024)} MB)")
                body
            }
        } catch (e: Exception) {
            return RecordOrError(error = "indirilemedi: ${e.message}")
        }
        val tmp = File(File(context.applicationContext.cacheDir, "miniapp_dl").apply { mkdirs() },
            "dl-" + System.currentTimeMillis() + EXT)
        tmp.writeBytes(bytes)
        return try { install(context, tmp, source, allowUnsigned, approvePermissions) } finally { runCatching { tmp.delete() } }
    }

    data class RecordOrError(val record: MiniAppPlatformStore.Record? = null, val error: String? = null)
}
