# Git Paneli — v2 (ajan aracı + sertleştirme)

Bu belge `git_panel` ajan aracını, remote maskeleme yardımcısını ve gate
sınıflandırmasını anlatır. Tasarım kaynağı: `çevrimdışı_Hafıza/git-paneli-atolye`
(ml. `02-sozlesme/01-arac-v2.md`, `02-sozlesme/02-komut-katalogu.md`).

## 1. Katmanlar (mevcut, korunur)

- **UI:** `ui/git/GitPanelScreen` — sekme: Changes · History · Build (plan: + Refs).
- **VM:** `GitPanelViewModel` (tek uçuş `mutate{}`), `…Ext` dosyaları.
- **Motor:** `git/GitHostRepo*` (JGit, host-first) + `git/GitCli` / `GitCliCmd`
  (sandbox `git`, fallback).
- **Ajan:** `tools/GitTaskTool` (CI görev kuyruğu), `tools/GitPrepTool` (hazırlık kapısı),
  **yeni** `tools/GitPanelTool` (depo okuma + onaylı yazma).

## 2. `git_panel` aracı (yeni)

Oturum kapsamlıdır: repo yalnız `sessionId` çalışma alanından bulunur
(`GitHostRepo.workspaceDir` + `GitHostRepo.locate`); serbest yol parametresi yok.

### Okuma (gate: otomatik)

| Eylem | Döndürür |
|---|---|
| `status` | `{ ahead, behind, upstream, clean, files[] }` — dosya: `path, code, staged, untracked, origPath?` |
| `log` | commit listesi (`limit` 1–50, `offset`) |
| `show` | commit detayı + dosya numstat (`hash` zorunlu) |
| `diff` | `path?`, `staged?`, `hash?`; 64 KB'da kısaltılır |
| `branches` | ad, current, remote, upstream |
| `stashes` | index + subject |
| `remote` | **maskeli** URL + `hasCredentials` |
| `conflicts` | çakışan dosyalar (`code == 'U'`) |

### Yazma (gate: ASK — kullanıcı onayı)

| Eylem | Kural |
|---|---|
| `stage` | `path` ya da `all=true` |
| `unstage` | `path` |
| `commit` | `message` zorunlu; stage boşsa / çakışma varsa reddedilir; `GitHostRepo.commitIdentity` kullanılır |
| `switch_branch` | `name` doğrulanır → `GitHostRepoGraph.checkout(create=false)` |
| `create_branch` | `name` doğrulanır → `checkout(create=true)` |

### Yıkıcı işlemler (gate: ASK + undo kaydı)

| Eylem | Davranış | Undo |
|---|---|---|
| `discard {path}` | izlenen dosya → `HEAD`'den geri yüklenir; untracked/stage'lenmiş yeni dosya → index'ten çıkar + silinir | dosya `.git/minis-undo/files/<id>/` yedeğinden geri kopyalanır |
| `reset {mode: soft|mixed, to}` | `reset --soft|mixed <to>` (varsayılan `HEAD~1`); `hard` reddedilir | `oldHead`'e aynı modla dönülür |
| `revert {hash}` | JGit revert commit'i üretir (`setOurCommitName`) | `reset --soft oldHead` (revert commit'i geri çekilir, değişiklikler index'te kalır) |
| `amend {message}` | `commit --amend` — mesaj değişir, ağaç aynı | `reset --soft oldHead` |
| `undo {}` | son kaydı uygular, kaydı siler | — |

Kayıt yeri: `.git/minis-undo/` (`meta.json` + yedek dosyalar) — depo ile taşınır.
Tek slot: her yeni yıkıcı işlem öncekinin kaydını ezer. Kod: `git/GitUndo.kt`,
`git/GitHostRepoMutate.kt`.

### Çakışma çözümü (gate: `conflict_show` okuma, `conflict_resolve` ASK)

| Eylem | Davranış |
|---|---|
| `conflicts` | çakışan dosyalar + her birindeki blok sayısı (`blocks`) |
| `conflict_show {path}` | dosyadaki bloklar: `line`, `ours` (≤2000 kr), `theirs` (≤2000 kr) |
| `conflict_resolve {path, choice}` | `ours` / `theirs` / `both` — dosya yeniden yazılır, işaretler kaldırılır, `stage`'lenir |

Saf mantık: `git/GitConflicts.kt` (`parse`, `resolve`, `hasConflict`,
`conflictingPaths`; diff3 `|||||||` taban bloğu atlanır). JGit tarafı:
`GitHostRepoMutate.resolveConflict` (çakışma işareti yoksa / ikili dosyaysa anlamlı hata).
UI: `GitPanelScreen` içinde Changes üstünde **kırmızı şerit** ("⚠ N çakışma — çöz") →
`GitPanelConflictsDialog` (dosya başına Bizimki / Onlarınki / İkisi + "Hepsini …").
VM: `GitPanelConflictExt` (`resolveConflict`, `resolveAllConflicts`).

### Bilinçli olarak yok

`push`, `push --force`, `reset --hard`, `clean`, `rebase` — araç yüzeyinde
bulunmaz (test ile sabitlenir: `GitPanelToolTest`). Terminal kullanıcıya açıktır.

### Doğrulama yardımcıları (saf, testli)

- `validateBranchName`: boş / `-` ile başlayan / `..` / `//` / `.lock` / boşluk /
  kabuk karakteri reddedilir; `^[A-Za-z0-9._/-]+$`.
- `validateRepoPath`: mutlak yol, ters bölü ve `..` segmenti reddedilir.

## 3. Remote maskeleme (`git/GitMask.kt`)

- `displayRemote(url)`: `github.com/o/r` görüntü biçimi (kimlik bilgisi atılır).
  `ui/git/GitPanelState.displayRemote` artık buna delege eder.
- `maskRemoteUrl(url)`: `https://user:token@host/x` → `https://***@host/x`
  (ajan aracı ve denetim kaydı için).
- `hasCredentials(url)`: URL'de `userinfo` var mı.

## 4. Gate sınıflandırması (`WorkToolGatePolicy`)

```kotlin
"git_panel" to setOf("status","log","show","diff","branches","stashes","remote","conflicts")
DEFAULT_ACTION["git_panel"] = "status"
```
- Okuma eylemleri `Decision.Allow` (ASK modunda onaysız).
- `stage`, `unstage`, `commit`, `switch_branch`, `create_branch` → `NeedConfirm`.
- `git_task` / `git_prep` sınıflandırması değişmedi (yazma eylemleri zaten onay ister;
  `WorkToolGatePolicyTest` bunu doğrular).

## 5. Testler

| Dosya | Kapsam |
|---|---|
| `test/.../git/GitMaskTest.kt` | görüntü biçimi, kimlik bilgisi sızmaması, maske, yol/sorgu korunması |
| `test/.../tools/GitPanelToolTest.kt` | okuma otomatik / yazma ASK, varsayılan `status`, yasak eylemlerin yüzeyde olmaması, dal adı ve repo yolu doğrulaması |

## 6. Sonraki adımlar (atölye planına göre)

1. Undo token (stash snapshot) + `discard` / `reset --soft|mixed` / `revert` / `amend`.
2. Çakışma paneli (`GitPanelConflicts`, 3 yönlü görünüm).
3. `Refs` sekmesi (dal / etiket / uzak / stash) + `tag` / `remote.set` / `fetch`.
4. `GitAudit` (JSONL, 7 gün) + `GitPanelViewModel` bölme.
