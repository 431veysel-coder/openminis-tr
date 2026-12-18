# -*- coding: utf-8 -*-
"""Senaryo üretimi: blok bootstrap Monte Carlo + tarihsel emsal + boğa/temel/ayı.

Yöntem (şeffaf):
  1. Son 250 mumun log getirileri alınır, 3 mumluk bloklarla örneklenir
     (kısa vadeli otokorelasyonu korumak için).
  2. [paths] sentetik fiyat yolu üretilir; her yol [horizon] mum sürer.
  3. Sonuç dağılımından P(yukarı), yüzdelikler, beklenen hareket, hedef/stop
     dokunma olasılıkları çıkarılır.
  4. Tarihsel emsal: mevcut duruma (RSI bandı + trend yönü + hacim rejimi)
     benzeyen geçmiş mumlardan sonraki [horizon] mumun getirisi ölçülür.
Bu bir tahmin değil, olasılık dağılımıdır; kesinlik iddiası taşımaz.
"""
import math
import random


def _log_returns(closes):
    return [math.log(closes[i] / closes[i - 1]) for i in range(1, len(closes)) if closes[i - 1] > 0 and closes[i] > 0]


def _percentile(sorted_vals, p):
    if not sorted_vals:
        return None
    k = (len(sorted_vals) - 1) * p / 100.0
    f = int(math.floor(k))
    c = min(f + 1, len(sorted_vals) - 1)
    if f == c:
        return sorted_vals[int(k)]
    return sorted_vals[f] + (sorted_vals[c] - sorted_vals[f]) * (k - f)


def simulate(rows, horizon=1, paths=3000, seed=42, block=3, lookback=250,
             target=None, stop=None):
    """Blok bootstrap Monte Carlo. Dönüş: olasılık ve dağılım sözlüğü."""
    closes = [r["c"] for r in rows]
    if len(closes) < 30:
        return {"error": "yeterli veri yok"}
    rets = _log_returns(closes[-(lookback + 1):])
    if len(rets) < 20:
        return {"error": "yeterli getiri geçmişi yok"}
    rnd = random.Random(seed)
    start = closes[-1]
    n = len(rets)
    block = max(1, min(block, n))
    terminals = []
    hits_target = 0
    hits_stop = 0
    touch_t = 0
    touch_s = 0
    # hedef/stop verilmediyse ATR yoksa 1 sigma kullan
    sigma_bar = (sum(x * x for x in rets) / len(rets)) ** 0.5
    default_move = sigma_bar * math.sqrt(horizon)
    tgt = target if target is not None else start * math.exp(default_move)
    stp = stop if stop is not None else start * math.exp(-default_move)

    for _ in range(paths):
        price = start
        first = None
        for _h in range(horizon):
            i = rnd.randrange(0, n - block + 1)
            for j in range(block):
                if n - block + 1 <= 0:
                    r = rets[rnd.randrange(n)]
                else:
                    r = rets[(i + j) % n]
                price *= math.exp(r)
                if first is None:
                    if price >= tgt:
                        first = "target"
                    elif price <= stp:
                        first = "stop"
        terminals.append(price)
        if first == "target":
            hits_target += 1
        elif first == "stop":
            hits_stop += 1
        if max(price, start) >= tgt:
            touch_t += 1
        if min(price, start) <= stp:
            touch_s += 1

    terms = sorted(terminals)
    ret_pct = sorted((p / start - 1) * 100 for p in terminals)
    up = sum(1 for p in terminals if p > start)
    flat = sum(1 for p in terminals if p == start)
    p_up = up / paths * 100
    p_down = (paths - up - flat) / paths * 100
    p5 = _percentile(ret_pct, 5)
    p25 = _percentile(ret_pct, 25)
    p50 = _percentile(ret_pct, 50)
    p75 = _percentile(ret_pct, 75)
    p95 = _percentile(ret_pct, 95)
    abs_moves = sorted(abs(x) for x in ret_pct)
    expected_abs = abs_moves[len(abs_moves) // 2] if abs_moves else None
    return {
        "start": start, "horizon": horizon, "paths": paths, "seed": seed,
        "block": block, "lookback_bars": len(rets),
        "prob_up_pct": round(p_up, 1),
        "prob_down_pct": round(p_down, 1),
        "expected_return_pct": round(p50, 2),
        "expected_abs_move_pct": round(expected_abs, 2) if expected_abs is not None else None,
        "band_p25_p75_pct": [round(p25, 2), round(p75, 2)],
        "band_p05_p95_pct": [round(p5, 2), round(p95, 2)],
        "quantiles_price": {
            "p05": _percentile(terms, 5), "p25": _percentile(terms, 25),
            "p50": _percentile(terms, 50), "p75": _percentile(terms, 75),
            "p95": _percentile(terms, 95),
        },
        "target": tgt, "stop": stp,
        "prob_hit_target_first_pct": round(hits_target / paths * 100, 1),
        "prob_hit_stop_first_pct": round(hits_stop / paths * 100, 1),
        "prob_touch_target_pct": round(touch_t / paths * 100, 1),
        "prob_touch_stop_pct": round(touch_s / paths * 100, 1),
    }


def _rsi_state(rsi_val):
    if rsi_val is None:
        return None
    if rsi_val < 30:
        return "asiri_satim"
    if rsi_val < 45:
        return "zayif"
    if rsi_val <= 55:
        return "notr"
    if rsi_val <= 70:
        return "guclu"
    return "asiri_alim"


def historical_analogues(rows, horizon=1, lookback=400):
    """Mevcut duruma benzeyen geçmiş mumların sonraki [horizon] getirisi."""
    closes = [r["c"] for r in rows]
    if len(closes) < 80:
        return {"count": 0, "note": "yeterli geçmiş yok"}
    # basit RSI (14) serisi
    def rsi_at(idx):
        if idx < 15:
            return None
        gains = losses = 0.0
        for i in range(idx - 13, idx + 1):
            d = closes[i] - closes[i - 1]
            if d > 0:
                gains += d
            else:
                losses -= d
        if losses == 0:
            return 100.0
        rs = (gains / 14) / (losses / 14)
        return 100 - 100 / (1 + rs)

    n = len(closes)
    cur_rsi = rsi_at(n - 1)
    cur_state = _rsi_state(cur_rsi)
    if cur_state is None:
        return {"count": 0, "note": "RSI hesaplanamadı"}
    cur_ema20 = sum(closes[-20:]) / 20
    cur_ema50 = sum(closes[-50:]) / 50 if n >= 50 else cur_ema20
    cur_trend = "up" if cur_ema20 > cur_ema50 else "down"
    start_idx = max(60, n - 1 - lookback)
    fwd = []
    for i in range(start_idx, n - 1 - horizon):
        st = _rsi_state(rsi_at(i))
        if st != cur_state:
            continue
        e20 = sum(closes[i - 19:i + 1]) / 20
        e50 = sum(closes[i - 49:i + 1]) / 50 if i >= 49 else e20
        tr = "up" if e20 > e50 else "down"
        if tr != cur_trend:
            continue
        fwd.append((closes[i + horizon] / closes[i] - 1) * 100)
    if len(fwd) < 5:
        return {"count": len(fwd), "state": cur_state, "trend": cur_trend,
                "note": "emsal az (<5) — istatistiksel değer yok"}
    fwd_sorted = sorted(fwd)
    ups = sum(1 for x in fwd if x > 0)
    return {
        "count": len(fwd), "state": cur_state, "trend": cur_trend,
        "win_rate_pct": round(ups / len(fwd) * 100, 1),
        "mean_return_pct": round(sum(fwd) / len(fwd), 2),
        "median_return_pct": round(fwd_sorted[len(fwd_sorted) // 2], 2),
        "p25_pct": round(_percentile(fwd_sorted, 25), 2),
        "p75_pct": round(_percentile(fwd_sorted, 75), 2),
        "worst_pct": round(fwd_sorted[0], 2),
        "best_pct": round(fwd_sorted[-1], 2),
    }


def scenario_table(sim, analog=None):
    """Boğa / temel / ayı senaryoları: olasılık, aralık, hedef, geçersizleşme."""
    if not sim or "error" in sim:
        return []
    start = sim["start"]
    q = sim["quantiles_price"]
    p25_r, p75_r = sim["band_p25_p75_pct"]
    out = [
        {
            "senaryo": "Boğa",
            "olasilik_pct": 25.0,
            "hedef_fiyat": round(q["p75"], 6),
            "beklenen_getiri_pct": round(p75_r, 2),
            "tetikleyici": "p75 üstü kapanış / direnç kırılımı + hacim teyidi",
            "gecersizlesme": "fiyat %.6g altına inerse" % q["p25"],
        },
        {
            "senaryo": "Temel",
            "olasilik_pct": 50.0,
            "hedef_fiyat": round(q["p50"], 6),
            "beklenen_getiri_pct": round(sim["expected_return_pct"], 2),
            "tetikleyici": "aralık içinde yatay salınım, yön yok",
            "gecersizlesme": "aralık dışına %s yönünde çıkış" % "p25/p75",
        },
        {
            "senaryo": "Ayı",
            "olasilik_pct": 25.0,
            "hedef_fiyat": round(q["p25"], 6),
            "beklenen_getiri_pct": round(p25_r, 2),
            "tetikleyici": "destek kırılımı / p25 altı kapanış",
            "gecersizlesme": "fiyat %.6g üstüne çıkarsa" % q["p75"],
        },
    ]
    return out
