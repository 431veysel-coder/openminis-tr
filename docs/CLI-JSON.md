# CLI JSON sözleşmesi (v2)

`minis ... --json` her komutta **tek** zarf döner ([cli-01-sozlesme]).

```json
{
  "ok": true,
  "data": { },
  "error": null,
  "code": null,
  "meta": { "cmd": "policy check", "ms": 12, "version": "1.0.0", "lang": "tr", "schema": 2 }
}
```

Hata:

```json
{ "ok": false, "data": null, "error": "unknown command: yok", "code": "NOT_FOUND", "meta": {} }
```

## Geriye uyum

`--json-legacy` bayrağı ya da `MINIS_JSON_LEGACY=1` (veya `~/.minis/config.json` →
`"json_legacy": true`) eski **düz** JSON'u döndürür — bir sürüm boyunca korunur.

## Hata kodları → çıkış kodu

| Hata kodu | Çıkış |
|---|---:|
| `INVALID_ARGS` | 2 |
| `DENIED` | 3 |
| `APPROVAL_REQUIRED` / `NOT_TTY` | 4 |
| `NOT_FOUND` | 5 |
| `TIMEOUT` | 6 |
| `RBAC` | 7 |
| `ENV_MISSING` | 8 |
| `VAULT_LOCKED` / `AUDIT_BROKEN` / `INTERNAL` | 1 |

Çıkış kodu tablosu: 0 OK · 1 FAIL · 2 USAGE · 3 DENIED · 4 APPROVAL · 5 NOT_FOUND ·
6 TIMEOUT · 7 RBAC · 8 ENV. Komutlar `sys.exit(...)` yerine `envelope.fail(code, msg)` kullanır.

## `--json` komut özetleri

- `minis help <cmd> --json` → `{name, group, en, tr, examples, mistakes, flags, mutating, jsonSchema}`
- `minis help --json` → tüm SPEC (`commands`, `groups`, `count`)
- `minis capabilities --json` → `{commands, groups, version, features, exitCodes}`
- `minis status --json` → v2: `version, plugins, cron{active}, disk{free_mb}, policy{version, rules}, commands{total, groups}` + mevcut alanlar
- `minis doctor --json` → `{ok, checks[{name, ok, detail}], summary{ok, fail}}` (çıkış 1 = en az bir kontrol başarısız)
- `minis plugins --json` → `{plugins[{name, path, bytes, mtime}], count}`
- `minis bench --json` → `{runs, p50_ms, p95_ms, max_ms, count, filter}`
- `minis restore --json` → `{restored, from, target, dryRun}` / `{saved, name}` / `{snapshots}`

## `--cwd` izinli kök

`minis exec --cwd DIR`: `DIR` şu köklerden birinin altında olmalı — `/var/minis`, `/sdcard`,
`/storage/emulated/0`, `/tmp`, `~/.minis`, süreç başlangıç dizini. `MINIS_CWD_ROOTS`
(`os.pathsep` ayraçlı) listeyi değiştirir. Dışındaki dizin → `DENIED` (çıkış 3); dizin yoksa `NOT_FOUND` (5).

## RBAC kuralları

Roller (`admin`, `operator`, `viewer`) `minis_cli/rbac_rules.json` dosyasında yaşar; dosya
yoksa/bozuksa `policy.py` içindeki gömülü varsayılan kullanılır.
