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
internal const val MINIS_CLI_SKILL_VERSION = "1.0.0"

internal val MINIS_CLI_SKILL_CONTENT = """
---
name: minis-cli
version: 1.0.0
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

## Notlar
- Durum dizini: `~/.minis/` (`MINIS_HOME` ile degistirilebilir).
- `minis <bilinmeyen>` düz komut olarak politika/denetim sarmaliyla calisir; `minis-<ad>` PATH'te varsa eklenti olarak cagirilir.
- Otomatik test: `bash scripts/minis_cli_selftest.sh` (76+ kontrol).
""".trimIndent()
