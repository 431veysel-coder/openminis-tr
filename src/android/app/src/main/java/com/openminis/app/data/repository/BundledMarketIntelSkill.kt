package com.openminis.app.data.repository

/**
 * Original OpenMinis-Linux skill — piyasa istihbaratı ekibi (kripto, hisse,
 * döviz, ETF, memecoin, altcoin, airdrop, NFT) için araç kullanımı,
 * sanal soğuk cüzdan + kağıt işlem ve dürüstlük puanlaması.
 */
internal const val MARKET_INTEL_SKILL_ID = "piyasa-istihbarati"
internal const val MARKET_INTEL_SKILL_VERSION = "1.0.0"
internal val MARKET_INTEL_SKILL_CONTENT = """
---
name: piyasa-istihbarati
version: 1.0.0
description: Piyasa tarama, teknik analiz, senaryo simülasyonu, sanal cüzdanla kağıt işlem ve tahmin dürüstlüğü puanlaması için minis-market-cli kullanımı.
---

# Piyasa istihbaratı ve sanal ticaret (Minis X Ultra)

Bu beceri, piyasa istihbaratı ekibiyle (tarama → teknik → haber/duygu → senaryo →
sanal işlem → dürüstlük denetimi) çalışırken `minis-market-cli` aracını doğru kullanmak içindir.

> **Tüm işlemler SANALDIR.** Gerçek borsa emri, gerçek cüzdan, özel anahtar/seed, API anahtarı yoktur.
> Hiçbir zaman gerçek para/anahtar istenmez; isteyen isteği reddet ve kullanıcıyı uyar.
> Bu araç yatırım tavsiyesi vermez; olasılık ve senaryo sunar.

## Ön koşul

`python3` gerekir. Yoksa bir kez `minis-dev-setup` çalıştır.

Durum dizini: `/var/minis/shared/piyasa-cuzdani/` (sanal cüzdan, tahmin günlüğü, önbellek).
`MINIS_MARKET_HOME` ile değiştirilebilir.

## Komut özeti

| Komut | İş |
|---|---|
| `minis-market-cli quote BTC` | anlık fiyat + 24s değişim (kripto: Binance; hisse/ETF/döviz/emtia: Yahoo) |
| `minis-market-cli analyze BTC --tf 1d` | göstergeler, mum formasyonları, destek/direnç, yön skoru + güven |
| `minis-market-cli candles SOL --tf 4h --show 20` | OHLCV mum verisi |
| `minis-market-cli scan BTC ETH SOL THYAO.IS AAPL --min-score 15` | izleme listesi taraması, fırsat sıralaması |
| `minis-market-cli scenarios BTC --horizon 1 --paths 3000` | Monte Carlo + tarihsel emsal + boğa/temel/ayı tablosu |
| `minis-market-cli news --query bitcoin` | RSS haber taraması + sözlük tabanlı duygu skoru |
| `minis-market-cli fng` | Korku/Açgözlülük endeksi |
| `minis-market-cli meme PEPE` | DexScreener memecoin taraması (likidite/yaş/hacim risk puanı) |
| `minis-market-cli nft top` / `nft azuki` / `nft search punk` | NFT koleksiyon taban fiyat, hacim, risk puanı |
| `minis-market-cli airdrop checklist` / `airdrop evaluate ...` | airdrop kontrol listesi ve 0-100 fırsat puanı |
| `minis-market-cli wallet init --hot 10000 --cold 2500` | sanal cüzdan (hot = işlem, cold = soğuk kasa) |
| `minis-market-cli wallet status` | bakiye, açık pozisyonlar, P&L |
| `minis-market-cli paper buy BTC --amount 1000 --reason "..." --confidence 70` | sanal alım |
| `minis-market-cli paper short ETH --amount 500` | sanal açığa satış |
| `minis-market-cli paper sell BTC --pct 50` / `paper cover ETH --all` | kapatma |
| `minis-market-cli journal add BTC --direction up --horizon 1d --confidence 70 --expected-move 2` | tahmin kaydı |
| `minis-market-cli journal score` | vadesi dolanları gerçek fiyatla puanla + oranlar |

Her komut `--json` destekler (ajan çıktısı için). Varlık türü otomatik çözülür; gerekirse `--kind crypto|stock|etf|fx`.

## Tipik iş akışı

1. **Tara**: `scan` ya da hedefli `analyze`; adayları skor/güvenle sırala.
2. **Bağlam**: `news`, `fng`, `meme`/`nft`/`airdrop` gerekiyorsa.
3. **Senaryo**: `scenarios` → boğa/temel/ayı, olasılık, tetikleyici, geçersizleşme.
4. **Tahmin yaz**: `journal add` (yön, ufuk, güven, beklenen mutlak hareket, hedef/geçersizleşme).
5. **Sanal işlem**: `paper buy/short` (gerekçe + güven + stop); risk limiti aşılmasın.
6. **Kapat & puanla**: `paper sell/cover`, sonra `journal score` → dürüstlük raporu.

## Oranların tanımı (dürüstlük ölçümü)

- **İsabet oranı**: yönü tutan tahmin yüzdesi.
- **Güven oranı**: beyan edilen ortalama güven (0-100).
- **Dürüstlük oranı** = 100 × (1 − kalibrasyon hatası). Aşırı güven (%90 deyip %50 isabet) cezalandırılır.
- **Gerçeklik oranı**: senaryonun beklenen mutlak hareketi ile gerçekleşen hareketin yakınlığı (ve bant kapsaması).
- **Piyasa uyum oranı**: tahmin yönünün BTC'nin aynı dönemdeki yönüyle örtüşmesi.

20'nin altındaki örneklemde bu oranlar gürültülüdür; bunu rapora yaz.

## Uyarılar

- Memecoin/NFT/airdrop yüksek risklidir: likidite çekme (rug), drainer, sahte site. Asla seed/özel anahtar paylaşılmaz.
- Veri kaynağı alınamazsa uydurma; "veri yok" yaz.
- Bu araç bir tahmin değil, olasılık dağılımı ve muhasebe sunar; kullanıcıya bunu hatırlat.
""".trimIndent()
