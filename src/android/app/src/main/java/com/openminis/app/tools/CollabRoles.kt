package com.openminis.app.tools

import android.content.Context

/**
 * spawn_agent için katalog rol kartları: odak / yapmadıkları / ne zaman susar / kime danışır.
 *
 * Yerleşik roller XINCODE-Public PresetTeam'inden uyarlanmıştır
 * (GPL-3.0-or-later, https://github.com/kusesad-1122/XINCODE-Public).
 * Araç adları OpenMinis 1.31'e eşlendi (shell_execute, file_*, grep_source, web_search).
 *
 * [1.35] Roller artık yalnızca sabit kodlu değildir: kullanıcılar çoklu ajan
 * ayarlar sayfasından özel rol ekleyebilir. Özel roller SubAgentTypeStore
 * tarzı JSON tercihlerinde (kendi dosyası, "collab_roles") saklanır ve yerleşik
 * kataloğun üzerine birleştirilir. Aynı ada sahip özel rol yerleşiği gölgeler.
 *
 * Bu katalogdaki tüm roller, açıklamalar ve istemler yalnızca Türkçedir.
 */
object CollabRoles {

    data class Role(
        val name: String,
        val description: String,
        val prompt: String,
        val tools: Set<String>,
        val builtin: Boolean = true,
    )

    data class Team(
        val roomName: String,
        val blurb: String,
        val roles: List<Role>,
    )




    // Katalog verisi ayrı dosyalarda (CollabCatalog*.kt); aşağıdaki val'ler
    // aynı public API'yi korur.
    val PRODUCT: List<Role> = productRoles
    val REVERSE: List<Role> = reverseRoles
    val DATA_AI: List<Role> = dataAiRoles
    val DEVOPS: List<Role> = devopsRoles
    val MOBILE: List<Role> = mobileRoles
    val SEARCH: List<Role> = searchRoles
    val SECURITY: List<Role> = securityRoles
    val PERFORMANCE: List<Role> = performanceRoles
    val API_INTEGRATION: List<Role> = apiIntegrationRoles
    val DOCS: List<Role> = docsRoles
    val DATABASE: List<Role> = databaseRoles
    val EMBEDDED: List<Role> = embeddedRoles
    val GAME: List<Role> = gameRoles
    val MEDIA: List<Role> = mediaRoles
    val QUALITY: List<Role> = qualityRoles
    val LOCALIZATION: List<Role> = localizationRoles
    val DISCOVERY: List<Role> = discoveryRoles
    val CLOUD: List<Role> = cloudRoles
    val ORCHESTRATION: List<Role> = orchestrationRoles
    val MARKET_SCAN: List<Role> = marketScanRoles
    val MARKET_TECH: List<Role> = marketTechRoles
    val MARKET_NEWS: List<Role> = marketNewsRoles
    val MARKET_WALLET: List<Role> = marketWalletRoles
    val COUNCIL: List<Role> = councilRoles
    val DEBATE: List<Role> = debateRoles

    val ALL: List<Role> = PRODUCT + REVERSE + DATA_AI + DEVOPS + MOBILE + SEARCH + SECURITY + PERFORMANCE + API_INTEGRATION + DOCS +
        DATABASE + EMBEDDED + GAME + MEDIA + QUALITY + LOCALIZATION + DISCOVERY + CLOUD + ORCHESTRATION +
        MARKET_SCAN + MARKET_TECH + MARKET_NEWS + MARKET_WALLET + COUNCIL + DEBATE

    val TEAMS: List<Team> = listOf(
        Team("Ürün Ekibi", "Gereksinim/tasarım/uygulama/arayüz/test; sekreter sonucu takip eder", PRODUCT),
        Team("Tersine Mühendislik Ekibi", "Keşif → çözümleme → analiz", REVERSE),
        Team("Veri ve Yapay Zekâ Ekibi", "Veri hattı/model/istem/ölçüm", DATA_AI),
        Team("Geliştirme ve Operasyon Ekibi", "Altyapı/güvenilirlik/sürekli entegrasyon/izleme", DEVOPS),
        Team("Mobil ve Platform Ekibi", "Android/iOS/çapraz platform/yerel modül", MOBILE),
        Team("Arama ve Bilgi Ekibi", "Arama/bilgi grafiği/bilgi erişimi", SEARCH),
        Team("Güvenlik ve Uyum Ekibi", "Denetim/uyum/sızma testi", SECURITY),
        Team("Performans ve Optimizasyon Ekibi", "Başarım/derleyici/bellek", PERFORMANCE),
        Team("Arayüz ve Entegrasyon Ekibi", "Servis arayüzü/entegrasyon/ağ geçidi", API_INTEGRATION),
        Team("Dokümantasyon ve Topluluk Ekibi", "Teknik yazım/geliştirici deneyimi/topluluk", DOCS),
        Team("Veritabanı ve Depolama Ekibi", "Veritabanı/şema/sorgu/göç/yedekleme", DATABASE),
        Team("Gömülü ve Donanım Ekibi", "Gömülü yazılım/sürücü/haberleşme/güç", EMBEDDED),
        Team("Oyun Geliştirme Ekibi", "Tasarım/motor/grafik/oynanış/ses", GAME),
        Team("Görüntü ve Ses İşleme Ekibi", "Görüntü/bilgisayarlı görü/ses/konuşma", MEDIA),
        Team("Kalite ve Süreç Ekibi", "Kalite/süreç/risk/denetim", QUALITY),
        Team("Yerelleştirme ve Erişilebilirlik Ekibi", "Yerelleştirme/çeviri/erişilebilirlik/kültür", LOCALIZATION),
        Team("Ürün Keşfi ve Analiz Ekibi", "İş analizi/kullanıcı araştırması/veri analizi/rekabet/strateji", DISCOVERY),
        Team("Bulut ve Platform Ekibi", "Bulut mimarisi/konteyner/sunucusuz/maliyet/kimlik", CLOUD),
        Team("Ajan Orkestrasyon Ekibi", "Orkestratör/görev planı/bağlam/araç entegrasyonu", ORCHESTRATION),
        Team("Piyasa Tarama ve Fırsat Ekibi", "Piyasa tarayıcı; kripto/hisse/döviz/ETF/memecoin/altcoin/airdrop/NFT avcıları", MARKET_SCAN),
        Team("Teknik Analiz ve Senaryo Ekibi", "Mum ve grafik/gösterge/hacim/çoklu zaman dilimi/senaryo/simülasyon/tahmin hakemi/karşıt görüş", MARKET_TECH),
        Team("Haber, Duygu ve Zincir Üstü Ekibi", "Haber tarayıcı/duygu/zincir üstü/makro takvim/regülasyon", MARKET_NEWS),
        Team("Sanal Cüzdan ve Risk Ekibi", "Sanal soğuk cüzdan/kağıt işlem/piyasa riski/portföy/dürüstlük denetimi", MARKET_WALLET),
        Team("Konsey Ekibi", "Danışma konseyi: başkan soruyu açar, danışmanlar görüş verir, karar ve muhalefet yazılır", COUNCIL),
        Team("Tartışma Ekibi", "Yapılandırılmış münazara: savunucu/karşı görüş/çapraz sorgu/kanıt denetimi/hüküm", DEBATE),
    )

    // ---- rol ilişkileri: kategori, üst rol, alt ajanlar, çoklu ajan bağlantıları ----

    /**
     * Bir rolün çoklu ajan grafiğindeki yeri:
     *  - [category]     : rolün ait olduğu kategori (ekip) adı
     *  - [parent]       : bağlı olduğu üst rol (kategorinin lideri; lider ise null)
     *  - [subAgents]    : bu rolün yönlendirebileceği alt ajanlar (rol ya da ön ayar adı)
     *  - [collaborators]: çoklu ajan tartışmasında bağlantılı olduğu diğer roller
     */
    data class RoleLink(
        val role: String,
        val category: String,
        val parent: String? = null,
        val subAgents: List<String> = emptyList(),
        val collaborators: List<String> = emptyList(),
    )

    /** Alt ajan ön ayar adları (SubAgentTypeStore.builtins ile aynı adlar). */
    private const val SUB_EXPLORE = "Kâşif"
    private const val SUB_SUMMARY = "Özetleyici"
    private const val SUB_CODER = "Kodlayıcı"
    private const val SUB_WEB = "Kaynak Araştırması"
    private const val SUB_RESEARCHER = "Araştırmacı"

    private val CUSTOM_CATEGORY = "Özel Roller"

    private fun rawByName(raw: String?): Role? {
        val n = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return ALL.find { it.name.equals(n, ignoreCase = true) }
    }

    /** Rolün kategorisi (ekip adı); özel/katalog dışı roller "Özel Roller" sayılır. */
    fun categoryOf(raw: String?): String {
        val n = raw?.trim() ?: return CUSTOM_CATEGORY
        for (team in TEAMS) {
            if (team.roles.any { it.name.equals(n, ignoreCase = true) }) return team.roomName
        }
        return CUSTOM_CATEGORY
    }

    /** Kategorinin lider rolü (kategori listesindeki ilk rol). */
    fun leadOfCategory(category: String): Role? =
        TEAMS.firstOrNull { it.roomName.equals(category, ignoreCase = true) }?.roles?.firstOrNull()

    /** Kataloğun tüm kategori adları (sırayla). */
    fun categoryNames(): List<String> = TEAMS.map { it.roomName } + CUSTOM_CATEGORY

    // ---- ekip çağırma: bir kategori adı, üyelerinden oluşan alt ajan demektir ----

    /**
     * Ekip (kategori) adıyla eşleşen [Team]; eşleşme büyük/küçük harfe duyarsızdır.
     * "Konsey Ekibi" kadar "Konsey" gibi kısa ad da kabul edilir (sondaki "Ekibi"
     * atılarak aranır).
     */
    fun teamByName(raw: String?): Team? {
        val n = raw?.trim()?.lowercase() ?: return null
        if (n.isEmpty()) return null
        val base = n.removeSuffix(" ekibi").removeSuffix(" team").trim()
        return TEAMS.firstOrNull { team ->
            val room = team.roomName.lowercase()
            room == n || room.removeSuffix(" ekibi").trim() == base
        }
    }

    /** Verilen ad bir ekip (kategori) adı mı? */
    fun isTeamName(raw: String?): Boolean = teamByName(raw) != null

    /** Ekip adı verildiğinde üye rol adları; ekip değilse boş liste. */
    fun teamRoleNames(raw: String?): List<String> =
        teamByName(raw)?.roles?.map { it.name }.orEmpty()

    /** Bir rolün ait olduğu ekip; özel/katalog dışı rolde null. */
    fun teamOfRole(raw: String?): Team? {
        val n = raw?.trim() ?: return null
        return TEAMS.firstOrNull { team -> team.roles.any { it.name.equals(n, ignoreCase = true) } }
    }

    /** Kategorideki tüm roller. */
    fun rolesInCategory(category: String): List<Role> =
        TEAMS.firstOrNull { it.roomName.equals(category, ignoreCase = true) }?.roles.orEmpty()

    /** Rolün üst rolü: kategorinin lideri; lider ise veya katalog dışıysa null. */
    fun parentOf(raw: String?): String? {
        val n = raw?.trim() ?: return null
        for (team in TEAMS) {
            val lead = team.roles.firstOrNull() ?: continue
            if (lead.name.equals(n, ignoreCase = true)) return null
            if (team.roles.any { it.name.equals(n, ignoreCase = true) }) return lead.name
        }
        return null
    }

    /**
     * Rolün alt ajanları:
     *  - Kategori lideri: kategorisindeki diğer roller (görev dağıtabileceği uzmanlar).
     *  - Uzman rol: araç setine göre ön ayar alt ajanları (Kâşif, Kodlayıcı, Özetleyici…).
     */
    fun subAgentsOf(raw: String?): List<String> {
        val n = raw?.trim() ?: return emptyList()
        for (team in TEAMS) {
            val lead = team.roles.firstOrNull() ?: continue
            val isMember = team.roles.any { it.name.equals(n, ignoreCase = true) }
            if (!isMember) continue
            if (lead.name.equals(n, ignoreCase = true)) {
                return team.roles.drop(1).map { it.name }
            }
            break
        }
        val role = rawByName(n) ?: return listOf(SUB_EXPLORE, SUB_SUMMARY, SUB_WEB)
        return subAgentsForTools(role.tools)
    }

    private fun subAgentsForTools(tools: Set<String>): List<String> = when {
        "shell_execute" in tools -> listOf(SUB_EXPLORE, SUB_CODER, SUB_SUMMARY)
        "file_write" in tools -> listOf(SUB_EXPLORE, SUB_SUMMARY, SUB_RESEARCHER)
        else -> listOf(SUB_EXPLORE, SUB_WEB, SUB_SUMMARY)
    }

    /**
     * Rolün çoklu ajan bağlantıları: rol kartındaki "Kime danışılır" satırındaki
     * @roller + kategori lideri (üst rol) + aynı kategorideki ekip arkadaşları.
     * Katalogda olmayan @adlar elenir; kişinin kendisi listeye girmez.
     */
    fun collaboratorsOf(raw: String?): List<String> {
        val n = raw?.trim() ?: return emptyList()
        val role = rawByName(n)
        val out = LinkedHashSet<String>()
        val catalog = ALL.map { it.name }
        if (role != null) {
            // Rol kartındaki "@Rol Adı" anmalarını katalog adlarıyla doğrudan eşleştir.
            val lowerPrompt = role.prompt.lowercase()
            catalog.forEach { candidate ->
                if (!candidate.equals(role.name, ignoreCase = true) &&
                    lowerPrompt.contains("@" + candidate.lowercase())
                ) {
                    out += candidate
                }
            }
        }
        parentOf(n)?.let { out += it }
        for (team in TEAMS) {
            if (team.roles.any { it.name.equals(n, ignoreCase = true) }) {
                team.roles.forEach { r -> if (!r.name.equals(n, ignoreCase = true)) out += r.name }
                break
            }
        }
        if (out.isEmpty()) {
            listOf("Ürün Yöneticisi", "Yazılım Mimarı", "Test Mühendisi").forEach { out += it }
        }
        return out.toList()
    }

    /** Rolün tüm ilişkileri tek kayıt olarak. */
    fun linkOf(raw: String?): RoleLink? {
        val n = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val role = rawByName(n) ?: return null
        return RoleLink(
            role = role.name,
            category = categoryOf(role.name),
            parent = parentOf(role.name),
            subAgents = subAgentsOf(role.name),
            collaborators = collaboratorsOf(role.name),
        )
    }

    /** Katalogdaki her rol için ilişki kaydı (özel roller hariç). */
    fun allLinks(): List<RoleLink> = ALL.mapNotNull { linkOf(it.name) }

    /** Rol istemine alt ajan ve çoklu ajan bağlantı satırlarını ekler. */
    fun enrichedPrompt(role: Role): String {
        if (!role.builtin) return role.prompt
        val subs = subAgentsOf(role.name)
        val collabs = collaboratorsOf(role.name)
        if (subs.isEmpty() && collabs.isEmpty()) return role.prompt
        return buildString {
            append(role.prompt.trimEnd())
            appendLine()
            appendLine()
            appendLine("Bağlantıların (çoklu ajan grafiği):")
            appendLine("- Kategori: ${categoryOf(role.name)}")
            parentOf(role.name)?.let { appendLine("- Üst rol: @$it") }
            if (subs.isNotEmpty()) {
                appendLine("- Alt ajanların (spawn_agent / dispatch_agents ile gönderebilirsin): ${subs.joinToString(", ")}")
            }
            if (collabs.isNotEmpty()) {
                appendLine("- Çoklu ajan bağlantıların: ${collabs.joinToString(", ") { "@$it" }}")
            }
        }
    }

    // ---- custom roles (user-defined, stored in prefs) -----------------------

    private const val PREFS = "collab_roles"
    private const val KEY = "roles_json"

    fun loadCustom(context: Context): List<Role> = try {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        val arr = org.json.JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val tools = mutableListOf<String>()
            val ta = o.optJSONArray("tools")
            if (ta != null) for (j in 0 until ta.length()) tools.add(ta.optString(j))
            Role(
                name = o.optString("name"),
                description = o.optString("description"),
                prompt = o.optString("prompt"),
                tools = tools.toSet() - TeamPolicy.PRIVILEGED_TOOLS,
                builtin = false,
            )
        }.filter { it.name.isNotBlank() }
    } catch (_: Exception) {
        emptyList()
    }

    fun saveCustom(context: Context, roles: List<Role>) {
        val arr = org.json.JSONArray()
        roles.forEach { r ->
            // [T-ekip-00-guvenlik] Özel rol araçları bilinen adlarla sınırlı;
            // ayrıcalıklı araçlar (su/shizuku) özel rolde hiç yazılamaz.
            val (accepted, _) = TeamPolicy.whitelistCustom(r.tools)
            val safeTools = accepted - TeamPolicy.PRIVILEGED_TOOLS
            arr.put(
                org.json.JSONObject()
                    .put("name", r.name)
                    .put("description", r.description)
                    .put("prompt", r.prompt)
                    .put("tools", org.json.JSONArray(safeTools.toList())),
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    /** Built-ins + customs; a custom with the same name shadows the builtin. */
    fun allWithCustom(context: Context): List<Role> {
        val customs = loadCustom(context)
        if (customs.isEmpty()) return ALL
        val names = customs.map { it.name.lowercase() }.toSet()
        return customs + ALL.filter { it.name.lowercase() !in names }
    }

    fun byName(context: Context, raw: String?): Role? {
        val n = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val custom = loadCustom(context).find { it.name.equals(n, ignoreCase = true) }
        if (custom != null) return custom
        val role = ALL.find { it.name.equals(n, ignoreCase = true) } ?: return null
        return role.copy(prompt = enrichedPrompt(role))
    }

    // Legacy catalog-only lookups (kept for callers without a Context).

    fun namesCsv(): String = ALL.joinToString(", ") { it.name }

    fun byName(raw: String?): Role? {
        val n = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val role = ALL.find { it.name.equals(n, ignoreCase = true) } ?: return null
        return role.copy(prompt = enrichedPrompt(role))
    }

    fun toolsFor(raw: String?): Set<String>? = byName(raw)?.tools

    fun promptFor(raw: String?): String? = byName(raw)?.prompt

    /** Tool whitelist for a role name, customs included. */
    fun toolsFor(context: Context, raw: String?): Set<String>? = byName(context, raw)?.tools

    // ---- [T-mindmap-team-import] mind map → custom roles ------------------

    /**
     * Import a drawn org structure (Mermaid mindmap or indented tree) as
     * custom roles: lowers the multi-agent config threshold — draw it, don't
     * type it. Sub-team leads and plain members all get a CollabRoles card;
     * when the member name matches a built-in role the builtin prompt/tools
     * are reused, otherwise a generic executor prompt is synthesized.
     * Returns the list of roles generated (customs), or empty when the text
     * is not a parseable mind map.
     */
    fun importTeamFromMindMap(raw: String): List<Role> {
        val team = MindMapTeamImport.parse(raw) ?: return emptyList()
        val builtins = ALL.associateBy { it.name }
        return team.members.map { member ->
            val builtin = builtins[member.name] ?: builtins[member.name.trim()]
            Role(
                name = member.name,
                description = member.description.ifBlank { builtin?.description ?: member.name },
                prompt = builtin?.prompt ?: genericMemberPrompt(member.name, member.unit, member.isSubTeamLead),
                tools = builtin?.tools ?: defaultMemberTools(member),
                builtin = false,
            )
        }.distinctBy { it.name.trim().lowercase() }
    }

    /** Merge imported roles into saved custom roles, replacing names case-insensitively. */
    fun mergeImportedCustom(existing: List<Role>, imported: List<Role>): List<Role> {
        if (imported.isEmpty()) return existing
        val importedNames = imported.map { it.name.trim().lowercase() }.toSet()
        return existing.filterNot { it.name.trim().lowercase() in importedNames } + imported
    }

    private fun genericMemberPrompt(name: String, unit: String, lead: Boolean): String = buildString {
        append("Sen bu ekipteki $name rolüsün")
        if (unit.isNotBlank()) append(", bağlı olduğun birim $unit")
        appendLine(".")
        appendLine()
        if (lead) {
            appendLine("Bir alt birimi yönetiyorsun: işi ekip üyelerine bölmek, ritmi hizalamak ve sonuçları derlemek senden sorumlu.")
            appendLine()
        }
        appendLine("Neye odaklanırsın: Sorumluluk alanındaki işi bitirmek, net sonuç vermek, riski önceden söylemek.")
        appendLine("Ne ile ilgilenmezsin: Diğer birimlerin sorumluluğu; çıktını etkilemedikçe teknik uygulama ayrıntıları.")
        appendLine("Kime danışılır: Gereksinim belirsizse @Ürün Yöneticisi; yapısal sorun için @Yazılım Mimarı; eksik aramak için @Test Mühendisi; tutanak için @Sekreter Asistan.")
        appendLine("Ne zaman konuşmazsın: Tartışma normal ilerliyorsa ve seni ilgilendirmiyorsa dikkat çekmeye çalışma.")
    }

    private fun defaultMemberTools(member: MindMapTeamImport.ImportedTeam.ImportedMember): Set<String> =
        when {
            member.isSubTeamLead -> T_WRITER
            member.name.contains("Test", ignoreCase = true) || member.name.contains("QA", ignoreCase = true) -> T_BUILDER
            member.name.contains("Arayüz", ignoreCase = true) || member.name.contains("Arka Uç", ignoreCase = true) ||
                member.name.contains("Mühendis", ignoreCase = true) || member.name.contains("Geliştirici", ignoreCase = true) ||
                member.name.contains("Yazılım", ignoreCase = true) -> T_BUILDER
            else -> T_READONLY
        }
}
