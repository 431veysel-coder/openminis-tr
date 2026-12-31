package com.openminis.app.git

import org.eclipse.jgit.api.errors.InvalidTagNameException
import org.eclipse.jgit.lib.Constants
import java.io.File

/**
 * [T-git-03-refs] Git paneli Faz 4 — etiketler, uzak adres değiştirme ve
 * `fetch` (yalnız uzaktan okuma; hiçbir şeyi ileri itmez).
 *
 * Tüm fonksiyonlar senkron, dönüş `null` = başarı ya da hata metni.
 */
object GitHostRepoRefs {

    data class TagRef(val name: String, val target: String, val annotated: Boolean)

    /** Etiketler (hafif + açıklamalı), ada göre sıralı. */
    fun tags(dir: File): List<TagRef> = runCatching {
        val git = GitHostRepo.open(dir) ?: return emptyList()
        git.use { g ->
            val repo = g.repository
            val out = ArrayList<TagRef>()
            repo.refDatabase.getRefsByPrefix(Constants.R_TAGS)?.forEach { ref ->
                val peeled: String = runCatching {
                    repo.refDatabase.peel(ref)?.objectId?.name ?: ref.objectId.name
                }.getOrDefault(ref.objectId.name)
                out += TagRef(
                    name = ref.name.removePrefix(Constants.R_TAGS),
                    target = peeled.take(7),
                    annotated = ref.isPeeled || ref.peeledObjectId != null,
                )
            }
            out.sortedBy { it.name }
        }
    }.getOrDefault(emptyList())

    /** Yeni etiket; `message` boşsa hafif, doluysa açıklamalı (annotated). */
    fun createTag(dir: File, name: String, message: String): String? {
        val git = GitHostRepo.open(dir) ?: return "not a git repository"
        return try {
            git.use { g ->
                val cmd = g.tag().setName(name)
                if (message.isNotBlank()) cmd.setAnnotated(true).setMessage(message).call()
                else cmd.call()
            }
            null
        } catch (e: InvalidTagNameException) {
            "geçersiz etiket adı: $name"
        } catch (e: Exception) {
            e.message ?: "etiket oluşturulamadı"
        }
    }

    /** `remote.origin.url` (pushurl varsa o) değerini değiştirir. */
    fun setRemote(dir: File, url: String): String? {
        val git = GitHostRepo.open(dir) ?: return "not a git repository"
        return try {
            git.use { g ->
                val cfg = g.repository.config
                val name = cfg.getSubsections("remote").firstOrNull() ?: "origin"
                cfg.setString("remote", name, "url", url)
                cfg.save()
            }
            null
        } catch (e: Exception) {
            e.message ?: "uzak adres yazılamadı"
        }
    }

    /** `git fetch origin` — uzaktan okur, yerel dalı ilerletmez. */
    fun fetch(dir: File): String? {
        val git = GitHostRepo.open(dir) ?: return "not a git repository"
        return try {
            git.use { g ->
                val cfg = g.repository.config
                val remote = cfg.getSubsections("remote").firstOrNull() ?: "origin"
                g.fetch().setRemote(remote).call()
                null
            }
        } catch (e: Exception) {
            e.message ?: "fetch başarısız"
        }
    }
}
