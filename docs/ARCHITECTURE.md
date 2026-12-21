# Minis X Ultra — Mimari Özeti

Bu belge uygulamanın katmanlarını, veri akışını ve katman sınırlarını özetler.
Ayrıntılı geçmiş incelemeler `docs/review/` altındadır; güvenlik sınırı için
`docs/SECURITY-BOUNDARY.md`, sandbox/araç zinciri ayrıntıları için `LINUX.md` ve `BUILDING.md`.

## 1. Büyük resim

```
┌──────────────────────────────────────────────────────────────────────┐
│ Android (Kotlin / Jetpack Compose)   app/src/main/java/com/openminis/app
│  ui/            Compose ekranları (chat, settings, sessions, sandbox) │
│  ui/canvas/     Canlı Tuval: WebView önizleme + çizim + sesli komut     │
│  agent/         model-turu orkestrasyonu, araç çağrı döngüsü          │
│  provider/      OpenAI · Anthropic · Gemini · OpenRouter adaptörleri │
│  tools/         AgentTools + ToolSpec tablosu (şema/risk/onay)        │
│  security/      SecurityGate · PermissionMode · Capability · RBAC     │
│  config/        ConfigRegistry (minis-config), alan kayıtları, audit  │
│  data/          Room DB · repository'ler · bellek/oturum depoları     │
│  sandbox/       RootfsManager · PRootKernel · offload IPC köprüleri   │
│  mcp/           MCP istemci/ sunucu, OAuth, araç köprüsü              │
│  automation/    kural motoru, arka plan tetikleyicileri               │
│  backup/        yerel + rclone (uzak) yedekleme                       │
└──────────────────────────────────────────────────────────────────────┘
                 │  soyut soket (native-offload-…) / binder
┌──────────────────────────────────────────────────────────────────────┐
│ Guest — Ubuntu 24.04 arm64 (PRoot, glibc)                            │
│  /usr/local/bin/minis-*   → /usr/local/lib/minis_tools (python3)      │
│  /usr/local/bin/minis     → /usr/local/lib/minis_cli  (politika+audit)│
│  /var/minis/workspace · attachments · offloads · skills · shared      │
└──────────────────────────────────────────────────────────────────────┘
```

Host (`android-*`, `minis-*`) komutları: `app/src/main/assets/default_mount/usr/local/bin`
altındaki ince sarmalayıcılar → uygulamadaki `offload/` handler'ları (JSON çıktı).

## 2. Katman sınırları (CI'da zorunlu)

`scripts/ci/architecture-policy.json` + `check_architecture_policy.py` şunları denetler:

- `newFileMaxLines`: yeni `*.kt` dosyası 800 satırı geçemez; mevcut büyük dosyalar
  baseline'da tavanla kayıtlıdır ve **yalnızca küçülebilir** (`ConfigBuiltins.kt` 1218,
  `ChatViewModel.kt` 4257, `ChatScreen.kt` 5586 …).
- `forbiddenImports`: `ui/` → `data.db` doğrudan erişimi yasak; katman sınırları
  (ui → data/security/config) tek yönlüdür. Yeni ihlal eklenemez; baseline yalnızca düşer.
- `forbiddenPatterns`: gömülü sır/anahtar benzeri sabitler yasak.

Bu yüzden yeni yetenekler kendi dosyasında yaşar (ör. `ClaudeCliMimicryConfig.kt`,
`auth/ClaudeCliMimicryGate.kt`) ve `ConfigBuiltins` gibi tavanlı dosyalara yalnızca
tek satırlık kayıt eklenir.

## 3. Ajan döngüsü ve araçlar

- `ui/chat/ChatViewModel*.kt` yüzeyi model turunu başlatır; `agent/` orkestrasyonu
  sağlar; `tools/AgentTools.kt` araç şemalarını tanımlar.
- Her araç çağrısı `security/SecurityGate` üzerinden sınıflandırılır:
  `PermissionMode` (OFF / ASK / SAFE_AUTO / YOLO), `Capability`, risk düzeyi ve
  gerekiyorsa kullanıcı onayı. Karar ve gerekçe `audit/` kaydına geçer.
- Araç sonuçları tek bir sözleşmeye göre (tek çalıştırma garantisi, `tool_title` +
  bütçe) döner; CI'da `check_tool_execution_contract.py`,
  `check_tool_title_and_budget_contract.py`, `check_tool_execution_contract.py`,
  `check_announced_tools.py` denetler.

### Bilinen mimari borç (açık)

- `ChatViewModel.kt` (4 257 satır) ve `ChatScreen.kt` (5 586 satır) hâlâ ajan döngüsü ve
  UI'yı birlikte taşır; hedef `agent/runner/AgentSessionController` altına çıkarmak.
- Risk/komut kuralları **tek veri kaynağı**: `assets/default_mount/usr/local/lib/minis_cli/risk_rules.json`.
  `minis_cli/policy.py` bu dosyayı okur; CLI ↔ Kotlin uyumu
  `scripts/ci/check_risk_policy_parity.py` (korpus + Kotlin ayrışma noktaları) ve
  `RiskRulesParityTest` ile CI'da denetlenir.
- `scripts/*_verify.py` betiklerinin bir kısmı davranış testi değil metin taramasıdır.

## 3.1 Canlı Tuval (`ui/canvas/`)

- `CanvasController` — UI'dan bağımsız durum: mod (DESIGN/WEB), anotasyonlar,
  30 adımlı undo/redo, yerel ses komutları (`CanvasLocalCommands`), `CanvasRefreshGate`
  debounce (350 ms pencere / 1.5 s üst sınır).
- `CanvasPathGuard` — yalnız `/var/minis/workspace` altına yazar/okur; `..`, mutlak yol,
  symlink kaçışı reddedilir (JVM testli).
- `CanvasPromptBuilder` — sesli komut + işaretler → sohbetin normal kullanıcı mesajı
  (`ChatViewModel.sendMessage`); yeni LLM yolu yok.
- `CanvasScreen` — tam ekran `Dialog`: WebView (`file://`) + çizim katmanı, sesli komut
  (`SpeechRecognitionManager`), `FileChangeHub` ile dosya değişince otomatik yenileme,
  responsive ön ayar, dosya ağacı çekmecesi, şablonlar, dış ağ politikası (varsayılan blok),
  konsol hatası sayacı, WebView anlık görüntüsü ve `.canvas/checkpoint` geri dönüş noktası.
- Giriş: compose başlığındaki **Tuval** düğmesi (`ChatComposerHeader` → `CanvasLaunchBus`)
  ve `minis://canvas[?session=<id>]` derin bağlantısı (`DeepLinkHandler.parseCanvasLink`).
- `CanvasHost` `ChatSheetsHost` içinde render edilir; `ChatScreen`/`ChatViewModel` değişmez.

## 4. Yapılandırma ve denetim

- `config/ConfigRegistry` tüm ayarları tek kayıttan sunar; `minis-config` CLI bunun üzerinden
  okur/yazar. Her yazma in-app onay ister ve `config/audit/ConfigAuditLog`'a
  (geri alınabilir audit) düşer.
- Hassas alanlar `ConfigRisk.SENSITIVE` / `DESTRUCTIVE` ile işaretlidir;
  kullanıcı rızası gerektiren özellikler (ör. `security.claudeCliMimicry`) varsayılan
  kapalıdır.

## 5. Güvenlik sınırları

- Dosya sistemi: `minis-fs-policy` yalnız `/var/minis` altına yazmaya izin verir;
  `fs-policy check /etc/shadow` → DENY.
- Sandbox ağı: `minis-firewall` (http_proxy + allow/deny/cut) — VpnService yok.
- Host yetkisi: `su`/`android-su` ya da Shizuku (uid 2000 shell). Köprüler
  `security/ShellArgv.kt`, `SuPathPolicy.kt`, `ToolApprovalKey.kt` ile sınırlanır.
- Device Owner: yalnız kullanıcı onaylı `minis-privilege owner --confirm` ile atanır;
  `res/xml/device_admin.xml` politikası yalnız `watch-login` + `force-lock` içerir,
  `wipeData()` çağrılmaz.
- Sırlar: `minis secret` (şifreli kasa), `Android Keystore`, imzalama anahtarı depoda
  tutulmaz (CI secret `MINIS_UPLOAD_KEYSTORE_BASE64`; sertifika parmak izi
  `src/android/signing-cert.sha256` dosyasında sabitlenir ve CI doğrular —
  rotasyon: `docs/KEYSTORE-ROTATION.md`).

## 6. Veri ve senkron

- Oturum/ mesajlar Room DB (`data/db`), bellek `data/memory` + `/var/minis/memory`.
- Yedekleme: `backup/` yerel paket + `backup/remote` rclone köprüsü. `rclone.aar`
  yoksa Gradle stub derler; uzak yedeğin **çalışmadığını** RPC 501 ile bildirir
  (bkz. LINUX.md → "İlk derlemede Go / rclone.aar").
- MCP: `mcp/` istemci + `minis-mcp-cli`; `agentdatahub`, `prompts.chat` gibi HTTP
  sunucuları ve npx/uvx tabanlı stdio sunucuları desteklenir.

## 7. Test kapsamı ve CI kapıları

| Konu | Komut / workflow |
|---|---|
| Birim testleri (JVM) | `./gradlew :app:testReleaseUnitTest` — `pr-check.yml` |
| Mimari politika | `python3 scripts/ci/check_architecture_policy.py` |
| L10n / çeviri | `check_new_untranslated.py`, `check_string_refs.py`, `check_cjk_literals.py` |
| Araç sözleşmeleri | `check_tool_execution_contract.py`, `check_tool_title_and_budget_contract.py`, `check_announced_tools.py` |
| MCP stdio | `scripts/mcp/test_minis_mcp_stdio.py` |
| APK boyutu | `python3 scripts/ci/check_apk_budget.py` (android-apk.yml) |
| Shell CLI selftest | `scripts/minis_cli_selftest.sh`, `scripts/minis_tools_selftest.sh` |
