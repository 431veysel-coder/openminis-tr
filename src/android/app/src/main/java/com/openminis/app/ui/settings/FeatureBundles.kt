package com.openminis.app.ui.settings

/**
 * [T-feature-hub] Özellik Merkezi'nin kontrol panosu mantığı — saf Kotlin.
 *
 * Arama, kategori filtresi, toplu aç/kapa planı, ön ayar demetleri
 * ("Gizlilik", "Geliştirme" gibi) ve değişiklik özeti.
 */
data class FeatureToggle(
    val id: String,
    val title: String,
    val description: String = "",
    val category: String = "Genel",
    val on: Boolean = false,
    val switchable: Boolean = true,
    val route: String? = null,
)

/** Ön ayar demeti: bir tıkla açılacak/kapalı kalacak özellikler. id'ler FeatureRegistry.ALL ile birebir eşleşir (FeatureHubTest doğrular). */
data class FeatureBundle(
    val id: String,
    val title: String,
    val description: String,
    val enable: List<String>,
    val disable: List<String> = emptyList(),
)

object FeatureHub {

    /** Demetler — her biri kimlikle tanımlı; bilinmeyen id sessizce atlanır. */
    val BUNDLES: List<FeatureBundle> = listOf(
        FeatureBundle(
            id = "privacy", title = "Gizlilik öncelikli",
            description = "Ağ tabanlı yardımcı özellikleri kapatır, yerel çalışanları korur.",
            enable = emptyList(),
            disable = listOf("live_screen", "live_intervention"),
        ),
        FeatureBundle(
            id = "power", title = "Güç tasarrufu",
            description = "Arka plan tetikleyicileri ve yüksek yenileme oranını kapatır.",
            enable = listOf("pause_on_screen_off", "fold_ai_process"),
            disable = listOf("live_screen", "live_intervention"),
        ),
        FeatureBundle(
            id = "developer", title = "Geliştirici",
            description = "Sandbox, kök/Shizuku hata ayıklama ve ayrıntılı günlükler.",
            enable = listOf("terminal_lanes", "design_mode", "evolution", "git_panel", "fleet"),
            disable = emptyList(),
        ),
    )

    /** Arama + kategori + yalnız-açık filtresi. */
    fun filter(
        features: List<FeatureToggle>,
        query: String = "",
        category: String? = null,
        onlyOn: Boolean = false,
    ): List<FeatureToggle> {
        val q = query.trim().lowercase()
        return features.filter { f ->
            (category == null || f.category == category) &&
                (!onlyOn || f.on) &&
                (q.isEmpty() || f.title.lowercase().contains(q) || f.description.lowercase().contains(q) || f.id.contains(q))
        }
    }

    /** Kategori başlıkları kullanım sıklığına göre. */
    fun categories(features: List<FeatureToggle>): List<String> =
        features.groupingBy { it.category }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }

    /**
     * Toplu değişiklik planı: istenen duruma göre yalnızca gerçekten değişmesi
     * gereken id'ler. Zaten o durumda olanlar ve değiştirilemezler atlanır.
     */
    fun planBulk(features: List<FeatureToggle>, ids: Collection<String>, turnOn: Boolean): List<String> =
        ids.distinct().filter { id ->
            val f = features.firstOrNull { it.id == id } ?: return@filter false
            f.switchable && f.on != turnOn
        }

    /** Demetin planı: önce enable sonra disable; çakışan id'de disable kazanır. */
    fun planBundle(features: List<FeatureToggle>, bundle: FeatureBundle): List<Pair<String, Boolean>> {
        val known = features.associateBy { it.id }
        val disable = bundle.disable.filter { id -> known[id]?.switchable == true }
        val on = bundle.enable.filter { id -> known[id]?.switchable == true && id !in disable }
        return on.map { it to true } + disable.map { it to false }
    }

    /** Değişiklik özeti: "3 açıldı, 1 kapatıldı". */
    fun describePlan(planned: List<Pair<String, Boolean>>): String {
        val on = planned.count { it.second }
        val off = planned.size - on
        return when {
            planned.isEmpty() -> "Değişiklik yok"
            off == 0 -> "$on açılacak"
            on == 0 -> "$off kapatılacak"
            else -> "$on açıldı, $off kapatıldı"
        }
    }

    /** Kategori bazında açık/toplam: [(kategori, açık, toplam)]. */
    fun coverage(features: List<FeatureToggle>): List<Triple<String, Int, Int>> =
        features.groupBy { it.category }
            .map { (cat, list) -> Triple(cat, list.count { it.on }, list.size) }
            .sortedByDescending { it.second.toDouble() / it.third }
}
