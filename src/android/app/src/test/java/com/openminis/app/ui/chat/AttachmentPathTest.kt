package com.openminis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [T-chat-attachment-path] Contract for the attachment filename sanitizer
 * (sohbet-penceresi-atolye, Faz 0.4).
 *
 * The composer stores every picked file under the session's `uploads/`
 * directory with `uniqueUploadFileNameIn`. A user-picked display name is
 * attacker-controlled (the file manager can hand out anything), so the
 * on-disk name must never contain a directory component, a control char or
 * one of the two directory-only names. These tests pin the sanitizer and
 * the collision suffix.
 */
class AttachmentPathTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `plain name is kept as is`() {
        assertEquals("photo.png", sanitizeUploadFileName("photo.png"))
    }

    @Test
    fun `unix path is reduced to its file name`() {
        assertEquals("passwd", sanitizeUploadFileName("../../etc/passwd"))
        assertEquals("x.csv", sanitizeUploadFileName("/var/minis/workspace/x.csv"))
    }

    @Test
    fun `windows path is reduced to its file name`() {
        assertEquals("cmd.exe", sanitizeUploadFileName("..\\..\\windows\\cmd.exe"))
    }

    @Test
    fun `mixed separators take the last component`() {
        assertEquals("file.txt", sanitizeUploadFileName("a\\b/c\\file.txt"))
    }

    @Test
    fun `empty and blank names fall back to image jpg`() {
        assertEquals("image.jpg", sanitizeUploadFileName(""))
        assertEquals("image.jpg", sanitizeUploadFileName("   "))
        assertEquals("image.jpg", sanitizeUploadFileName("/"))
    }

    @Test
    fun `directory-only names are refused`() {
        assertEquals("image.jpg", sanitizeUploadFileName("."))
        assertEquals("image.jpg", sanitizeUploadFileName(".."))
        assertEquals("image.jpg", sanitizeUploadFileName("a/.."))
    }

    @Test
    fun `spaces and control characters become underscores`() {
        assertEquals("my_file.jpg", sanitizeUploadFileName("my file.jpg"))
        assertEquals("a_b.txt", sanitizeUploadFileName("a\u0000b.txt"))
        assertEquals("a_b.txt", sanitizeUploadFileName("a\nb.txt"))
    }

    @Test
    fun `non ascii letters become underscores`() {
        assertEquals("foto_raf.jpg", sanitizeUploadFileName("fotoğraf.jpg"))
        assertEquals("_.png", sanitizeUploadFileName("\u00fc.png"))
    }

    @Test
    fun `dotfiles keep their leading dot`() {
        assertEquals(".nomedia", sanitizeUploadFileName(".nomedia"))
    }

    @Test
    fun `collision appends a counter before the extension`() {
        val dir = tmp.newFolder("uploads")
        File(dir, "photo.png").writeText("a")
        assertEquals("photo_1.png", uniqueUploadFileNameIn(dir, "photo.png"))
        File(dir, "photo_1.png").writeText("b")
        assertEquals("photo_2.png", uniqueUploadFileNameIn(dir, "photo.png"))
    }

    @Test
    fun `collision on a name without extension appends a bare counter`() {
        val dir = tmp.newFolder("uploads2")
        File(dir, "notes").writeText("a")
        assertEquals("notes_1", uniqueUploadFileNameIn(dir, "notes"))
    }

    @Test
    fun `free name is used without a counter`() {
        val dir = tmp.newFolder("uploads3")
        assertEquals("photo.png", uniqueUploadFileNameIn(dir, "photo.png"))
    }

    @Test
    fun `traversal name lands inside the target directory`() {
        val dir = tmp.newFolder("uploads4")
        val name = uniqueUploadFileNameIn(dir, "../../../../etc/passwd")
        val file = File(dir, name)
        assertEquals(dir.canonicalPath, file.parentFile.canonicalPath)
        assertEquals("passwd", name)
    }
}
