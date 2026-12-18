# -*- coding: utf-8 -*-
"""Piyasa verisi sağlayıcıları — yalnızca standart kütüphane, ücretsiz uç noktalar.

Kripto: Binance genel kline/ticker (birincil), CoinGecko OHLC (yedek)
Hisse/ETF/Döviz/Emtia: Yahoo Finance chart API
Döviz kuru: frankfurter.dev (yedek)
Haber: RSS (Cointelegraph, Decrypt, Google News)
Meme: DexScreener; NFT: CoinGecko; Korku-Açgözlülük: alternative.me
"""
import hashlib
import json
import os
import time
import urllib.parse
import urllib.request
import urllib.error
from datetime import datetime, timezone

UA = "Mozilla/5.0 (Linux; Android 14) MinisMarket/1.0"
STATE_HOME_ENV = "MINIS_MARKET_HOME"
DEFAULT_STATE_HOME = "/var/minis/shared/piyasa-cuzdani"


class MarketError(RuntimeError):
    pass


def state_home():
    p = os.environ.get(STATE_HOME_ENV) or DEFAULT_STATE_HOME
    os.makedirs(p, exist_ok=True)
    return p


# ---- küçük yardımcılar ------------------------------------------------------

def _http(url, timeout=18, headers=None, data=None):
    h = {"User-Agent": UA, "Accept": "application/json,text/plain,*/*"}
    if headers:
        h.update(headers)
    req = urllib.request.Request(url, headers=h, data=data)
    last = None
    for attempt in range(2):
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return r.read()
        except urllib.error.HTTPError as e:
            last = "HTTP %s: %s" % (e.code, url.split("?")[0])
            if e.code in (400, 404):
                break
        except Exception as e:  # ağ/timeout
            last = "%s: %s" % (type(e).__name__, str(e)[:120])
        time.sleep(0.6 * (attempt + 1))
    raise MarketError(last or "istek başarısız")


def _get_json(url, timeout=18):
    raw = _http(url, timeout=timeout)
    try:
        return json.loads(raw.decode("utf-8", "replace"))
    except Exception as e:
        raise MarketError("geçersiz JSON (%s): %s" % (url.split("?")[0], str(e)[:80]))


def _get_text(url, timeout=18):
    return _http(url, timeout=timeout).decode("utf-8", "replace")


def cache_get(key, ttl_sec):
    try:
        path = os.path.join(state_home(), "cache", hashlib.sha1(key.encode()).hexdigest() + ".json")
        with open(path, "r", encoding="utf-8") as f:
            obj = json.load(f)
        if obj.get("exp", 0) >= time.time():
            return obj.get("data")
    except Exception:
        pass
    return None


def cache_put(key, data, ttl_sec):
    try:
        d = os.path.join(state_home(), "cache")
        os.makedirs(d, exist_ok=True)
        path = os.path.join(d, hashlib.sha1(key.encode()).hexdigest() + ".json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"exp": time.time() + ttl_sec, "data": data}, f, ensure_ascii=False)
    except Exception:
        pass


def now_iso():
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


# ---- sembol çözümleme -------------------------------------------------------

CRYPTO_IDS = {
    "BTC": "bitcoin", "ETH": "ethereum", "SOL": "solana", "BNB": "binancecoin",
    "XRP": "ripple", "ADA": "cardano", "DOGE": "dogecoin", "AVAX": "avalanche-2",
    "LINK": "chainlink", "DOT": "polkadot", "TRX": "tron", "TON": "the-open-network",
    "SHIB": "shiba-inu", "PEPE": "pepe", "WIF": "dogwifcoin", "BONK": "bonk",
    "SUI": "sui", "APT": "aptos", "ARB": "arbitrum", "OP": "optimism",
    "LTC": "litecoin", "BCH": "bitcoin-cash", "ATOM": "cosmos", "NEAR": "near",
    "INJ": "injective-protocol", "SEI": "sei-network", "TIA": "celestia",
    "MATIC": "matic-network", "POL": "polygon-ecosystem-token", "XLM": "stellar",
    "HBAR": "hedera-hashgraph", "FIL": "filecoin", "RENDER": "render-token",
    "FET": "fetch-ai", "TAO": "bittensor", "ONDO": "ondo-finance",
    "PENDLE": "pendle", "ENA": "ethena", "JUP": "jupiter-exchange-solana",
    "WLD": "worldcoin-wld", "IMX": "immutable-x", "AAVE": "aave",
    "UNI": "uniswap", "MKR": "maker", "LDO": "lido-dao", "STRK": "starknet",
    "FLOKI": "floki", "MEME": "memecoin-2", "NOT": "notcoin", "TURBO": "turbo",
}

FIAT = {"USD", "EUR", "GBP", "JPY", "TRY", "CHF", "AUD", "CAD", "NZD", "SEK", "NOK", "CNY", "RUB"}

FX_ALIASES = {
    "EURUSD": "EURUSD=X", "USDTRY": "USDTRY=X", "EURTRY": "EURTRY=X",
    "GBPUSD": "GBPUSD=X", "USDJPY": "USDJPY=X", "USDCHF": "USDCHF=X",
    "AUDUSD": "AUDUSD=X", "XAUUSD": "GC=F", "XAGUSD": "SI=F",
    "GOLD": "GC=F", "SILVER": "SI=F", "BRENT": "BZ=F", "WTI": "CL=F",
}


def resolve_kind(symbol, kind="auto"):
    """auto: USDT/-USD/CRYPTO_IDS -> crypto; FX çifti/alias -> fx; else stock/etf."""
    s = symbol.upper().strip()
    if kind and kind != "auto":
        return kind
    if s.endswith("USDT") or s.endswith("BUSD") or s.endswith("-USD"):
        return "crypto"
    base = s.replace("-USD", "").split("-")[0]
    if base in CRYPTO_IDS:
        return "crypto"
    if s in FX_ALIASES:
        return "fx"
    if len(s) == 6 and s.isalpha() and s[:3] in FIAT and s[3:] in FIAT:
        return "fx"
    return "stock"


def _yahoo_symbol(symbol, kind):
    s = symbol.upper().strip()
    if kind == "crypto":
        base = s.replace("-USD", "")
        if base.endswith("USDT"):
            base = base[:-4]
        elif base in CRYPTO_IDS:
            pass
        return base + "-USD"
    if kind == "fx":
        return FX_ALIASES.get(s, s + "=X" if not s.endswith("=X") and not s.endswith("=F") else s)
    return s


def _binance_symbol(symbol):
    s = symbol.upper().replace("-", "").strip()
    if s.endswith("USDT"):
        return s
    if s.endswith("USD"):
        s = s[:-3]
    return s + "USDT"


TF_BINANCE = {
    "1m": "1m", "5m": "5m", "15m": "15m", "30m": "30m", "1h": "1h", "2h": "2h",
    "4h": "4h", "6h": "6h", "8h": "8h", "12h": "12h", "1d": "1d", "3d": "3d",
    "1w": "1w", "1M": "1M",
}
TF_YAHOO = {
    "5m": ("5m", "5d"), "15m": ("15m", "1mo"), "30m": ("30m", "1mo"),
    "1h": ("1h", "3mo"), "1d": ("1d", "2y"), "1w": ("1wk", "10y"), "1mo": ("1mo", "10y"),
}


# ---- kripto ----------------------------------------------------------------

def _binance_klines(symbol, tf, limit):
    sym = _binance_symbol(symbol)
    interval = TF_BINANCE.get(tf, "1d")
    url = ("https://api.binance.com/api/v3/klines?symbol=%s&interval=%s&limit=%d"
           % (urllib.parse.quote(sym), interval, limit))
    data = _get_json(url)
    if not isinstance(data, list) or not data:
        raise MarketError("Binance veri döndürmedi: " + sym)
    out = []
    for k in data:
        out.append({
            "t": int(k[0]) // 1000,
            "o": float(k[1]), "h": float(k[2]), "l": float(k[3]), "c": float(k[4]),
            "v": float(k[5]),
        })
    return out


def _coingecko_ohlc(symbol, limit):
    base = symbol.upper().replace("-USD", "")
    if base.endswith("USDT"):
        base = base[:-4]
    cid = CRYPTO_IDS.get(base)
    if not cid:
        raise MarketError("CoinGecko eşlemesi yok: " + base)
    days = 1 if limit <= 48 else 7 if limit <= 120 else 30 if limit <= 300 else 365
    url = ("https://api.coingecko.com/api/v3/coins/%s/ohlc?vs_currency=usd&days=%d"
           % (cid, days))
    data = _get_json(url)
    out = [{"t": int(k[0]) // 1000, "o": float(k[1]), "h": float(k[2]),
            "l": float(k[3]), "c": float(k[4]), "v": 0.0} for k in data]
    return out[-limit:]


def _yahoo_raw(symbol, kind, tf, limit):
    ysym = _yahoo_symbol(symbol, kind)
    interval, rng = TF_YAHOO.get(tf, ("1d", "2y"))
    url = ("https://query1.finance.yahoo.com/v8/finance/chart/%s?range=%s&interval=%s"
           % (urllib.parse.quote(ysym), rng, interval))
    d = _get_json(url)
    try:
        r = d["chart"]["result"][0]
        ts = r.get("timestamp") or []
        q = r["indicators"]["quote"][0]
        out = []
        for i, t in enumerate(ts):
            o = q["open"][i] if i < len(q["open"]) else None
            h = q["high"][i] if i < len(q["high"]) else None
            l = q["low"][i] if i < len(q["low"]) else None
            c = q["close"][i] if i < len(q["close"]) else None
            v = q["volume"][i] if i < len(q.get("volume") or []) else 0
            if None in (o, h, l, c):
                continue
            out.append({"t": int(t), "o": float(o), "h": float(h), "l": float(l),
                        "c": float(c), "v": float(v or 0)})
        meta = r.get("meta") or {}
        return out, meta
    except Exception as e:
        raise MarketError("Yahoo verisi okunamadı (%s): %s" % (ysym, str(e)[:80]))


def _resample(rows, tf):
    """1h -> 4h gibi basit toplulaştırma (Yahoo 4h sunmaz)."""
    if tf not in ("2h", "4h", "6h", "8h", "12h", "3d"):
        return rows
    hours = {"2h": 2, "4h": 4, "6h": 6, "8h": 8, "12h": 12, "3d": 72}.get(tf)
    if not hours:
        return rows
    step = hours * 3600
    out, cur = [], None
    for r in rows:
        b = r["t"] - (r["t"] % step)
        if cur is None or cur["t"] != b:
            if cur is not None:
                out.append(cur)
            cur = {"t": b, "o": r["o"], "h": r["h"], "l": r["l"], "c": r["c"], "v": r["v"]}
        else:
            cur["h"] = max(cur["h"], r["h"])
            cur["l"] = min(cur["l"], r["l"])
            cur["c"] = r["c"]
            cur["v"] += r["v"]
    if cur is not None:
        out.append(cur)
    return out


def candles(symbol, kind="auto", tf="1d", limit=300, use_cache=True):
    """OHLCV listesi (eskiden yeniye): [{t,o,h,l,c,v}, ...]."""
    k = resolve_kind(symbol, kind)
    key = "candles:%s:%s:%s:%d" % (k, symbol.upper(), tf, limit)
    if use_cache:
        c = cache_get(key, 240)
        if c:
            return c
    rows = None
    errors = []
    if k == "crypto":
        base_tf = tf
        if tf in ("2h", "4h", "6h", "8h", "12h", "3d"):
            # Binance bu aralıkları destekler; yine de dene
            base_tf = tf
        try:
            rows = _binance_klines(symbol, base_tf, limit)
        except Exception as e:
            errors.append("binance: %s" % e)
        if not rows:
            try:
                rows = _coingecko_ohlc(symbol, limit)
            except Exception as e:
                errors.append("coingecko: %s" % e)
    else:
        try:
            rows, _meta = _yahoo_raw(symbol, k, tf, limit)
            rows = _resample(rows, tf)
            rows = rows[-limit:]
        except Exception as e:
            errors.append("yahoo: %s" % e)
            if k == "stock" and "." not in symbol:
                try:
                    rows, _meta = _yahoo_raw(symbol.upper() + ".IS", k, tf, limit)
                    rows = rows[-limit:]
                except Exception as e2:
                    errors.append("yahoo(.IS): %s" % e2)
    if not rows:
        raise MarketError("mum verisi alınamadı (%s): %s" % (symbol, "; ".join(errors)[:200]))
    if use_cache:
        cache_put(key, rows, 240)
    return rows


# ---- anlık fiyat ------------------------------------------------------------

def quote(symbol, kind="auto", use_cache=True):
    k = resolve_kind(symbol, kind)
    key = "quote:%s:%s" % (k, symbol.upper())
    if use_cache:
        c = cache_get(key, 45)
        if c:
            return c
    res = None
    if k == "crypto":
        try:
            sym = _binance_symbol(symbol)
            d = _get_json("https://api.binance.com/api/v3/ticker/24hr?symbol=" + urllib.parse.quote(sym))
            res = {
                "symbol": symbol.upper(), "kind": k, "price": float(d["lastPrice"]),
                "change_pct": float(d.get("priceChangePercent", 0.0)),
                "high_24h": float(d.get("highPrice", 0.0)),
                "low_24h": float(d.get("lowPrice", 0.0)),
                "volume_24h": float(d.get("quoteVolume", 0.0)),
                "currency": "USD", "ts": now_iso(),
            }
        except Exception:
            rows = candles(symbol, "crypto", "1d", 3)
            price = rows[-1]["c"]
            prev = rows[-2]["c"] if len(rows) > 1 else price
            res = {"symbol": symbol.upper(), "kind": k, "price": price,
                   "change_pct": (price / prev - 1) * 100 if prev else 0.0,
                   "currency": "USD", "ts": now_iso()}
    else:
        rows, meta = _yahoo_raw(symbol, k, "1d", 5)
        price = float(meta.get("regularMarketPrice") or rows[-1]["c"])
        prev = rows[-2]["c"] if len(rows) > 1 else price
        res = {
            "symbol": symbol.upper(), "kind": k, "price": price,
            "change_pct": (price / prev - 1) * 100 if prev else 0.0,
            "currency": meta.get("currency", "USD"), "ts": now_iso(),
        }
    if use_cache:
        cache_put(key, res, 45)
    return res


def fx_rate(base="USD", target="TRY"):
    """Frankfurter: 1 base = ? target."""
    key = "fx:%s:%s" % (base.upper(), target.upper())
    c = cache_get(key, 600)
    if c:
        return c
    d = _get_json("https://api.frankfurter.dev/v1/latest?base=%s&symbols=%s"
                  % (urllib.parse.quote(base.upper()), urllib.parse.quote(target.upper())))
    rate = float(d["rates"][target.upper()])
    cache_put(key, rate, 600)
    return rate
