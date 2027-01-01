"""Bölüm 7.9 — ekip çalışması derinleştirme.

`minis-team` ve `minis-collab` komutlarının genişletmeleri:
playbook ile dinamik ekip kurma, zorluk→model kademesi, RBAC denetimi,
standart handoff protokolü, konsey oylaması, paylaşılan ekip belleği,
triyaj/sentez (supervisor), oturum izi + geri oynatma ve ekip sağlığı.

Veri kökü: <MINIS_TOOLS_ROOT>/teamwork/ (varsayılan /var/minis/teamwork).
Modüller arası döngüsel içe alma yoktur; katalog okuması yerel yapılır.
"""
from __future__ import annotations

import contextlib
import json
import os
import re
import secrets
import sys
import time
from pathlib import Path

from . import core as C

PROTOCOL_VERSION = "1.0"

# ───────────────────────────── araç kümeleri (RBAC zemini) ─────────────────────────────

# [T-ekip-01-depo] Araç kümeleri artık TEK KAYNAK: team_policy.json
# (Kotlin TeamPolicy + CollabToolSets ile aynı dosya; parity CI'da denetlenir).
# Dosya yoksa/bozuksa aşağıdaki gömülü varsayılan devreye girer.
_TP_FILE = Path(__file__).with_name("team_policy.json")

_TP_DEFAULT = {
    "base_tools": ["file_read", "file_write", "file_edit", "list_dir", "grep", "glob",
                   "memory_get", "memory_write", "web_search", "web_fetch"],
    "privileged_tools": ["su", "android-su", "minis-su-cli", "android-shizuku-cli", "android-shizuku"],
    "toolsets": {
        "T_READONLY": ["file_read", "grep_source", "grep", "glob", "list_dir", "web_search",
                       "web_fetch", "memory_get", "search_sessions", "read_session",
                       "browser_use", "code_graph"],
        "T_WRITER": ["file_read", "grep_source", "grep", "glob", "list_dir", "web_search",
                     "web_fetch", "memory_get", "search_sessions", "read_session",
                     "browser_use", "code_graph", "file_write", "file_edit", "multi_edit",
                     "memory_write", "file_checkpoint"],
        "T_BUILDER": ["file_read", "grep_source", "grep", "glob", "list_dir", "web_search",
                      "web_fetch", "memory_get", "search_sessions", "read_session",
                      "browser_use", "code_graph", "file_write", "file_edit", "multi_edit",
                      "memory_write", "file_checkpoint", "shell_execute", "shell_exec", "env_exec"],
    },
}


def _load_team_policy() -> dict:
    try:
        data = C.read_json(_TP_FILE, None)
        if isinstance(data, dict) and isinstance(data.get("toolsets"), dict):
            return data
    except Exception:
        pass
    return _TP_DEFAULT


TEAM_POLICY = _load_team_policy()
BASE_TOOLS = set(TEAM_POLICY.get("base_tools") or _TP_DEFAULT["base_tools"])
T_READONLY = set(TEAM_POLICY["toolsets"].get("T_READONLY") or _TP_DEFAULT["toolsets"]["T_READONLY"])
T_WRITER = set(TEAM_POLICY["toolsets"].get("T_WRITER") or _TP_DEFAULT["toolsets"]["T_WRITER"])
T_BUILDER = set(TEAM_POLICY["toolsets"].get("T_BUILDER") or _TP_DEFAULT["toolsets"]["T_BUILDER"])
T_ORCHESTRATOR = T_WRITER | {"spawn_agent", "check_agent", "agent_plan", "update_goal"}

TOOLSETS: dict[str, set[str]] = {
    "T_READONLY": set(T_READONLY),
    "T_WRITER": set(T_WRITER),
    "T_BUILDER": set(T_BUILDER),
}
ORCHESTRATOR_ROLES = {"Ajan Orkestratörü", "Görev Planlayıcı", "Konsey Başkanı", "Tartışma Başkanı"}
PRIVILEGED_TOOLS = set(TEAM_POLICY.get("privileged_tools") or _TP_DEFAULT["privileged_tools"])

# Karar veren/uzlaştıran roller: standart zorlukta bile güçlü modele çıkar.
DECIDER_ROLES = {
    "Konsey Başkanı", "Karar Hakemi", "Uzlaştırıcı", "Kıdemli Stratejist",
    "Yazılım Mimarı", "Risk ve Denetim Danışmanı", "Hukuk ve Etik Danışmanı",
}
# Kâtip/sekretaryası rutin işlerde hafif modelle döner.
ROUTINE_ROLES = {"Konsey Kâtibi", "Tartışma Kâtibi", "Sekreter Asistan", "Çeviri Uzmanı"}

# ───────────────────────────── yapılandırma ─────────────────────────────

DEFAULT_CONFIG: dict = {
    "protocol_version": PROTOCOL_VERSION,
    "model_tiers": {
        "light": {"label": "hafif", "model": "minis/light", "thinking": "LOW", "max_tokens": 800},
        "standard": {"label": "standart", "model": "minis/standard", "thinking": "MEDIUM", "max_tokens": 1600},
        "strong": {"label": "güçlü", "model": "minis/strong", "thinking": "HIGH", "max_tokens": 3200},
    },
    "tier_thresholds": {"strong": 60, "standard": 30},
    "council": {"quorum_ratio": 0.5, "rule": "majority"},
    "synthesis": {"tier": "strong"},
}


def tw_root() -> Path:
    return C.root() / "teamwork"


def _d(name: str) -> Path:
    p = tw_root() / name
    p.mkdir(parents=True, exist_ok=True)
    return p


def config() -> dict:
    cfg = C.read_json(tw_root() / "config.json", None)
    if not isinstance(cfg, dict):
        cfg = {}
    out = json.loads(json.dumps(DEFAULT_CONFIG))
    for k, v in cfg.items():
        if isinstance(v, dict) and isinstance(out.get(k), dict):
            out[k].update(v)
        else:
            out[k] = v
    return out


def _save_config(cfg: dict) -> None:
    C.write_json(tw_root() / "config.json", cfg)


def tier_cfg(tier: str) -> dict:
    cfg = config()["model_tiers"]
    return cfg.get(tier) or cfg["standard"]


def _new_id(prefix: str) -> str:
    return f"{prefix}-{time.strftime('%Y%m%d-%H%M%S')}-{secrets.token_hex(2)}"


def _out(obj, human: str, as_json: bool) -> None:
    if as_json or C.want_json():
        print(json.dumps(obj, ensure_ascii=False, indent=2, default=str))
    else:
        print(human)


# ───────────────────────────── katalog (rol → araç seti) ─────────────────────────────

def _catalog() -> dict:
    env = os.environ.get("MINIS_ROLES_CATALOG")
    cands = []
    if env:
        cands.append(Path(env))
    cands += [
        Path("/usr/local/share/minis/roles-catalog.json"),
        Path(__file__).resolve().parent.parent.parent / "share" / "minis" / "roles-catalog.json",
        C.home() / "roles-catalog.json",
    ]
    for p in cands:
        d = C.read_json(p, None)
        if isinstance(d, dict) and isinstance(d.get("roles"), list):
            return d
    return {"roles": [], "teams": []}


def _role(name: str) -> dict | None:
    n = (name or "").strip().lower()
    for r in _catalog().get("roles", []):
        if str(r.get("name", "")).lower() == n:
            return r
    return None


def tools_for(role_name: str) -> list[str]:
    r = _role(role_name)
    label = (r or {}).get("tools") or "T_READONLY"
    base = set(TOOLSETS.get(label, T_READONLY))
    if role_name in ORCHESTRATOR_ROLES:
        base |= T_ORCHESTRATOR - T_WRITER  # yalnız orkestrasyon araçları eklenir
    return sorted(base)


# ───────────────────────────── zorluk puanı ve model kademesi ─────────────────────────────

HARD_SIGNALS = [
    ("mimari", 14), ("architecture", 14), ("güvenlik", 12), ("security", 12), ("konsey", 14),
    ("council", 14), ("strateji", 14), ("strategy", 14), ("hukuk", 12), ("legal", 12),
    ("denetim", 10), ("audit", 10), ("göç", 12), ("migration", 12), ("refactor", 8),
    ("yeniden yaz", 12), ("rewrite", 12), ("entegrasyon", 8), ("integration", 8),
    ("performans", 8), ("performance", 8), ("dağıtık", 12), ("distributed", 12),
    ("çoklu", 8), ("multi", 8), ("tüm", 8), ("bütün", 8), ("repo", 6), ("release", 8),
    ("risk", 8), ("ölçek", 8), ("scale", 8), ("veri modeli", 10), ("maliyet", 6),
]
EASY_SIGNALS = [
    ("listele", 14), ("getir", 10), ("göster", 8), ("biçimlendir", 12), ("çevir", 12),
    ("yeniden adlandır", 14), ("rename", 14), ("özetle", 10), ("özet", 8), ("tek dosya", 14),
    ("küçük", 8), ("basit", 10), ("düzelt", 6), ("yazdır", 12), ("sadece", 8), ("hızlıca", 8),
]


def difficulty(task: str, complexity: int = 0) -> dict:
    t = (task or "").casefold()
    score = 20 + min(18, len(t) // 40) + max(0, min(30, complexity // 2))
    hits_hard: list[str] = []
    hits_easy: list[str] = []
    for w, pts in HARD_SIGNALS:
        if w in t:
            score += pts
            hits_hard.append(w)
    for w, pts in EASY_SIGNALS:
        if w in t:
            score -= pts
            hits_easy.append(w)
    if "?" in t or "?" in (task or ""):
        score += 4
    score = max(0, min(100, score))
    th = config()["tier_thresholds"]
    tier = "strong" if score >= th.get("strong", 60) else ("standard" if score >= th.get("standard", 30) else "light")
    return {
        "score": score, "tier": tier,
        "signals": {"hard": hits_hard, "easy": hits_easy},
    }


def role_tier(role: str, base_tier: str, voting: bool = False) -> str:
    if base_tier == "strong":
        return "strong"
    if base_tier == "standard":
        if role in DECIDER_ROLES:
            return "strong"
        if role in ROUTINE_ROLES:
            return "light"
        return "strong" if voting and role in DECIDER_ROLES else "standard"
    # light
    if role in DECIDER_ROLES:
        return "standard"
    return "light"


# ───────────────────────────── playbook kataloğu ─────────────────────────────

PLAYBOOKS: list[dict] = [
    {
        "id": "mobile-feature", "title": "Mobil özellik geliştirme", "complexity": 55,
        "keywords": ["mobil", "android", "ios", "apk", "uygulama", "telefon", "kaydır", "bildirim", "ekran", "mobile"],
        "roles": ["Ürün Yöneticisi", "Arayüz Tasarımcısı", "Android Mühendisi", "Test Mühendisi"],
        "phases": [
            {"name": "keşif", "roles": ["Ürün Yöneticisi", "Kullanıcı Araştırmacısı"], "output": "kapsam + kabul kriterleri"},
            {"name": "tasarım", "roles": ["Arayüz Tasarımcısı", "Yazılım Mimarı"], "output": "ekran akışı + teknik taslak"},
            {"name": "geliştirme", "roles": ["Android Mühendisi"], "output": "çalışan kod + değişen dosyalar"},
            {"name": "doğrulama", "roles": ["Test Mühendisi"], "output": "test sonucu + kalan riskler"},
        ],
        "acceptance": ["kabul kriterleri karşılandı", "derleme/test geçti", "değişen dosyalar listelendi"],
    },
    {
        "id": "backend-api", "title": "Servis / API geliştirme", "complexity": 60,
        "keywords": ["api", "sunucu", "backend", "servis", "uç nokta", "endpoint", "veritabanı", "şema", "mikroservis"],
        "roles": ["İş Analisti", "Yazılım Mimarı", "Mühendis", "Veritabanı Yöneticisi", "Test Mühendisi"],
        "phases": [
            {"name": "gereksinim", "roles": ["İş Analisti"], "output": "sözleşme + akışlar"},
            {"name": "tasarım", "roles": ["Yazılım Mimarı", "Veritabanı Yöneticisi"], "output": "şema + sınırlar"},
            {"name": "uygulama", "roles": ["Mühendis"], "output": "kod + göç betiği"},
            {"name": "doğrulama", "roles": ["Test Mühendisi"], "output": "sözleşme testleri"},
        ],
        "acceptance": ["API sözleşmesi betikle doğrulandı", "geriye dönük uyum notu yazıldı"],
    },
    {
        "id": "security-audit", "title": "Güvenlik ve uyum denetimi", "complexity": 70,
        "keywords": ["güvenlik", "denetim", "sızma", "zafiyet", "cve", "yetki", "erişim", "kvkk", "uyum", "audit", "security"],
        "roles": ["Sızma Testi Uzmanı", "Uyum Mühendisi", "Risk Yöneticisi", "Test Mühendisi"],
        "phases": [
            {"name": "yüzey çıkarma", "roles": ["Sızma Testi Uzmanı"], "output": "saldırı yüzeyi listesi"},
            {"name": "risk", "roles": ["Risk Yöneticisi", "Uyum Mühendisi"], "output": "risk matrisi + mevzuat notu"},
            {"name": "doğrulama", "roles": ["Test Mühendisi"], "output": "yeniden üretim adımları"},
        ],
        "acceptance": ["her bulgu önem + yeniden üretim içerir", "kritik bulgular için öneri var"],
        "voting": True,
    },
    {
        "id": "council-decision", "title": "Konsey kararı", "complexity": 75, "voting": True,
        "keywords": ["konsey", "karar", "strateji", "yatırım", "hukuk", "etik", "değerlendir", "council", "decision"],
        "roles": ["Konsey Başkanı", "Kıdemli Stratejist", "Risk ve Denetim Danışmanı",
                  "Hukuk ve Etik Danışmanı", "Teknoloji Danışmanı", "Konsey Kâtibi"],
        "phases": [
            {"name": "görüş toplama", "roles": ["Kıdemli Stratejist", "Risk ve Denetim Danışmanı",
                                              "Hukuk ve Etik Danışmanı", "Teknoloji Danışmanı"],
             "output": "gerekçeli görüş (lehte/aleyhte)"},
            {"name": "oylama", "roles": ["Konsey Başkanı"], "output": "oylama + gerekçe özeti"},
            {"name": "karar", "roles": ["Konsey Kâtibi"], "output": "karar kaydı + açık kalan sorular"},
        ],
        "acceptance": ["her üye gerekçe sundu", "oylama kaydı `minis-collab council` altında", "azınlık görüşü yazıldı"],
    },
    {
        "id": "debate-topic", "title": "Tartışma / münazara", "complexity": 65, "voting": True,
        "keywords": ["tartış", "karşı görüş", "avantaj", "dezavantaj", "lehte", "aleyhte", "münazara", "debate"],
        "roles": ["Tartışma Başkanı", "Savunucu", "Karşı Görüş Savunucusu", "Çapraz Sorgucu",
                  "Kanıt Denetçisi", "Uzlaştırıcı", "Karar Hakemi", "Tartışma Kâtibi"],
        "phases": [
            {"name": "açılış", "roles": ["Savunucu", "Karşı Görüş Savunucusu"], "output": "tez + antitez"},
            {"name": "sorgu", "roles": ["Çapraz Sorgucu", "Kanıt Denetçisi"], "output": "kanıt değerlendirmesi"},
            {"name": "uzlaşma", "roles": ["Uzlaştırıcı", "Karar Hakemi"], "output": "ortak zemin + karar"},
            {"name": "tutanak", "roles": ["Tartışma Kâtibi"], "output": "tutanak"},
        ],
        "acceptance": ["iki taraf da kanıtla konuştu", "uzlaşma maddeleri ayrı yazıldı"],
    },
    {
        "id": "market-scan", "title": "Piyasa taraması", "complexity": 55,
        "keywords": ["piyasa", "kripto", "hisse", "döviz", "borsa", "senaryo", "teknik analiz", "fiyat", "market"],
        "roles": ["Piyasa Tarayıcı", "Haber Tarayıcı", "Duygu Analisti", "Kripto Piyasa Analisti",
                  "Senaryo Üretici", "Tahmin Hakemi"],
        "phases": [
            {"name": "tarama", "roles": ["Piyasa Tarayıcı", "Haber Tarayıcı"], "output": "ham gözlem + kaynak"},
            {"name": "analiz", "roles": ["Duygu Analisti", "Kripto Piyasa Analisti"], "output": "duygu + teknik tablo"},
            {"name": "senaryo", "roles": ["Senaryo Üretici", "Tahmin Hakemi"], "output": "senaryolar + güven aralığı"},
        ],
        "acceptance": ["her iddia kaynaklı", "belirsizlik açıkça yazıldı"],
    },
    {
        "id": "data-ai", "title": "Veri ve yapay zekâ işi", "complexity": 65,
        "keywords": ["veri", "model", "yapay zeka", "ml", "eğitim", "eğit", "istatistik", "veri kümesi", "dataset"],
        "roles": ["Veri Analisti", "Veri Mühendisi", "Makine Öğrenmesi Mühendisi", "Model Değerlendiricisi"],
        "phases": [
            {"name": "veri", "roles": ["Veri Analisti", "Veri Mühendisi"], "output": "veri kalitesi + boru hattı"},
            {"name": "model", "roles": ["Makine Öğrenmesi Mühendisi"], "output": "deney + metrik"},
            {"name": "değerlendirme", "roles": ["Model Değerlendiricisi"], "output": "kabul/ret + sınırlar"},
        ],
        "acceptance": ["metrikler ölçüldü", "veri sızıntısı kontrol edildi"],
    },
    {
        "id": "docs-l10n", "title": "Dokümantasyon ve yerelleştirme", "complexity": 30,
        "keywords": ["doküman", "dokümantasyon", "çeviri", "yerelleştirme", "rehber", "string", "i18n", "l10n"],
        "roles": ["Teknik Yazar", "Yerelleştirme Yöneticisi", "Çeviri Uzmanı", "Erişilebilirlik Uzmanı"],
        "phases": [
            {"name": "metin", "roles": ["Teknik Yazar"], "output": "taslak metin"},
            {"name": "çeviri", "roles": ["Yerelleştirme Yöneticisi", "Çeviri Uzmanı"], "output": "tüm diller"},
            {"name": "erişilebilirlik", "roles": ["Erişilebilirlik Uzmanı"], "output": "okunabilirlik kontrolü"},
        ],
        "acceptance": ["eklenen her anahtar tüm dillerde var", "değerler gerçek çeviri"],
    },
    {
        "id": "performance", "title": "Performans iyileştirme", "complexity": 60,
        "keywords": ["performans", "yavaş", "optimiz", "bellek", "profil", "gecikme", "batarya", "memory"],
        "roles": ["Performans Mühendisi", "Bellek Analisti", "Derleyici Optimizasyon Mühendisi", "İzleme Mühendisi"],
        "phases": [
            {"name": "ölçüm", "roles": ["Performans Mühendisi", "İzleme Mühendisi"], "output": "baz çizgi ölçümü"},
            {"name": "darboğaz", "roles": ["Bellek Analisti"], "output": "sıcak noktalar"},
            {"name": "iyileştirme", "roles": ["Derleyici Optimizasyon Mühendisi"], "output": "değişiklik + önce/sonra"},
        ],
        "acceptance": ["önce/sonra ölçümü aynı yöntemle alındı"],
    },
    {
        "id": "bug-hunt", "title": "Hata avı / düzeltme", "complexity": 40,
        "keywords": ["hata", "bug", "çöküyor", "çalışmıyor", "error", "regresyon", "düzelt", "crash"],
        "roles": ["Mühendis", "Test Mühendisi", "Analist"],
        "phases": [
            {"name": "yeniden üretme", "roles": ["Analist", "Test Mühendisi"], "output": "en küçük yeniden üretim"},
            {"name": "düzeltme", "roles": ["Mühendis"], "output": "yama + kök neden"},
            {"name": "doğrulama", "roles": ["Test Mühendisi"], "output": "regresyon testi"},
        ],
        "acceptance": ["kök neden yazıldı", "regresyon testi eklendi"],
    },
    {
        "id": "ui-design", "title": "Arayüz tasarımı", "complexity": 45,
        "keywords": ["tasarım", "arayüz", "ui", "ux", "tema", "bileşen", "wireframe"],
        "roles": ["Kullanıcı Araştırmacısı", "Arayüz Tasarımcısı", "Erişilebilirlik Uzmanı", "Android Mühendisi"],
        "phases": [
            {"name": "araştırma", "roles": ["Kullanıcı Araştırmacısı"], "output": "kullanıcı ihtiyacı"},
            {"name": "tasarım", "roles": ["Arayüz Tasarımcısı"], "output": "taslak + durumlar"},
            {"name": "uygulama", "roles": ["Android Mühendisi", "Erişilebilirlik Uzmanı"], "output": "bileşen + erişilebilirlik notu"},
        ],
        "acceptance": ["tüm durumlar (boş/hata/yükleniyor) tanımlı"],
    },
    {
        "id": "devops-ci", "title": "Altyapı / CI-CD", "complexity": 55,
        "keywords": ["ci", "workflow", "pipeline", "dağıtım", "docker", "kubernetes", "sunucu", "yayınla", "deploy"],
        "roles": ["Altyapı Mühendisi", "Sürekli Entegrasyon Mühendisi", "Güvenilirlik Mühendisi", "İzleme Mühendisi"],
        "phases": [
            {"name": "tasarım", "roles": ["Altyapı Mühendisi"], "output": "topoloji + sırlar planı"},
            {"name": "otomasyon", "roles": ["Sürekli Entegrasyon Mühendisi"], "output": "workflow dosyası"},
            {"name": "izleme", "roles": ["Güvenilirlik Mühendisi", "İzleme Mühendisi"], "output": "sağlık sinyalleri + geri alma"},
        ],
        "acceptance": ["geri alma yolu tanımlı", "sırlar repoda değil"],
    },
    {
        "id": "generic-delivery", "title": "Genel teslimat", "complexity": 35, "keywords": [],
        "roles": ["Görev Planlayıcı", "Mühendis", "Test Mühendisi"],
        "phases": [
            {"name": "plan", "roles": ["Görev Planlayıcı"], "output": "adımlar + kabul kriterleri"},
            {"name": "uygulama", "roles": ["Mühendis"], "output": "sonuç + kanıt"},
            {"name": "doğrulama", "roles": ["Test Mühendisi"], "output": "doğrulama notu"},
        ],
        "acceptance": ["çıktı çalıştırılabilir/kanıtlı", "kalan işler açıkça yazıldı"],
    },
]


def match_playbook(task: str) -> tuple[dict, float, list[str]]:
    t = (task or "").casefold()
    best, best_score, best_hits = PLAYBOOKS[-1], 0.0, []
    for pb in PLAYBOOKS[:-1]:
        hits = [k for k in pb["keywords"] if k.casefold() in t]
        if not hits:
            continue
        score = len(hits) * 10 + max(len(k) for k in hits) * 0.1 + pb["complexity"] * 0.01
        if score > best_score:
            best, best_score, best_hits = pb, score, hits
    return best, round(best_score, 2), best_hits


def build_plan(task: str, difficulty_override: int | None = None) -> dict:
    pb, conf, hits = match_playbook(task)
    diff = difficulty(task, pb["complexity"])
    if difficulty_override is not None:
        th = config()["tier_thresholds"]
        score = max(0, min(100, difficulty_override))
        diff = {"score": score, "tier": "strong" if score >= th.get("strong", 60) else ("standard" if score >= th.get("standard", 30) else "light"),
                "signals": {"hard": [], "easy": []}}
    voting = bool(pb.get("voting"))
    members = []
    for rn in pb["roles"]:
        r = _role(rn)
        tier = role_tier(rn, diff["tier"], voting=voting)
        members.append({
            "role": rn,
            "known": r is not None,
            "toolset": (r or {}).get("tools") or "T_READONLY",
            "tools": tools_for(rn),
            "model_tier": tier,
            "model": tier_cfg(tier),
            "reason": (r or {}).get("description", ""),
        })
    phases = []
    for ph in pb["phases"]:
        phases.append({
            "name": ph["name"],
            "roles": ph["roles"],
            "output": ph["output"],
            "model_tier": role_tier(ph["roles"][0], diff["tier"], voting=voting) if ph["roles"] else diff["tier"],
        })
    plan = {
        "id": _new_id("plan"),
        "task": task,
        "playbook": pb["id"],
        "title": pb["title"],
        "match": {"score": conf, "hits": hits},
        "difficulty": diff,
        "captain": members[0]["role"] if members else None,
        "voting": voting,
        "members": members,
        "phases": phases,
        "acceptance": pb.get("acceptance", []),
        "protocol_version": PROTOCOL_VERSION,
        "created_at": C.now_ms(),
    }
    return plan


# ───────────────────────────── trace (oturum izi) ─────────────────────────────

def _session_id(raw: str | None = None) -> str:
    sid = raw or os.environ.get("MINIS_CHAT_SESSION_ID") or os.environ.get("MINIS_SESSION_ID") or "default"
    return re.sub(r"[^A-Za-z0-9_.-]", "_", sid)[:80]


def trace_file(session: str | None = None) -> tuple[str, Path]:
    sid = _session_id(session)
    d = _d("sessions") / sid
    d.mkdir(parents=True, exist_ok=True)
    return sid, d / "events.jsonl"


def journal_mirror() -> Path:
    """Panelin okuyabildigi gunluk aynasi: <kok>/workspace/.team/journal.jsonl.

    Oturum izi /var/minis/teamwork/sessions/<id>/ altinda (uygulamanin host
    eslemesi disinda) durur; panel gunluk akisini gorebilsin diye her olayin
    kisa bir kopyasi oturum calisma alanina da yazilir.
    """
    ws = os.environ.get("MINIS_TEAM_WORKSPACE")
    base = Path(ws) if ws else (C.root() / "workspace")
    return base / ".team" / "journal.jsonl"


def trace_add(session: str | None, etype: str, actor: str, **fields) -> dict:
    sid, path = trace_file(session)
    prev = C.read_jsonl(path) if path.is_file() else []
    ev = {"seq": len(prev) + 1, "ts": C.now_ms(), "type": etype, "actor": actor or "system"}
    ev.update({k: v for k, v in fields.items() if v is not None})
    C.append_jsonl(path, ev)
    # [T-team-journal-mirror] Panel akisi icin kisa kopya (en fazla 300 satir).
    try:
        mirror = journal_mirror()
        mirror.parent.mkdir(parents=True, exist_ok=True)
        compact = {k: ev[k] for k in ("seq", "ts", "type", "actor", "tool", "status", "to", "from", "vote", "note", "text") if k in ev}
        C.append_jsonl(mirror, compact)
        lines = mirror.read_text(encoding="utf-8", errors="replace").splitlines()
        if len(lines) > 300:
            mirror.write_text("\n".join(lines[-300:]) + "\n", encoding="utf-8")
    except Exception:
        pass
    return ev


def _sessions() -> list[str]:
    d = tw_root() / "sessions"
    if not d.is_dir():
        return []
    return sorted(x.name for x in d.iterdir() if (x / "events.jsonl").is_file())


def health_stats(session: str | None = None) -> dict:
    sessions = [_session_id(session)] if session else _sessions()
    roles: dict[str, dict] = {}
    tools: dict[str, dict] = {}
    events_total = 0

    def rrow(name: str) -> dict:
        return roles.setdefault(name, {"role": name, "events": 0, "tool_calls": 0, "errors": 0,
                                       "completed": 0, "handoffs": 0, "votes": 0, "avg_tool_ms": 0, "_sum_ms": 0})

    for sid in sessions:
        path = tw_root() / "sessions" / sid / "events.jsonl"
        if not path.is_file():
            continue
        for ev in C.read_jsonl(path):
            events_total += 1
            actor = str(ev.get("actor") or "system")
            row = rrow(actor)
            row["events"] += 1
            et = ev.get("type")
            if et == "tool_call":
                tname = str(ev.get("tool") or "unknown")
                row["tool_calls"] += 1
                tr = tools.setdefault(tname, {"tool": tname, "calls": 0, "errors": 0, "avg_ms": 0, "_sum_ms": 0})
                tr["calls"] += 1
                ms = C.safe_int(ev.get("duration_ms"), 0) or 0
                row["_sum_ms"] += ms
                tr["_sum_ms"] += ms
                if str(ev.get("status") or "").lower() in ("error", "fail", "failed", "denied"):
                    row["errors"] += 1
                    tr["errors"] += 1
            elif et == "state_change":
                to = str(ev.get("to") or ev.get("state") or "").lower()
                if to in ("done", "completed", "tamamlandı"):
                    row["completed"] += 1
            elif et == "handoff":
                row["handoffs"] += 1
                if to_ok(ev):
                    row["completed"] += 1
            elif et == "vote":
                row["votes"] += 1

    for r in roles.values():
        r["error_rate"] = round(r["errors"] / r["tool_calls"], 3) if r["tool_calls"] else 0.0
        r["avg_tool_ms"] = int(r.pop("_sum_ms") / r["tool_calls"]) if r["tool_calls"] else 0
    for t in tools.values():
        t["error_rate"] = round(t["errors"] / t["calls"], 3) if t["calls"] else 0.0
        t["avg_ms"] = int(t.pop("_sum_ms") / t["calls"]) if t["calls"] else 0
    return {
        "sessions": sessions,
        "events_total": events_total,
        "roles": sorted(roles.values(), key=lambda r: (-r["completed"], -r["events"])),
        "tools": sorted(tools.values(), key=lambda t: (-t["errors"], -t["calls"])),
    }


def to_ok(ev: dict) -> bool:
    return str(ev.get("status") or "").lower() in ("done", "completed", "accepted")


# ───────────────────────────── RBAC ─────────────────────────────

def _org_policy_rbac() -> dict:
    """minis-org-policy'nin policy.json'a yazdığı viewer.allow (varsa)."""
    out = {"tools_allowed": None, "source": None}
    pol = C.read_json(C.sub("policy") / "policy.json", None)
    if isinstance(pol, dict):
        allow = ((pol.get("rbac") or {}).get("viewer") or {}).get("allow") or []
        # org-policy apply çıktısı: "^(" ile başlayan tek desen; varsayılan viewer kuralları böyle değil.
        for pat in allow:
            if isinstance(pat, str) and pat.startswith("^(") and pat.endswith(")"):
                names = [n for n in pat[2:-1].replace("\\b", "").split("|") if n]
                out = {"tools_allowed": names, "source": "policy/policy.json"}
                break
    if out["tools_allowed"] is None:
        packs_dir = C.sub("security") / "packs"
        if packs_dir.is_dir():
            names: set[str] = set()
            sources = []
            for f in sorted(packs_dir.glob("*.json")):
                pack = C.read_json(f, None) or {}
                ta = pack.get("tools_allowed")
                if isinstance(ta, str):
                    ta = [x.strip() for x in ta.split(",") if x.strip()]
                if ta:
                    names.update(ta)
                    sources.append(f.name)
            if sources:
                out = {"tools_allowed": sorted(names), "source": "security/packs:" + ",".join(sources)}
    return out


def _privilege_state() -> dict:
    st = C.read_json(C.root() / "config" / "privilege.json", None)
    if not isinstance(st, dict):
        return {"automation_enabled": True, "present": False}
    return {"automation_enabled": bool(st.get("automation_enabled", True)), "present": True,
            "preferred_backend": st.get("preferred_backend")}


def rbac_check(role: str, tool: str) -> dict:
    r = _role(role)
    role_tools = tools_for(role)
    reasons: list[str] = []
    allowed = tool in role_tools
    if not allowed:
        reasons.append(f"rol kataloğu '{r.get('tools') if r else 'bilinmiyor'}' bu aracı kapsamıyor")
    pol = _org_policy_rbac()
    policy_ok = True
    if pol["tools_allowed"] is not None:
        policy_ok = tool in pol["tools_allowed"] or "*" in pol["tools_allowed"]
        if not policy_ok:
            reasons.append(f"kurumsal politika ({pol['source']}) bu aracı izinli listede tutmuyor")
    priv = _privilege_state()
    priv_ok = True
    if tool in PRIVILEGED_TOOLS and not priv["automation_enabled"]:
        priv_ok = False
        reasons.append("ayrıcalıklı araç: minis-privilege otomasyonu kapalı")
    verdict = allowed and policy_ok and priv_ok
    return {
        "role": role, "known_role": r is not None, "tool": tool,
        "verdict": "allow" if verdict else "deny",
        "checks": {
            "catalog_toolset": (r or {}).get("tools"),
            "catalog_allows": allowed,
            "org_policy": pol["tools_allowed"],
            "org_policy_source": pol["source"],
            "org_policy_allows": policy_ok,
            "privilege_automation_enabled": priv["automation_enabled"],
            "privilege_allows": priv_ok,
        },
        "reasons": reasons,
    }


# ───────────────────────────── komut: playbook / assign / triage / synthesize ─────────────────────────────

def _cmd_plan(args: list[str], as_json: bool) -> int:
    if C.pop_flag(args, "--list"):
        rows = [{"id": p["id"], "title": p["title"], "complexity": p["complexity"],
                 "roles": len(p["roles"]), "voting": bool(p.get("voting"))} for p in PLAYBOOKS]
        _out({"playbooks": rows},
             "\n".join(f"  {r['id']:<20} {r['title']}  ({r['roles']} rol" + (", oylamalı" if r["voting"] else "") + ")" for r in rows),
             as_json)
        return 0
    override = C.safe_int(C.pop_opt(args, "--difficulty", "-d"), None)
    save = not C.pop_flag(args, "--no-save")
    rest = [a for a in args[1:] if not a.startswith("--")]
    task = " ".join(rest).strip()
    if not task:
        print(C.L('usage: minis-team playbook "<task>" [--difficulty N] [--list] [--json]',
                  'kullanım: minis-team playbook "<görev>" [--difficulty N] [--list] [--json]'))
        return 2
    plan = build_plan(task, override)
    if save:
        C.write_json(_d("plans") / f"{plan['id']}.json", plan)
        C.append_jsonl(C.root() / "team-history.jsonl",
                       {"id": plan["id"][-8:], "ts": C.now_ms(), "task": C.truncate(task, 300),
                        "team": [m["role"] for m in plan["members"]], "accepted": None,
                        "source": "playbook", "playbook": plan["playbook"]})
        trace_add(None, "state_change", plan.get("captain") or "system", to="plan",
                  data={"plan": plan["id"], "playbook": plan["playbook"], "tier": plan["difficulty"]["tier"]})
        C.audit("team", "playbook", f"plan={plan['id']} playbook={plan['playbook']} tier={plan['difficulty']['tier']}")
    lines = [
        C.L(f"Playbook: {plan['title']} ({plan['playbook']})", f"Playbook: {plan['title']} ({plan['playbook']})"),
        C.L(f"Difficulty: {plan['difficulty']['score']}/100 → {plan['difficulty']['tier']}",
            f"Zorluk: {plan['difficulty']['score']}/100 → {plan['difficulty']['tier']}"),
        C.L(f"Captain: {plan['captain']}", f"Kaptan: {plan['captain']}"),
        C.L("Members:", "Üyeler:"),
    ]
    for m in plan["members"]:
        lines.append(f"  • {m['role']}  [{m['model_tier']} → {m['model']['model']}, {m['model']['thinking']}]  tools={m['toolset']}")
    lines.append(C.L("Phases:", "Aşamalar:"))
    for ph in plan["phases"]:
        lines.append(f"  {ph['name']}: {', '.join(ph['roles'])} → {ph['output']}")
    lines.append(C.L(f"Plan: {tw_root() / 'plans' / (plan['id'] + '.json')}", f"Plan: {tw_root() / 'plans' / (plan['id'] + '.json')}"))
    _out(plan, "\n".join(lines), as_json)
    return 0


def _cmd_assign(args: list[str], as_json: bool) -> int:
    if C.pop_flag(args, "--show"):
        cfg = config()
        _out({"model_tiers": cfg["model_tiers"], "thresholds": cfg["tier_thresholds"], "config": str(tw_root() / "config.json")},
             "\n".join(f"  {k:<8} model={v['model']} thinking={v['thinking']} max_tokens={v['max_tokens']}"
                       for k, v in cfg["model_tiers"].items()), as_json)
        return 0
    tier = C.pop_opt(args, "--tier")
    if tier:
        # minis-team assign --tier light model=... thinking=LOW max_tokens=800
        cfg = config()
        for a in args[2:]:
            if "=" not in a:
                continue
            k, v = a.split("=", 1)
            if k == "max_tokens":
                v = C.safe_int(v, cfg["model_tiers"].get(tier, {}).get("max_tokens", 800))
            if tier in cfg["model_tiers"]:
                cfg["model_tiers"][tier][k] = v
        _save_config(cfg)
        _out({"tier": tier, "config": cfg["model_tiers"].get(tier)}, C.L(f"tier '{tier}' updated", f"'{tier}' kademesi güncellendi"), as_json)
        return 0
    override = C.safe_int(C.pop_opt(args, "--difficulty", "-d"), None)
    rest = [a for a in args[1:] if not a.startswith("--")]
    task = " ".join(rest).strip()
    if not task:
        print(C.L('usage: minis-team assign "<task>" [--difficulty N] | --show | --tier light model=... ',
                  'kullanım: minis-team assign "<görev>" [--difficulty N] | --show | --tier light model=...'))
        return 2
    plan = build_plan(task, override)
    rows = [{"role": m["role"], "tier": m["model_tier"], "model": m["model"]["model"],
             "thinking": m["model"]["thinking"], "max_tokens": m["model"]["max_tokens"]} for m in plan["members"]]
    _out({"task": task, "difficulty": plan["difficulty"], "playbook": plan["playbook"], "assignments": rows},
         "\n".join([f"{C.L('Zorluk', 'Difficulty')}: {plan['difficulty']['score']}/100 → {plan['difficulty']['tier']}"] +
                   [f"  {r['role']:<28} {r['tier']:<8} {r['model']} (thinking={r['thinking']}, max={r['max_tokens']})" for r in rows]),
         as_json)
    return 0


def _triage_llm_playbook(task: str) -> dict | None:
    """Opsiyonel LLM sınıflandırıcı: `minis-model-use` üzerinden playbook seçtirir.

    Model yoksa / cevap ayrıştırılamazsa None döner — çağıran sezgisel sonuca düşer.
    Yalnız PLAYBOOKS kimliklerinden biri kabul edilir; uydurma kimlik yok sayılır.
    """
    ids = [p["id"] for p in PLAYBOOKS]
    lines = [f"- {p['id']}: {p['title']} ({', '.join(p['keywords'][:6]) or 'generic'})" for p in PLAYBOOKS]
    prompt = ("Aşağıdaki kullanıcı görevini en iyi karşılayan playbook kimliğini seç.\n"
              "Yalnız tek satır döndür: PLAYBOOK=<id>\n\n" + "\n".join(lines) +
              f"\n\nGörev: {task}")
    try:
        from . import roles as R  # tembel içe alma (döngüyü önler)
        ok, text = R._llm(prompt, system="Sen bir triyaj sınıflandırıcısısın; yalnız geçerli playbook kimliği seçersin.", max_tokens=40)
    except Exception:
        return None
    if not ok or not text:
        return None
    m = re.search(r"PLAYBOOK\s*=\s*([a-z0-9-]+)", text, re.IGNORECASE)
    if m:
        chosen = m.group(1) if m.group(1) in ids else None
    else:
        chosen = next((pid for pid in ids if pid in text), None)
    if not chosen:
        return None
    return {"playbook": chosen, "raw": C.truncate(text, 120)}


def _cmd_triage(args: list[str], as_json: bool) -> int:
    use_llm = C.pop_flag(args, "--llm")
    rest = [a for a in args[1:] if not a.startswith("--")]
    task = " ".join(rest).strip()
    if not task:
        print(C.L('usage: minis-team triage "<task>" [--llm]', 'kullanım: minis-team triage "<görev>" [--llm]'))
        return 2
    plan = build_plan(task)
    llm_pick = _triage_llm_playbook(task) if use_llm else None
    if llm_pick and llm_pick["playbook"] != plan["playbook"]:
        chosen = next(p for p in PLAYBOOKS if p["id"] == llm_pick["playbook"])
        plan = build_plan(task, difficulty_override=None)
        plan["playbook"] = chosen["id"]
        plan["title"] = chosen["title"]
        plan["voting"] = bool(chosen.get("voting"))
        plan["members"] = [
            {"role": rn, "known": _role(rn) is not None, "toolset": (_role(rn) or {}).get("tools") or "T_READONLY",
             "tools": tools_for(rn), "model_tier": role_tier(rn, plan["difficulty"]["tier"], voting=plan["voting"]),
             "model": tier_cfg(role_tier(rn, plan["difficulty"]["tier"], voting=plan["voting"])),
             "reason": (_role(rn) or {}).get("description", "")}
            for rn in chosen["roles"]
        ]
        plan["phases"] = [{"name": ph["name"], "roles": ph["roles"], "output": ph["output"],
                            "model_tier": role_tier(ph["roles"][0], plan["difficulty"]["tier"], voting=plan["voting"]) if ph["roles"] else plan["difficulty"]["tier"]}
                           for ph in chosen["phases"]]
        plan["captain"] = plan["members"][0]["role"] if plan["members"] else None
        plan["acceptance"] = chosen.get("acceptance", [])
    t = task.casefold()
    needs_council = any(w in t for w in ("konsey", "karar", "strateji", "yatırım", "hukuk", "etik", "council")) or plan["playbook"] == "council-decision"
    needs_debate = any(w in t for w in ("tartış", "münazara", "karşı görüş", "lehte", "aleyhte", "debate")) or plan["playbook"] == "debate-topic"
    result = {
        "task": task,
        "intent": {"playbook": plan["playbook"], "title": plan["title"], "match": plan["match"],
                   "classifier": "llm" if use_llm else "heuristic",
                   "llm": llm_pick},
        "difficulty": plan["difficulty"],
        "team": [m["role"] for m in plan["members"]],
        "captain": plan["captain"],
        "needs_council": needs_council,
        "needs_debate": needs_debate,
        "needs_synthesis": len(plan["members"]) > 1,
        "synthesis": {"role": "Sentezci", "tier": config()["synthesis"].get("tier", "strong"),
                      "model": tier_cfg(config()["synthesis"].get("tier", "strong"))},
        "next": [
            f'minis-team playbook "{C.truncate(task, 80)}"',
            f'minis-collab handoff new --from {plan["captain"]} --to {plan["members"][1]["role"] if len(plan["members"]) > 1 else plan["captain"]} --task "..."',
        ],
    }
    trace_add(None, "state_change", "triyaj", to="triaged", data={"playbook": plan["playbook"], "tier": plan["difficulty"]["tier"]})
    _out(result,
         "\n".join([
             f"{C.L('Triyaj', 'Triage')}: {plan['title']} ({plan['playbook']})  zorluk={plan['difficulty']['score']}/100 → {plan['difficulty']['tier']}",
             f"{C.L('Ekip', 'Team')}: {', '.join(result['team'])}",
             f"{C.L('Kaptan', 'Captain')}: {result['captain']} | " + (C.L('konsey oylaması gerekli', 'council vote needed') if needs_council else C.L('oylama sıradan', 'no special vote')),
             f"{C.L('Sentezci', 'Synthesizer')}: {result['synthesis']['role']} ({result['synthesis']['tier']})",
             f"→ {result['next'][0]}",
         ]),
         as_json)
    return 0


def _cmd_synthesize(args: list[str], as_json: bool) -> int:
    out_path = C.pop_opt(args, "--out", "-o")
    title = C.pop_opt(args, "--title", "-t", default="") or ""
    use_llm = C.pop_flag(args, "--llm")
    files = [a for a in args[1:] if not a.startswith("--")]
    items: list[dict] = []
    if files:
        for f in files:
            p = Path(f)
            if p.is_file():
                raw = p.read_text(encoding="utf-8", errors="replace")
                try:
                    d = json.loads(raw)
                    items += d if isinstance(d, list) else [d]
                except Exception:
                    items.append({"role": p.stem, "output": raw})
    elif not sys.stdin.isatty():
        try:
            raw = sys.stdin.read()
        except Exception:
            raw = ""
        try:
            d = json.loads(raw) if raw.strip() else []
            items = d if isinstance(d, list) else [d]
        except Exception:
            items = [{"role": "input", "output": raw}] if raw.strip() else []
    if not items:
        print(C.L("usage: minis-team synthesize <results.json>... [--title T] [--out FILE]",
                  "kullanım: minis-team synthesize <sonuclar.json>... [--title T] [--out FILE]"))
        return 2

    contributions, open_items, conflicts, done = [], [], [], 0
    for it in items:
        role = str(it.get("role") or it.get("agent") or "katkı")
        status = str(it.get("status") or "ok").lower()
        output = str(it.get("output") or it.get("result") or "").strip()
        contributions.append({"role": role, "status": status, "output": output,
                              "confidence": it.get("confidence"), "artifacts": it.get("artifacts") or []})
        if status in ("ok", "done", "completed", "accepted"):
            done += 1
        else:
            open_items.append({"role": role, "reason": it.get("reason") or status,
                               "detail": C.truncate(output or it.get("error") or "", 200)})
        for c in it.get("conflicts") or []:
            conflicts.append({"role": role, "conflict": str(c)})
    synth_id = _new_id("syn")
    head = title or (contributions[0]["role"] + " sentezi")
    lines = [f"# {head}", "", f"_{C.L('Sentez', 'Synthesis')} {synth_id} · {len(contributions)} {C.L('katkı', 'contributions')} · {done} {C.L('tamam', 'done')}_", ""]
    if conflicts or open_items:
        lines.append("## " + C.L("Açık kalanlar", "Open items"))
        for o in open_items:
            lines.append(f"- **{o['role']}**: {o['reason']}" + (f" — {o['detail']}" if o["detail"] else ""))
        for cf in conflicts:
            lines.append(f"- {C.L('çatışma', 'conflict')} **{cf['role']}**: {cf['conflict']}")
        lines.append("")
    lines.append("## " + C.L("Ortak sonuç", "Consensus"))
    if contributions:
        lines.append(contributions[0]["output"] or C.L("(katkı boş)", "(empty contribution)"))
    for c2 in contributions[1:]:
        lines.append("")
        lines.append(f"### {c2['role']}")
        lines.append(c2["output"] or C.L("(katkı boş)", "(empty contribution)"))
    if use_llm:
        try:
            from . import roles as R  # tembel içe alma (döngüyü önler)
            ok, text = R._llm("\n\n".join(f"[{c2['role']}]\n{c2['output']}" for c2 in contributions),
                              system="Birden fazla ajanın çıktısını tek tutarlı yanıta sentezle; çelişkileri açıkça belirt.")
            if ok:
                lines = [f"# {head}", "", text]
        except Exception:
            pass
    md = "\n".join(lines).rstrip() + "\n"
    result = {"id": synth_id, "title": head, "contributions": contributions,
              "open_items": open_items, "conflicts": conflicts, "done": done,
              "text": md, "tier": config()["synthesis"].get("tier", "strong")}
    if out_path:
        Path(out_path).write_text(md, encoding="utf-8")
        result["path"] = str(Path(out_path))
    else:
        dest = _d("syntheses") / f"{synth_id}.md"
        dest.write_text(md, encoding="utf-8")
        result["path"] = str(dest)
    C.write_json(_d("syntheses") / f"{synth_id}.json", result)
    _out(result, md + f"\n[{C.L('kayıt', 'saved')}: {result['path']}]", as_json)
    return 0


# ───────────────────────────── komut: RBAC ─────────────────────────────

def _cmd_rbac(args: list[str], as_json: bool) -> int:
    sub = args[1] if len(args) > 1 else "matrix"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-team rbac — role → tool access, joined with minis-org-policy + minis-privilege\n\n"
            "  minis-team rbac check <role> <tool>\n"
            "  minis-team rbac role <role>            effective tools for a role\n"
            "  minis-team rbac matrix [--role R] [--json]\n"
            "  minis-team rbac policy                 org-policy tool allow-list and privilege state\n",
            "minis-team rbac — rol → araç erişimi; minis-org-policy + minis-privilege ile birleşik\n\n"
            "  minis-team rbac check <rol> <araç>\n"
            "  minis-team rbac role <rol>             rolün etkin araçları\n"
            "  minis-team rbac matrix [--role R] [--json]\n"
            "  minis-team rbac policy                 kurumsal politika izin listesi ve privilege durumu\n"))
        return 0
    if sub == "policy":
        pol = _org_policy_rbac()
        priv = _privilege_state()
        _out({"org_policy": pol, "privilege": priv, "privileged_tools": sorted(PRIVILEGED_TOOLS)},
             f"org-policy: {pol['tools_allowed'] if pol['tools_allowed'] is not None else '(yok — politika kısıtı uygulanmıyor)'}  kaynak={pol['source']}\n"
             f"privilege: automation_enabled={priv['automation_enabled']} backend={priv.get('preferred_backend')}",
             as_json)
        return 0
    if sub == "check":
        role = args[2] if len(args) > 2 else ""
        tool = args[3] if len(args) > 3 else ""
        if not role or not tool:
            print(C.L("usage: minis-team rbac check <role> <tool>", "kullanım: minis-team rbac check <rol> <araç>"))
            return 2
        res = rbac_check(role, tool)
        _out(res, f"{res['verdict'].upper()}: {role} → {tool}" + ("".join(f"\n  - {r}" for r in res["reasons"])), as_json)
        return 0 if res["verdict"] == "allow" else 3
    if sub == "role":
        role = args[2] if len(args) > 2 else ""
        if not role:
            print(C.L("usage: minis-team rbac role <role>", "kullanım: minis-team rbac role <rol>"))
            return 2
        pol = _org_policy_rbac()
        tools = tools_for(role)
        if pol["tools_allowed"] is not None:
            tools = [t for t in tools if t in pol["tools_allowed"] or "*" in pol["tools_allowed"]]
        if not _privilege_state()["automation_enabled"]:
            tools = [t for t in tools if t not in PRIVILEGED_TOOLS]
        known = _role(role) is not None
        _out({"role": role, "known_role": known, "tools": tools, "count": len(tools),
              "org_policy": pol, "privilege_automation_enabled": _privilege_state()["automation_enabled"]},
             f"{role}: {len(tools)} {C.L('araç', 'tools')} → {', '.join(tools)}", as_json)
        return 0 if known else 1
    # matrix
    role_filter = C.pop_opt(args, "--role", "-r")
    pol = _org_policy_rbac()
    priv = _privilege_state()
    rows = []
    for r in _catalog().get("roles", []):
        name = r.get("name", "")
        if role_filter and role_filter.casefold() not in name.casefold():
            continue
        tools = tools_for(name)
        if pol["tools_allowed"] is not None:
            tools = [t for t in tools if t in pol["tools_allowed"] or "*" in pol["tools_allowed"]]
        if not priv["automation_enabled"]:
            tools = [t for t in tools if t not in PRIVILEGED_TOOLS]
        rows.append({"role": name, "toolset": r.get("tools"), "tools": tools})
    _out({"roles": rows, "count": len(rows), "org_policy": pol, "privilege": priv},
         "\n".join(f"  {r['role']:<30} {r['toolset']:<11} {len(r['tools'])}" for r in rows[:60]) +
         (f"\n  … {len(rows) - 60} more" if len(rows) > 60 else ""), as_json)
    return 0


# ───────────────────────────── komut: trace / health / journal ─────────────────────────────

def _cmd_trace(args: list[str], as_json: bool) -> int:
    sub = args[1] if len(args) > 1 else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-team trace — session event log (messages, tool calls, state changes) with replay\n\n"
            "  minis-team trace record --type message|tool_call|state_change|handoff|vote|note --actor ROLE [--tool T] [--status ok|error] [--duration MS] [--text S] [--data JSON] [--session S]\n"
            "  minis-team trace list [--session S] [--limit 20]\n"
            "  minis-team trace replay [--session S] [--from N] [--to N] [--json]\n"
            "  minis-team trace export --out FILE [--session S]\n",
            "minis-team trace — oturum olay kaydı (mesaj, araç çağrısı, durum değişimi) ve geri oynatma\n\n"
            "  minis-team trace record --type message|tool_call|state_change|handoff|vote|note --actor ROL [--tool T] [--status ok|error] [--duration MS] [--text S] [--data JSON] [--session S]\n"
            "  minis-team trace list [--session S] [--limit 20]\n"
            "  minis-team trace replay [--session S] [--from N] [--to N] [--json]\n"
            "  minis-team trace export --out FILE [--session S]\n"))
        return 0
    session = C.pop_opt(args, "--session", "-s")
    if sub == "record":
        et = C.pop_opt(args, "--type", "-t", default="note") or "note"
        actor = C.pop_opt(args, "--actor", "-a", default=os.environ.get("MINIS_ROLE") or "system") or "system"
        tool = C.pop_opt(args, "--tool")
        status = C.pop_opt(args, "--status")
        dur = C.safe_int(C.pop_opt(args, "--duration", "--ms"), None)
        text = C.pop_opt(args, "--text", "--message")
        data_raw = C.pop_opt(args, "--data")
        data = None
        if data_raw:
            try:
                data = json.loads(data_raw)
            except Exception:
                data = {"raw": data_raw}
        ev = trace_add(session, et, actor, tool=tool, status=status, duration_ms=dur, text=text, data=data)
        _out(ev, f"#{ev['seq']} {C.iso(ev['ts'])} [{ev['type']}] {ev['actor']}" + (f" {tool}" if tool else "") + (f" {status}" if status else ""), as_json)
        return 0
    if sub == "export":
        outp = C.pop_opt(args, "--out", "-o")
        sid, path = trace_file(session)
        if not outp:
            _out({"session": sid, "path": str(path)}, f"{sid}: {path}", as_json)
            return 0
        Path(outp).write_text(path.read_text(encoding="utf-8") if path.is_file() else "", encoding="utf-8")
        n = len(C.read_jsonl(path)) if path.is_file() else 0
        _out({"session": sid, "out": outp, "events": n}, f"{n} {C.L('olay', 'events')} → {outp}", as_json)
        return 0
    if sub == "list":
        rows = []
        for sid in ([_session_id(session)] if session else _sessions()):
            p = tw_root() / "sessions" / sid / "events.jsonl"
            if p.is_file():
                evs = C.read_jsonl(p)
                rows.append({"session": sid, "events": len(evs), "last": evs[-1].get("ts") if evs else None})
        _out({"sessions": rows}, "\n".join(f"  {r['session']}  {r['events']} events  {C.iso(r['last']) if r['last'] else ''}" for r in rows)
             or C.L("no traced sessions", "izlenen oturum yok"), as_json)
        return 0
    if sub == "replay":
        sid, path = trace_file(session)
        if not path.is_file():
            print(C.L(f"no trace for session '{sid}'", f"'{sid}' oturumu için iz yok"))
            return 1
        lo = C.safe_int(C.pop_opt(args, "--from"), 1) or 1
        hi = C.safe_int(C.pop_opt(args, "--to"), 10 ** 9) or 10 ** 9
        evs = [e for e in C.read_jsonl(path) if lo <= (e.get("seq") or 0) <= hi]
        limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 200) or 200
        evs = evs[:limit]
        lines = []
        t0 = evs[0]["ts"] if evs else 0
        for e in evs:
            dt = (e.get("ts", t0) - t0) / 1000
            detail = ""
            if e.get("tool"):
                detail += f" tool={e['tool']}"
            if e.get("status"):
                detail += f" status={e['status']}"
            if e.get("duration_ms") is not None:
                detail += f" {e['duration_ms']}ms"
            if e.get("to"):
                detail += f" → {e['to']}"
            if e.get("text"):
                detail += f" \"{C.truncate(e['text'], 80)}\""
            if e.get("data"):
                detail += f" data={json.dumps(e['data'], ensure_ascii=False)[:120]}"
            lines.append(f"{e.get('seq'):>4} +{dt:6.2f}s {C.iso(e.get('ts'))} [{e.get('type')}] {e.get('actor')}{detail}")
        _out({"session": sid, "events": evs}, "\n".join(lines) or C.L("(empty)", "(boş)"), as_json)
        return 0
    if sub == "health":
        return _cmd_health(args, as_json)
    print(C.L(f"unknown trace subcommand: {sub}", f"bilinmeyen trace alt komutu: {sub}"))
    return 2


def _cmd_health(args: list[str], as_json: bool) -> int:
    session = C.pop_opt(args, "--session", "-s")
    st = health_stats(session)
    lines = [
        C.L(f"Team health — {st['events_total']} events across {len(st['sessions'])} session(s)",
            f"Ekip sağlığı — {len(st['sessions'])} oturumda {st['events_total']} olay"),
    ]
    if st["roles"]:
        lines.append(C.L("Roles:", "Roller:"))
        for r in st["roles"][:20]:
            lines.append(f"  {r['role']:<28} done={r['completed']:<3} tools={r['tool_calls']:<3} err={r['errors']} "
                         f"({int(r['error_rate'] * 100)}%) avg={r['avg_tool_ms']}ms handoff={r['handoffs']} vote={r['votes']}")
    if st["tools"]:
        lines.append(C.L("Tools:", "Araçlar:"))
        for t in st["tools"][:15]:
            lines.append(f"  {t['tool']:<22} calls={t['calls']:<4} errors={t['errors']:<3} ({int(t['error_rate'] * 100)}%) avg={t['avg_ms']}ms")
    _out(st, "\n".join(lines), as_json)
    return 0


def _cmd_journal(args: list[str], as_json: bool) -> int:
    """Panelin günlük akışı: handoff + vote + state_change + note olayları."""
    session = C.pop_opt(args, "--session", "-s")
    limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 50) or 50
    kinds = C.pop_opt(args, "--type", "-t")
    sid, path = trace_file(session)
    if not path.is_file():
        _out({"session": sid, "events": []}, C.L("journal is empty", "günlük akışı boş"), as_json)
        return 0
    evs = [e for e in C.read_jsonl(path) if not kinds or e.get("type") in kinds.split(",")]
    evs = evs[-limit:]
    lines = []
    for e in evs:
        hop = f"{e.get('from', '')}→{e.get('to', '')} " if e.get("type") == "handoff" else ""
        lines.append(f"  {C.iso(e.get('ts'))} [{e.get('type')}] {e.get('actor')} {hop}{e.get('note') or e.get('text') or ''}")
    _out({"session": sid, "events": evs},
         "\n".join(lines) or C.L("journal is empty", "günlük akışı boş"),
         as_json)
    return 0


# ───────────────────────────── komut: handoff protokolü ─────────────────────────────

def handoff_dir() -> Path:
    return _d("handoffs")


def _handoff_fields(args: list[str]) -> dict:
    constraints = C.pop_multi(args, "--constraint", "--constraint")
    acceptance = C.pop_multi(args, "--accept", "--acceptance")
    artifacts = C.pop_multi(args, "--artifact")
    return {
        "from": C.pop_opt(args, "--from", "-f") or os.environ.get("MINIS_ROLE") or "user",
        "to": C.pop_opt(args, "--to", "-t") or "",
        "task": C.pop_opt(args, "--task", "--title") or "",
        "context": C.pop_opt(args, "--context", "--ctx") or "",
        "constraints": constraints,
        "expected_output": C.pop_opt(args, "--expected", "--output", default="") or "",
        "acceptance": acceptance,
        "artifacts": artifacts,
        "priority": (C.pop_opt(args, "--priority", "-p", default="normal") or "normal").lower(),
        "deadline": C.pop_opt(args, "--deadline"),
        "parent": C.pop_opt(args, "--parent"),
        "notes": C.pop_opt(args, "--notes", default="") or "",
    }


def _cmd_handoff(args: list[str], as_json: bool) -> int:
    sub = args[1] if len(args) > 1 else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-collab handoff — standard task handoff protocol (" + f"v{PROTOCOL_VERSION}" + ")\n\n"
            "  minis-collab handoff new --from R --to R --task \"...\" [--context S] [--constraint S]... [--expected S]\n"
            "                           [--accept S]... [--artifact P]... [--priority high|normal|low] [--parent ID]\n"
            "  minis-collab handoff list [--open] [--role R]\n"
            "  minis-collab handoff show <id>\n"
            "  minis-collab handoff accept <id> | reject <id> --reason S | done <id> --result S [--artifact P]...\n",
            "minis-collab handoff — standart görev devri protokolü (" + f"v{PROTOCOL_VERSION}" + ")\n\n"
            "  minis-collab handoff new --from R --to R --task \"...\" [--context S] [--constraint S]... [--expected S]\n"
            "                           [--accept S]... [--artifact P]... [--priority high|normal|low] [--parent ID]\n"
            "  minis-collab handoff list [--open] [--role R]\n"
            "  minis-collab handoff show <id>\n"
            "  minis-collab handoff accept <id> | reject <id> --reason S | done <id> --result S [--artifact P]...\n"))
        return 0
    if sub == "new":
        f = _handoff_fields(args)
        if not f["to"] or not f["task"]:
            print(C.L("handoff needs --to and --task", "handoff için --to ve --task gerekli"))
            return 2
        missing = [k for k in ("context", "expected_output") if not f[k]]
        if not f["acceptance"]:
            missing.append("acceptance")
        hid = _new_id("h")
        rec = {"protocol_version": PROTOCOL_VERSION, "id": hid, "status": "open", **f,
               "created_at": C.now_ms(), "updated_at": C.now_ms(),
               "history": [{"ts": C.now_ms(), "action": "created", "by": f["from"]}],
               "incomplete_fields": missing}
        C.write_json(handoff_dir() / f"{hid}.json", rec)
        trace_add(None, "handoff", f["from"], **{"from": f["from"], "to": f["to"], "handoff": hid,
                  "note": C.truncate(f["task"], 120), "text": f["task"], "status": "open"})
        C.audit("collab", "handoff:new", f"id={hid} {f['from']}→{f['to']}")
        _out(rec, f"{hid}  {f['from']} → {f['to']}  [{f['priority']}]  {f['task']}"
                   + ("\n  " + C.L("eksik alanlar", "incomplete fields") + ": " + ", ".join(missing) if missing else ""),
             as_json)
        return 0
    if sub == "list":
        only_open = C.pop_flag(args, "--open")
        role = C.pop_opt(args, "--role", "-r")
        rows = []
        for p in sorted(handoff_dir().glob("*.json"), key=lambda x: x.stat().st_mtime, reverse=True):
            d = C.read_json(p, None) or {}
            if only_open and d.get("status") != "open":
                continue
            if role and role.casefold() not in (str(d.get("to", "")).casefold() + "|" + str(d.get("from", "")).casefold()):
                continue
            rows.append({"id": d.get("id"), "from": d.get("from"), "to": d.get("to"), "status": d.get("status"),
                         "priority": d.get("priority"), "task": d.get("task"), "ts": d.get("created_at")})
        _out({"handoffs": rows}, "\n".join(f"  {r['id']}  {r['status']:<9} {r['from']} → {r['to']}  {C.truncate(r['task'], 60)}" for r in rows)
             or C.L("no handoffs", "handoff yok"), as_json)
        return 0
    # id tabanlı işlemler
    hid = args[2] if len(args) > 2 else ""
    path = handoff_dir() / f"{hid}.json"
    rec = C.read_json(path, None)
    if not isinstance(rec, dict):
        print(C.L(f"handoff not found: {hid}", f"handoff bulunamadı: {hid}"))
        return 1
    if sub == "show":
        _out(rec, json.dumps(rec, ensure_ascii=False, indent=2), as_json)
        return 0
    if sub in ("accept", "reject", "done"):
        if sub == "accept":
            rec["status"] = "accepted"
            rec["accepted_at"] = C.now_ms()
        elif sub == "reject":
            rec["status"] = "rejected"
            rec["reason"] = C.pop_opt(args, "--reason", "-r") or ""
            rec["rejected_at"] = C.now_ms()
        else:
            rec["status"] = "done"
            rec["result"] = C.pop_opt(args, "--result", default="") or ""
            rec["artifacts"] = list(rec.get("artifacts") or []) + C.pop_multi(args, "--artifact")
            rec["done_at"] = C.now_ms()
        rec["updated_at"] = C.now_ms()
        rec.setdefault("history", []).append({"ts": C.now_ms(), "action": sub, "by": os.environ.get("MINIS_ROLE") or "user"})
        C.write_json(path, rec)
        trace_add(None, "state_change", os.environ.get("MINIS_ROLE") or "user", to=rec["status"],
                  data={"handoff": hid}, text=C.truncate(rec.get("task", ""), 100))
        _out(rec, f"{hid} → {rec['status']}", as_json)
        return 0
    print(C.L(f"unknown handoff subcommand: {sub}", f"bilinmeyen handoff alt komutu: {sub}"))
    return 2


# ───────────────────────────── komut: konsey oylaması ─────────────────────────────

def council_dir() -> Path:
    return _d("council")


def _vote_tally(rec: dict) -> dict:
    votes = rec.get("votes") or {}
    members = rec.get("members") or []
    counts = {"yes": 0, "no": 0, "abstain": 0}
    w = {"yes": 0.0, "no": 0.0, "abstain": 0.0}
    for _role, v in votes.items():
        ch = str(v.get("vote", "abstain")).lower()
        if ch not in counts:
            ch = "abstain"
        counts[ch] += 1
        w[ch] += float(v.get("confidence") or 1)
    cast = counts["yes"] + counts["no"]
    participation = round(len(votes) / len(members), 3) if members else (1.0 if votes else 0.0)
    rule = rec.get("rule") or "majority"
    quorum_ratio = float(rec.get("quorum_ratio") or 0.5)
    quorum_met = participation >= quorum_ratio and bool(votes)
    if not quorum_met:
        decision = "pending"
    elif rule == "chair":
        chair = rec.get("chair") or (members[0] if members else "")
        cv = (votes.get(chair) or {}).get("vote")
        decision = "accepted" if cv == "yes" else ("rejected" if cv == "no" else "pending")
    elif rule == "supermajority":
        decision = "accepted" if cast and counts["yes"] >= (2 / 3) * cast else "rejected"
    elif rule == "consensus":
        decision = "accepted" if cast and counts["no"] == 0 and counts["yes"] >= 1 else "rejected"
    else:
        decision = "accepted" if counts["yes"] > counts["no"] else ("rejected" if counts["no"] > counts["yes"] else "pending")
    unanimity = round(counts["yes"] / cast, 3) if cast else 0.0
    return {"rule": rule, "quorum_ratio": quorum_ratio, "members": len(members), "votes_cast": len(votes),
            "participation": participation, "quorum_met": quorum_met, "counts": counts, "weighted": {k: round(v, 2) for k, v in w.items()},
            "unanimity": unanimity, "decision": decision,
            "objections": [{"role": r, "rationale": v.get("rationale", ""), "confidence": v.get("confidence")}
                           for r, v in votes.items() if str(v.get("vote")).lower() == "no"]}


def _cmd_council(args: list[str], as_json: bool) -> int:
    sub = args[1] if len(args) > 1 else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-collab council — council/debate voting with rationale and consensus\n\n"
            "  minis-collab council open --topic \"...\" --members \"A,B,C\" [--rule majority|supermajority|consensus|chair] [--chair R] [--quorum-ratio 0.5]\n"
            "  minis-collab council vote <id> --role R --vote yes|no|abstain [--confidence 1-5] [--rationale \"...\"]\n"
            "  minis-collab council close <id> [--note \"...\"]\n"
            "  minis-collab council show <id> | list\n",
            "minis-collab council — gerekçeli konsey/tartışma oylaması ve uzlaşma\n\n"
            "  minis-collab council open --topic \"...\" --members \"A,B,C\" [--rule majority|supermajority|consensus|chair] [--chair R] [--quorum-ratio 0.5]\n"
            "  minis-collab council vote <id> --role R --vote yes|no|abstain [--confidence 1-5] [--rationale \"...\"]\n"
            "  minis-collab council close <id> [--note \"...\"]\n"
            "  minis-collab council show <id> | list\n"))
        return 0
    if sub == "open":
        topic = C.pop_opt(args, "--topic", "-t") or ""
        members_raw = C.pop_opt(args, "--members", "-m", default="") or ""
        rule = (C.pop_opt(args, "--rule", default=config()["council"].get("rule", "majority")) or "majority").lower()
        chair = C.pop_opt(args, "--chair") or ""
        qr = C.pop_opt(args, "--quorum-ratio", default=str(config()["council"].get("quorum_ratio", 0.5)))
        members = [m.strip() for m in members_raw.split(",") if m.strip()]
        if not topic or not members:
            print(C.L("council open needs --topic and --members", "council open için --topic ve --members gerekli"))
            return 2
        if rule not in ("majority", "supermajority", "consensus", "chair"):
            print(C.L(f"unknown rule: {rule}", f"bilinmeyen kural: {rule}"))
            return 2
        cid = _new_id("c")
        try:
            quorum_ratio = max(0.1, min(1.0, float(qr)))
        except Exception:
            quorum_ratio = 0.5
        rec = {"id": cid, "topic": topic, "members": members, "rule": rule, "chair": chair or members[0],
               "quorum_ratio": quorum_ratio,
               "votes": {}, "status": "open", "created_at": C.now_ms(), "note": ""}
        C.write_json(council_dir() / f"{cid}.json", rec)
        trace_add(None, "note", chair or "konser", note=f"council open: {topic}", data={"council": cid, "members": members})
        _out(rec, f"{cid}  {C.L('konsey açıldı', 'council opened')}: {topic} ({rule}, {len(members)} {C.L('üye', 'members')})", as_json)
        return 0
    if sub == "vote":
        cid = args[2] if len(args) > 2 else ""
        path = council_dir() / f"{cid}.json"
        rec = C.read_json(path, None)
        if not isinstance(rec, dict):
            print(C.L(f"council not found: {cid}", f"konsey bulunamadı: {cid}"))
            return 1
        role = C.pop_opt(args, "--role", "-r") or ""
        vote = (C.pop_opt(args, "--vote", "-v", default="") or "").lower()
        conf = C.safe_int(C.pop_opt(args, "--confidence", "-c", default="3"), 3) or 3
        rationale = C.pop_opt(args, "--rationale", "--why", default="") or ""
        if role not in rec.get("members", []):
            print(C.L(f"'{role}' is not a member of {cid}", f"'{role}' {cid} üyesi değil"))
            return 2
        if vote not in ("yes", "no", "abstain"):
            print(C.L("vote must be yes|no|abstain", "oy yes|no|abstain olmalı"))
            return 2
        if rec.get("status") != "open":
            print(C.L(f"council {cid} is closed", f"{cid} konseyi kapalı"))
            return 2

        def cast(rec2):
            if rec2 is None or rec2.get("status") != "open":
                return None
            rec2.setdefault("votes", {})[role] = {"vote": vote, "confidence": max(1, min(5, conf)),
                                                  "rationale": rationale, "ts": C.now_ms()}
            return rec2

        rec = _locked_json_update(path, cast)
        if rec is None:
            print(C.L(f"council {cid} is closed", f"{cid} konseyi kapalı"))
            return 2
        trace_add(None, "vote", role, vote=vote, confidence=conf, rationale=rationale, data={"council": cid})
        tally = _vote_tally(rec)
        _out({"id": cid, "vote": rec["votes"][role], "tally": tally},
             f"{role} → {vote} (güven {conf})  {tally['counts']['yes']}✓ {tally['counts']['no']}✗ {tally['counts']['abstain']}—  {tally['decision']}", as_json)
        return 0
    if sub == "close":
        cid = args[2] if len(args) > 2 else ""
        path = council_dir() / f"{cid}.json"
        rec = C.read_json(path, None)
        if not isinstance(rec, dict):
            print(C.L(f"council not found: {cid}", f"konsey bulunamadı: {cid}"))
            return 1
        rec["note"] = C.pop_opt(args, "--note", default="") or rec.get("note", "")
        tally = _vote_tally(rec)
        rec["status"] = "closed"
        rec["closed_at"] = C.now_ms()
        rec["tally"] = tally
        rec["decision"] = tally["decision"]
        C.write_json(path, rec)
        trace_add(None, "state_change", rec.get("chair") or "konser", to="council_closed",
                  data={"council": cid, "decision": tally["decision"]}, text=C.truncate(rec.get("topic", ""), 100))
        _out(rec, f"{cid} → {tally['decision']}  ({tally['counts']['yes']}/{tally['counts']['no']}/{tally['counts']['abstain']}, "
                   f"{C.L('katılım', 'participation')} {int(tally['participation'] * 100)}%, {C.L('uzlaşma', 'unanimity')} {int(tally['unanimity'] * 100)}%)", as_json)
        return 0
    if sub == "show":
        cid = args[2] if len(args) > 2 else ""
        rec = C.read_json(council_dir() / f"{cid}.json", None)
        if not isinstance(rec, dict):
            print(C.L(f"council not found: {cid}", f"konsey bulunamadı: {cid}"))
            return 1
        rec.setdefault("tally", _vote_tally(rec))
        _out(rec, json.dumps(rec, ensure_ascii=False, indent=2), as_json)
        return 0
    if sub == "list":
        rows = []
        for p in sorted(council_dir().glob("*.json"), key=lambda x: x.stat().st_mtime, reverse=True)[:30]:
            d = C.read_json(p, None) or {}
            rows.append({"id": d.get("id"), "topic": d.get("topic"), "status": d.get("status"),
                         "decision": d.get("decision") or _vote_tally(d)["decision"], "votes": len(d.get("votes") or {})})
        _out({"councils": rows}, "\n".join(f"  {r['id']}  {r['status']:<7} {r['decision']:<8} {r['votes']} oy  {C.truncate(r['topic'], 60)}" for r in rows)
             or C.L("no councils", "konsey yok"), as_json)
        return 0
    print(C.L(f"unknown council subcommand: {sub}", f"bilinmeyen council alt komutu: {sub}"))
    return 2


# ───────────────────────────── komut: paylaşılan ekip belleği ─────────────────────────────

MEMORY_KINDS = ("preference", "decision", "fact", "credential-status", "artifact")
SECRET_RE = re.compile(
    r"(sk-[A-Za-z0-9]{16,}|gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|AIza[0-9A-Za-z_-]{20,}"
    r"|xox[baprs]-[A-Za-z0-9-]{10,}|-----BEGIN [A-Z ]*PRIVATE KEY-----"
    r"|\b(api[_-]?key|token|secret|password|passwd)\b\s*[:=]\s*\S{6,})",
    re.IGNORECASE,
)


def memory_dir(session: str | None = None) -> Path:
    d = _d("memory") / _session_id(session)
    d.mkdir(parents=True, exist_ok=True)
    return d


def _mem_key(key: str) -> str:
    k = re.sub(r"[^A-Za-z0-9_.:-]", "_", (key or "").strip())
    return k[:120] or "key"


def _cmd_memory(args: list[str], as_json: bool) -> int:
    sub = args[1] if len(args) > 1 else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-collab memory — shared team memory (scoped to the session or the whole team)\n\n"
            "  minis-collab memory set <key> <value> [--kind preference|decision|fact|credential-status|artifact] [--by ROLE] [--ttl SEC] [--team]\n"
            "  minis-collab memory get <key> [--team]\n"
            "  minis-collab memory list [--kind K] [--team]\n"
            "  minis-collab memory forget <key> [--team]\n"
            "  minis-collab memory path\n"
            "Never store secret values: credential-status only records the STATUS (invalid/expired/missing).\n",
            "minis-collab memory — paylaşılan ekip belleği (oturum ya da tüm ekip kapsamlı)\n\n"
            "  minis-collab memory set <anahtar> <değer> [--kind preference|decision|fact|credential-status|artifact] [--by ROL] [--ttl SN] [--team]\n"
            "  minis-collab memory get <anahtar> [--team]\n"
            "  minis-collab memory list [--kind K] [--team]\n"
            "  minis-collab memory forget <anahtar> [--team]\n"
            "  minis-collab memory path\n"
            "Asla gizli değer saklama: credential-status yalnız DURUM yazar (invalid/expired/missing).\n"))
        return 0
    if sub == "path":
        p = tw_root() / "memory"
        p.mkdir(parents=True, exist_ok=True)
        _out({"path": str(p), "session_dir": str(memory_dir(None)), "root": str(tw_root() / "memory")},
             f"{p}\n  {C.L('oturum', 'session')}: {memory_dir(None)}", as_json)
        return 0
    team = C.pop_flag(args, "--team")
    session = C.pop_opt(args, "--session", "-s")
    base = (tw_root() / "memory" / "_team") if team else memory_dir(session)
    base.mkdir(parents=True, exist_ok=True)
    if sub == "set":
        kind = (C.pop_opt(args, "--kind", "-k", default="fact") or "fact").lower()
        by = C.pop_opt(args, "--by", default=os.environ.get("MINIS_ROLE") or "team") or "team"
        ttl = C.safe_int(C.pop_opt(args, "--ttl"), None)
        rest = [a for a in args[2:] if not a.startswith("--")]
        key = rest[0] if rest else ""
        value = " ".join(rest[1:]).strip()
        if not key or not value:
            print(C.L("usage: minis-collab memory set <key> <value> [--kind K]", "kullanım: minis-collab memory set <anahtar> <değer> [--kind K]"))
            return 2
        if kind not in MEMORY_KINDS:
            print(C.L(f"unknown kind: {kind} ({', '.join(MEMORY_KINDS)})", f"bilinmeyen tür: {kind} ({', '.join(MEMORY_KINDS)})"))
            return 2
        if SECRET_RE.search(value) or SECRET_RE.search(key):
            print(C.L("refusing to store a secret value — store only the status (kind=credential-status, value=invalid|expired|missing)",
                      "gizli değer saklamayı reddettim — yalnız durumu yaz (kind=credential-status, değer=invalid|expired|missing)"))
            return 3
        if kind == "credential-status" and not re.fullmatch(r"[a-z0-9 _-]{1,40}", value.lower()):
            print(C.L("credential-status value must be a short status word (invalid/expired/missing/valid)",
                      "credential-status değeri kısa bir durum sözcüğü olmalı (invalid/expired/missing/valid)"))
            return 3
        fk = _mem_key(key)
        entry = {"key": key, "value": value, "kind": kind, "by": by, "ts": C.now_ms(),
                 "expires_at": (C.now_ms() + ttl * 1000) if ttl else None, "scope": "team" if team else "session"}
        _locked_json_update(base / f"{fk}.json", lambda _rec: entry)
        trace_add(session, "note", by, note=f"memory set {key} [{kind}]")
        _out(entry, f"{C.L('kaydedildi', 'saved')}: {key} = {C.truncate(value, 80)} [{kind}] ({entry['scope']})", as_json)
        return 0
    if sub == "get":
        key = args[2] if len(args) > 2 and not args[2].startswith("--") else ""
        if not key:
            print(C.L("usage: minis-collab memory get <key>", "kullanım: minis-collab memory get <anahtar>"))
            return 2
        e = C.read_json(base / f"{_mem_key(key)}.json", None)
        if isinstance(e, dict) and e.get("expires_at") and e["expires_at"] < C.now_ms():
            e = None
        _out(e or {"key": key, "found": False}, json.dumps(e, ensure_ascii=False, indent=2) if e else C.L("not found", "bulunamadı"), as_json)
        return 0 if e else 1
    if sub == "forget":
        key = args[2] if len(args) > 2 and not args[2].startswith("--") else ""
        if not key:
            print(C.L("usage: minis-collab memory forget <key>", "kullanım: minis-collab memory forget <anahtar>"))
            return 2
        p = base / f"{_mem_key(key)}.json"
        if p.is_file():
            p.unlink()
            _out({"key": key, "removed": True}, C.L(f"forgotten: {key}", f"silindi: {key}"), as_json)
            return 0
        _out({"key": key, "removed": False}, C.L("not found", "bulunamadı"), as_json)
        return 1
    # list
    kind = C.pop_opt(args, "--kind", "-k")
    rows = []
    for p in sorted(base.glob("*.json")):
        e = C.read_json(p, None)
        if not isinstance(e, dict):
            continue
        if e.get("expires_at") and e["expires_at"] < C.now_ms():
            continue
        if kind and e.get("kind") != kind:
            continue
        rows.append(e)
    _out({"scope": "team" if team else "session", "entries": rows},
         "\n".join(f"  [{e.get('kind')}] {e.get('key')} = {C.truncate(str(e.get('value')), 80)}  ({e.get('by')})" for e in rows)
         or C.L("memory is empty", "bellek boş"), as_json)
    return 0


# ───────────────────────────── giriş noktaları ─────────────────────────────

TEAM_SUBS = {"playbook", "assign", "triage", "synthesize", "rbac", "trace", "health", "journal", "canvas"}
COLLAB_SUBS = {"handoff", "council", "memory", "journal", "trace"}


def cmd_team_extras(args: list[str]) -> int | None:
    sub = args[0] if args else ""
    if sub not in TEAM_SUBS:
        return None
    as_json = bool(C.pop_flag(args, "--json"))
    if sub == "playbook":
        return _cmd_plan(args, as_json)
    if sub == "assign":
        return _cmd_assign(args, as_json)
    if sub == "triage":
        return _cmd_triage(args, as_json)
    if sub == "synthesize":
        return _cmd_synthesize(args, as_json)
    if sub == "rbac":
        return _cmd_rbac(args, as_json)
    if sub == "trace":
        return _cmd_trace(args, as_json)
    if sub == "health":
        return _cmd_health(args, as_json)
    if sub == "journal":
        return _cmd_journal(args, as_json)
    if sub == "canvas":
        return _cmd_canvas(args, as_json)
    return None


def cmd_collab_extras(args: list[str]) -> int | None:
    sub = args[0] if args else ""
    if sub not in COLLAB_SUBS:
        return None
    as_json = bool(C.pop_flag(args, "--json"))
    if sub == "handoff":
        return _cmd_handoff(args, as_json)
    if sub == "council":
        return _cmd_council(args, as_json)
    if sub == "memory":
        return _cmd_memory(args, as_json)
    if sub == "journal":
        return _cmd_journal(args, as_json)
    if sub == "trace":
        return _cmd_trace(args, as_json)
    return None


def cmd_league_health(args: list[str]) -> int:
    as_json = bool(C.pop_flag(args, "--json"))
    return _cmd_health(args, as_json)


# ───────────────────────────── eşzamanlı yazım koruması ─────────────────────────────

def _locked_json_update(path: Path, mutate):
    """flock altında oku → değiştir → yaz; `mutate(rec)` yeni kaydı döndürür.

    Council oyları, bellek kayıtları ve tuval manifesti birden fazla ajan
    sürecinden aynı anda yazılabilir; kilit olmadan son yazan öncekinin
    oyunu/değişikliğini ezer.
    """
    path.parent.mkdir(parents=True, exist_ok=True)
    with C.lock(path.with_suffix(path.suffix + ".lock")):
        rec = C.read_json(path, None)
        new = mutate(rec if isinstance(rec, dict) else None)
        if new is not None:
            C.write_json(path, new)
        return new


# ───────────────────────────── komut: ekip tuvali (paylaşılan manifest) ─────────────────────────────

CANVAS_MANIFEST = ".canvas/team.json"


def team_canvas_path() -> Path:
    ws = os.environ.get("MINIS_TEAM_WORKSPACE")
    base = Path(ws) if ws else (C.root() / "workspace")
    return base / CANVAS_MANIFEST


def _canvas_stage(role: str) -> str:
    """Tasarımcı taslak çizer → geliştirici HTML'i günceller; diğerleri gözlemci."""
    r = (role or "").casefold()
    if "tasarım" in r or "designer" in r:
        return "designer"
    if "android" in r or "mühendis" in r or "geliştirici" in r or "engineer" in r or "developer" in r:
        return "developer"
    if "test" in r or "qa" in r:
        return "qa"
    return "observer"


def _cmd_canvas(args: list[str], as_json: bool) -> int:
    sub = args[1] if len(args) > 1 else "status"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-team canvas — shared canvas manifest for a team (designer sketch ↔ developer HTML)\n\n"
            "  minis-team canvas open --task \"...\" [--entry designer/index.html]\n"
            "  minis-team canvas update <taskId> --status pending|active|review|done [--output \"...\"] [--file PATH]\n"
            "  minis-team canvas sketch --role Arayüz Tasarımcısı --note \"...\" [--file designer/sketch.html]  (also opens a developer HTML task)\n"
            "  minis-team canvas status [--json]\n"
            "Manifest: <workspace>/.canvas/team.json (the app's canvas overlay reads the same file).\n",
            "minis-team canvas — ekip için paylaşılan tuval manifesti (tasarımcı taslağı ↔ geliştirici HTML)\n\n"
            "  minis-team canvas open --task \"...\" [--entry designer/index.html]\n"
            "  minis-team canvas update <görevId> --status pending|active|review|done [--output \"...\"] [--file YOL]\n"
            "  minis-team canvas sketch --role Arayüz Tasarımcısı --note \"...\" [--file designer/sketch.html]  (also opens a developer HTML task)\n"
            "  minis-team canvas status [--json]\n"
            "Manifest: <çalışma alanı>/.canvas/team.json (uygulamanın tuval katmanı aynı dosyayı okur).\n"))
        return 0
    path = team_canvas_path()

    def load() -> dict:
        d = C.read_json(path, None)
        if not isinstance(d, dict):
            d = {"version": 1, "task": "", "playbook": "", "entry": "designer/index.html",
                 "created_at": C.now_ms(), "updated_at": C.now_ms(), "tasks": [], "sketches": []}
        d.setdefault("tasks", [])
        d.setdefault("sketches", [])
        return d

    if sub == "open":
        task = C.pop_opt(args, "--task", "-t") or ""
        entry = C.pop_opt(args, "--entry", default="designer/index.html") or "designer/index.html"
        if not task:
            print(C.L('usage: minis-team canvas open --task "<task>"', 'kullanım: minis-team canvas open --task "<görev>"'))
            return 2
        plan = build_plan(task)
        tasks = []
        for ph in plan["phases"]:
            for role in ph["roles"]:
                stage = _canvas_stage(role)
                tasks.append({
                    "id": f"T{len(tasks) + 1}",
                    "title": f"{ph['name']}: {ph['output']}",
                    "role": role,
                    "stage": stage,
                    "status": "pending",
                    "output": "",
                    "file": entry if stage in ("designer", "developer") else "",
                })
        rec = {"version": 1, "task": task, "playbook": plan["playbook"], "entry": entry,
               "created_at": C.now_ms(), "updated_at": C.now_ms(), "tasks": tasks, "sketches": []}
        path.parent.mkdir(parents=True, exist_ok=True)
        C.write_json(path, rec)
        trace_add(None, "state_change", plan.get("captain") or "system", to="canvas_open",
                  data={"playbook": plan["playbook"], "tasks": len(tasks)}, text=C.truncate(task, 100))
        _out(rec, f"{C.L('tuval açıldı', 'canvas opened')}: {len(tasks)} {C.L('görev', 'tasks')} → {path}", as_json)
        return 0

    if sub == "update":
        tid = args[2] if len(args) > 2 and not args[2].startswith("--") else ""
        status = (C.pop_opt(args, "--status", "-s", default="") or "").lower()
        output = C.pop_opt(args, "--output", "-o")
        file_ = C.pop_opt(args, "--file")
        if not tid or status not in ("pending", "active", "review", "done"):
            print(C.L("usage: minis-team canvas update <taskId> --status pending|active|review|done [--output S] [--file P]",
                      "kullanım: minis-team canvas update <görevId> --status pending|active|review|done [--output S] [--file P]"))
            return 2

        def mutate(rec):
            rec = rec or {"version": 1, "task": "", "playbook": "", "entry": "designer/index.html",
                          "tasks": [], "sketches": []}
            hit = next((t for t in rec.get("tasks", []) if t.get("id") == tid), None)
            if hit is None:
                return None
            hit["status"] = status
            hit["updated_at"] = C.now_ms()
            if output is not None:
                hit["output"] = output
            if file_ is not None:
                hit["file"] = file_
            rec["updated_at"] = C.now_ms()
            rec["_updated_task"] = dict(hit)
            return rec

        rec = _locked_json_update(path, mutate)
        if rec is None:
            print(C.L(f"task not found: {tid}", f"görev bulunamadı: {tid}"))
            return 1
        hit = rec.pop("_updated_task", {})
        C.write_json(path, rec)
        trace_add(None, "state_change", hit.get("role") or "team", to=status,
                  data={"canvas_task": tid}, text=C.truncate(hit.get("title", ""), 100))
        _out(hit, f"{tid} [{hit.get('role')}] → {status}" + (f"  {hit.get('output')}" if hit.get("output") else ""), as_json)
        return 0

    if sub == "sketch":
        role = C.pop_opt(args, "--role", default="Arayüz Tasarımcısı") or "Arayüz Tasarımcısı"
        note = C.pop_opt(args, "--note", default="") or ""
        file_ = C.pop_opt(args, "--file", default="") or ""
        if not note:
            print(C.L("usage: minis-team canvas sketch --role R --note S [--file P]",
                      "kullanım: minis-team canvas sketch --role R --note S [--file P]"))
            return 2

        def mutate(rec):
            rec = rec or {"version": 1, "task": "", "playbook": "", "entry": "designer/index.html",
                          "tasks": [], "sketches": []}
            ts = C.now_ms()
            rec.setdefault("sketches", []).append({"role": role, "note": note, "file": file_, "ts": ts})
            # [T-canvas-sketch-handoff] Tasarımcı taslağı çizince geliştiriciye aynı tuvalde
            # HTML güncelleme görevi açılır; ilk taslakta görev açılır, sonrakiler output'u günceller.
            dev = next((t for t in rec.setdefault("tasks", []) if t.get("stage") == "developer" and t.get("source") == "sketch"), None)
            if dev is None:
                dev = {"id": f"S{len(rec['tasks']) + 1}", "title": f"HTML güncelle: {C.truncate(note, 60)}",
                       "role": "Android Mühendisi", "stage": "developer", "status": "active",
                       "output": f"Taslak: {note}", "file": rec.get("entry") or "designer/index.html",
                       "source": "sketch", "created_at": ts}
                rec["tasks"].append(dev)
            else:
                dev["status"] = "active"
                dev["output"] = f"Taslak: {note}"
                dev["title"] = f"HTML güncelle: {C.truncate(note, 60)}"
                dev["updated_at"] = ts
            rec["updated_at"] = ts
            rec["_sketch"] = rec["sketches"][-1]
            rec["_dev_task"] = dict(dev)
            return rec

        rec = _locked_json_update(path, mutate)
        sk = rec.pop("_sketch")
        dev_task = rec.pop("_dev_task")
        C.write_json(path, rec)
        trace_add(None, "handoff", role, **{"from": role, "to": dev_task.get("role"),
                  "note": f"canvas sketch -> {dev_task.get('id')}: {C.truncate(note, 80)}",
                  "data": {"file": file_ or rec.get("entry", ""), "task": dev_task.get("id")}})
        _out({"sketch": sk, "handoff_task": dev_task},
             f"{role}: {C.truncate(note, 100)} -> {dev_task.get('role')} [{dev_task.get('id')}] {C.L('task opened', 'görevi açıldı')}", as_json)
        return 0

    # status
    rec = load()
    if not rec.get("task") and not rec.get("tasks"):
        _out({"present": False, "path": str(path)}, C.L("no team canvas manifest", "ekip tuvali manifesti yok"), as_json)
        return 0
    groups: dict[str, list[dict]] = {}
    for t in rec["tasks"]:
        groups.setdefault(t.get("status", "pending"), []).append(t)
    lines = [f"{C.L('Tuval', 'Canvas')}: {rec.get('task', '')}  ({rec.get('playbook', '?')})"]
    for st in ("pending", "active", "review", "done"):
        rows = groups.get(st, [])
        if rows:
            lines.append(f"  {st}: " + ", ".join(f"{t['id']} {t['role']}" for t in rows))
    for sk in rec.get("sketches", [])[-3:]:
        lines.append(f"  ✎ {sk['role']}: {C.truncate(sk['note'], 60)}")
    _out({"present": True, "path": str(path), "manifest": rec}, "\n".join(lines), as_json)
    return 0


# ───────────────────────────── minis-audit: ekip oturumu denetimi ─────────────────────────────

def cmd_audit_team(args: list[str]) -> int:
    """`minis-audit team [--session S] [--replay] [--export FILE] [--json]`.

    minis-audit'in ekip karşılığı: oturumun olay izini (mesaj, araç çağrısı,
    durum değişimi, handoff, oy) ve audit günlüğündeki team/collab/chain
    kayıtlarını tek zaman çizelgesinde birleştirir; `--replay` geri oynatır.
    """
    as_json = bool(C.pop_flag(args, "--json"))
    session = C.pop_opt(args, "--session", "-s")
    replay = C.pop_flag(args, "--replay")
    export = C.pop_opt(args, "--export", "-o")
    limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 200) or 200

    sid, path = trace_file(session)
    events = C.read_jsonl(path) if path.is_file() else []
    audit_rows: list[dict] = []
    adir = C.root() / "audit"
    if adir.is_dir():
        for f in sorted(adir.glob("*.log"))[-14:]:
            if not any(f.name.startswith(p) for p in ("team-", "collab-", "chain-")):
                continue
            for line in f.read_text(encoding="utf-8", errors="replace").splitlines():
                with contextlib.suppress(Exception):
                    audit_rows.append(json.loads(line))
    audit_rows = audit_rows[-limit:]
    combined = [{"source": "trace", **e} for e in events[-limit:]] + \
               [{"source": "audit", **r} for r in audit_rows]
    result = {"session": sid, "trace_events": len(events), "audit_rows": len(audit_rows),
              "health": health_stats(session), "timeline": combined}
    if export:
        Path(export).write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    if replay:
        lines = []
        t0 = events[0]["ts"] if events else 0
        for e in events[:limit]:
            dt = (e.get("ts", t0) - t0) / 1000
            detail = "".join(
                f" {k}={e[k]}" for k in ("tool", "status", "duration_ms", "from", "to", "vote", "confidence")
                if e.get(k) is not None
            )
            body = e.get("note") or e.get("text") or (
                json.dumps(e.get("data"), ensure_ascii=False)[:100] if e.get("data") else "")
            lines.append(f"{e.get('seq', 0):>4} +{dt:6.2f}s [{e.get('type')}] {e.get('actor')}{detail} {body}")
        _out(result, "\n".join(lines) or C.L("(empty trace)", "(iz boş)"), as_json)
        return 0
    lines = [
        f"{C.L('Ekip denetimi', 'Team audit')} — session={sid}: {len(events)} {C.L('iz olayı', 'trace events')}, "
        f"{len(audit_rows)} {C.L('audit satırı', 'audit rows')}",
    ]
    for e in events[-15:]:
        lines.append(f"  {C.iso(e.get('ts'))} [{e.get('type')}] {e.get('actor')} {C.truncate(e.get('note') or e.get('text') or '', 70)}")
    for r in audit_rows[-10:]:
        lines.append(f"  audit {C.iso(r.get('ts'))} [{r.get('action')}] {C.truncate(str(r.get('detail') or ''), 70)}")
    _out(result, "\n".join(lines), as_json)
    return 0


# ───────────────────────────── v1 giriş noktası (ek komutlar) ─────────────────────────────

def cmd_team_extras_v2(args: list[str]) -> int | None:
    sub = args[0] if args else ""
    if sub == "canvas":
        as_json = bool(C.pop_flag(args, "--json"))
        return _cmd_canvas(args, as_json)
    return None
