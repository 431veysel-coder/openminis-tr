# -*- coding: utf-8 -*-
"""Teknik göstergeler, mum formasyonları, destek/direnç ve yön skoru.

Saf Python (matematik/istatistik). Girdi: providers.candles() çıktısı.
"""
import math


# ---- temel göstergeler ------------------------------------------------------

def sma(vals, n):
    if not vals or n <= 0:
        return []
    out, s = [], 0.0
    for i, v in enumerate(vals):
        s += v
        if i >= n:
            s -= vals[i - n]
        out.append(s / n if i >= n - 1 else None)
    return out


def ema(vals, n):
    if not vals or n <= 0:
        return []
    k = 2.0 / (n + 1)
    out = []
    prev = None
    for i, v in enumerate(vals):
        if i == n - 1:
            prev = sum(vals[:n]) / n
            out.append(prev)
        elif i >= n:
            prev = v * k + prev * (1 - k)
            out.append(prev)
        else:
            out.append(None)
    return out


def rsi(closes, n=14):
    if len(closes) <= n:
        return None
    gains, losses = [], []
    for i in range(1, len(closes)):
        d = closes[i] - closes[i - 1]
        gains.append(max(d, 0.0))
        losses.append(max(-d, 0.0))
    ag = sum(gains[:n]) / n
    al = sum(losses[:n]) / n
    for i in range(n, len(gains)):
        ag = (ag * (n - 1) + gains[i]) / n
        al = (al * (n - 1) + losses[i]) / n
    if al == 0:
        return 100.0
    rs = ag / al
    return 100.0 - (100.0 / (1.0 + rs))


def macd(closes, fast=12, slow=26, signal=9):
    if len(closes) < slow + signal:
        return None, None, None
    ef, es = ema(closes, fast), ema(closes, slow)
    line = [(a - b) if a is not None and b is not None else None
            for a, b in zip(ef, es)]
    valid = [x for x in line if x is not None]
    sig_valid = ema(valid, signal)
    sig = [None] * (len(line) - len(sig_valid)) + sig_valid if sig_valid else []
    m = line[-1]
    s = sig[-1] if sig and len(sig) == len(line) else None
    hist = (m - s) if (m is not None and s is not None) else None
    return m, s, hist


def bollinger(closes, n=20, mult=2.0):
    if len(closes) < n:
        return None, None, None
    window = closes[-n:]
    mid = sum(window) / n
    var = sum((x - mid) ** 2 for x in window) / n
    sd = math.sqrt(var)
    return mid + mult * sd, mid, mid - mult * sd


def atr(rows, n=14):
    if len(rows) < n + 1:
        return None
    trs = []
    for i in range(1, len(rows)):
        h, l, pc = rows[i]["h"], rows[i]["l"], rows[i - 1]["c"]
        trs.append(max(h - l, abs(h - pc), abs(l - pc)))
    a = sum(trs[:n]) / n
    for i in range(n, len(trs)):
        a = (a * (n - 1) + trs[i]) / n
    return a


def stochastic(rows, n=14, d=3):
    if len(rows) < n + d:
        return None, None
    ks = []
    for i in range(n - 1, len(rows)):
        w = rows[i - n + 1:i + 1]
        hh = max(x["h"] for x in w)
        ll = min(x["l"] for x in w)
        k = 50.0 if hh == ll else (rows[i]["c"] - ll) / (hh - ll) * 100
        ks.append(k)
    k = ks[-1]
    dd = sum(ks[-d:]) / d
    return k, dd


def obv_slope(rows, n=20):
    if len(rows) < n + 1:
        return 0.0
    obv = [0.0]
    for i in range(1, len(rows)):
        if rows[i]["c"] > rows[i - 1]["c"]:
            obv.append(obv[-1] + rows[i]["v"])
        elif rows[i]["c"] < rows[i - 1]["c"]:
            obv.append(obv[-1] - rows[i]["v"])
        else:
            obv.append(obv[-1])
    win = obv[-n:]
    rng = max(win) - min(win)
    if rng <= 0:
        return 0.0
    return (win[-1] - win[0]) / rng  # -1..1


# ---- mum formasyonları ------------------------------------------------------

def candle_patterns(rows):
    """Son 1-3 mumdaki klasik formasyonlar (Türkçe ad + yön)."""
    if len(rows) < 3:
        return []
    out = []

    def body(r):
        return abs(r["c"] - r["o"])

    def rng(r):
        return max(r["h"] - r["l"], 1e-12)

    def up(r):
        return r["c"] >= r["o"]

    def wick_up(r):
        return r["h"] - max(r["c"], r["o"])

    def wick_dn(r):
        return min(r["c"], r["o"]) - r["l"]

    r = rows[-1]
    p = rows[-2]
    pp = rows[-3]
    b, rg = body(r), rng(r)
    if b <= 0.1 * rg:
        out.append(("Doji", 0, "kararsızlık: gövde çok küçük, yön belirsiz"))
    if wick_dn(r) >= 2 * b and wick_up(r) <= 0.5 * b and wick_dn(r) >= 0.5 * rg:
        out.append(("Çekiç (Hammer)", 1, "uzun alt fitil: dip alıcılarının baskısı"))
    if wick_up(r) >= 2 * b and wick_dn(r) <= 0.5 * b and wick_up(r) >= 0.5 * rg:
        out.append(("Ters Çekiç / Yıldız (Shooting Star)", -1, "uzun üst fitil: satıcı baskısı"))
    if up(r) and not up(p) and r["c"] >= p["o"] and r["o"] <= p["c"] and b > body(p):
        out.append(("Yükselen Yutan (Bullish Engulfing)", 1, "önceki düşüşü yuttu"))
    if (not up(r)) and up(p) and r["c"] <= p["o"] and r["o"] >= p["c"] and b > body(p):
        out.append(("Düşüşen Yutan (Bearish Engulfing)", -1, "önceki yükselişi yuttu"))
    if up(p) and not up(r) and r["c"] >= p["o"] and r["c"] <= p["c"] and r["o"] <= p["o"] and body(p) > body(r):
        out.append(("Yükselen Harami", 1, "düşüşün iç kapanışı"))
    if (not up(p)) and up(r) and r["o"] >= p["c"] and r["o"] <= p["o"] and r["c"] >= p["o"] and body(p) > body(r):
        out.append(("Düşüşen Harami", -1, "yükselişin iç kapanışı"))
    if up(r) and b >= 0.85 * rg and rg > 0:
        out.append(("Boğa Marubozu", 1, "fitilsiz güçlü alıcı mumu"))
    if (not up(r)) and b >= 0.85 * rg and rg > 0:
        out.append(("Ayı Marubozu", -1, "fitilsiz güçlü satıcı mumu"))
    if all(up(x) for x in rows[-3:]) and all(x["c"] > y["c"] for x, y in zip(rows[-2:], rows[-3:-1])) \
            and all(body(x) >= 0.5 * rng(x) for x in rows[-3:]):
        out.append(("Üç Beyaz Asker", 1, "üç ardışık güçlü yükseliş mumu"))
    if all(not up(x) for x in rows[-3:]) and all(x["c"] < y["c"] for x, y in zip(rows[-2:], rows[-3:-1])) \
            and all(body(x) >= 0.5 * rng(x) for x in rows[-3:]):
        out.append(("Üç Kara Karga", -1, "üç ardışık güçlü düşüş mumu"))
    # Sabah / Akşam yıldızı
    if (not up(pp)) and body(pp) > 0 and body(p) <= 0.35 * body(pp) and up(r) and r["c"] > (pp["o"] + pp["c"]) / 2:
        out.append(("Sabah Yıldızı", 1, "dönüş formasyonu: düşüş sonrası tepki"))
    if up(pp) and body(pp) > 0 and body(p) <= 0.35 * body(pp) and (not up(r)) and r["c"] < (pp["o"] + pp["c"]) / 2:
        out.append(("Akşam Yıldızı", -1, "dönüş formasyonu: yükseliş sonrası zayıflık"))
    return out


# ---- destek / direnç --------------------------------------------------------

def swing_levels(rows, lookback=120, wing=2):
    """Fraktal tepe/dip noktalarını yakın seviyelere kümeler."""
    w = rows[-lookback:] if len(rows) > lookback else rows
    highs, lows = [], []
    for i in range(wing, len(w) - wing):
        hi = w[i]["h"]
        lo = w[i]["l"]
        if all(hi >= w[j]["h"] for j in range(i - wing, i + wing + 1)) and \
           any(hi > w[j]["h"] for j in range(i - wing, i + wing + 1) if j != i):
            highs.append(hi)
        if all(lo <= w[j]["l"] for j in range(i - wing, i + wing + 1)) and \
           any(lo < w[j]["l"] for j in range(i - wing, i + wing + 1) if j != i):
            lows.append(lo)

    def cluster(vals, tol_pct=1.2):
        vals = sorted(vals)
        out = []
        for v in vals:
            if out and abs(v - out[-1][-1]) / max(v, 1e-12) * 100 <= tol_pct:
                out[-1].append(v)
            else:
                out.append([v])
        return [sum(g) / len(g) for g in out]

    price = rows[-1]["c"]
    res_all = [x for x in cluster(highs) if x > price]
    sup_all = [x for x in cluster(lows) if x < price]
    support = max(sup_all) if sup_all else None
    resistance = min(res_all) if res_all else None
    return {"support": support, "resistance": resistance,
            "supports": sorted(sup_all, reverse=True)[:3],
            "resistances": sorted(res_all)[:3]}


# ---- göstergelerin tamamı + skor -------------------------------------------

def indicators(rows):
    closes = [r["c"] for r in rows]
    vols = [r["v"] for r in rows]
    rsi14 = rsi(closes, 14)
    m, s, hist = macd(closes)
    bb_u, bb_m, bb_l = bollinger(closes)
    atr14 = atr(rows, 14)
    k, d = stochastic(rows, 14, 3)
    ema20 = ema(closes, 20)[-1] if len(closes) >= 20 else None
    ema50 = ema(closes, 50)[-1] if len(closes) >= 50 else None
    ema200 = ema(closes, 200)[-1] if len(closes) >= 200 else None
    v_sma = sma(vols, 20)[-1] if len(vols) >= 20 else None
    vol_ratio = (vols[-1] / v_sma) if v_sma else None
    return {
        "close": closes[-1],
        "rsi14": rsi14, "macd": m, "macd_signal": s, "macd_hist": hist,
        "bb_upper": bb_u, "bb_mid": bb_m, "bb_lower": bb_l,
        "atr14": atr14,
        "atr_pct": (atr14 / closes[-1] * 100) if atr14 and closes[-1] else None,
        "stoch_k": k, "stoch_d": d,
        "ema20": ema20, "ema50": ema50, "ema200": ema200,
        "vol_ratio": vol_ratio, "obv_slope": obv_slope(rows, 20),
    }


def _pct(a, b):
    return (a / b - 1) * 100 if b else None


def analyze(rows, symbol="", tf="1d"):
    """Göstergeler + formasyonlar + seviyeler + ağırlıklı yön skoru."""
    if len(rows) < 30:
        return {"error": "yeterli mum yok (%d < 30)" % len(rows), "symbol": symbol}
    ind = indicators(rows)
    patterns = candle_patterns(rows)
    levels = swing_levels(rows)
    closes = [r["c"] for r in rows]
    price = closes[-1]
    signals = []

    def add(name, bias, weight, note):
        if bias != 0:
            signals.append({"ad": name, "yon": bias, "agirlik": weight, "not": note})

    # RSI
    r = ind["rsi14"]
    if r is not None:
        if r <= 30:
            add("RSI", 1, 18, "RSI %.1f — aşırı satım bölgesi" % r)
        elif r >= 70:
            add("RSI", -1, 18, "RSI %.1f — aşırı alım bölgesi" % r)
        elif r >= 55:
            add("RSI", 1, 8, "RSI %.1f — alıcılar önde" % r)
        elif r <= 45:
            add("RSI", -1, 8, "RSI %.1f — satıcılar önde" % r)
    # MACD
    if ind["macd"] is not None and ind["macd_signal"] is not None:
        if ind["macd"] > ind["macd_signal"]:
            add("MACD", 1, 16, "MACD sinyalin üstünde (%.4g > %.4g)" % (ind["macd"], ind["macd_signal"]))
        else:
            add("MACD", -1, 16, "MACD sinyalin altında (%.4g < %.4g)" % (ind["macd"], ind["macd_signal"]))
    # EMA dizilimi
    e20, e50, e200 = ind["ema20"], ind["ema50"], ind["ema200"]
    if e20 and e50:
        if e20 > e50:
            add("EMA 20/50", 1, 15, "EMA20 > EMA50 (kısa vade yukarı)")
        else:
            add("EMA 20/50", -1, 15, "EMA20 < EMA50 (kısa vade aşağı)")
    if e50 and e200:
        if e50 > e200:
            add("EMA 50/200", 1, 12, "EMA50 > EMA200 (uzun vade yukarı)")
        else:
            add("EMA 50/200", -1, 12, "EMA50 < EMA200 (uzun vade aşağı)")
    # Fiyat EMA200 üstü/altı
    if e200:
        add("EMA200 konumu", 1 if price > e200 else -1, 8,
            "fiyat EMA200'ün %s" % ("üstünde" if price > e200 else "altında"))
    # Bollinger
    if ind["bb_upper"] and ind["bb_lower"]:
        if price <= ind["bb_lower"]:
            add("Bollinger", 1, 10, "bant altına taşma — ortalamaya dönüş olasılığı")
        elif price >= ind["bb_upper"]:
            add("Bollinger", -1, 10, "bant üstüne taşma — ortalamaya dönüş olasılığı")
    # Stochastic
    if ind["stoch_k"] is not None:
        if ind["stoch_k"] <= 20:
            add("Stokastik", 1, 8, "K %.1f — aşırı satım" % ind["stoch_k"])
        elif ind["stoch_k"] >= 80:
            add("Stochastic", -1, 8, "K %.1f — aşırı alım" % ind["stoch_k"])
    # Hacim
    if ind["vol_ratio"] is not None and ind["vol_ratio"] >= 1.5:
        bias = 1 if rows[-1]["c"] >= rows[-1]["o"] else -1
        add("Hacim", bias, 8, "hacim 20 ort. %.1fx — %s hareket teyitli"
            % (ind["vol_ratio"], "yükseliş" if bias > 0 else "düşüş"))
    # OBV
    if ind["obv_slope"] > 0.3:
        add("OBV", 1, 6, "OBV yükseliş eğiliminde")
    elif ind["obv_slope"] < -0.3:
        add("OBV", -1, 6, "OBV düşüş eğiliminde")
    # Kırılım
    if len(rows) >= 22:
        prev_high = max(x["h"] for x in rows[-21:-1])
        prev_low = min(x["l"] for x in rows[-21:-1])
        if price > prev_high:
            add("Kırılım", 1, 14, "20 mum zirvesi %.4g aşıldı" % prev_high)
        elif price < prev_low:
            add("Kırılım", -1, 14, "20 mum dibi %.4g kırıldı" % prev_low)
    # Mum formasyonları
    for name, bias, note in patterns:
        add(name, bias, 6, note)

    total_w = sum(s["agirlik"] for s in signals) or 1
    score = sum(s["yon"] * s["agirlik"] for s in signals) / total_w * 100  # -100..100
    if score >= 20:
        bias = "YUKARI"
    elif score <= -20:
        bias = "AŞAĞI"
    else:
        bias = "YATAY"
    agree = sum(s["agirlik"] for s in signals if s["yon"] == (1 if score > 0 else -1))
    confidence = min(95, 40 + abs(score) * 0.45 + agree / max(total_w, 1) * 10)

    def chg(n):
        if len(closes) > n:
            return _pct(closes[-1], closes[-1 - n])
        return None

    return {
        "symbol": symbol, "tf": tf, "price": price,
        "change_1d_pct": chg(1), "change_7d_pct": chg(7), "change_30d_pct": chg(30),
        "bias": bias, "score": round(score, 1), "confidence": round(confidence, 1),
        "indicators": {k: (round(v, 6) if isinstance(v, float) else v) for k, v in ind.items()},
        "patterns": [{"ad": n, "yon": b, "not": nt} for n, b, nt in patterns],
        "levels": levels,
        "signals": signals,
        "summary": _summary(symbol, tf, price, bias, score, confidence, signals, levels),
    }


def _summary(symbol, tf, price, bias, score, conf, signals, levels):
    lines = ["%s [%s] fiyat %.6g — yön: %s (skor %.0f, güven %.0f%%)"
             % (symbol, tf, price, bias, score, conf)]
    pos = [s for s in signals if s["yon"] > 0]
    neg = [s for s in signals if s["yon"] < 0]
    if pos:
        lines.append("Yukarı sinyaller: " + "; ".join("%s (%s)" % (s["ad"], s["not"]) for s in pos[:4]))
    if neg:
        lines.append("Aşağı sinyaller: " + "; ".join("%s (%s)" % (s["ad"], s["not"]) for s in neg[:4]))
    if levels.get("support"):
        lines.append("En yakın destek: %.6g" % levels["support"])
    if levels.get("resistance"):
        lines.append("En yakın direnç: %.6g" % levels["resistance"])
    return "\n".join(lines)
