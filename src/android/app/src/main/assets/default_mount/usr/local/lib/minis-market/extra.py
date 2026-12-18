# -*- coding: utf-8 -*-
"""Meme coin (DexScreener), NFT (CoinGecko), airdrop değerlendirme, korku/açgözlülük."""
import time
import urllib.parse

import providers


# ---- memecoin ---------------------------------------------------------------

def meme_search(query, limit=8, min_liquidity=0):
    """DexScreener'da token ara; likiditeye göre sırala, risk işaretleri koy."""
    key = "meme:%s:%d:%d" % (query.lower(), limit, int(min_liquidity))
    c = providers.cache_get(key, 90)
    if c:
        return c
    url = "https://api.dexscreener.com/latest/dex/search?q=" + urllib.parse.quote(query)
    d = providers._get_json(url)
    pairs = d.get("pairs") or []
    rows = []
    for p in pairs:
        liq = float((p.get("liquidity") or {}).get("usd") or 0)
        if liq < min_liquidity:
            continue
        rows.append({
            "sembol": (p.get("baseToken") or {}).get("symbol", "?"),
            "ad": (p.get("baseToken") or {}).get("name", "?"),
            "zincir": p.get("chainId"), "dex": p.get("dexId"),
            "adres": (p.get("baseToken") or {}).get("address"),
            "fiyat_usd": p.get("priceUsd"),
            "likidite_usd": round(liq, 2),
            "fdv_usd": p.get("fdv"),
            "hacim_24s_usd": float((p.get("volume") or {}).get("h24") or 0),
            "degisim_pct": p.get("priceChange") or {},
            "islemler": p.get("txns") or {},
            "olusturulma": p.get("pairCreatedAt"),
            "url": p.get("url"),
        })
    rows.sort(key=lambda x: -x["likidite_usd"])
    out = []
    for r in rows[:limit]:
        flags = []
        score = 100
        liq = r["likidite_usd"]
        vol = r["hacim_24s_usd"]
        age_h = None
        if r.get("olusturulma"):
            try:
                age_h = max(0.0, (time.time() * 1000 - float(r["olusturulma"])) / 3600000)
            except Exception:
                pass
        if liq < 20000:
            flags.append("düşük likidite (<20k$)")
            score -= 30
        elif liq < 100000:
            flags.append("orta likidite (<100k$)")
            score -= 12
        if vol <= 0:
            flags.append("24s hacim yok")
            score -= 20
        elif vol / max(liq, 1) < 0.5:
            flags.append("hacim/likidite zayıf")
            score -= 10
        if age_h is not None and age_h < 24:
            flags.append("çok yeni (<24s)")
            score -= 15
        if r.get("fdv_usd") and liq and float(r["fdv_usd"]) / liq > 100:
            flags.append("FDV/likidite > 100 (seyreltme riski)")
            score -= 10
        ch24 = (r.get("degisim_pct") or {}).get("h24")
        try:
            ch24 = float(ch24) if ch24 is not None else None
        except Exception:
            ch24 = None
        if ch24 is not None and ch24 > 300:
            flags.append("24s +%s%% — pump riski" % round(ch24))
            score -= 15
        if ch24 is not None and ch24 < -50:
            flags.append("24s %s%% — çöküş" % round(ch24))
            score -= 15
        r["yas_saat"] = round(age_h, 1) if age_h is not None else None
        r["risk_puani"] = max(0, score)   # yüksek = daha az risk
        r["risk_isaretleri"] = flags
        out.append(r)
    res = {"sorgu": query, "adet": len(out), "sonuclar": out,
           "not": "DexScreener anlık verisi; yatırım tavsiyesi değildir. "
                  "Meme coinlerde likidite çekme (rug) riski yüksektir."}
    providers.cache_put(key, res, 90)
    return res


# ---- NFT --------------------------------------------------------------------

def nft_detail(nft_id):
    key = "nft:%s" % nft_id.lower()
    c = providers.cache_get(key, 600)
    if c:
        return c
    d = providers._get_json("https://api.coingecko.com/api/v3/nfts/" + urllib.parse.quote(nft_id))
    floor = d.get("floor_price") or {}
    f24 = d.get("floor_price_24h_percentage_change") or {}
    vol = d.get("volume_24h") or {}
    mc = d.get("market_cap") or {}
    out = {
        "id": d.get("id"), "ad": d.get("name"), "sembol": d.get("symbol"),
        "zincir": d.get("asset_platform_id"),
        "kontrat": d.get("contract_address"),
        "taban_fiyat": {"native": floor.get("native_currency"), "usd": floor.get("usd")},
        "taban_degisim_24s_pct": {"usd": f24.get("usd"), "native": f24.get("native_currency")},
        "hacim_24s": {"native": vol.get("native_currency"), "usd": vol.get("usd")},
        "piyasa_degeri_usd": mc.get("usd"),
        "sahipler": d.get("number_of_unique_addresses"),
        "toplam_arz": d.get("total_supply"),
        "aciklama": (d.get("description") or "")[:500],
        "links": d.get("links"),
    }
    flags = []
    score = 100
    ch = f24.get("usd")
    try:
        ch = float(ch) if ch is not None else None
    except Exception:
        ch = None
    if ch is not None:
        if ch <= -15:
            flags.append("taban fiyat 24s %s%% — güçlü satış" % round(ch, 1))
            score -= 25
        elif ch <= -5:
            flags.append("taban fiyat 24s %s%% — zayıflık" % round(ch, 1))
            score -= 10
        elif ch >= 15:
            flags.append("taban fiyat 24s +%s%% — ısınma/pump" % round(ch, 1))
            score -= 8
    v = vol.get("usd")
    try:
        v = float(v) if v is not None else None
    except Exception:
        v = None
    mcu = mc.get("usd")
    if v is not None and mcu:
        try:
            ratio = v / float(mcu)
            if ratio < 0.005:
                flags.append("hacim/piyasa değeri çok düşük (<%0.5) — likidite zayıf")
                score -= 15
            elif ratio > 0.5:
                flags.append("hacim/piyasa değeri yüksek (>%50) — spekülatif ilgi")
                score -= 8
        except Exception:
            pass
    if not v:
        flags.append("24s hacim yok")
        score -= 20
    out["risk_puani"] = max(0, score)
    out["risk_isaretleri"] = flags
    providers.cache_put(key, out, 600)
    return out


def nft_top(limit=8):
    key = "nft_top:%d" % limit
    c = providers.cache_get(key, 900)
    if c:
        return c
    lst = providers._get_json(
        "https://api.coingecko.com/api/v3/nfts/list?per_page=%d&order=market_cap_usd_desc" % limit)
    rows = []
    for it in lst[:limit]:
        try:
            d = nft_detail(it["id"])
            rows.append(d)
        except Exception as e:
            rows.append({"id": it.get("id"), "ad": it.get("name"), "hata": str(e)[:80]})
        time.sleep(0.35)
    res = {"adet": len(rows), "koleksiyonlar": rows,
           "not": "CoinGecko NFT verisi; taban fiyat koleksiyonun en ucuz listelemesidir."}
    providers.cache_put(key, res, 900)
    return res


def nft_search(query, limit=6):
    d = providers._get_json("https://api.coingecko.com/api/v3/search?query=" + urllib.parse.quote(query))
    rows = []
    for it in (d.get("nfts") or [])[:limit]:
        rows.append({"id": it.get("id"), "ad": it.get("name"), "sembol": it.get("symbol")})
    return {"sorgu": query, "sonuclar": rows}


# ---- airdrop ----------------------------------------------------------------

AIRDROP_CHECKLIST = [
    "Proje fonlu mu? (öncü yatırımcı / VC / hibe) — fonlu projeler dağıtım yapma olasılığı yüksek",
    "Görev maliyeti: gas + köprü ücreti + zaman — ödül beklentisine göre makul mü?",
    "Uygunluk net mi? (testnet, puan, görev, stake, snapshot tarihi)",
    "Sybil riski: aynı cihaz/IP/cüzdan kümesi tespit edilir mi? Ayrı kimlik ve farklı davranış gerekir",
    "Doğrulama yok mu? Bilinmeyen bağlantıya cüzdan bağlama (drainer riski); resmî kanalları doğrula",
    "Ödül kilidi / vesting: ne kadar sürede açılır?",
    "Çıkış likiditesi: token nerede listelenecek, hacim olacak mı?",
    "Vergi ve yasal durum: bulunduğun ülkede airdrop geliri nasıl vergilendirilir?",
]


def airdrop_evaluate(cost_usd=0.0, time_min=0.0, eligibility=50, sybil="med",
                     funded=False, deadline_days=None, name="—"):
    """0-100 fırsat puanı: maliyet, uygunluk, sybil riski, fonlama, süre."""
    cost = max(0.0, float(cost_usd))
    if cost <= 5:
        cost_score = 1.0
    elif cost <= 30:
        cost_score = 0.75
    elif cost <= 100:
        cost_score = 0.45
    else:
        cost_score = 0.15
    elig = max(0, min(100, float(eligibility))) / 100.0
    sybil_map = {"low": 1.0, "med": 0.6, "high": 0.25}
    s = sybil_map.get(str(sybil).lower(), 0.6)
    fund_score = 1.0 if funded else 0.4
    if deadline_days is None:
        time_score = 0.7
    elif deadline_days <= 0:
        time_score = 0.2
    elif deadline_days <= 3:
        time_score = 0.6
    elif deadline_days <= 21:
        time_score = 1.0
    else:
        time_score = 0.85
    score = round(25 * cost_score + 25 * elig + 20 * s + 15 * fund_score + 15 * time_score, 1)
    verdict = "GÜÇLÜ ADAY" if score >= 65 else "ORTA" if score >= 45 else "DÜŞÜK ÖNCELİK"
    return {
        "ad": name, "puan": score, "karar": verdict,
        "bilesenler": {
            "maliyet": round(25 * cost_score, 1), "uygunluk": round(25 * elig, 1),
            "sybil": round(20 * s, 1), "fonlama": round(15 * fund_score, 1),
            "zaman": round(15 * time_score, 1),
        },
        "kontrol_listesi": AIRDROP_CHECKLIST,
        "uyari": "Airdrop'lar dolandırıcılık hedefidir: asla özel anahtar/seed verme, "
                 "bilinmeyen siteye cüzdan bağlama. Bu puan yalnızca önceliklendirme yardımcısıdır.",
    }


# ---- korku / açgözlülük -----------------------------------------------------

def fear_greed():
    c = providers.cache_get("fng", 600)
    if c:
        return c
    d = providers._get_json("https://api.alternative.me/fng/?limit=2")
    rows = d.get("data") or []
    out = []
    for r in rows:
        out.append({"deger": int(r.get("value", 0)),
                    "sinif": r.get("value_classification"),
                    "zaman": int(r.get("timestamp", 0))})
    lmap = {
        "Extreme Fear": "aşırı korku", "Fear": "korku", "Neutral": "nötr",
        "Greed": "açgözlülük", "Extreme Greed": "aşırı açgözlülük",
    }
    for o in out:
        o["sinif_tr"] = lmap.get(o["sinif"], o["sinif"])
    res = {"guncel": out[0] if out else None, "onceki": out[1] if len(out) > 1 else None}
    providers.cache_put("fng", res, 600)
    return res
