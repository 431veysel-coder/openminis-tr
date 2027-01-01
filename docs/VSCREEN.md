# Sanal Ekran (VScreen) — kademeler, araç, yaşam döngüsü

`vscreen/` paketi: uygulamanın kendi sanal ekranını açıp üçüncü taraf uygulamaları orada
yürütmesini sağlar. Ayrıntılı atölye: `çevrimdışı_Hafıza/canli-ekran-atolye/`.

## 1. Kademeler (VscreenTier)

| Kademe | Öncelik | Ne verir |
|---|---:|---|
| `ROOT` | 0 | ayrıcalıklı `app_process` host; PUBLIC display + TRUSTED/OWN_FOCUS bayrakları (odağı çalmaz) |
| `SHIZUKU` | 1 | Shizuku user service (shell uid) PUBLIC display; `am start --display` sahibi shell |
| `NATIVE` | 2 | uygulamanın kendi özel display'i (OWN_CONTENT_ONLY) — her zaman var |

- `TierSelector.planOrder(sheet, allowRoot)`: prob sonucu `Available` olan kademeler öncelik sırasına göre.
- **ROOT onayı**: `VscreenRootConsent` (`vscreen_root_prefs/root_optin`, varsayılan **kapalı**);
  onaysız orchestrator ROOT'u atlar.
- `VscreenCapability`: `LAUNCH_THIRD_PARTY`, `SCREENSHOT_READER`, `FOCUS_ISOLATION` — kademeye göre.

## 2. Araç: `virtual_screen`

| Eylem | Parametre | Not |
|---|---|---|
| `create` | `width`, `height`, `dpi` | kademe otomatik; **arka plan anahtarı + pil kapısı** |
| `launch` | `display_id`, `package`, `activity?` | uygulamayı sanal ekranda başlat |
| `screenshot` | `display_id` | `VirtualScreenCapture` (offloads/…) |
| `tap` / `swipe` | `display_id`, koordinatlar | `VscreenInputDriver` (Shizuku/su input) |
| `text` / `key` | `display_id`, `text` / `key` | tuş: `back`, `home`, `enter` |
| `hand_to_user` | `display_id`, `reason`, `kind` | kullanıcının ekranına devret |
| `list` / `destroy` | — / `display_id` | listele / kaldır |

## 3. Kullanıcıya devir (`hand_to_user`)

- `HandoffController.start(displayId, kind, reason)` → üst görevi ana ekrana taşır (`TaskMover`),
  sesi geri verir (`AudioMuter`), "sana ihtiyacım var" bildirimi koyar.
- `HandoffStateMachine`: `IDLE → WAITING → RETURNED | KEPT | ABORTED`;
  `kind`: `login`, `captcha`, `payment`, `secure_page`, `choose`, `other`.
- Canlı eklem yürütücüsü (`LiveActionExecutor.handToUser`) açık sanal ekranı bulup başlatır.

## 4. Arka plan yaşam döngüsü

`VscreenBackgroundPrefs` (varsayılan **açık**) + `VscreenBackgroundLifecycle`:

| Durum | Kural |
|---|---|
| anahtar kapalı | `create` reddedilir; `applyPref(false)` açık ekranları `destroy` eder |
| pil < %15 | `create` reddedilir ("pil %N…") |
| ekran kapalı | `framesAllowed(false)` — kare üretilmez |
| pil bilinmiyor | engel yok |

Ayarlar → Canlı ekran → "Sanal ekran (arka plan)" Switch'i `applyPref` çağırır.

## 5. Dosya haritası

| Dosya | Rol |
|---|---|
| `VirtualScreenManager.kt` | ekran kaydı, `create/list/destroy/launch/screenshot`, `create` kapısı |
| `VirtualDisplayRuntime.kt` | display yaşam döngüsü |
| `VscreenInputDriver.kt` | dokunma/kaydırma/metin/tuş enjeksiyonu |
| `VirtualScreenCapture.kt` / `VirtualScreenShots.kt` | kare yakalama |
| `HandoffController.kt` / `HandoffStateMachine.kt` / `HandoffStore.kt` | devir akışı + durum |
| `TaskMover.kt` / `SpillbackWatcher.kt` | görev taşıma / geri dönme |
| `tier/` | `VscreenTier`, `TierSelector`, `VscreenTierOrchestrator`, sağlayıcılar, `VscreenRootConsent` |
| `VscreenPrefs.kt` | kalıcı anahtar-değer (mute, handoff, spillback) |
| `VscreenBackgroundPrefs.kt` / `VscreenBackgroundLifecycle.kt` | arka plan anahtarı + kurallar |
| `VirtualScreenTool.kt` | ajan yüzeyi + gate sınıfları |

## 6. Testler

`vscreen/` altında 13 dosya (≈110 test): `VirtualScreenManagerTest`, `VirtualScreenManagerV2Test`,
`HandoffControllerTest`, `HandoffStateMachineTest`, `HandoffStoreTest`, `TaskMoverTest`,
`VirtualDisplayRuntimeTest`, `VirtualScreenToolHandoffTest`, `AudioMuterTest`, `tier/*`,
`VscreenBackgroundLifecycleTest`.
