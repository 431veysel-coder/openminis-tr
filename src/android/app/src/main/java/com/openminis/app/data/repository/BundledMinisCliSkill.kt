package com.openminis.app.data.repository

/**
 * Gömülü beceri: `/usr/local/bin/minis` akıllı CLI katmanı.
 *
 * Minis X Ultra sandbox'ında hazır gelen `minis` komutunun tüm yüzeyini
 * (politika + denetim + metrik + otomasyon + IaC + TUI + filo/uzak + RAW broker)
 * tek bir SKILL.md özetiyle agent'a öğretir. İçerik yalnızca ASCII + Türkçe
 * karakterlerden oluşur; Kotlin kaynağında CJK literali yoktur.
 */
internal const val MINIS_CLI_SKILL_ID = "minis-cli"
internal const val MINIS_CLI_SKILL_VERSION = "1.2.0"

internal val MINIS_CLI_SKILL_CONTENT = """
---
name: minis-cli
version: 1.2.0
description: Minis X Ultra sandbox'in akilli CLI katmani `minis` — politika/denetim, otomasyon, IaC, TUI, filo ve RAW broker komutlari.
---

# minis CLI (Minis X Ultra)

`/usr/local/bin/minis` her sandbox'ta hazir gelir (python3 gerekir; yoksa bir kez `minis-dev-setup`).
Her komut politika motorundan + hash zincirli denetim izinden gecer. `minis help` tum komutlari listeler,
`minis help <komut> --examples` ornekleri ve sik hatalari gosterir. Dil: `minis --lang tr ...` ya da `MINIS_LANG=tr`.
Makine okunur cikti: `minis <komut> --json`.

## Guvenlik ve denetim (once bunu bil)
- `minis exec -- <komut>` / `minis run -- <komut>`: politika + denetim + metrik sarmali calistirici.
  `--dry-run` hicbir sey calistirmaz; `--yes` onay sinifi komutlarda soru sormaz; `--timeout` saniye.
- `minis policy show | check <komut> | set --deny REGEX | --confirm REGEX --reason ... | reset | violations`
- `minis user add <ad> --role admin|operator|viewer` + `MINIS_USER=<ad>` RBAC icin.
- `minis audit list|tail|verify|export`: degistirilemez zincir; `verify` bozulmayi yakalar.
- `minis secret set/get/list/rm/import-env/export-env/run`: sifreli yerel kasa; deger: `${'$'}(minis secret get AD)` ya da
  `minis secret run --env VAR=AD -- komut`.
- `minis simulate "<komut>"` yan etkileri listeler; `minis debug <komut>` iz basar; `minis explain --last` hata cozer.

## Akilli CLI
- `minis history list|search <q>|pin <q>|pinned|stats|clear` (kalici, bulanik arama)
- `minis alias add <ad> <komut...>`, `minis @<ad>`, `minis alias profile use <ad>`, `export/import`
- `minis palette init|add|list|run|html` (dokunmatik kisayol panosu; html -> /var/minis/workspace/minis-palette.html)
- `source <(minis completion bash)` (baglamsal tamamlama), `minis lang tr|en`
- `minis voice say|listen|run|session|status` (android-speak / android-speech koprusu ile sesli mod)

## Otomasyon ve AI
- `minis script new|check|run <dosya.minis> [--set K=V]` (`# @var K=V`, `${'$'}{K:-varsayilan}`, `# @step etiket`)
- `minis recipe list|show|save|run|export|import|share` (yerlesik: `sandbox-health`, `cleanup-workspace`, `tidy-logs`, `git-quick`)
- `minis record start|add|stop <ad>` -> `minis replay <ad> [--dry-run]`
- `minis cron add <ad> --schedule '@daily'|'SS:DD'|'*/5 * * * *'|'every:300' -- <komut...>`; `run-due`, `sync` (AlarmManager), `install-crontab`
- `minis watch file <yol> --run <komut...> [--once]` · `minis watch event <battery_low|network_lost|...> --run ...` · `minis watch battery --below 20 --run ...`
- `minis ask "<dogal dil>" [--run] [--offline]` · `minis do "<hedef>" [--auto|--interactive] [--fix] [--dry-run]` (minis-model-use koprusu; model yoksa cevrimdisi sezgiler)
- `minis suggest` · `minis learn [--save]` · `minis synthesize "<hedef>" | --template devstack|python-node|web|data-science`

## Ortam kodu (IaC)
- `minis init [--template ...]` -> `minis.yaml`; `minis plan [-f dosya] [--set K=V]`; `minis apply [--dry-run] [--yes]`; `minis drift [--fix]`
- minis.yaml alanlari: `version`, `name`, `vars`, `env`, `sandbox.{packages,python,node,setup}`, `skills`, `mcp`, `aliases`, `permissions.{confirm,allow}`
- `.env` dosyasi ve `--set K=V` degiskenleri `${'$'}{K}` olarak genisletilir. `permissions.confirm` politika confirm kurallarina eklenir.

## Gozlemlenebilirlik
- `minis logs [-n N] [-f] [--level debug|info|warn|error] [--grep RX] [--source cli|events|workspace:DOSYA] [--tui] [--sources]`; `logs add`, `logs prune`
- `minis metrics [--since 24h] [--json]`; `minis metrics export --format otel --out dosya.json` (OTLP/JSON)
- `minis profile <komut> [--trace] [--repeat N]`; `minis profile --top`; `minis simulate`; `minis debug`
- `minis status [--json]` kopruleri, denetim zincirini, metrikleri ve altin sincap durumunu ozetler.

## TUI (TTY gerekir)
- `minis top` (htop benzeri; tuslar c/m/p/q), `minis logs --tui`, `minis files [sol] [sag]`, `minis agents --watch`

## Uzak, filo, ekosistem, fork/CI
- `minis mcp list|tools <s>|call <s> <arac> [json]|status|up|down|restart|logs|add|rm`
- `minis pkg list|search|info|install|rm|upgrade|verify` (minis-* eklentileri; riskli desenler `--allow-risky` ister)
- `minis sessions list|search|messages|tabs|new|switch|kill|send|inspect`
- `minis ssh keygen|config|serve|connect` (MINIS_SSH_TOKEN ile token'li satir-JSON protokolu; varsayilan 127.0.0.1)
- `minis tunnel add <ad> <yerel>:<hedef>:<uzak> | up|down|list|share`
- `minis fleet add|list|status|rm|exec --all` · `minis run-q --on <cihaz|local> -- <komut>` | `list|result|flush|worker`
- `minis ci status|trigger|watch|logs|cancel` (GITHUB_TOKEN), `minis release show|channel|notes`, `minis sync upstream [--fetch|--apply|--resolve ours|theirs]`
- `minis raw login|logout|status|deploy|queue|logs|disable|enable` (yerel broker, 20 istek/dk, token kasa/ortamda tutulur)

## minis-* araç seti (Bölüm 3, 5, 7, 8)

Paket: `/usr/local/lib/minis_tools` · her araç `--help` ve `--json` destekler · `minis-tools --list` hepsini listeler.

- **Ortam (3)**: `minis-snapshot create|restore|list|diff|fork|delete` (workspace dondur/çöz; pre-restore otomatik) ·
  `minis-lock hold|release|list|diff|profile|check|guard-upgrade` (apt-mark hold + profil) ·
  `minis-fs-policy allow|deny|check|list|exec` · `minis-netprofile --workspace W set allow|wifi-only|deny` ·
  `minis-enclave create|unlock|lock|mount|write|read|exec|autolock` (openssl AES-256; SKILL.md `enclave: <ad>` yetkisi) ·
  `minis-apt-cache warm|list|size|clean|limit|install` · `minis-health check|fix` ·
  `minis-ws export|import|serve|sync|share|list` (.minisws paketi; HTTP P2P + last-writer-wins çakışma dosyaları)
- **Canlı ekran (5)**: `minis-live-screen status|config|profile battery|balanced|quality|set --fps --max-size --bitrate --codec|audit|check`
  (`/run/minis-host-status.json` → `stream.fps/latency_ms/codec/fallback_active`, `live_screen`, `live_screen_config`; ölçümler uygulama `files/audit/live-screen-*.log`)
- **Rol ekosistemi (7)**: `minis-role-market list|search|info|install|publish|verify|remove|installed|upgrade` ·
  `minis-team suggest|accept|reject|history|stats` · `minis-role stats|optimize|report|version|ab|suggest` ·
  `minis-role-league` · `minis-collab run --roles A,B --topic T [--judge J]` ·
  `minis-chain create|run|list|show|rm` (yedekli devir zinciri)
- **Güvenlik (8)**: `minis-root grant --duration 5m --allow pm,id | status | revoke | exec -- <komut>` (süreli, izin listesi) ·
  `minis-audit show|timeline|export` (root/denetim panosu) · `minis-permissions timeline|record|anomalies` ·
  `minis-security score|status` (0–100 skor + öneri) · `minis-cve scan|report` · `minis-privacy map|score|policy` ·
  `minis-parental init --pin|lock|unlock|check|status|off` · `minis-org-policy define|apply|list|report`
- **Uygulama araçları (8)**: `minis-skillify create --from-recording|--from-history --skill X --write` ·
  `minis-screen-rec start|stop|status|list|frames|encode` · `minis-screens list|mirror|info|route` ·
  `minis-vpn profile add|list|use|off|status|check` · `minis-netmon status|watch|log` ·
  `minis-profile-auto add|list|run` · `minis-macro record|add|run|show|list` ·
  `minis-flow create|run|list|show|export|import` (koşullu JSON iş akışı) · `minis-template save|list|render|use` ·
  `minis-sensors read|log|alert|check` · `minis-browser-bridge status|open|text|tabs|close` ·
  `minis-backup create|list|restore|verify|rm` (şifreli .minisbak) · `minis-a11y-audit check|dump|speak-check|strings`
- **Yaşam alanı**: `MINIS_TOOLS_ROOT` (varsayılan `/var/minis`), durum `/var/minis/<alan>/`, denetim `/var/minis/audit/<alan>-YYYY-MM-DD.log`.

## MiniApp platformu (`miniapp_platform` araci)
- Arac `miniapp_platform`: okuma eylemleri otomatik, yazma eylemleri ASK.
  `docs` (`format=json` API katalogu) · `capabilities` · `create {template|name|html}` · `list` · `get {id}` ·
  `test {id}` · `export {id}` (.mpkg) · `install {path}` / `install_url {url}` · `uninstall {id}` ·
  `enable|disable|suspend {id}` · `permissions {id, perm, approve}` · `configure {id, key?, value?}` ·
  `versions {id}` · `rollback {id, versionCode?}` · `logs {id}` · `stats {id}` · `samples` · `bus_poll`
- Klasor duzeni (v2): `files/miniapps/web/<id>/` — `manifest.json`, `code/` (main.js, index.html, lib/*.js),
  `assets/`, `data/` (.minis-kv.json, .minis-state.json), `config/settings.json`, `versions/<n>/`, `logs/`.
  Eski kok yerlesim (main.js kokte) okuma tarafinda gecerli kalir; `MiniAppMigration` sema 3 `code/`e tasir.
- v2 sozlesmesi: 54 API metodu (`MiniAppApiCatalog`), 31 izin, manifest `settings` semasi, surum snapshot + `rollback`,
  `.mpkg` paketi (`PACKAGE.json` icinde icerik ozeti + cihaz HMAC imzasi), `miniapp_platform` denetimi.
- Guvenlik: imzasiz paket yalniz kullanici onayi (`approve`) ile kurulur; arac kapsami ekip `TeamPolicy` tavanina tabidir.
- Magaza (UI): `MiniAppStoreScreen` imza durumunu gercek HMAC dogrulamasiyla gosterir; `MiniAppDrawerScreen`
  v1 listesinin altinda v2 platform uygulamalarini da listeler.

## Notlar
- Durum dizini: `~/.minis/` (`MINIS_HOME` ile degistirilebilir).
- `minis <bilinmeyen>` düz komut olarak politika/denetim sarmaliyla calisir; `minis-<ad>` PATH'te varsa eklenti olarak cagirilir.
- Otomatik test: `bash scripts/minis_cli_selftest.sh` (77 kontrol) · `bash scripts/minis_tools_selftest.sh` (97 kontrol).
""".trimIndent()
