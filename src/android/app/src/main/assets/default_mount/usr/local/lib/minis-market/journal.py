# -*- coding: utf-8 -*-
"""Tahmin günlüğü + dürüstlük / güven / gerçeklik puanlaması.

Her tahmin kaydı: yön (up/down/flat), ufuk (4h/1d/3d/1w), eklenme fiyatı,
beyan edilen güven (0-100), isteğe bağlı hedef / geçersizleşme / bant ve
senaryo simülasyonundan beklenen mutlak hareket.

vadesi dolunca gerçek fiyat çekilir ve şunlar hesaplanır:
  * isabet_orani            : yönü tutan tahmin yüzdesi
  * guven_orani             : beyan edilen ortalama güven
  * durustluk_orani         : 100 * (1 - kalibrasyon hatası); "söylediğim güven
                              ile gerçekleşen isabet uyumu". Aşırı güven cezalandırılır.
  * gerceklik_orani         : beklenen mutlak hareket ile gerçekleşen hareketin
                              yakınlığı (ve bant içinde kalma) — senaryo ne kadar
                              gerçekçiydi?
  * piyasa_uyum_orani       : tahmin yönü, gerçek piyasa (BTC) yönüyle aynı mıydı?
Dosya: $MINIS_MARKET_HOME/journal.json
"""
import json
import os
import uuid
from datetime import datetime, timedelta, timezone

import providers

JOURNAL_FILE = "journal.json"
BENCHMARK = "BTC"
FLAT_EPS = 0.2      # %0.2 altı hareket "yatay" sayılır


def now():
    return datetime.now(timezone.utc)


def now_iso():
    return now().strftime("%Y-%m-%dT%H:%M:%SZ")


def path():
    return os.path.join(providers.state_home(), JOURNAL_FILE)


def _load():
    if not os.path.exists(path()):
        return {"version": 1, "predictions": []}
    with open(path(), "r", encoding="utf-8") as f:
        return json.load(f)


def _save(j):
    p = path()
    os.makedirs(os.path.dirname(p), exist_ok=True)
    tmp = p + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(j, f, ensure_ascii=False, indent=2)
    os.replace(tmp, p)


def parse_horizon(h):
    """'4h', '1d', '3d', '1w', '30m' -> timedelta."""
    h = str(h).strip().lower()
    if not h:
        raise ValueError("ufuk boş")
    unit = h[-1]
    num = float(h[:-1]) if h[:-1] else 1.0
    if unit == "m":
        return timedelta(minutes=num)
    if unit == "h":
        return timedelta(hours=num)
    if unit == "d":
        return timedelta(days=num)
    if unit == "w":
        return timedelta(weeks=num)
    raise ValueError("ufuk biçimi: 30m, 4h, 1d, 3d, 1w")


def add(symbol, direction, horizon, price=None, confidence=60, target=None,
        invalidate=None, band_low=None, band_high=None, expected_move_pct=None,
        thesis="", kind="auto", scenario=None):
    j = _load()
    direction = direction.lower()
    if direction not in ("up", "down", "flat"):
        raise ValueError("yön: up, down veya flat")
    if price is None:
        q = providers.quote(symbol, kind)
        price = float(q["price"])
        kind = q.get("kind") or providers.resolve_kind(symbol, kind)
    else:
        price = float(price)
        kind = providers.resolve_kind(symbol, kind)
    created = now()
    due = created + parse_horizon(horizon)
    bench_price = None
    try:
        bench_price = float(providers.quote(BENCHMARK, "crypto")["price"])
    except Exception:
        pass
    rec = {
        "id": uuid.uuid4().hex[:10],
        "symbol": symbol.upper(), "kind": kind,
        "direction": direction, "horizon": horizon,
        "created_at": created.strftime("%Y-%m-%dT%H:%M:%SZ"),
        "due_at": due.strftime("%Y-%m-%dT%H:%M:%SZ"),
        "price_at_add": price,
        "confidence": int(max(0, min(100, confidence))),
        "target": float(target) if target is not None else None,
        "invalidate": float(invalidate) if invalidate is not None else None,
        "band_low": float(band_low) if band_low is not None else None,
        "band_high": float(band_high) if band_high is not None else None,
        "expected_move_pct": float(expected_move_pct) if expected_move_pct is not None else None,
        "thesis": thesis, "scenario": scenario,
        "benchmark": BENCHMARK, "benchmark_price_at_add": bench_price,
        "status": "open",
    }
    j["predictions"].append(rec)
    _save(j)
    return rec


def list_predictions(only_open=False):
    j = _load()
    preds = j["predictions"]
    if only_open:
        preds = [p for p in preds if p.get("status") == "open"]
    return preds


def score(offline=False):
    """Vadesi dolan açık tahminleri gerçek fiyatla puanla."""
    j = _load()
    t = now()
    scored_now = []
    for p in j["predictions"]:
        if p.get("status") != "open":
            continue
        try:
            due = datetime.strptime(p["due_at"], "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
        except Exception:
            continue
        if due > t:
            continue
        try:
            q = providers.quote(p["symbol"], p.get("kind") or "auto")
            actual = float(q["price"])
        except Exception as e:
            p["last_score_error"] = str(e)[:120]
            continue
        move = (actual / p["price_at_add"] - 1) * 100
        if move > FLAT_EPS:
            outcome = "up"
        elif move < -FLAT_EPS:
            outcome = "down"
        else:
            outcome = "flat"
        d = p["direction"]
        if d == "flat":
            hit = abs(move) <= 0.5
        else:
            hit = (outcome == d)
        p["status"] = "scored"
        p["actual_price"] = actual
        p["actual_move_pct"] = round(move, 3)
        p["actual_outcome"] = outcome
        p["hit"] = bool(hit)
        p["scored_at"] = now_iso()
        if p.get("band_low") is not None and p.get("band_high") is not None:
            p["in_band"] = bool(p["band_low"] <= actual <= p["band_high"])
        if p.get("invalidate") is not None:
            if d == "up":
                p["invalidated"] = bool(actual <= p["invalidate"])
            elif d == "down":
                p["invalidated"] = bool(actual >= p["invalidate"])
        try:
            bench_now = float(providers.quote(BENCHMARK, "crypto")["price"])
            bp = p.get("benchmark_price_at_add")
            if bp:
                bench_ret = (bench_now / bp - 1) * 100
                p["benchmark_move_pct"] = round(bench_ret, 3)
                bench_outcome = "up" if bench_ret > FLAT_EPS else "down" if bench_ret < -FLAT_EPS else "flat"
                p["market_direction_match"] = bool(d == bench_outcome)
        except Exception:
            pass
        scored_now.append(p)
    _save(j)
    return scored_now


def metrics():
    """Tüm puanlanmış tahminlerden dürüstlük / güven / gerçeklik oranları."""
    preds = [p for p in list_predictions() if p.get("status") == "scored"]
    n = len(preds)
    base = {"orneklem": n, "not": None}
    if n == 0:
        base["not"] = "Henüz puanlanmış tahmin yok — önce 'journal add', vade sonra 'journal score'"
        return base
    hits = sum(1 for p in preds if p.get("hit"))
    hit_rate = hits / n * 100
    avg_conf = sum(p["confidence"] for p in preds) / n
    buckets = {}
    for p in preds:
        b = min(90, max(0, int(p["confidence"] // 10) * 10))
        buckets.setdefault(b, []).append(p)
    ece = 0.0
    bucket_rows = []
    for b, items in sorted(buckets.items()):
        h = sum(1 for p in items if p.get("hit")) / len(items) * 100
        c = sum(p["confidence"] for p in items) / len(items)
        w = len(items) / n
        ece += w * abs(h - c)
        bucket_rows.append({"guven_kovasi": "%d-%d" % (b, b + 9), "adet": len(items),
                            "ort_guven": round(c, 1), "isabet_pct": round(h, 1)})
    durustluk = max(0.0, min(100.0, 100.0 * (1 - ece / 100.0)))
    reality_vals = []
    in_band_n = 0
    in_band_tot = 0
    for p in preds:
        exp = p.get("expected_move_pct")
        if exp is not None and exp > 0:
            real = abs(p.get("actual_move_pct") or 0.0)
            ratio = 1.0 - abs(real - exp) / max(real, exp, 0.01)
            reality_vals.append(max(0.0, min(1.0, ratio)))
        if "in_band" in p:
            in_band_tot += 1
            if p["in_band"]:
                in_band_n += 1
    gerceklik = (sum(reality_vals) / len(reality_vals) * 100) if reality_vals else None
    band_rows = []
    if in_band_tot:
        band_rows.append({"bant_icinde": in_band_n, "bant_toplam": in_band_tot,
                          "kapsama_pct": round(in_band_n / in_band_tot * 100, 1)})
    mm = [p["market_direction_match"] for p in preds if "market_direction_match" in p]
    piyasa_uyum = (sum(1 for x in mm if x) / len(mm) * 100) if mm else None

    def br(d):
        xs = [p for p in preds if p["direction"] == d]
        if not xs:
            return None
        return {"adet": len(xs), "isabet_pct": round(sum(1 for p in xs if p.get("hit")) / len(xs) * 100, 1)}

    avg_abs = sum(abs(p.get("actual_move_pct") or 0.0) for p in preds) / n
    res = dict(base)
    res.update({
        "isabet_orani": round(hit_rate, 1),
        "guven_orani": round(avg_conf, 1),
        "kalibrasyon_hatasi_pct": round(ece, 1),
        "durustluk_orani": round(durustluk, 1),
        "gerceklik_orani": round(gerceklik, 1) if gerceklik is not None else None,
        "piyasa_uyum_orani": round(piyasa_uyum, 1) if piyasa_uyum is not None else None,
        "gerceklesen_ort_mutlak_hareket_pct": round(avg_abs, 2),
        "guven_kovalari": bucket_rows,
        "bant": band_rows,
        "yon_kirilimi": {"yukari": br("up"), "asagi": br("down"), "yatay": br("flat")},
        "formul": {
            "durustluk_orani": "100 × (1 − ECE); ECE = Σ ağırlık × |isabet − ortalama güven|",
            "gerceklik_orani": "100 × ort(1 − |gerçekleşen − beklenen| / max(gerçekleşen, beklenen)); bant kapsaması ayrıca raporlanır",
            "piyasa_uyum_orani": "tahmin yönünün BTC'nin aynı dönemdeki yönüyle örtüşme yüzdesi",
        },
        "not": "20'den az örnekte oranlar gürültülüdür; yorum için örneklem büyütün." if n < 20 else None,
    })
    return res
