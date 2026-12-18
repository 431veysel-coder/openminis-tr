# -*- coding: utf-8 -*-
"""Haber tarayıcı + basit sözlük tabanlı duygu analizi (RSS, ücretsiz)."""
import re
import urllib.parse
import xml.etree.ElementTree as ET

import providers

FEEDS = [
    ("Cointelegraph", "https://cointelegraph.com/rss"),
    ("Decrypt", "https://decrypt.co/feed"),
]

POS_WORDS = [
    "surge", "rally", "soar", "jump", "gain", "bullish", "record high", "breakout",
    "approval", "approved", "partnership", "adoption", "upgrade", "buyback", "inflow",
    "inflows", "accumulate", "whale buys", "listing", "listed", "launch", "airdrop",
    "yüksel", "yükseliş", "rekor", "ralli", "alım", "onay", "ortaklık", "benimse",
    "listele", "hacim art", "boğa", "çıkış", "kazanç",
]
NEG_WORDS = [
    "crash", "plunge", "drop", "dump", "bearish", "sell-off", "selloff", "hack",
    "exploit", "breach", "lawsuit", "sue", "ban", "banned", "delist", "liquidation",
    "liquidated", "fraud", "scam", "rug", "outflow", "outflows", "collapse", "falls",
    "düşüş", "düşer", "çakıl", "satış", "hack", "saldırı", "dava", "yasak", "delist",
    "tasfiye", "dolandır", "kripto düştü", "ayı", "kayıp", "gerile",
]


def _fetch_feed(url):
    raw = providers._http(url, timeout=15)
    text = raw.decode("utf-8", "replace")
    # bozuk xml başlıkları/entity'leri atla
    text = re.sub(r"^\s*<\?xml[^>]*\?>", "", text)
    try:
        root = ET.fromstring(text.encode("utf-8"))
    except Exception:
        # CDATA/HTML varlıklarını temizleyip tekrar dene
        text = re.sub(r"&(?!(amp|lt|gt|quot|apos|#\d+|#x[0-9a-fA-F]+);)", "&amp;", text)
        root = ET.fromstring(text.encode("utf-8"))
    items = []
    for it in root.iter("item"):
        title = (it.findtext("title") or "").strip()
        link = (it.findtext("link") or "").strip()
        pub = (it.findtext("pubDate") or "").strip()
        desc = re.sub(r"<[^>]+>", " ", it.findtext("description") or "").strip()
        if title:
            items.append({"title": title, "link": link, "published": pub,
                          "summary": desc[:220]})
    return items


def _google_news(query, lang="tr"):
    if lang == "tr":
        q = urllib.parse.quote(query)
        url = "https://news.google.com/rss/search?q=%s&hl=tr&gl=TR&ceid=TR:tr" % q
    else:
        q = urllib.parse.quote(query)
        url = "https://news.google.com/rss/search?q=%s&hl=en-US&gl=US&ceid=US:en" % q
    return _fetch_feed(url)


def sentiment(text):
    t = text.lower()
    pos = sum(1 for w in POS_WORDS if w in t)
    neg = sum(1 for w in NEG_WORDS if w in t)
    score = pos - neg
    if score > 0:
        label = "olumlu"
    elif score < 0:
        label = "olumsuz"
    else:
        label = "nötr"
    return {"duygu": label, "skor": score, "poz": pos, "neg": neg}


def scan(query=None, limit=15, use_cache=True):
    key = "news:%s:%d" % ((query or "").lower(), limit)
    if use_cache:
        c = providers.cache_get(key, 240)
        if c:
            return c
    items = []
    errors = []
    for name, url in FEEDS:
        try:
            for it in _fetch_feed(url):
                it["kaynak"] = name
                items.append(it)
        except Exception as e:
            errors.append("%s: %s" % (name, str(e)[:60]))
    try:
        for it in _google_news(query or "kripto"):
            it["kaynak"] = "Google Haber"
            items.append(it)
        if query:
            for it in _google_news(query, "en"):
                it["kaynak"] = "Google News EN"
                items.append(it)
    except Exception as e:
        errors.append("google: %s" % str(e)[:60])

    q = (query or "").lower().strip()
    out, seen = [], set()
    for it in items:
        text = (it.get("title", "") + " " + it.get("summary", "")).lower()
        if q and q not in text:
            continue
        k = re.sub(r"\W+", "", it.get("title", "").lower())[:60]
        if k in seen:
            continue
        seen.add(k)
        s = sentiment(text)
        it["duygu"] = s
        out.append(it)
    # duygu gücüne göre sırala (mutlak skor), sonra başlık
    out.sort(key=lambda x: (-abs(x["duygu"]["skor"]), x.get("title", "")))
    out = out[:limit]
    total_score = sum(x["duygu"]["skor"] for x in out)
    summary = {
        "adet": len(out),
        "toplam_duygu_skoru": total_score,
        "genel_duygu": "olumlu" if total_score > 0 else "olumsuz" if total_score < 0 else "nötr",
        "hatalar": errors,
    }
    res = {"ozet": summary, "haberler": out}
    if use_cache:
        providers.cache_put(key, res, 240)
    return res
