package com.openminis.app.tools

/**
 * [T-supervisor-triage] Supervisor deseninin triyaj ve sentez uçları.
 *
 * Supervisor-Worker döngüsü (spec: docs/superpowers/specs/2026-10-24-supervisor-worker-loop-design.md)
 * ilk turda doğrudan worker'a talimat yazıyordu; hedefin hangi playbook/ekip/role
 * ait olduğunu seçmek supervisor'ın sezgisine kalıyordu. Burada hedef metni
 * deterministik olarak bir playbook'a eşlenir, ekip ve model kademesi önerilir;
 * alt görev sonuçları da [SupervisorSynthesis] ile tek tutarlı yanıta çevrilir.
 *
 * Playbook kimlikleri `minis_tools/teamwork.py` PLAYBOOKS tablosuyla aynıdır —
 * çatal iki tarafta aynı adı arar (`minis-team triage --json` ile karşılaştırılabilir).
 */
object SupervisorTriage {

    data class Playbook(
        val id: String,
        val title: String,
        val team: String,
        val roles: List<String>,
        val complexity: Int,
        val keywords: List<String>,
        val voting: Boolean = false,
    )

    data class Route(
        val playbookId: String,
        val title: String,
        val team: String,
        val roles: List<String>,
        val difficulty: Int,
        val tier: String,
        val needsCouncil: Boolean,
        val needsDebate: Boolean,
        val needsSynthesis: Boolean,
        val synthesisRole: String = SYNTHESIZER_ROLE,
    ) {
        /** Supervisor'ın ilk tur prompt'una eklenen tek paragraf (CJK kaçışı: ui/ dışı dosyalar da taranır). */
        fun hint(): String = buildString {
            append("## Routing (triage)\n")
            append("- playbook: ")
            append(playbookId)
            append(" (")
            append(title)
            append(")\n- suggested team: ")
            append(team)
            append("\n- roles: ")
            append(roles.joinToString(", "))
            append("\n- difficulty: ")
            append(difficulty)
            append("/100 -> ")
            append(tier)
            append("\n")
            if (needsCouncil || needsDebate) {
                append("- vote/debate required (")
                append(if (needsCouncil) "council" else "debate")
                append("); keep dissenting opinions\n")
            }
            if (needsSynthesis) {
                append("- merge multi-role results with the ")
                append(synthesisRole)
                append(" synthesizer into one answer\n")
            }
        }
    }

    const val SYNTHESIZER_ROLE = "Sentezci"

    /** Playbook tablosu — teamwork.py PLAYBOOKS ile aynı sıra ve anahtar kelimeler. */
    val PLAYBOOKS: List<Playbook> = listOf(
        Playbook("mobile-feature", "Mobil özellik geliştirme", "Mobil ve Platform Ekibi",
            listOf("Ürün Yöneticisi", "Arayüz Tasarımcısı", "Android Mühendisi", "Test Mühendisi"), 55,
            listOf("mobil", "android", "ios", "apk", "uygulama", "telefon", "kaydır", "bildirim", "ekran", "mobile")),
        Playbook("backend-api", "Servis / API geliştirme", "Arayüz ve Entegrasyon Ekibi",
            listOf("İş Analisti", "Yazılım Mimarı", "Mühendis", "Veritabanı Yöneticisi", "Test Mühendisi"), 60,
            listOf("api", "sunucu", "backend", "servis", "uç nokta", "endpoint", "veritabanı", "şema", "mikroservis")),
        Playbook("security-audit", "Güvenlik ve uyum denetimi", "Güvenlik ve Uyum Ekibi",
            listOf("Sızma Testi Uzmanı", "Uyum Mühendisi", "Risk Yöneticisi", "Test Mühendisi"), 70,
            listOf("güvenlik", "denetim", "sızma", "zafiyet", "cve", "yetki", "erişim", "kvkk", "uyum", "audit", "security"),
            voting = true),
        Playbook("council-decision", "Konsey kararı", "Konsey Ekibi",
            listOf("Konsey Başkanı", "Kıdemli Stratejist", "Risk ve Denetim Danışmanı",
                "Hukuk ve Etik Danışmanı", "Teknoloji Danışmanı", "Konsey Kâtibi"), 75,
            listOf("konsey", "karar", "strateji", "yatırım", "hukuk", "etik", "değerlendir", "council", "decision"),
            voting = true),
        Playbook("debate-topic", "Tartışma / münazara", "Tartışma Ekibi",
            listOf("Tartışma Başkanı", "Savunucu", "Karşı Görüş Savunucusu", "Çapraz Sorgucu",
                "Kanıt Denetçisi", "Uzlaştırıcı", "Karar Hakemi", "Tartışma Kâtibi"), 65,
            listOf("tartış", "karşı görüş", "avantaj", "dezavantaj", "lehte", "aleyhte", "münazara", "debate"),
            voting = true),
        Playbook("market-scan", "Piyasa taraması", "Piyasa Tarama ve Fırsat Ekibi",
            listOf("Piyasa Tarayıcı", "Haber Tarayıcı", "Duygu Analisti", "Kripto Piyasa Analisti",
                "Senaryo Üretici", "Tahmin Hakemi"), 55,
            listOf("piyasa", "kripto", "hisse", "döviz", "borsa", "senaryo", "teknik analiz", "fiyat", "market")),
        Playbook("data-ai", "Veri ve yapay zekâ işi", "Veri ve Yapay Zekâ Ekibi",
            listOf("Veri Analisti", "Veri Mühendisi", "Makine Öğrenmesi Mühendisi", "Model Değerlendiricisi"), 65,
            listOf("veri", "model", "yapay zeka", "ml", "eğitim", "eğit", "istatistik", "veri kümesi", "dataset")),
        Playbook("docs-l10n", "Dokümantasyon ve yerelleştirme", "Yerelleştirme ve Erişilebilirlik Ekibi",
            listOf("Teknik Yazar", "Yerelleştirme Yöneticisi", "Çeviri Uzmanı", "Erişilebilirlik Uzmanı"), 30,
            listOf("doküman", "dokümantasyon", "çeviri", "yerelleştirme", "rehber", "string", "i18n", "l10n")),
        Playbook("performance", "Performans iyileştirme", "Performans ve Optimizasyon Ekibi",
            listOf("Performans Mühendisi", "Bellek Analisti", "Derleyici Optimizasyon Mühendisi", "İzleme Mühendisi"), 60,
            listOf("performans", "yavaş", "optimiz", "bellek", "profil", "gecikme", "batarya", "memory")),
        Playbook("bug-hunt", "Hata avı / düzeltme", "Kalite ve Süreç Ekibi",
            listOf("Mühendis", "Test Mühendisi", "Analist"), 40,
            listOf("hata", "bug", "çöküyor", "çalışmıyor", "error", "regresyon", "düzelt", "crash")),
        Playbook("ui-design", "Arayüz tasarımı", "Ürün Ekibi",
            listOf("Kullanıcı Araştırmacısı", "Arayüz Tasarımcısı", "Erişilebilirlik Uzmanı", "Android Mühendisi"), 45,
            listOf("tasarım", "arayüz", "ui", "ux", "tema", "bileşen", "wireframe")),
        Playbook("devops-ci", "Altyapı / CI-CD", "Geliştirme ve Operasyon Ekibi",
            listOf("Altyapı Mühendisi", "Sürekli Entegrasyon Mühendisi", "Güvenilirlik Mühendisi", "İzleme Mühendisi"), 55,
            listOf("ci", "workflow", "pipeline", "dağıtım", "docker", "kubernetes", "sunucu", "yayınla", "deploy")),
        Playbook("generic-delivery", "Genel teslimat", "Ürün Ekibi",
            listOf("Görev Planlayıcı", "Mühendis", "Test Mühendisi"), 35, emptyList()),
    )

    private val HARD_SIGNALS = listOf(
        "mimari" to 14, "architecture" to 14, "güvenlik" to 12, "security" to 12, "konsey" to 14,
        "council" to 14, "strateji" to 14, "strategy" to 14, "hukuk" to 12, "legal" to 12,
        "denetim" to 10, "audit" to 10, "göç" to 12, "migration" to 12, "refactor" to 8,
        "yeniden yaz" to 12, "rewrite" to 12, "entegrasyon" to 8, "integration" to 8,
        "performans" to 8, "performance" to 8, "dağıtık" to 12, "distributed" to 12,
        "çoklu" to 8, "multi" to 8, "tüm" to 8, "bütün" to 8, "repo" to 6, "release" to 8,
        "risk" to 8, "ölçek" to 8, "scale" to 8, "veri modeli" to 10, "maliyet" to 6,
    )
    private val EASY_SIGNALS = listOf(
        "listele" to 14, "getir" to 10, "göster" to 8, "biçimlendir" to 12, "çevir" to 12,
        "yeniden adlandır" to 14, "rename" to 14, "özetle" to 10, "özet" to 8, "tek dosya" to 14,
        "küçük" to 8, "basit" to 10, "düzelt" to 6, "yazdır" to 12, "sadece" to 8, "hızlıca" to 8,
    )
    private val DECIDER_ROLES = setOf(
        "Konsey Başkanı", "Karar Hakemi", "Uzlaştırıcı", "Kıdemli Stratejist",
        "Yazılım Mimarı", "Risk ve Denetim Danışmanı", "Hukuk ve Etik Danışmanı",
    )
    private val ROUTINE_ROLES = setOf("Konsey Kâtibi", "Tartışma Kâtibi", "Sekreter Asistan", "Çeviri Uzmanı")

    fun difficulty(objective: String, baseComplexity: Int): Int {
        val t = objective.lowercase()
        var score = 20 + minOf(18, t.length / 40) + maxOf(0, minOf(30, baseComplexity / 2))
        for ((w, p) in HARD_SIGNALS) if (t.contains(w)) score += p
        for ((w, p) in EASY_SIGNALS) if (t.contains(w)) score -= p
        if (t.contains("?")) score += 4
        return score.coerceIn(0, 100)
    }

    fun tierFor(score: Int): String = when {
        score >= 60 -> "strong"
        score >= 30 -> "standard"
        else -> "light"
    }

    fun tierForRole(role: String, baseTier: String, voting: Boolean = false): String = when (baseTier) {
        "strong" -> "strong"
        "standard" -> when {
            role in DECIDER_ROLES -> "strong"
            role in ROUTINE_ROLES -> "light"
            voting && role in DECIDER_ROLES -> "strong"
            else -> "standard"
        }
        else -> if (role in DECIDER_ROLES) "standard" else "light"
    }

    fun match(objective: String): Pair<Playbook, List<String>> {
        val t = objective.lowercase()
        var best = PLAYBOOKS.last()
        var bestScore = 0.0
        var bestHits: List<String> = emptyList()
        for (pb in PLAYBOOKS.dropLast(1)) {
            val hits = pb.keywords.filter { t.contains(it) }
            if (hits.isEmpty()) continue
            val score = hits.size * 10 + hits.maxOf { it.length } * 0.1 + pb.complexity * 0.01
            if (score > bestScore) {
                best = pb
                bestScore = score
                bestHits = hits
            }
        }
        return best to bestHits
    }

    /** Deterministik triyaj: hedef metni → playbook, ekip, roller, kademe. */
    fun route(objective: String): Route {
        val (pb, hits) = match(objective)
        val score = difficulty(objective, pb.complexity)
        val tier = tierFor(score)
        val t = objective.lowercase()
        val needsCouncil = t.contains("konsey") || t.contains("karar") || t.contains("strateji") ||
            t.contains("yatırım") || t.contains("hukuk") || t.contains("etik") || t.contains("council")
        val needsDebate = t.contains("tartış") || t.contains("münazara") || t.contains("karşı görüş") ||
            t.contains("lehte") || t.contains("aleyhte") || t.contains("debate")
        return Route(
            playbookId = pb.id,
            title = pb.title,
            team = pb.team,
            roles = pb.roles,
            difficulty = score,
            tier = tier,
            needsCouncil = needsCouncil || pb.id == "council-decision",
            needsDebate = needsDebate || pb.id == "debate-topic",
            needsSynthesis = pb.roles.size > 1,
        )
    }
}

/**
 * [T-supervisor-synthesis] Alt görev sonuçlarını tek tutarlı yanıta birleştirir.
 * Python tarafındaki `minis-team synthesize` ile aynı kurallar: başarısız/boş
 * katkılar "açık kalanlar" başlığına, çatışma bildirenler çatışma listesine düşer;
 * gövde tamamlanan katkıların sırasıyla birleşimidir.
 */
object SupervisorSynthesis {

    data class Contribution(
        val role: String,
        val output: String,
        val ok: Boolean = true,
        val reason: String = "",
        val conflicts: List<String> = emptyList(),
    )

    data class Merged(
        val title: String,
        val contributions: List<Contribution>,
        val openItems: List<Contribution>,
        val conflicts: List<Pair<String, String>>,
    ) {
        val okCount: Int get() = contributions.count { it.ok }
    }

    fun merge(title: String, parts: List<Contribution>): Merged = Merged(
        title = title.ifBlank { parts.firstOrNull()?.role?.let { "$it birleştirmesi" } ?: "Ekip sonucu" },
        contributions = parts,
        openItems = parts.filter { !it.ok || it.output.isBlank() },
        conflicts = parts.flatMap { p -> p.conflicts.map { p.role to it } },
    )

    fun render(m: Merged): String = buildString {
        append("# ")
        append(m.title)
        append("\n\n_")
        append(m.contributions.size)
        append(" katkı · ")
        append(m.okCount)
        append(" tamam_\n")
        if (m.openItems.isNotEmpty() || m.conflicts.isNotEmpty()) {
            append("\n## Açık kalanlar\n")
            for (o in m.openItems) {
                append("- **")
                append(o.role)
                append("**: ")
                append(o.reason.ifBlank { "katkı yok" })
                if (o.output.isNotBlank()) {
                    append(" — ")
                    append(o.output.take(200))
                }
                append("\n")
            }
            for ((role, c) in m.conflicts) {
                append("- çatışma **")
                append(role)
                append("**: ")
                append(c)
                append("\n")
            }
        }
        val done = m.contributions.filter { it.ok && it.output.isNotBlank() }
        if (done.isNotEmpty()) {
            append("\n## Ortak sonuç\n")
            append(done.first().output.trim())
            append("\n")
            for (c in done.drop(1)) {
                append("\n### ")
                append(c.role)
                append("\n")
                append(c.output.trim())
                append("\n")
            }
        }
    }
}
