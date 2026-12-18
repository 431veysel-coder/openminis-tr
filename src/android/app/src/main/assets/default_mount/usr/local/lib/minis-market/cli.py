#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""minis-market-cli — piyasa tarama, teknik analiz, senaryo, sanal cüzdan,
tahmin günlüğü, haber/duygu, meme/NFT/airdrop komut satırı.

Kullanım: minis-market-cli <komut> [--help]
Tüm işlemler sanaldır; yatırım tavsiyesi değildir.
"""
import argparse
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

import providers  # noqa: E402
import ta  # noqa: E402
import scenarios  # noqa: E402
import wallet  # noqa: E402
import journal  # noqa: E402
import news  # noqa: E402
import extra  # noqa: E402


def jprint(obj):
    print(json.dumps(obj, ensure_ascii=False, indent=2, default=str))


def fmt(v, n=2):
    if v is None:
        return "—"
    if isinstance(v, str):
        return v
    try:
        return ("%." + str(n) + "f") % float(v)
    except Exception:
        return str(v)


# ---------- komutlar ---------------------------------------------------------

def cmd_quote(a):
    q = providers.quote(a.symbol, a.kind)
    if a.json:
        jprint(q)
        return
    print("%s (%s) — %.6g %s  24s: %+.2f%%" % (q["symbol"], q["kind"], q["price"],
                                               q.get("currency", ""), q.get("change_pct") or 0.0))


def cmd_candles(a):
    rows = providers.candles(a.symbol, a.kind, a.tf, a.limit)
    out = [{"t": r["t"], "o": r["o"], "h": r["h"], "l": r["l"], "c": r["c"], "v": r["v"]}
           for r in rows]
    if a.json:
        jprint(out)
        return
    print("%s %s son %d mum (en yeni sonda):" % (a.symbol.upper(), a.tf, len(out)))
    for r in out[-a.show:]:
        print("  %d  O %.6g H %.6g L %.6g C %.6g V %.4g" % (r["t"], r["o"], r["h"], r["l"], r["c"], r["v"]))


def cmd_analyze(a):
    rows = providers.candles(a.symbol, a.kind, a.tf, max(a.limit, 260))
    res = ta.analyze(rows, a.symbol.upper(), a.tf)
    if a.json:
        jprint(res)
        return
    if "error" in res:
        print("HATA:", res["error"])
        return
    print(res["summary"])
    print("Mum formasyonları: " + (", ".join("%s (%s)" % (p["ad"], p["not"]) for p in res["patterns"])
                                if res["patterns"] else "yok"))


def cmd_scan(a):
    symbols = list(a.symbols or [])
    if a.file:
        with open(a.file, "r", encoding="utf-8") as f:
            for line in f:
                line = line.split("#")[0].strip()
                if line:
                    symbols.append(line.split()[0])
    if not symbols:
        symbols = ["BTC", "ETH", "SOL"]
    results = []
    for s in symbols:
        try:
            rows = providers.candles(s, a.kind, a.tf, 260)
            r = ta.analyze(rows, s.upper(), a.tf)
            if "error" in r:
                results.append({"symbol": s, "error": r["error"]})
                continue
            sim = scenarios.simulate(rows, horizon=a.horizon, paths=1500, seed=42)
            r["senaryo_prob_up_pct"] = sim.get("prob_up_pct") if "error" not in sim else None
            results.append(r)
        except Exception as e:
            results.append({"symbol": s, "error": str(e)[:120]})
    ok = [r for r in results if "error" not in r]
    ok.sort(key=lambda x: -abs(x["score"]))
    ok = [r for r in ok if abs(r["score"]) >= a.min_score]
    if a.json:
        jprint(ok)
        return
    if not ok:
        print("Eşiği geçen fırsat yok (min skor %s)." % a.min_score)
        return
    print("%-10s %-6s %7s %8s %8s %10s %s" % ("SEMBOL", "YÖN", "SKOR", "GÜVEN", "24s%", "SEN.YUK%", "SEVİYE(D/D)"))
    for r in ok:
        lv = r.get("levels") or {}
        print("%-10s %-6s %7.1f %7.1f%% %8s %9s%% %s / %s" % (
            r["symbol"], r["bias"], r["score"], r["confidence"],
            fmt(r.get("change_1d_pct")), fmt(r.get("senaryo_prob_up_pct"), 1),
            fmt(lv.get("support"), 6), fmt(lv.get("resistance"), 6)))


def cmd_scenarios(a):
    rows = providers.candles(a.symbol, a.kind, a.tf, 400)
    sim = scenarios.simulate(rows, horizon=a.horizon, paths=a.paths, seed=a.seed,
                             lookback=a.lookback, target=a.target, stop=a.stop)
    analog = scenarios.historical_analogues(rows, horizon=a.horizon)
    table = scenarios.scenario_table(sim, analog)
    res = {"symbol": a.symbol.upper(), "tf": a.tf, "simulasyon": sim,
           "tarihsel_emsal": analog, "senaryolar": table}
    if a.json:
        jprint(res)
        return
    if "error" in sim:
        print("HATA:", sim["error"])
        return
    print("%s [%s] başlangıç %.6g — %d mum ufuk, %d yol (blok bootstrap, tohum %d)"
          % (a.symbol.upper(), a.tf, sim["start"], sim["horizon"], sim["paths"], sim["seed"]))
    print("  P(yukarı)=%.1f%%  P(aşağı)=%.1f%%  beklenen(medyan)=%+.2f%%  beklenen mutlak hareket=%.2f%%"
          % (sim["prob_up_pct"], sim["prob_down_pct"], sim["expected_return_pct"],
             sim["expected_abs_move_pct"] or 0))
    print("  %%25 aralığı: %+.2f%% .. %+.2f%%   %%5-%%95: %+.2f%% .. %+.2f%%"
          % (sim["band_p25_p75_pct"][0], sim["band_p25_p75_pct"][1],
             sim["band_p05_p95_pct"][0], sim["band_p05_p95_pct"][1]))
    print("  hedef %.6g önce dokunma: %.1f%% | stop %.6g önce dokunma: %.1f%%"
          % (sim["target"], sim["prob_hit_target_first_pct"], sim["stop"], sim["prob_hit_stop_first_pct"]))
    print("  Senaryolar:")
    for row in table:
        print("   - %-6s p=%4.0f%% hedef=%.6g getiri=%+.2f%%  [%s]  geçersiz: %s"
              % (row["senaryo"], row["olasilik_pct"], row["hedef_fiyat"], row["beklenen_getiri_pct"],
                 row["tetikleyici"], row["gecersizlesme"]))
    print("  Tarihsel emsal: %s" % (
        ("adet=%d isabet=%.1f%% ort=%+.2f%% medyan=%+.2f%% [%+.2f%%, %+.2f%%]"
         % (analog["count"], analog.get("win_rate_pct", 0), analog.get("mean_return_pct", 0),
            analog.get("median_return_pct", 0), analog.get("p25_pct", 0), analog.get("p75_pct", 0)))
        if analog.get("count", 0) >= 5 else analog.get("note", "yok")))


def cmd_wallet(a):
    sub = a.wallet_cmd
    if sub == "init":
        w, created = wallet.init(a.hot, a.cold, force=a.force)
        print("%s: hot=%.2f cold=%.2f  (%s)" % (
            "Sanal cüzdan oluşturuldu" if created else "Sanal cüzdan zaten var",
            w["accounts"]["hot"]["cash"], w["accounts"]["cold"]["cash"], wallet.path()))
        print("Not: tamamen SANAL — gerçek anahtar/para yok.")
        return
    if sub == "transfer":
        w = wallet.transfer(a.src, a.dst, a.amount)
        print("Transfer: %s -> %s %.2f | hot=%.2f cold=%.2f" % (
            a.src, a.dst, a.amount, w["accounts"]["hot"]["cash"], w["accounts"]["cold"]["cash"]))
        return
    if sub == "deposit":
        w = wallet.deposit(a.account, a.amount)
        print("Sanal ekleme: +%.2f %s | hot=%.2f cold=%.2f" % (
            a.amount, a.account, w["accounts"]["hot"]["cash"], w["accounts"]["cold"]["cash"]))
        return
    if sub == "status":
        st = wallet.status(mark_prices=not a.no_mark)
        if a.json:
            jprint({"ozet": st})
            return
        print("SANAL CÜZDAN (gerçek varlık değildir)")
        print("  hot (işlem): %.2f | cold (soğuk kasa): %.2f | toplam özkaynak: %.2f"
              % (st["hot_cash"], st["cold_cash"], st["equity"]))
        print("  gerçekleşen P&L: %.2f | komisyonlar: %.4f | işlem: %d"
              % (st["realized_pnl"], st["fees_paid"], st["trades_count"]))
        if st["open_positions"]:
            print("  Açık pozisyonlar:")
            for p in st["open_positions"]:
                print("   - %s %s qty=%.8g giriş=%.6g son=%.6g uP&L=%s (%s%%)"
                      % (p["symbol"], p["side"], p["qty"], p["avg_price"],
                         p.get("last_price") or p["avg_price"],
                         fmt(p.get("unrealized_pnl"), 2), fmt(p.get("unrealized_pct"), 2)))
        else:
            print("  Açık pozisyon yok.")
        return
    if sub == "reset":
        if not a.yes:
            print("Sıfırlamak için --yes ekle. Bu sanal defteri siler (gerçek varlık yok).")
            return
        wallet.init(a.hot, a.cold, force=True)
        print("Sanal cüzdan sıfırlandı.")
        return


def cmd_paper(a):
    sub = a.paper_cmd
    if sub == "buy":
        w, info = wallet.paper_buy(a.symbol, amount=a.amount, qty=a.qty, price=a.price,
                                   kind=a.kind, reason=a.reason, confidence=a.confidence,
                                   stop=a.stop, target=a.target)
    elif sub == "short":
        w, info = wallet.paper_short(a.symbol, amount=a.amount, qty=a.qty, price=a.price,
                                     kind=a.kind, reason=a.reason, confidence=a.confidence,
                                     stop=a.stop, target=a.target)
    elif sub == "sell":
        w, res = wallet.paper_sell(a.symbol, qty=a.qty, pct=a.pct, all_=a.all,
                                   price=a.price, kind=a.kind, reason=a.reason)
        if a.json:
            jprint(res)
            return
        for r in res:
            print("SATIŞ %s qty=%.8g fill=%.6g P&L=%+.2f fee=%.4f"
                  % (a.symbol.upper(), r["qty"], r["fill_price"], r["pnl"], r["fee"]))
        print("hot bakiye: %.2f" % w["accounts"]["hot"]["cash"])
        return
    elif sub == "cover":
        w, res = wallet.paper_cover(a.symbol, qty=a.qty, pct=a.pct, all_=a.all,
                                    price=a.price, kind=a.kind, reason=a.reason)
        if a.json:
            jprint(res)
            return
        for r in res:
            print("COVER %s qty=%.8g fill=%.6g P&L=%+.2f fee=%.4f"
                  % (a.symbol.upper(), r["qty"], r["fill_price"], r["pnl"], r["fee"]))
        print("hot bakiye: %.2f" % w["accounts"]["hot"]["cash"])
        return
    else:
        raise SystemExit("bilinmeyen paper komutu")
    if a.json:
        jprint(info)
        return
    print("%s %s qty=%.8g fill=%.6g fee=%.4f | hot bakiye: %.2f"
          % (sub.upper(), info["symbol"], info["qty"], info["fill_price"],
             info["fee"], info["cash_left"]))


def cmd_history(a):
    rows = wallet.history(a.limit)
    if a.json:
        jprint(rows)
        return
    if not rows:
        print("Henüz sanal işlem yok.")
        return
    print("%-20s %-8s %-6s %10s %10s %8s %8s" % ("ZAMAN", "SEMBOL", "TARAF", "QTY", "FİYAT", "FEE", "P&L"))
    for t in rows:
        print("%-20s %-8s %-6s %10.8g %10.6g %8.4f %8s" % (
            t.get("at", "")[:19], t.get("symbol", ""), t.get("side", ""),
            t.get("qty", 0), t.get("price", 0), t.get("fee", 0), fmt(t.get("pnl"), 2)))


def cmd_journal(a):
    sub = a.journal_cmd
    if sub == "add":
        rec = journal.add(a.symbol, a.direction, a.horizon, price=a.price,
                          confidence=a.confidence, target=a.target, invalidate=a.invalidate,
                          band_low=a.band_low, band_high=a.band_high,
                          expected_move_pct=a.expected_move, thesis=a.thesis or "",
                          kind=a.kind, scenario=a.scenario)
        if a.json:
            jprint(rec)
            return
        print("Tahmin kaydedildi #%s: %s %s %s | güven %d%% | fiyat %.6g | vade %s"
              % (rec["id"], rec["symbol"], rec["direction"], rec["horizon"],
                 rec["confidence"], rec["price_at_add"], rec["due_at"]))
        return
    if sub == "list":
        preds = journal.list_predictions(only_open=a.open)
        if a.json:
            jprint(preds)
            return
        if not preds:
            print("Tahmin yok.")
            return
        print("%-10s %-11s %-5s %-6s %6s %10s %-9s %-20s %s" % (
            "ID", "SEMBOL", "YÖN", "UFUK", "GÜVEN", "FİYAT", "DURUM", "VADE", "SONUÇ"))
        for p in preds[-a.limit:]:
            res = ""
            if p.get("status") == "scored":
                res = "%s (%+.2f%%) %s" % (p.get("actual_outcome"), p.get("actual_move_pct") or 0,
                                           "✓" if p.get("hit") else "✗")
            print("%-10s %-11s %-5s %-6s %5d%% %10.6g %-9s %-20s %s" % (
                p["id"], p["symbol"], p["direction"], p["horizon"], p["confidence"],
                p["price_at_add"], p["status"], p["due_at"][:16], res))
        return
    if sub == "score":
        scored = journal.score()
        m = journal.metrics()
        if a.json:
            jprint({"puanlanan": scored, "metrikler": m})
            return
        print("Bu çalıştırmada puanlanan tahmin: %d" % len(scored))
        for p in scored:
            print("  - %s %s %s → gerçekleşen %s (%+.2f%%) %s"
                  % (p["symbol"], p["direction"], p["horizon"], p.get("actual_outcome"),
                     p.get("actual_move_pct") or 0, "✓ isabet" if p.get("hit") else "✗ ıska"))
        print()
        print("ÖLÇÜM (%d puanlanmış tahmin)" % m.get("orneklem", 0))
        if m.get("orneklem"):
            print("  isabet oranı      : %.1f%%" % m["isabet_orani"])
            print("  güven oranı       : %.1f%% (beyan edilen ort. güven)" % m["guven_orani"])
            print("  dürüstlük oranı   : %.1f%% (kalibrasyon hatası %.1f puan)"
                  % (m["durustluk_orani"], m["kalibrasyon_hatasi_pct"]))
            print("  gerçeklik oranı   : %s"
                  % (("%.1f%%" % m["gerceklik_orani"]) if m.get("gerceklik_orani") is not None else "— (beklenen hareket kaydı yok)"))
            print("  piyasa uyum oranı : %s"
                  % (("%.1f%% (BTC yönüyle aynı)" % m["piyasa_uyum_orani"]) if m.get("piyasa_uyum_orani") is not None else "—"))
            if m.get("bant"):
                print("  bant kapsaması    : %s" % m["bant"][0])
            yk = m.get("yon_kirilimi") or {}
            for k in ("yukari", "asagi", "yatay"):
                if yk.get(k):
                    print("  %-6s tahmin: %d adet, isabet %.1f%%"
                          % (k, yk[k]["adet"], yk[k]["isabet_pct"]))
            if m.get("not"):
                print("  NOT:", m["not"])
        else:
            print(" ", m.get("not"))


def cmd_news(a):
    res = news.scan(a.query, a.limit, use_cache=not a.no_cache)
    if a.json:
        jprint(res)
        return
    s = res["ozet"]
    print("Haber taraması — %d başlık, genel duygu: %s (skor %+d)"
          % (s["adet"], s["genel_duygu"], s["toplam_duygu_skoru"]))
    for h in res["haberler"]:
        d = h["duygu"]
        print("  [%s %+d] %s — (%s)" % (d["duygu"], d["skor"], h["title"], h.get("kaynak", "")))
    if s.get("hatalar"):
        print("  UYARI: bazı kaynaklar alınamadı:", "; ".join(s["hatalar"]))


def cmd_meme(a):
    res = extra.meme_search(a.query, a.limit, a.min_liquidity)
    if a.json:
        jprint(res)
        return
    if not res["sonuclar"]:
        print("Sonuç yok.")
        return
    print("Meme taraması: %s (%d sonuç)" % (a.query, res["adet"]))
    for r in res["sonuclar"]:
        ch = r.get("degisim_pct") or {}
        print("  %s/%s %s  fiyat=%s  likidite=%s$  hacim24=%s$  yaş=%sh  risk=%d/100  %s"
              % (r["sembol"], r["zincir"], r["ad"], r["fiyat_usd"], fmt(r["likidite_usd"], 0),
                 fmt(r["hacim_24s_usd"], 0), fmt(r.get("yas_saat"), 1), r["risk_puani"],
                 ("⚠ " + ", ".join(r["risk_isaretleri"])) if r["risk_isaretleri"] else ""))
    print("  Not:", res["not"])


def cmd_nft(a):
    if a.nft_cmd == "search":
        res = extra.nft_search(a.query, a.limit)
        if a.json:
            jprint(res)
            return
        for r in res["sonuclar"]:
            print("  %s — %s (%s)" % (r["id"], r["ad"], r.get("sembol") or ""))
        return
    if a.nft_cmd == "top":
        res = extra.nft_top(a.limit)
        if a.json:
            jprint(res)
            return
        print("NFT koleksiyonları (piyasa değeri sırası):")
        for d in res["koleksiyonlar"]:
            if "hata" in d:
                print("  %s — HATA %s" % (d.get("id"), d["hata"]))
                continue
            fl = d.get("taban_fiyat") or {}
            ch = (d.get("taban_degisim_24s_pct") or {}).get("usd")
            print("  %-28s taban=%s$ (%s ETH) 24s=%s%% hacim=%s$ risk=%d/100 %s"
                  % (d.get("ad"), fmt(fl.get("usd"), 2), fmt(fl.get("native"), 3), fmt(ch, 1),
                     fmt((d.get("hacim_24s") or {}).get("usd"), 0), d.get("risk_puani", 0),
                     ("⚠ " + ", ".join(d["risk_isaretleri"])) if d.get("risk_isaretleri") else ""))
        return
    # belirli koleksiyon (varsayılan: id argümanı)
    if not a.query:
        raise SystemExit("Koleksiyon id'si ya da 'nft top' / 'nft search <q>' kullan")
    d = extra.nft_detail(a.query)
    if a.json:
        jprint(d)
        return
    fl = d.get("taban_fiyat") or {}
    ch = (d.get("taban_degisim_24s_pct") or {}).get("usd")
    print("%s (%s)" % (d.get("ad"), d.get("id")))
    print("  taban: %s$ / %s native | 24s değişim: %s%%" % (fmt(fl.get("usd"), 2), fmt(fl.get("native"), 3), fmt(ch, 1)))
    print("  24s hacim: %s$ | piyasa değeri: %s$ | sahip: %s | arz: %s"
          % (fmt((d.get("hacim_24s") or {}).get("usd"), 0), fmt(d.get("piyasa_degeri_usd"), 0),
             fmt(d.get("sahipler"), 0), fmt(d.get("toplam_arz"), 0)))
    print("  risk puanı: %d/100 %s" % (d.get("risk_puani", 0),
                                       ("⚠ " + ", ".join(d["risk_isaretleri"])) if d.get("risk_isaretleri") else ""))


def cmd_airdrop(a):
    if a.airdrop_cmd == "checklist":
        for i, c in enumerate(extra.AIRDROP_CHECKLIST, 1):
            print("%d. %s" % (i, c))
        return
    res = extra.airdrop_evaluate(cost_usd=a.cost, time_min=a.time, eligibility=a.eligibility,
                                 sybil=a.sybil, funded=a.funded,
                                 deadline_days=a.deadline, name=a.name or "—")
    if a.json:
        jprint(res)
        return
    print("Airdrop değerlendirmesi: %s → %.1f/100 [%s]" % (res["ad"], res["puan"], res["karar"]))
    print("  bileşenler:", res["bilesenler"])
    print("  uyarı:", res["uyari"])


def cmd_fng(a):
    res = extra.fear_greed()
    if a.json:
        jprint(res)
        return
    g = res.get("guncel") or {}
    print("Korku/Açgözlülük endeksi: %s (%s)%s"
          % (g.get("deger"), g.get("sinif_tr"), (" | önceki: %s" % (res.get("onceki") or {}).get("deger")) if res.get("onceki") else ""))


# ---------- ayrıştırıcı ------------------------------------------------------

def build_parser():
    p = argparse.ArgumentParser(prog="minis-market-cli", description=__doc__,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)

    q = sub.add_parser("quote", help="anlık fiyat")
    q.add_argument("symbol")
    q.add_argument("--kind", default="auto", choices=["auto", "crypto", "stock", "etf", "fx"])
    q.add_argument("--json", action="store_true")
    q.set_defaults(func=cmd_quote)

    c = sub.add_parser("candles", help="OHLCV mum verisi")
    c.add_argument("symbol")
    c.add_argument("--tf", default="1d")
    c.add_argument("--limit", type=int, default=60)
    c.add_argument("--show", type=int, default=10)
    c.add_argument("--kind", default="auto", choices=["auto", "crypto", "stock", "etf", "fx"])
    c.add_argument("--json", action="store_true")
    c.set_defaults(func=cmd_candles)

    an = sub.add_parser("analyze", help="teknik analiz + yön skoru")
    an.add_argument("symbol")
    an.add_argument("--tf", default="1d")
    an.add_argument("--limit", type=int, default=300)
    an.add_argument("--kind", default="auto", choices=["auto", "crypto", "stock", "etf", "fx"])
    an.add_argument("--json", action="store_true")
    an.set_defaults(func=cmd_analyze)

    sc = sub.add_parser("scan", help="izleme listesini tara, fırsatları sırala")
    sc.add_argument("symbols", nargs="*")
    sc.add_argument("--file", help="satır başına bir sembol içeren dosya")
    sc.add_argument("--tf", default="1d")
    sc.add_argument("--horizon", type=int, default=1)
    sc.add_argument("--min-score", type=float, default=15.0)
    sc.add_argument("--kind", default="auto", choices=["auto", "crypto", "stock", "etf", "fx"])
    sc.add_argument("--json", action="store_true")
    sc.set_defaults(func=cmd_scan)

    sn = sub.add_parser("scenarios", help="Monte Carlo senaryo + tarihsel emsal")
    sn.add_argument("symbol")
    sn.add_argument("--tf", default="1d")
    sn.add_argument("--horizon", type=int, default=1)
    sn.add_argument("--paths", type=int, default=3000)
    sn.add_argument("--seed", type=int, default=42)
    sn.add_argument("--lookback", type=int, default=250)
    sn.add_argument("--target", type=float)
    sn.add_argument("--stop", type=float)
    sn.add_argument("--kind", default="auto", choices=["auto", "crypto", "stock", "etf", "fx"])
    sn.add_argument("--json", action="store_true")
    sn.set_defaults(func=cmd_scenarios)

    w = sub.add_parser("wallet", help="sanal cüzdan (hot/cold) yönetimi")
    wsub = w.add_subparsers(dest="wallet_cmd", required=True)
    wi = wsub.add_parser("init", help="sanal cüzdan oluştur")
    wi.add_argument("--hot", type=float, default=10000.0)
    wi.add_argument("--cold", type=float, default=0.0)
    wi.add_argument("--force", action="store_true")
    wi.set_defaults(func=cmd_wallet)
    ws = wsub.add_parser("status", help="bakiye ve açık pozisyonlar")
    ws.add_argument("--no-mark", action="store_true", help="fiyat güncellemeden göster")
    ws.add_argument("--json", action="store_true")
    ws.set_defaults(func=cmd_wallet)
    wt = wsub.add_parser("transfer", help="hot <-> cold sanal transfer")
    wt.add_argument("--from", dest="src", required=True, choices=["hot", "cold"])
    wt.add_argument("--to", dest="dst", required=True, choices=["hot", "cold"])
    wt.add_argument("--amount", type=float, required=True)
    wt.set_defaults(func=cmd_wallet)
    wd = wsub.add_parser("deposit", help="sanal bakiye ekle")
    wd.add_argument("--to", dest="account", required=True, choices=["hot", "cold"])
    wd.add_argument("--amount", type=float, required=True)
    wd.set_defaults(func=cmd_wallet)
    wr = wsub.add_parser("reset", help="sanal defteri sıfırla")
    wr.add_argument("--hot", type=float, default=10000.0)
    wr.add_argument("--cold", type=float, default=0.0)
    wr.add_argument("--yes", action="store_true")
    wr.set_defaults(func=cmd_wallet)

    pp = sub.add_parser("paper", help="kağıt işlem: buy/sell/short/cover")
    psub = pp.add_subparsers(dest="paper_cmd", required=True)
    for name, hlp in (("buy", "sanal alım (uzun)"), ("short", "sanal açığa satış")):
        x = psub.add_parser(name, help=hlp)
        x.add_argument("symbol")
        x.add_argument("--amount", type=float, help="kullanılacak sanal tutar (USD)")
        x.add_argument("--qty", type=float, help="adet")
        x.add_argument("--price", type=float, help="işlem fiyatı (yoksa anlık fiyat)")
        x.add_argument("--kind", default="auto", choices=["auto", "crypto", "stock", "etf", "fx"])
        x.add_argument("--reason", default="")
        x.add_argument("--confidence", type=int, default=None)
        x.add_argument("--stop", type=float, default=None)
        x.add_argument("--target", type=float, default=None)
        x.add_argument("--json", action="store_true")
        x.set_defaults(func=cmd_paper)
    for name, hlp in (("sell", "uzun kapat"), ("cover", "açığa satışı kapat")):
        x = psub.add_parser(name, help=hlp)
        x.add_argument("symbol")
        x.add_argument("--qty", type=float)
        x.add_argument("--pct", type=float, help="pozisyonun yüzdesi")
        x.add_argument("--all", action="store_true")
        x.add_argument("--price", type=float)
        x.add_argument("--kind", default="auto", choices=["auto", "crypto", "stock", "etf", "fx"])
        x.add_argument("--reason", default="")
        x.add_argument("--json", action="store_true")
        x.set_defaults(func=cmd_paper)

    h = sub.add_parser("history", help="sanal işlem geçmişi")
    h.add_argument("--limit", type=int, default=20)
    h.add_argument("--json", action="store_true")
    h.set_defaults(func=cmd_history)

    j = sub.add_parser("journal", help="tahmin günlüğü ve puanlama")
    jsub = j.add_subparsers(dest="journal_cmd", required=True)
    ja = jsub.add_parser("add", help="yeni tahmin kaydı")
    ja.add_argument("symbol")
    ja.add_argument("--direction", required=True, choices=["up", "down", "flat"])
    ja.add_argument("--horizon", required=True, help="30m, 4h, 1d, 3d, 1w")
    ja.add_argument("--price", type=float)
    ja.add_argument("--confidence", type=int, default=60)
    ja.add_argument("--target", type=float)
    ja.add_argument("--invalidate", type=float)
    ja.add_argument("--band-low", type=float)
    ja.add_argument("--band-high", type=float)
    ja.add_argument("--expected-move", type=float, help="beklenen mutlak hareket %%")
    ja.add_argument("--thesis", default="")
    ja.add_argument("--scenario", default=None)
    ja.add_argument("--kind", default="auto", choices=["auto", "crypto", "stock", "etf", "fx"])
    ja.add_argument("--json", action="store_true")
    ja.set_defaults(func=cmd_journal)
    jl = jsub.add_parser("list", help="tahminleri listele")
    jl.add_argument("--open", action="store_true")
    jl.add_argument("--limit", type=int, default=20)
    jl.add_argument("--json", action="store_true")
    jl.set_defaults(func=cmd_journal)
    js = jsub.add_parser("score", help="vadesi dolanları puanla + metrikler")
    js.add_argument("--json", action="store_true")
    js.set_defaults(func=cmd_journal)

    n = sub.add_parser("news", help="haber tarama + duygu")
    n.add_argument("--query", default=None)
    n.add_argument("--limit", type=int, default=15)
    n.add_argument("--no-cache", action="store_true")
    n.add_argument("--json", action="store_true")
    n.set_defaults(func=cmd_news)

    m = sub.add_parser("meme", help="memecoin tarama (DexScreener)")
    m.add_argument("query")
    m.add_argument("--limit", type=int, default=8)
    m.add_argument("--min-liquidity", type=float, default=0.0)
    m.add_argument("--json", action="store_true")
    m.set_defaults(func=cmd_meme)

    nf = sub.add_parser("nft", help="NFT koleksiyonları (CoinGecko)")
    nfsub = nf.add_subparsers(dest="nft_cmd")
    nf_top = nfsub.add_parser("top", help="piyasa değerine göre üst koleksiyonlar")
    nf_top.add_argument("--limit", type=int, default=8)
    nf_top.add_argument("--json", action="store_true")
    nf_top.set_defaults(func=cmd_nft)
    nf_s = nfsub.add_parser("search", help="koleksiyon ara")
    nf_s.add_argument("query")
    nf_s.add_argument("--limit", type=int, default=6)
    nf_s.add_argument("--json", action="store_true")
    nf_s.set_defaults(func=cmd_nft)
    nf_d = nfsub.add_parser("detail", help="koleksiyon detayı")
    nf_d.add_argument("query")
    nf_d.add_argument("--json", action="store_true")
    nf_d.set_defaults(func=cmd_nft)
    nf.add_argument("--query", dest="query", default=None)
    nf.add_argument("--json", action="store_true")

    ad = sub.add_parser("airdrop", help="airdrop fırsat değerlendirmesi")
    adsub = ad.add_subparsers(dest="airdrop_cmd", required=True)
    adc = adsub.add_parser("checklist", help="kontrol listesi")
    adc.set_defaults(func=cmd_airdrop)
    ade = adsub.add_parser("evaluate", help="fırsat puanı hesapla")
    ade.add_argument("--name", default="—")
    ade.add_argument("--cost", type=float, default=0.0, help="tahmini maliyet USD")
    ade.add_argument("--time", type=float, default=0.0, help="tahmini süre dakika")
    ade.add_argument("--eligibility", type=float, default=50, help="uygunluk 0-100")
    ade.add_argument("--sybil", default="med", choices=["low", "med", "high"])
    ade.add_argument("--funded", action="store_true")
    ade.add_argument("--deadline", type=int, default=None, help="kaç gün kaldı")
    ade.add_argument("--json", action="store_true")
    ade.set_defaults(func=cmd_airdrop)

    fg = sub.add_parser("fng", help="korku/açgözlülük endeksi")
    fg.add_argument("--json", action="store_true")
    fg.set_defaults(func=cmd_fng)

    return p


def main(argv=None):
    raw = list(sys.argv[1:] if argv is None else argv)
    # 'nft <koleksiyon-id>' kısayolu -> 'nft detail <id>'
    if len(raw) >= 2 and raw[0] == "nft" and raw[1] not in ("top", "search", "detail", "-h", "--help") \
            and not raw[1].startswith("-"):
        raw = ["nft", "detail"] + raw[1:]
    parser = build_parser()
    a = parser.parse_args(raw)
    # nft için özel dağıtım: alt komut yoksa --query/detail davranışı
    if a.cmd == "nft":
        if not getattr(a, "func", None):
            # 'nft <id>' biçimi: ilk argüman id ise detay göster
            if len(argv or sys.argv[1:]) >= 2 and not sys.argv[2].startswith("-"):
                a.query = sys.argv[2]
            else:
                print("Kullanım: minis-market-cli nft <koleksiyon-id> | nft top | nft search <q> | nft detail <id>")
                return 2
            a.func = cmd_nft
    try:
        a.func(a)
        return 0
    except providers.MarketError as e:
        print("AĞ HATASI:", e, file=sys.stderr)
        return 3
    except RuntimeError as e:
        print("HATA:", e, file=sys.stderr)
        return 2
    except (KeyboardInterrupt, BrokenPipeError):
        return 130


if __name__ == "__main__":
    sys.exit(main())
