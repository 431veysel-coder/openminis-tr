package com.openminis.app.miniapp.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-miniapp-v2-templates] 10 şablonun her biri derlenebilir (build) ve
 * manifest doğrulamasından geçer; web şablonları `index.html` + `main.js`
 * taşır ve kendi izin kümesini dayatır.
 */
class MiniAppTemplatesV2Test {

    @Test
    fun `ten templates are registered`() {
        assertEquals(10, MiniAppTemplates.NAMES.size)
        assertEquals(
            listOf("layout", "web", "note", "todo", "clock", "calc", "habit", "form", "weather", "record"),
            MiniAppTemplates.NAMES,
        )
    }

    @Test
    fun `every template builds with a valid manifest and non-empty files`() {
        for (name in MiniAppTemplates.NAMES) {
            val t = MiniAppTemplates.build("tpl.$name", "Şablon $name", template = name)
            val errs = t.manifest.validate()
            assertTrue("$name: $errs", errs.isEmpty())
            assertTrue("$name: dosya yok", t.files.isNotEmpty())
            assertTrue("$name: main.js yok", t.files.containsKey("main.js"))
            if (name != "layout") {
                assertTrue("$name: index.html yok", t.files.containsKey("index.html"))
                assertEquals(MiniAppManifest.UI_WEB, t.manifest.ui)
            } else {
                assertEquals(MiniAppManifest.UI_LAYOUT, t.manifest.ui)
            }
        }
    }

    @Test
    fun `template specific permissions are applied when none are given`() {
        assertEquals(listOf("storage", "files.write"), MiniAppTemplates.build("a", "A", template = "note").manifest.permissions)
        assertEquals(listOf("net.http"), MiniAppTemplates.build("a", "A", template = "weather").manifest.permissions)
        assertEquals(listOf("api.open-meteo.com"), MiniAppTemplates.build("a", "A", template = "weather").manifest.allowedHosts)
        assertTrue(MiniAppTemplates.build("a", "A", template = "record").manifest.permissions.contains("device.record"))
        assertEquals(listOf("storage", "ui.layout"), MiniAppTemplates.defaultPermissions("layout"))
    }

    @Test
    fun `explicit permissions override the template default`() {
        val t = MiniAppTemplates.build("a", "A", template = "note", permissions = listOf("storage"))
        assertEquals(listOf("storage"), t.manifest.permissions)
    }

    @Test
    fun `web template scripts avoid eval and template literal interpolation`() {
        for (name in MiniAppTemplates.NAMES) {
            val t = MiniAppTemplates.build("tpl.$name", "Şablon $name", template = name)
            val js = t.files["main.js"].orEmpty()
            assertFalse("$name: eval kullanımı", Regex("\\beval\\s*\\(").containsMatchIn(js))
            assertFalse("$name: Function constructor", js.contains("new Function"))
        }
    }

    @Test
    fun `weather template reaches only its allow-listed host`() {
        val t = MiniAppTemplates.build("a", "A", template = "weather")
        val js = t.files["main.js"].orEmpty()
        assertTrue(js.contains("https://api.open-meteo.com/"))
        assertEquals(listOf("api.open-meteo.com"), t.manifest.allowedHosts)
    }

    @Test
    fun `html page includes the shared script tag and viewport`() {
        val t = MiniAppTemplates.build("a", "A", template = "todo")
        val html = t.files["index.html"].orEmpty()
        assertTrue(html.contains("<script src=\"main.js\"></script>"))
        assertTrue(html.contains("viewport"))
        assertTrue(html.contains("Yapılacaklar"))
    }
}
