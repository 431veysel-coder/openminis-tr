package com.openminis.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-feature-hub] Filtre, toplu plan, demet planı ve kapsam özeti. */
class FeatureHubTest {

    private fun f(id: String, cat: String = "Genel", on: Boolean = false, switchable: Boolean = true) =
        FeatureToggle(id = id, title = id.uppercase(), description = "$id açıklaması", category = cat, on = on, switchable = switchable)

    private val features = listOf(
        f("web_search", "Ağ", on = true),
        f("telemetry", "Ağ"),
        f("auto_update_check", "Ağ"),
        f("sandbox", "Geliştirme"),
        f("debug_logs", "Geliştirme"),
        f("shizuku_layer", "Ağ", on = true),
        f("sabit", "Geliştirme", switchable = false),
        f("live_screen", "Ağ", on = true),
        f("live_intervention", "Ağ"),
        f("pause_on_screen_off", "Geliştirme"),
        f("fold_ai_process", "Geliştirme"),
    )

    @Test
    fun filter_by_query_category_and_only_on() {
        assertEquals(listOf("sandbox"), FeatureHub.filter(features, query = "SANDBOX").map { it.id })
        assertEquals(6, FeatureHub.filter(features, category = "Ağ").size)
        assertEquals(setOf("web_search", "shizuku_layer", "live_screen"), FeatureHub.filter(features, onlyOn = true).map { it.id }.toSet())
        assertTrue(FeatureHub.filter(features, query = "açıklaması", category = "Geliştirme", onlyOn = true).isEmpty())
    }

    @Test
    fun categories_ordered_by_count() {
        assertEquals("Ağ", FeatureHub.categories(features).first())
    }

    @Test
    fun plan_bulk_skips_noops_and_locked() {
        val plan = FeatureHub.planBulk(features, listOf("telemetry", "web_search", "sabit", "yok", "telemetry"), turnOn = true)
        assertEquals(listOf("telemetry"), plan)
        assertTrue(FeatureHub.planBulk(features, listOf("sabit"), turnOn = true).isEmpty())
        assertTrue(FeatureHub.planBulk(features, listOf("web_search"), turnOn = true).isEmpty())
    }

    @Test
    fun bundle_plan_skips_unknown_and_disable_wins() {
        val plan = FeatureHub.planBundle(features, FeatureHub.BUNDLES.first { it.id == "privacy" })
        assertTrue(plan.any { it.second == false })
        assertTrue(plan.none { it.first == "sabit" })
        val power = FeatureHub.planBundle(features, FeatureHub.BUNDLES.first { it.id == "power" })
        assertTrue(power.any { it.first == "pause_on_screen_off" && it.second })
        assertTrue(power.any { it.first == "fold_ai_process" && it.second })
        val contradicting = FeatureBundle("x", "X", "", enable = listOf("telemetry", "yok"), disable = listOf("telemetry"))
        assertEquals(listOf("telemetry" to false), FeatureHub.planBundle(features, contradicting))
    }

    @Test
    fun describe_plan_and_coverage() {
        assertEquals("Değişiklik yok", FeatureHub.describePlan(emptyList()))
        assertEquals("2 açılacak", FeatureHub.describePlan(listOf("a" to true, "b" to true)))
        assertEquals("1 kapatılacak", FeatureHub.describePlan(listOf("a" to false)))
        assertEquals("1 açıldı, 1 kapatıldı", FeatureHub.describePlan(listOf("a" to true, "b" to false)))
        val cov = FeatureHub.coverage(features)
        assertEquals("Ağ", cov.first().first)
        assertTrue(cov.first().second >= 1)
    }

    @Test
    fun bundles_reference_real_registry_ids() {
        val ids = FeatureRegistry.ALL.map { it.id }.toSet()
        FeatureHub.BUNDLES.forEach { b ->
            (b.enable + b.disable).forEach { id ->
                assertTrue("demet '${b.id}' bilinmeyen id içeriyor: $id", id in ids)
            }
        }
    }

    @Test
    fun defaultOn_matches_registry_contract() {
        // Varsayılan açık olanlar bilinen üçlüdür (subagent_bar, floating_toolbar, mic_button)
        val onByDefault = FeatureRegistry.ALL.filter { it.defaultOn }.map { it.id }.toSet()
        assertTrue(onByDefault.containsAll(setOf("subagent_bar", "floating_toolbar", "mic_button")))
        assertTrue(FeatureRegistry.ALL.none { !it.switchable && it.defaultOn })
    }

    @Test
    fun bulk_plan_turns_everything_off_and_back_on() {
        val toggles = FeatureRegistry.ALL.map {
            FeatureToggle(it.id, "", "", "", on = it.defaultOn, switchable = it.switchable, route = it.route)
        }
        val on = FeatureHub.planBulk(toggles, toggles.map { it.id }, true)
        assertTrue(on.isNotEmpty())
        val allOn = toggles.map { it.copy(on = true) }
        assertTrue(FeatureHub.planBulk(allOn, allOn.map { it.id }, true).isEmpty())
        assertTrue(FeatureHub.planBulk(allOn, allOn.map { it.id }, false).size == allOn.count { it.switchable })
    }
}
