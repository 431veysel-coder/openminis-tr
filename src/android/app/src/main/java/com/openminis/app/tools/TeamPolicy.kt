package com.openminis.app.tools

/**
 * [T-ekip-00-guvenlik] Ekip çalışma alanı yetki tavanı — tek kaynak.
 *
 * Atölye: `ekip-calisma-alani-atolye/03-guvenlik/01-tehdit-modeli.md` bulguları
 * 1–2 ve 6. Kurallar:
 *
 *  1. Bir rolün araç kümesi **tek yerden** okunur ([allowedTools]); alt ajan
 *     filtrelemesi ([DispatchAgentsTool.filterToolsForType]) ve özel rol
 *     kaydı ([whitelistCustom]) aynı tabloyu kullanır.
 *  2. **Tavan:** bir ajan, kendi rolünden daha geniş araçlı bir rol
 *     başlatamaz ([canDispatch]). Rolü yoksa yalnız güvenli taban kümesi.
 *  3. **Ayrıcalıklı araçlar** (`su`, shizuku…) rolün içinde olsa bile
 *     kullanıcı açık onayı olmadan kullanılamaz ([canUsePrivileged]).
 *  4. Özel rol `tools` alanı bilinen araç adlarıyla sınırlıdır.
 */
object TeamPolicy {

    /**
     * Kullanıcı onayı gerektiren ayrıcalıklı araçlar.
     * [T-ekip-01-depo] Tek kaynak: `minis_tools/team_policy.json` — bu liste
     * scripts/ci/check_team_policy_parity.py ile JSON'a karşı denetlenir.
     */
    val PRIVILEGED_TOOLS: Set<String> = setOf(
        "su", "android-su", "minis-su-cli", "android-shizuku-cli", "android-shizuku",
    )

    /**
     * Rol tanımlanmamışken alt ajana verilen güvenli taban: yalnız okuma +
     * çalışma alanı dosya yazımı. Kabuk/cihaz araçları yok.
     */
    val BASE_TOOLS: Set<String> = setOf(
        "file_read", "file_write", "file_edit", "list_dir", "grep", "glob",
        "memory_get", "memory_write", "web_search", "web_fetch",
    )

    /**
     * Özel rol yazarken kabul edilen araç adları: katalogdaki tüm rollerin
     * araçları ∪ taban ∪ sık kullanılan araçlar. Bilinmeyen ad reddedilir.
     */
    val KNOWN_TOOLS: Set<String> = run {
        val out = LinkedHashSet<String>()
        out += BASE_TOOLS
        CollabRoles.ALL.forEach { out += it.tools }
        out += setOf(
            "shell_execute", "browser_use", "read_image", "code_graph", "find_tools",
            "ui_read", "ui_action", "git_panel", "miniapp_platform", "team", "agent_plan",
            "spawn_agent", "check_agent", "think", "todo_write",
        )
        out
    }

    /** Kullanıcı onayı olmadan ayrıcalıklı araç yasağı (rol × onay). */
    fun canUsePrivileged(tools: Set<String>, userApproved: Boolean): Set<String> =
        if (userApproved) tools else tools - PRIVILEGED_TOOLS

    /**
     * Bir rolün izinli araç kümesi. Rol yoksa [BASE_TOOLS].
     * [userApproved] false iken ayrıcalıklı araçlar çıkarılır.
     */
    fun allowedTools(role: CollabRoles.Role?, userApproved: Boolean = false): Set<String> {
        val raw = role?.tools?.takeIf { it.isNotEmpty() } ?: BASE_TOOLS
        return canUsePrivileged(raw, userApproved)
    }

    /** Alt ajan `kind`'ına göre etkin küme — `plan`/`explore` daima salt okunur. */
    fun effectiveTools(role: CollabRoles.Role?, kind: String?, userApproved: Boolean = false): Set<String> {
        val allow = allowedTools(role, userApproved)
        val readOnly = kind != null && SubAgentKind.isReadOnly(kind)
        return if (readOnly) allow - DispatchAgentsTool.writeToolNames() else allow
    }

    /**
     * Çağıran (rolü [caller], ya da rolü yok) [target] rolünü başlatabilir mi?
     *
     * Kural: hedefin araç kümesi çağıranın izinli kümesinin **alt kümesi**
     * olmalı (tavan). Çağıranın rolü yoksa onun kümesi [BASE_TOOLS]'tur; bu
     * durumda yalnız [BASE_TOOLS] alt kümesi hedefler başlatılabilir. Ayrıcalıklı
     * araç içeren hedef, kullanıcı onayı olmadan hiçbir zaman başlatılamaz.
     */
    fun canDispatch(caller: CollabRoles.Role?, target: CollabRoles.Role?, userApproved: Boolean = false): Boolean {
        val targetTools = target?.tools?.takeIf { it.isNotEmpty() } ?: BASE_TOOLS
        if (!userApproved && targetTools.any { it in PRIVILEGED_TOOLS }) return false
        val callerTools = caller?.tools?.takeIf { it.isNotEmpty() } ?: BASE_TOOLS
        return targetTools.all { it in callerTools || it in BASE_TOOLS }
    }

    /**
     * Özel rol araç listesini bilinen adlarla sınırlar.
     * Dönüş: (kabul edilen, reddedilen).
     */
    fun whitelistCustom(tools: Collection<String>): Pair<Set<String>, List<String>> {
        val accepted = LinkedHashSet<String>()
        val rejected = ArrayList<String>()
        for (raw in tools) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            if (t in KNOWN_TOOLS) accepted += t else rejected += t
        }
        return accepted to rejected
    }

    /** Ayrıcalıklı araç mı? */
    fun isPrivileged(tool: String): Boolean = tool in PRIVILEGED_TOOLS

    /** Rol adı → katalogdaki rol (özel roller dâhil; yoksa null). */
    fun findRole(name: String, customs: List<CollabRoles.Role> = emptyList()): CollabRoles.Role? {
        val n = name.trim().lowercase()
        if (n.isEmpty()) return null
        return customs.firstOrNull { it.name.lowercase() == n }
            ?: CollabRoles.ALL.firstOrNull { it.name.lowercase() == n }
    }
}
