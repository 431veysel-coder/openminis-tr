package com.openminis.app.miniapp.platform

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [T-miniapp-ecosystem] Sözleşme testleri: exports/requires/contributes
 * ayrıştırma, semver, bağımlılık çözümü, hub arama/sıralama ve açma engelleri.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MiniAppEcosystemTest {

    private fun manifest(
        id: String,
        version: String = "1.0.0",
        extra: JSONObject = JSONObject(),
    ): MiniAppManifest = MiniAppManifest.parse(
        JSONObject()
            .put("id", id)
            .put("name", id.replace('-', ' ').uppercase())
            .put("version", version)
            .put("category", "Araç")
            .apply { extra.keys().forEach { k -> put(k, extra.get(k)) } }
    )

    private fun rec(
        m: MiniAppManifest,
        enabled: Boolean = true,
        favoriteAtMs: Long = 0L,
        lastOpenedAtMs: Long = 0L,
        installedAtMs: Long = 1000L,
    ) = MiniAppPlatformStore.Record(
        manifest = m, enabled = enabled, favoriteAtMs = favoriteAtMs,
        lastOpenedAtMs = lastOpenedAtMs, installedAtMs = installedAtMs,
    )

    @Test
    fun exports_parsed_and_validated() {
        val m = manifest(
            "hesap", extra = JSONObject().put(
                "exports",
                org.json.JSONArray().put(
                    JSONObject().put("id", "topla").put("title", "Topla").put("async", true)
                        .put("params", org.json.JSONArray().put(JSONObject().put("name", "a").put("type", "number").put("required", true)))
                ),
            ),
        )
        val e = m.ecoExports.single()
        assertEquals("topla", e.id)
        assertTrue(e.async)
        assertEquals("number", e.params.single().type)
        assertTrue(e.params.single().required)
        assertTrue(m.validate().isEmpty())
    }

    @Test
    fun export_referencing_missing_permission_is_rejected() {
        val m = manifest(
            "hesap", extra = JSONObject().put(
                "exports",
                org.json.JSONArray().put(JSONObject().put("id", "oku").put("permission", "storage")),
            ),
        )
        assertTrue(m.validate().any { it.contains("storage") })
    }

    @Test
    fun duplicate_export_ids_are_rejected() {
        val (list, errs) = MiniAppEcosystem.parseExports(
            JSONObject().put(
                "exports",
                org.json.JSONArray()
                    .put(JSONObject().put("id", "a1"))
                    .put(JSONObject().put("id", "a1")),
            )
        )
        assertEquals(1, list.size)
        assertTrue(errs.any { it.contains("yinelenen") })
    }

    @Test
    fun semver_compare_and_satisfies() {
        assertEquals(0, MiniAppEcosystem.compareVersions("1.2.3", "1.2.3"))
        assertTrue(MiniAppEcosystem.compareVersions("1.10.0", "1.2.0") > 0)
        assertTrue(MiniAppEcosystem.compareVersions("2.0.0", "1.9.9") > 0)
        assertTrue(MiniAppEcosystem.satisfies("1.2.0", "1.2.0"))
        assertFalse(MiniAppEcosystem.satisfies("1.1.9", "1.2.0"))
    }

    @Test
    fun missing_requirements_reports_absent_and_outdated() {
        val dep = manifest("veri-deposu", version = "1.0.0")
        val consumer = manifest(
            "rapor", extra = JSONObject().put(
                "requires",
                org.json.JSONArray()
                    .put(JSONObject().put("id", "veri-deposu").put("minVersion", "2.0.0"))
                    .put(JSONObject().put("id", "olmayan").put("optional", true)),
            ),
        )
        val missing = MiniAppEcosystem.missingRequirements(rec(consumer), listOf(rec(consumer), rec(dep)))
        assertEquals(listOf("veri-deposu"), missing.map { it.id })
        // bağımlılık yükselince eksik kalmaz
        val fresh = manifest("veri-deposu", version = "2.1.0")
        assertTrue(MiniAppEcosystem.missingRequirements(rec(consumer), listOf(rec(consumer), rec(fresh))).isEmpty())
    }

    @Test
    fun providers_only_expose_enabled_apps() {
        val a = manifest("hesap", extra = JSONObject().put(
            "exports", org.json.JSONArray().put(JSONObject().put("id", "topla")),
        ))
        assertEquals(1, MiniAppEcosystem.providers(listOf(rec(a)), "topla").size)
        assertTrue(MiniAppEcosystem.providers(listOf(rec(a, enabled = false)), "topla").isEmpty())
    }

    @Test
    fun query_favorites_first_then_recent() {
        val a = manifest("a", extra = JSONObject().put("category", "Araç"))
        val b = manifest("b", extra = JSONObject().put("category", "Oyun"))
        val c = manifest("c", extra = JSONObject().put("category", "Araç"))
        val list = listOf(
            rec(a, lastOpenedAtMs = 500),
            rec(b, favoriteAtMs = 10, lastOpenedAtMs = 1),
            rec(c, lastOpenedAtMs = 900),
        )
        val sorted = MiniAppEcosystem.query(list).map { it.manifest.id }
        assertEquals(listOf("b", "c", "a"), sorted)
        assertEquals(listOf("c", "a"), MiniAppEcosystem.query(list, category = "Araç").map { it.manifest.id })
        assertEquals(listOf("c"), MiniAppEcosystem.query(list, text = "C").map { it.manifest.id })
        assertEquals(listOf("b"), MiniAppEcosystem.query(list, text = "oyun").map { it.manifest.id })
    }

    @Test
    fun open_blockers_lists_disabled_missing_dependency_and_pending_permission() {
        val dep = manifest("dep", version = "1.0.0")
        val consumer = manifest(
            "consumer", extra = JSONObject().put(
                "permissions", org.json.JSONArray().put("clipboard").put("notification")
            ).put(
                "requires", org.json.JSONArray().put(JSONObject().put("id", "dep").put("minVersion", "3.0.0"))
            ),
        )
        val blockers = MiniAppEcosystem.openBlockers(
            rec(consumer, enabled = false),
            listOf(rec(consumer), rec(dep)),
            setOf("clipboard"),
        )
        assertTrue(blockers.any { it.contains("kapalı") })
        assertTrue(blockers.any { it.contains("dep >= 3.0.0") })
        assertTrue(blockers.any { it.contains("notification") })
        assertFalse(blockers.any { it.contains("clipboard") })
    }

    @Test
    fun contributions_filtered_by_kind() {
        val a = manifest("sohbet", extra = JSONObject().put(
            "contributes",
            org.json.JSONArray()
                .put(JSONObject().put("kind", "command").put("id", "gonder").put("title", "Gönder"))
                .put(JSONObject().put("kind", "chatCard").put("id", "ozet").put("title", "Özet")),
        ))
        val all = MiniAppEcosystem.contributions(listOf(rec(a)))
        assertEquals(2, all.size)
        assertEquals(listOf("gonder"), MiniAppEcosystem.contributions(listOf(rec(a)), "command").map { it.second.id })
    }

    @Test
    fun categories_ordered_by_count() {
        val list = listOf(
            rec(manifest("a", extra = JSONObject().put("category", "Oyun"))),
            rec(manifest("b", extra = JSONObject().put("category", "Araç"))),
            rec(manifest("c", extra = JSONObject().put("category", "Araç"))),
        )
        assertEquals(listOf("Araç", "Oyun"), MiniAppEcosystem.categories(list))
    }

    @Test
    fun call_guard_decides_permission_cycle_and_depth() {
        val dep = manifest("veri", extra = JSONObject().put(
            "exports", org.json.JSONArray().put(JSONObject().put("id", "oku").put("permission", "clipboard")),
        ))
        val apps = listOf(rec(dep))
        // izin yok → PERMISSION
        assertEquals(CallDecision.PERMISSION, MiniAppCallGuard.decide("cagiran", "oku", apps, emptySet()).first)
        // izin var → OK
        assertEquals(CallDecision.OK, MiniAppCallGuard.decide("cagiran", "oku", apps, setOf("clipboard")).first)
        // kendini çağırma
        assertEquals(CallDecision.SELF, MiniAppCallGuard.decide("veri", "oku", apps, setOf("clipboard")).first)
        // yığın döngüsü
        assertEquals(CallDecision.CYCLE, MiniAppCallGuard.decide("cagiran", "oku", apps, setOf("clipboard"), stack = listOf("oku")).first)
        // derinlik sınırı
        assertEquals(CallDecision.DEPTH, MiniAppCallGuard.decide("cagiran", "oku", apps, setOf("clipboard"), depth = MiniAppCallGuard.MAX_DEPTH).first)
        // hiç yok
        assertEquals(CallDecision.NOT_FOUND, MiniAppCallGuard.decide("cagiran", "yok", apps, emptySet()).first)
    }

    @Test
    fun call_guard_marks_suspended_provider() {
        val dep = manifest("veri", extra = JSONObject().put(
            "exports", org.json.JSONArray().put(JSONObject().put("id", "oku")),
        ))
        val suspended = MiniAppPlatformStore.Record(manifest = dep, enabled = true, suspended = true)
        assertEquals(CallDecision.SUSPENDED, MiniAppCallGuard.decide("cagiran", "oku", listOf(suspended), emptySet()).first)
    }
}
