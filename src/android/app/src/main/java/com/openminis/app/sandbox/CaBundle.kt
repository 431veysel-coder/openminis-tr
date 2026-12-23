package com.openminis.app.sandbox

import com.openminis.app.util.Digest
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64

/**
 * PEM / fingerprint helpers for the guest CA bundle.
 *
 * Fingerprint is SHA-256 of the DER (`X509Certificate.encoded`). Used to
 * (1) drop duplicate entries from AndroidCAStore and (2) skip Mozilla CAs
 * already shipped in `/usr/share/ca-certificates` when registering host-only
 * extras under `/usr/local/share/ca-certificates/minis-android`.
 */
object CaBundle {

    private val pemRegex = Regex(
        "-----BEGIN CERTIFICATE-----\\s+([A-Za-z0-9+/=\r\n]+)\\s+-----END CERTIFICATE-----",
    )

    /** [T-sha256-single-source] Delegates to the shared [Digest] hex form. */
    fun sha256Hex(bytes: ByteArray): String = Digest.sha256Hex(bytes)

    fun fingerprintDer(der: ByteArray): String = sha256Hex(der)

    fun derFromPem(pem: String): ByteArray? {
        val b64 = pem
            .replace("-----BEGIN CERTIFICATE-----", "")
            .replace("-----END CERTIFICATE-----", "")
            .replace(Regex("\\s"), "")
        if (b64.isEmpty()) return null
        return try {
            Base64.getDecoder().decode(b64)
        } catch (_: Exception) {
            null
        }
    }

    fun fingerprintPem(pem: String): String? = derFromPem(pem)?.let { fingerprintDer(it) }

    fun parsePemBlocks(text: String): List<String> =
        pemRegex.findAll(text).map { it.value.replace("\r\n", "\n") }.toList()

    fun loadPemsFromTree(dir: File, excludeDirNames: Set<String> = emptySet()): List<String> {
        if (!dir.isDirectory) return emptyList()
        val out = ArrayList<String>()
        dir.walkTopDown()
            .onEnter { sub -> sub == dir || sub.name !in excludeDirNames }
            .forEach { f ->
                if (!f.isFile) return@forEach
                val name = f.name.lowercase()
                if (!name.endsWith(".crt") && !name.endsWith(".pem")) return@forEach
                try {
                    out.addAll(parsePemBlocks(f.readText()))
                } catch (_: Exception) {
                }
            }
        return out
    }

    /** Load PEM blocks from a host CA directory (non-recursive, just files in dir). */
    fun loadPemsFromHostDir(dir: File): String? {
        if (!dir.isDirectory) return null
        val sb = StringBuilder()
        dir.listFiles()?.forEach { f ->
            if (f.isFile) {
                try {
                    sb.append(f.readText()).append("\n")
                } catch (_: Exception) { }
            }
        }
        return if (sb.isNotEmpty()) sb.toString() else null
    }

    /** Copy OpenSSL hash symlinks (.0, .1, etc.) from host CA dir to guest certs dir. */
    fun copyHashFiles(hostDir: File, guestDir: File): Int {
        if (!hostDir.isDirectory) return 0
        guestDir.mkdirs()
        var copied = 0
        hostDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.matches(Regex("^[0-9a-f]{8}\\.\\d+$"))) {
                val dest = File(guestDir, f.name)
                if (!dest.exists()) {
                    try {
                        f.copyTo(dest, overwrite = false)
                        copied++
                    } catch (_: Exception) { }
                }
            }
        }
        return copied
    }

    /** First occurrence of each fingerprint wins. */
    fun uniquePems(pems: List<String>): List<String> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<String>(pems.size)
        for (pem in pems) {
            val fp = fingerprintPem(pem) ?: continue
            if (seen.add(fp)) out.add(pem)
        }
        return out
    }

    /** Append PEM representation of X509Certificate to StringBuilder. */
    fun appendPem(sb: StringBuilder, cert: X509Certificate) {
        val encoded = Base64.getEncoder().encodeToString(cert.encoded)
        sb.append("-----BEGIN CERTIFICATE-----\n")
        // Chunk at 64 chars per RFC 7468
        for (i in 0 until encoded.length step 64) {
            sb.append(encoded.substring(i, (i + 64).coerceAtMost(encoded.length))).append("\n")
        }
        sb.append("-----END CERTIFICATE-----\n")
    }

    const val HOST_CA_CONF_BEGIN = "# minis-host-ca begin"
    const val HOST_CA_CONF_END = "# minis-host-ca end"

    /**
     * Replace the minis host-CA block in `/etc/ca-certificates.conf`.
     *
     * `update-ca-certificates` rebuilds the bundle from this file plus
     * `/usr/local/share/ca-certificates`. Paths are relative to
     * `/usr/share/ca-certificates` (for example `minis-android/abcd.crt`).
     * Stale `minis-android/` lines outside the block are dropped so a
     * previous inject cannot keep a cert the current host store no longer has.
     */
    fun rewriteCaCertificatesConf(existing: String, enabledRelativePaths: List<String>): String {
        val kept = ArrayList<String>()
        var skipping = false
        for (raw in existing.lineSequence()) {
            val line = raw.trim().trimEnd('\r')
            when {
                line == HOST_CA_CONF_BEGIN -> skipping = true
                line == HOST_CA_CONF_END -> skipping = false
                skipping -> Unit
                else -> {
                    val body = line.removePrefix("!")
                    if (body.startsWith("minis-android/")) continue
                    if (raw.isNotEmpty()) kept += raw.trimEnd('\r')
                }
            }
        }
        while (kept.lastOrNull()?.isBlank() == true) kept.removeAt(kept.lastIndex)
        kept += HOST_CA_CONF_BEGIN
        enabledRelativePaths.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
            .forEach { kept += it }
        kept += HOST_CA_CONF_END
        return kept.joinToString("\n") + "\n"
    }
}
