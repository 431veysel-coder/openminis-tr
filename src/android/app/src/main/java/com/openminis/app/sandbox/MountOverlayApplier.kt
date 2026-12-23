package com.openminis.app.sandbox

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.security.auth.x500.X500Principal
import java.security.cert.X509Certificate
import java.security.KeyStore

/**
 * [T-rootfs-overlay] Extracted from RootfsManager.applyDefaultMountOverlay.
 * Handles the default_mount asset overlay, Ubuntu guest config, CA bundle injection,
 * EXTERNALLY-MANAGED marker removal, and minis-mcp-cli lib read-only locking.
 * Single responsibility: apply the overlay once per app version.
 */
class MountOverlayApplier(
    private val context: Context,
    private val rootfsDir: File,
    private val appVersionStamp: String,
) {

    private val assetManager: AssetManager = context.assets
    private val TAG = "MountOverlayApplier"

    companion object {
        const val DEFAULT_MOUNT_ASSET = "default_mount"
        const val STAMP_FILE = "var/minis/.default-mount-overlay-stamp"
        private val OVERLAY_SKIP_IF_BAK = setOf(
            "etc/apt/sources.list",
            "etc/apt/sources.list.d/ubuntu.sources",
            "etc/pip.conf",
            "etc/npmrc",
        )
        private val HOST_CA_DIRS = arrayOf(
            "/apex/com.android.conscrypt/cacerts",
            "/system/etc/security/cacerts",
        )
        private val BIN_DIRS = setOf(
            "bin/", "sbin/", "usr/bin/", "usr/sbin/", "usr/local/bin/", "usr/local/sbin/"
        )
    }

    /** Apply the overlay if not already stamped for this app version. */
    suspend fun apply(): OverlayResult = withContext(Dispatchers.IO) {
        if (!rootfsDir.exists()) {
            return@withContext OverlayResult(success = false, message = "rootfs missing", fileCount = 0)
        }

        val rootEntries = try {
            assetManager.list(DEFAULT_MOUNT_ASSET)
        } catch (t: Throwable) {
            null
        }
        if (rootEntries.isNullOrEmpty()) {
            return@withContext OverlayResult(success = false, message = "no default_mount assets", fileCount = 0)
        }

        val stamp = File(rootfsDir, STAMP_FILE)
        val expected = "v=$appVersionStamp"
        if (stamp.isFile && runCatching { stamp.readText().trim() == expected }.getOrDefault(false)) {
            return@withContext OverlayResult(success = true, message = "already applied for $expected", fileCount = 0, skipped = true)
        }

        val startNs = System.nanoTime()
        var fileCount = 0
        try {
            fileCount = copyAssetDir(DEFAULT_MOUNT_ASSET, rootfsDir)
            ensureCaHookExecutable()
            configureUbuntuGuest()
            injectHostCaBundle()
        } catch (t: Throwable) {
            return@withContext OverlayResult(success = false, message = "overlay failed: ${t.message}", fileCount = 0)
        }

        val markerRemoved = removeExternallyManagedMarker()
        val lockedCount = lockMcpCliLibReadOnly()

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        // Stamp only AFTER success
        runCatching {
            stamp.parentFile?.mkdirs()
            stamp.writeText(expected)
        }
        OverlayResult(
            success = true,
            message = String.format("Done. %d file(s), %d markers removed, %d locked in %.1fms",
                fileCount, markerRemoved, lockedCount, elapsedMs),
            fileCount = fileCount,
        )
    }

    /** Configure Ubuntu guest basics: disable amd64 sources, ensure hosts, ensure tmp dirs. */
    private fun configureUbuntuGuest() {
        val deb822 = File(rootfsDir, "etc/apt/sources.list.d/ubuntu.sources")
        if (deb822.exists()) {
            val disabled = File(rootfsDir, "etc/apt/sources.list.d/ubuntu.sources.disabled")
            if (disabled.exists()) disabled.delete()
            if (!deb822.renameTo(disabled)) deb822.delete()
        }
        val hosts = File(rootfsDir, "etc/hosts")
        if (!hosts.exists() || hosts.length() < 8) {
            hosts.parentFile?.mkdirs()
            hosts.writeText("127.0.0.1 localhost\n::1 localhost ip6-localhost ip6-loopback\n")
        }
        File(rootfsDir, "tmp").mkdirs()
        File(rootfsDir, "var/tmp").mkdirs()
    }

    /** Ensure the CA dedup hook is executable. */
    private fun ensureCaHookExecutable() {
        val hook = File(rootfsDir, "etc/ca-certificates/update.d/minis-dedup")
        if (hook.isFile) hook.setExecutable(true, false)
    }

    /** Inject host CA bundle into guest trust store. */
    private fun injectHostCaBundle() {
        val guestCerts = File(rootfsDir, "etc/ssl/certs")
        guestCerts.mkdirs()

        val androidPems = LinkedHashMap<String, String>()
        try {
            val ks = KeyStore.getInstance("AndroidCAStore")
            ks.load(null)
            val aliases = ks.aliases()
            while (aliases.hasMoreElements()) {
                val cert = ks.getCertificate(aliases.nextElement()) as? X509Certificate ?: continue
                val fp = CaBundle.fingerprintDer(cert.encoded)
                if (fp in androidPems) continue
                val block = StringBuilder()
                CaBundle.appendPem(block, cert)
                androidPems[fp] = block.toString()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "[CA] AndroidCAStore export failed: ${t.message}")
        }

        var source = "AndroidCAStore"
        if (androidPems.size < 8) {
            for (dirPath in HOST_CA_DIRS) {
                val dir = File(dirPath)
                val extra = CaBundle.loadPemsFromHostDir(dir) ?: continue
                var added = 0
                for (block in CaBundle.parsePemBlocks(extra)) {
                    val fp = CaBundle.fingerprintPem(block) ?: continue
                    if (androidPems.putIfAbsent(fp, block) == null) added++
                }
                CaBundle.copyHashFiles(dir, guestCerts)
                source = dirPath
                if (added > 0) {
                    Log.i(TAG, "[CA] merged $added unique certs from $dirPath (total=${androidPems.size})")
                }
                if (androidPems.size >= 8) break
            }
        } else {
            for (dirPath in HOST_CA_DIRS) {
                if (CaBundle.copyHashFiles(File(dirPath), guestCerts) > 0) break
            }
        }

        if (androidPems.isEmpty()) {
            Log.w(TAG, "[CA] host bundle empty")
            return
        }

        val mozillaPems = CaBundle.loadPemsFromTree(
            File(rootfsDir, "usr/share/ca-certificates"),
            excludeDirNames = setOf("minis-android"),
        )
        val mozillaFp = HashSet<String>(mozillaPems.size)
        for (block in mozillaPems) {
            CaBundle.fingerprintPem(block)?.let { mozillaFp.add(it) }
        }
        val extraFps = if (mozillaFp.isEmpty()) androidPems.keys else androidPems.keys.filter { it !in mozillaFp }

        val out = File(rootfsDir, "etc/ssl/certs/ca-certificates.crt")
        out.parentFile?.mkdirs()
        out.outputStream().use { os ->
            for (fp in extraFps) os.write(androidPems[fp]?.toByteArray(Charsets.UTF_8) ?: ByteArray(0))
            for (block in mozillaPems) os.write(block.toByteArray())
        }
        Log.i(TAG, "[CA] bundle written: ${extraFps.size} extra + ${mozillaPems.size} mozilla = ${extraFps.size + mozillaPems.size}")
    }

    /** Remove PEP 668 EXTERNALLY-MANAGED markers from python3 dirs. */
    private fun removeExternallyManagedMarker(): Int {
        val usrLib = File(rootfsDir, "usr/lib")
        val children = usrLib.listFiles() ?: return 0
        var removed = 0
        for (entry in children) {
            if (!entry.name.startsWith("python3")) continue
            val marker = File(entry, "EXTERNALLY-MANAGED")
            if (marker.exists() && marker.delete()) {
                removed++
            }
        }
        return removed
    }

    /** Lock minis-mcp-cli lib subtree read-only (dirs 0555, files 0444). */
    private fun lockMcpCliLibReadOnly(): Int {
        val libDir = File(rootfsDir, "usr/local/lib/minis-mcp-cli")
        if (!libDir.isDirectory) return 0
        var count = 0
        for (f in libDir.walkBottomUp()) {
            f.setWritable(false, false)
            f.setReadable(true, false)
            if (f.isDirectory) f.setExecutable(true, false)
            count++
        }
        return count
    }

    /** Recursively copy assets into rootfs. Files under bin/ dirs get execute bit. */
    private fun copyAssetDir(assetPath: String, targetBase: File, prefix: String = ""): Int {
        val entries = assetManager.list(assetPath) ?: return 0
        if (entries.isEmpty()) {
            if (prefix in OVERLAY_SKIP_IF_BAK && File(targetBase, "$prefix.bak").exists()) {
                return 0
            }
            val dest = File(targetBase, prefix)
            dest.parentFile?.mkdirs()
            dest.parentFile?.setWritable(true, true)
            if (dest.exists()) dest.setWritable(true, true)
            assetManager.open(assetPath).use { input ->
                dest.outputStream().use { out -> input.copyTo(out) }
            }
            if (isUnderBinDir(prefix)) dest.setExecutable(true, false)
            return 1
        }
        var count = 0
        for (entry in entries) {
            val newPrefix = if (prefix.isEmpty()) entry else "$prefix/$entry"
            count += copyAssetDir("$assetPath/$entry", targetBase, newPrefix)
        }
        return count
    }

    private fun isUnderBinDir(path: String): Boolean =
        BIN_DIRS.any { path.startsWith(it) }

    data class OverlayResult(
        val success: Boolean,
        val message: String,
        val fileCount: Int,
        val skipped: Boolean = false,
    )
}