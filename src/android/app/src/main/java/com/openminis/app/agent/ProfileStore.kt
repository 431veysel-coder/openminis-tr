package com.openminis.app.agent

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.repository.MultiAgentModelAssignment
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * [T-profiles] Çoklu profil: her profil bir "kimlik paketi"dir —
 *   - SOUL.md (kişilik + ad),
 *   - ekip/rol → model atamaları (role_model_entry_ids),
 *   - meta (ad, oluşturma).
 *
 * Kullanıcı profiller arasında geçiş yapar; geçişte mevcut aktif durum
 * profilin kendi klasörüne kaydedilir, hedef profilin SOUL.md'si aktif SOUL
 * dosyasına, rol model atamaları da ayar deposuna yazılır. Böylece farklı
 * kimlikler (ör. "Kişisel Asistan", "Piyasa Ekibi", "Kod Ajanı") birbirine
 * karışmadan yaşar.
 */
object ProfileStore {
    private const val PREFS = "profiles_prefs"
    private const val KEY_ACTIVE = "active_id"
    private const val ROOT_SUBDIR = "minis-global/profiles"
    private const val FILE_META = "profile.json"
    private const val FILE_SOUL = "SOUL.md"

    data class Profile(
        val id: String,
        val name: String,
        val createdAt: Long,
        val active: Boolean,
        val hasSoul: Boolean,
    )

    private fun root(context: Context): File =
        File(context.filesDir, ROOT_SUBDIR).apply { mkdirs() }

    private fun dir(context: Context, id: String): File = File(root(context), id)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun activeId(context: Context): String? = prefs(context).getString(KEY_ACTIVE, null)

    /** Aktif profil yoksa ilk profili mevcut durumdan oluşturur. */
    fun ensureInitialized(context: Context): List<Profile> {
        val existing = list(context)
        if (existing.isNotEmpty()) return existing
        create(context, "Varsayılan")
        return list(context)
    }

    fun list(context: Context): List<Profile> {
        val active = activeId(context)
        val dirs = root(context).listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { d -> readMeta(context, d) }
            .sortedBy { it.createdAt }
            .map { it.copy(active = it.id == active) }
    }

    private fun readMeta(context: Context, d: File): Profile? {
        val metaFile = File(d, FILE_META)
        if (!metaFile.isFile) return null
        return runCatching {
            val o = JSONObject(metaFile.readText())
            Profile(
                id = d.name,
                name = o.optString("name", d.name),
                createdAt = o.optLong("createdAt", d.lastModified()),
                active = false,
                hasSoul = File(d, FILE_SOUL).isFile,
            )
        }.getOrNull()
    }

    /** Mevcut aktif durumu (SOUL + rol modelleri) belirtilen klasöre yazar. */
    private fun writeSnapshot(context: Context, id: String) {
        val d = dir(context, id).apply { mkdirs() }
        val soul = SoulStore.fileLocation(context)
        if (soul.isFile) runCatching { soul.copyTo(File(d, FILE_SOUL), overwrite = true) }
        val repo = (context.applicationContext as? MinisApp)?.multiAgentSettingsRepository
        if (repo != null) {
            runCatching {
                File(d, "role_models.json")
                    .writeText(MultiAgentModelAssignment.toJson(repo.roleModelEntryIds.value))
            }
        }
    }

    fun create(context: Context, name: String): Profile {
        val id = UUID.randomUUID().toString().take(8)
        val now = System.currentTimeMillis()
        val d = dir(context, id).apply { mkdirs() }
        File(d, FILE_META).writeText(
            JSONObject().apply {
                put("name", name.trim().ifEmpty { "Profil" })
                put("createdAt", now)
            }.toString(),
        )
        writeSnapshot(context, id)
        if (activeId(context) == null) prefs(context).edit().putString(KEY_ACTIVE, id).apply()
        return Profile(id, name, now, activeId(context) == id, File(d, FILE_SOUL).isFile)
    }

    /** Profil adını değiştir. */
    fun rename(context: Context, id: String, name: String) {
        val meta = File(dir(context, id), FILE_META)
        if (!meta.isFile) return
        runCatching {
            val o = JSONObject(meta.readText())
            o.put("name", name.trim().ifEmpty { "Profil" })
            meta.writeText(o.toString())
        }
    }

    /**
     * Aktif profili değiştir: önce mevcut aktif durum kaydedilir, sonra hedef
     * profilin SOUL.md'si ve rol model atamaları uygulanır.
     */
    fun switchTo(context: Context, id: String) {
        if (!dir(context, id).isDirectory) return
        val current = activeId(context)
        if (current != null && current != id) writeSnapshot(context, current)
        prefs(context).edit().putString(KEY_ACTIVE, id).apply()
        applySnapshot(context, id)
    }

    private fun applySnapshot(context: Context, id: String) {
        val d = dir(context, id)
        val soul = File(d, FILE_SOUL)
        if (soul.isFile) {
            runCatching {
                val target = SoulStore.fileLocation(context)
                target.parentFile?.mkdirs()
                soul.copyTo(target, overwrite = true)
                SoulStore.refreshCache(context)
            }
        }
        val roleModels = File(d, "role_models.json")
        val repo = (context.applicationContext as? MinisApp)?.multiAgentSettingsRepository
        if (roleModels.isFile && repo != null) {
            runCatching {
                val target = MultiAgentModelAssignment.fromJson(roleModels.readText())
                val currentKeys = repo.roleModelEntryIds.value.keys
                for (k in currentKeys - target.keys) repo.setRoleModelEntry(k, "")
                for ((k, v) in target) repo.setRoleModelEntry(k, v)
            }
        }
    }

    /** Sil (aktif profil silinemez; en az bir profil kalmalı). */
    fun delete(context: Context, id: String): Boolean {
        if (id == activeId(context)) return false
        if (list(context).size <= 1) return false
        return runCatching { dir(context, id).deleteRecursively() }.getOrDefault(false)
    }

    /** Aktif profili güncel durumla tazele (kullanıcı Ayarlar'a dönünce çağrılır). */
    fun saveActive(context: Context) {
        val id = activeId(context) ?: return
        writeSnapshot(context, id)
    }
}
