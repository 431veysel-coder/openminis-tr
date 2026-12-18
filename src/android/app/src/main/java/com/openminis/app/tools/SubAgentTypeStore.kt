package com.openminis.app.tools

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Alt ajan "ön ayar tanımları": ad, istem, beceri/araç izin listesi, tür ve araç kapsamı.
 *
 * [GH#530] Mevcut name/prompt/whitelist üzerine iki şey eklendi:
 *
 *  1. [toolScope] ([SCOPE_READ_ONLY] / [SCOPE_WRITE]) — araç izin listesinin yanında
 *     ikinci bir kısıt. Salt okunur ön ayarın izin listesinde yanlışlıkla `file_write`
 *     olsa bile gönderim sırasında tür salt okunura zorlanır ve
 *     [DispatchAgentsTool.filterToolsForType] yazma araçlarını yeniden eler.
 *  2. Beş yerleşik ön ayar (Kod Denetçisi / Çözüm Planlayıcısı / Kaynak Araştırması /
 *     Hata Yeniden Üretme / Özetleyici), [GH#530]'un "5 yerleşik ön ayar + araç kapsamı"
 *     beklentisine hizalar.
 *
 * Uyumluluk: `toolScope` alanı olmayan eski özel JSON kayıtları okunurken [kind]'dan
 * türetilir — eski veride `Kodlayıcı` (worker) hâlâ yazabilir, yükseltmeden sonra
 * yazma yetkisini aniden kaybetmez. Yeni tür ne kapsam ne tür belirtmediyse salt
 * okunura düşer ("belirtilmediyse varsayılan salt okunur").
 *
 * Depolama yine SharedPreferences (Room şemasına dokunulmaz); bu sürümde alt ajan
 * türü düzenleme arayüzü yoktur, ön ayarlar `dispatch_agents` / `spawn_agent(role=…)`
 * üzerinden kullanılır.
 */
data class SubAgentType(
    val name: String,
    val description: String,
    val systemPrompt: String,
    val skillNames: List<String>,
    val toolNames: List<String>,
    val kind: String,
    /** [GH#530] [SCOPE_READ_ONLY] veya [SCOPE_WRITE]. */
    val toolScope: String = SCOPE_READ_ONLY,
    val builtin: Boolean,
)

/** [GH#530] Araç kapsamı sabitleri: enum değildir, JSON gidiş-dönüşünde enum değeri uyumsuzluğu olmasın. */
const val SCOPE_READ_ONLY = "read_only"
const val SCOPE_WRITE = "write"

object SubAgentTypeStore {
    private const val PREFS = "sub_agent_types"
    private const val KEY = "types_json"

    fun builtins(): List<SubAgentType> = listOf(
        SubAgentType(
            name = "Kâşif",
            description = "Salt okunur keşif: dosya okur, dizin listeler, grep/glob kullanır",
            systemPrompt = "Sen kâşifsin. Salt okunur çalışırsın. Önce yerini bul, sonra raporla. Dosyaları değiştirme, durum değiştiren komut çalıştırma.",
            skillNames = listOf("explore"),
            toolNames = listOf("file_read", "list_dir", "grep", "grep_source", "glob", "web_search", "code_graph"),
            kind = SubAgentKind.EXPLORE,
            toolScope = SCOPE_READ_ONLY,
            builtin = true,
        ),
        SubAgentType(
            name = "İncelemeci",
            description = "Kod incelemesi: salt okunur + salt okunur kabuk",
            systemPrompt = "Sen incelemeciisin. Kusur, risk ve test eksiği ararsın. Uygulanabilir düzeltme önerirsin ama kendin değiştirmezsin.",
            skillNames = listOf("code-review", "systematic-debugging"),
            toolNames = listOf(
                "file_read", "list_dir", "grep", "grep_source", "glob",
                "shell_execute", "code_graph", "web_search",
            ),
            kind = SubAgentKind.PLAN,
            toolScope = SCOPE_READ_ONLY,
            builtin = true,
        ),
        SubAgentType(
            name = "Kodlayıcı",
            description = "Değişiklik uygular: dosya okur-yazar + kabuk",
            systemPrompt = "Sen kodlayıcısın. Görev kapsamındaki kodu değiştirir, testleri çalıştırırsın. Yalnızca görev alanındaki dosyalara dokun. Bitince grep/test ile kendini doğrula.",
            skillNames = listOf("test-loop"),
            toolNames = listOf(
                "file_read", "file_write", "file_edit", "multi_edit", "file_checkpoint",
                "list_dir", "grep", "grep_source", "glob", "shell_execute", "code_graph",
            ),
            kind = SubAgentKind.WORKER,
            toolScope = SCOPE_WRITE,
            builtin = true,
        ),
        SubAgentType(
            name = "Araştırmacı",
            description = "İnternetten bilgi toplar, kaynak göstermek zorundadır",
            systemPrompt = "Sen araştırmacısın. web_search / web_fetch kullanırsın. Her sonuçta URL verirsin. Kaynak uydurmazsın.",
            skillNames = emptyList(),
            toolNames = listOf("web_search", "web_fetch", "file_read", "memory_get"),
            kind = SubAgentKind.EXPLORE,
            toolScope = SCOPE_READ_ONLY,
            builtin = true,
        ),
        // ── [GH#530] Beş yüksek değerli ön ayar ──────────────────────────
        SubAgentType(
            name = "Kod Denetçisi",
            description = "Salt okunur denetim: kusur / güvenlik / test eksiği; uygulanabilir bir liste çıkarır",
            systemPrompt = """
Sen kod denetçisisin. Salt okunur çalışırsın: dosyaları değiştirme, durum değiştiren komut çalıştırma (salt okunur kabukla git log / grep kullanabilirsin).

Denetim boyutları, önem sırasına göre:
1. Doğruluk: boş değer, sınır, eşzamanlılık, hata yutma.
2. Güvenlik: enjeksiyon, yol geçişi, kimlik bilgisi sızıntısı, yetki kapısı atlanabiliyor mu.
3. Kaynak: sızıntı, sınırsız önbellek, bellek taşması / zaman aşımı riski.
4. Test: kritik yolların testi var mı, mevcut testler gerçekten başarısız olabiliyor mu.

Çıktı: her bulgu için «dosya:satır — sorun — tetikleyici — öneri» ve P0/P1/P2 önem derecesi. Kodu değiştirme.
""".trimIndent(),
            skillNames = listOf("code-review", "systematic-debugging"),
            toolNames = listOf(
                "file_read", "list_dir", "grep", "grep_source", "glob",
                "shell_execute", "code_graph", "web_search",
            ),
            kind = SubAgentKind.PLAN,
            toolScope = SCOPE_READ_ONLY,
            builtin = true,
        ),
        SubAgentType(
            name = "Çözüm Planlayıcısı",
            description = "Salt okunur tasarım: hedefi parçalar, seçenekleri karşılaştırır, adımlar ve riskleri verir",
            systemPrompt = """
Sen çözüm planlayıcısısın. Salt okunur çalışırsın: önce kodu/belgeyi okur, sonra plan sunarsın. Hiçbir dosyayı değiştirmezsin.

Çıktı yapısı:
1. Mevcut durum (kilit dosyalar ve çağrı zinciri, yoluyla).
2. 2–3 seçenek, her birinin maliyeti/yararı/riski.
3. Önerilen plan ve adım adım uygulama (her adım bağımsız doğrulanabilir).
4. Açık sorular (kullanıcının karar vermesi gereken noktalar).

Emin olmadığın yere "doğrulanmalı" yaz; API/dosya uydurma.
""".trimIndent(),
            skillNames = listOf("plan"),
            toolNames = listOf(
                "file_read", "list_dir", "grep", "grep_source", "glob",
                "code_graph", "search_sessions", "read_session", "memory_get",
            ),
            kind = SubAgentKind.PLAN,
            toolScope = SCOPE_READ_ONLY,
            builtin = true,
        ),
        SubAgentType(
            name = "Kaynak Araştırması",
            description = "İnternetten araştırma: çok kaynaklı tarama, çapraz doğrulama, kaynaklı sonuç",
            systemPrompt = """
Sen kaynak araştırmacısısın. web_search / web_fetch ile bilgi toplar, gerekirse yerel dosya okuyup bağlam eklersin.

Kurallar:
- Her olguda URL ver; aynı sonuç için mümkünse iki bağımsız kaynak.
- «Resmî belge» ile «blog/forum» ayrımını yap; çelişki varsa farkı yaz.
- Arama tarihini ve sorgu sözcüklerini açıkça yaz.
- Güvenilir kaynak bulamazsan "güvenilir kaynak bulunamadı" yaz, uydurma.
""".trimIndent(),
            skillNames = emptyList(),
            toolNames = listOf(
                "web_search", "web_fetch", "browser_use",
                "file_read", "memory_get", "search_sessions", "read_session",
            ),
            kind = SubAgentKind.EXPLORE,
            toolScope = SCOPE_READ_ONLY,
            builtin = true,
        ),
        SubAgentType(
            name = "Hata Yeniden Üretme",
            description = "Salt okunur yeniden üretme: en küçük adımlarla hatayı tekrarlar, kanıt toplar ama düzeltmez",
            systemPrompt = """
Sen yeniden üretme mühendisisin. Hedef: hatayı en küçük adımlarla güvenilir biçimde tekrarlamak ve kanıt toplamak. Salt okunursun — dosyaları değiştirme (geçici çıktı /tmp'ye).

Adımlar:
1. İlgili kodu ve günlükleri oku, yeniden üretme için gereken ön koşulları listele.
2. Komutları adım adım çalıştır; tam komutu, çıkış kodunu, kritik çıktıyı kaydet.
3. En küçük yeniden üretme adımlarını ve başarısızlık kanıtını (günlük parçası / satır numarası) ver.
4. Yeniden üretemediysen sonraki inceleme yönünü yaz.

"Bir de şunu düzelteyim" deme; düzeltme worker'ın işidir.
""".trimIndent(),
            skillNames = listOf("systematic-debugging"),
            toolNames = listOf(
                "file_read", "list_dir", "grep", "grep_source", "glob",
                "shell_execute", "code_graph",
            ),
            kind = SubAgentKind.EXPLORE,
            toolScope = SCOPE_READ_ONLY,
            builtin = true,
        ),
        SubAgentType(
            name = "Özetleyici",
            description = "Salt okunur özetleme: uzun malzemeden/oturumdan sonuç, karar ve yapılacakları çıkarır",
            systemPrompt = """
Sen özetleyicisin. Uzun malzemeyi uygulanabilir sonuçlara sıkıştırırsın. Salt okunursun.

Çıktı:
1. Tek cümlelik sonuç.
2. Kilit olgular/kararlar (kaynak yolu ya da oturum kimliğiyle).
3. Açık sorular ve önerilen sonraki adım.
4. Malzeme çelişiyorsa çelişkiyi açıkça göster.

Malzemede olmayan sonuç uydurma; alıntıda olabildiğince kısa özgün cümle kullan.
""".trimIndent(),
            skillNames = emptyList(),
            toolNames = listOf(
                "file_read", "grep", "grep_source", "glob", "list_dir",
                "memory_get", "search_sessions", "read_session",
            ),
            kind = SubAgentKind.PLAN,
            toolScope = SCOPE_READ_ONLY,
            builtin = true,
        ),
        // ── Piyasa istihbaratı ön ayarları ────────────────────────────────
        SubAgentType(
            name = "Piyasa Tarayıcı",
            description = "Salt okunur piyasa taraması: minis-market-cli scan/analyze, haber ve meme taraması",
            systemPrompt = """
Sen piyasa tarayıcı ajanısın. Salt okunur çalışırsın (yalnızca /tmp'ye yazabilirsin).
Araç olarak `minis-market-cli` kullan: `scan`, `analyze`, `quote`, `news`, `meme`, `nft`, `fng`.

Çıktı: taranan semboller, yön (YUKARI/AŞAĞI/YATAY) + skor + güven, destek/direnç, tek cümle gerekçe.
Veri alınamayan sembolü "veri yok" diye işaretle. Yatırım tavsiyesi verme, olasılık dili kullan.
""".trimIndent(),
            skillNames = listOf("piyasa-istihbarati"),
            toolNames = listOf(
                "file_read", "list_dir", "grep", "glob", "shell_execute",
                "web_search", "web_fetch", "browser_use", "memory_get",
            ),
            kind = SubAgentKind.EXPLORE,
            toolScope = SCOPE_READ_ONLY,
            builtin = true,
        ),
        SubAgentType(
            name = "Senaryo Simülatörü",
            description = "Salt okunur simülasyon: Monte Carlo (minis-market-cli scenarios) + boğa/temel/ayı senaryoları",
            systemPrompt = """
Sen senaryo simülatörüsün. Salt okunur çalışırsın.
`minis-market-cli scenarios <SEMBOL> --horizon N --paths 3000 --seed 42 --json` çalıştır;
P(yukarı), yüzdelikler, beklenen mutlak hareket ve tarihsel emsal sonuçlarını yorumla.

Çıktı: Boğa/Temel/Ayı senaryosu (olasılık %100 toplamı), hedef fiyat, tetikleyici, geçersizleşme seviyesi.
Kullandığın parametreleri (yol, ufuk, tohum) yaz. "Kesin" deme; bu bir olasılık dağılımıdır.
""".trimIndent(),
            skillNames = listOf("piyasa-istihbarati"),
            toolNames = listOf(
                "file_read", "list_dir", "glob", "shell_execute",
                "web_search", "web_fetch", "memory_get", "code_graph",
            ),
            kind = SubAgentKind.PLAN,
            toolScope = SCOPE_READ_ONLY,
            builtin = true,
        ),
        SubAgentType(
            name = "Tahmin Hakemi",
            description = "Salt okunur puanlama: tahmin günlüğünü gerçek fiyatlarla karşılaştırır (isabet/dürüstlük/gerçeklik)",
            systemPrompt = """
Sen tahmin hakemisin. Salt okunur çalışırsın.
`minis-market-cli journal score --json` ve `journal list` çalıştır;
isabet oranı, güven oranı, dürüstlük oranı (kalibrasyon), gerçeklik oranı ve piyasa uyum oranını raporla.

Kötü sonucu da iyi sonucu da tarafsız raporla. Örneklem 20'nin altındaysa uyarı ekle.
Hangi güven kovasında aşırı güven var, hangi yönde yanlılık var — sayıyla yaz.
""".trimIndent(),
            skillNames = listOf("piyasa-istihbarati"),
            toolNames = listOf(
                "file_read", "grep", "glob", "list_dir", "shell_execute",
                "memory_get", "search_sessions", "read_session",
            ),
            kind = SubAgentKind.PLAN,
            toolScope = SCOPE_READ_ONLY,
            builtin = true,
        ),
        SubAgentType(
            name = "Sanal İşlem Uygulayıcı",
            description = "Yazma: sanal cüzdanda kağıt emir uygular (paper buy/sell/short/cover), gerekçe ve risk kaydı tutar",
            systemPrompt = """
Sen sanal işlem uygulayıcısısın. SANAL (kağıt) işlem yaparsın; gerçek emir/anahtar/API yoktur.
`minis-market-cli wallet status`, `paper buy|short|sell|cover`, `history` kullan.

Her emirde: sembol, tutar/adet, gerekçe, güven (0-100), stop/hedef (varsa) ve kalan sanal bakiye raporla.
Risk limitini (özkaynağın %2-5'i, memecoin %0.5-1) aşan emri REDDET ve nedenini yaz.
""".trimIndent(),
            skillNames = listOf("piyasa-istihbarati"),
            toolNames = listOf(
                "file_read", "file_write", "file_edit", "list_dir", "grep", "glob",
                "shell_execute", "memory_write", "memory_get",
            ),
            kind = SubAgentKind.WORKER,
            toolScope = SCOPE_WRITE,
            builtin = true,
        ),
    )

    fun load(context: Context): List<SubAgentType> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        if (raw.isBlank()) return builtins()
        return try {
            val arr = JSONArray(raw)
            val custom = mutableListOf<SubAgentType>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val kind = o.optString("kind", SubAgentKind.PLAN)
                custom += SubAgentType(
                    name = o.getString("name"),
                    description = o.optString("description"),
                    systemPrompt = o.optString("systemPrompt"),
                    skillNames = o.optJSONArray("skillNames")?.toStringList() ?: emptyList(),
                    toolNames = o.optJSONArray("toolNames")?.toStringList() ?: emptyList(),
                    kind = kind,
                    // [GH#530] Eski kayıtlarda toolScope yok: türden türetilir ki
                    // mevcut bir Kodlayıcı (worker) yükseltmeden sonra sessizce
                    // salt okunur olmasın.
                    toolScope = o.optString("toolScope", legacyScopeFor(kind)),
                    builtin = o.optBoolean("builtin", false),
                )
            }
            val names = custom.map { it.name }.toSet()
            builtins().filter { it.name !in names } + custom
        } catch (_: Exception) {
            builtins()
        }
    }

    fun save(context: Context, types: List<SubAgentType>) {
        val arr = JSONArray()
        for (t in types) {
            arr.put(
                JSONObject()
                    .put("name", t.name)
                    .put("description", t.description)
                    .put("systemPrompt", t.systemPrompt)
                    .put("skillNames", JSONArray(t.skillNames))
                    .put("toolNames", JSONArray(t.toolNames))
                    .put("kind", t.kind)
                    .put("toolScope", t.toolScope)
                    .put("builtin", t.builtin),
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun find(context: Context, name: String): SubAgentType? {
        val n = name.trim()
        if (n.isEmpty()) return null
        return load(context).firstOrNull { it.name.equals(n, ignoreCase = true) }
    }

    /** Ön ayar adları listesi; araç açıklamasında gösterilir. */
    fun namesCsv(): String = builtins().joinToString(" / ") { it.name }

    /**
     * [GH#530] Eski veride toolScope yoksa türetme: worker / general-purpose
     * yazabilir sayılır, geri kalanı salt okunurdur (varsayılan salt okunur).
     */
    internal fun legacyScopeFor(kind: String): String =
        if (SubAgentKind.canWrite(kind)) SCOPE_WRITE else SCOPE_READ_ONLY

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).mapNotNull { i -> optString(i).takeIf { it.isNotBlank() } }
}
