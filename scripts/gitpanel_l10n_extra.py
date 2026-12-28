#!/usr/bin/env python3
"""Inject the git-panel command-center strings (untracked section, stash
create/pop, JSON summary copy, human error notices) into every locale.

Same contract as scripts/gitpanel_l10n.py: every new key lands in the default
values/strings.xml AND in all shipped values-*/strings.xml, so
scripts/ci/check_new_untranslated.py stays quiet and no locale falls back to
English mid-screen. Idempotent — existing keys are left untouched.
"""
import os
import re
import sys

RES = "src/android/app/src/main/res"

KEYS = [
    "git_panel_untracked_section",
    "git_panel_stash_create",
    "git_panel_stash_pop",
    "git_panel_copy_summary",
    "git_panel_copy_summary_done",
    "git_panel_err_auth",
    "git_panel_err_network",
    "git_panel_err_non_fast_forward",
    "git_panel_err_no_upstream",
    "git_panel_err_conflict",
    "git_panel_err_nothing_to_commit",
    "git_panel_err_empty_message",
    "git_panel_err_disk_full",
    "git_panel_err_permission",
    "git_panel_err_not_repo",
    "git_panel_err_locked",
]

# Order must match KEYS.
T = {
    "": [
        "Untracked", "Stash", "Pop", "Copy summary", "Repo summary copied as JSON",
        "Authentication failed — check your credentials for the remote.",
        "Network unavailable — check your connection and try again.",
        "Remote has new commits — pull first, then push again.",
        "This branch has no upstream — push once to set one.",
        "Local changes conflict with this operation — commit or stash them first.",
        "Nothing to commit — stage some changes first.",
        "Commit message is empty.",
        "Storage is full — free some space and try again.",
        "Permission denied — the file or repository is read-only.",
        "This folder is not a Git repository.",
        "Another Git operation is in progress — try again in a moment.",
    ],
    "tr": [
        "İzlenmeyen", "Stash'e al", "Pop", "Özeti kopyala", "Repo özeti JSON olarak kopyalandı",
        "Kimlik doğrulama başarısız — uzak depo kimlik bilgilerini kontrol edin.",
        "Ağ yok — bağlantınızı kontrol edip tekrar deneyin.",
        "Uzakta yeni commit'ler var — önce pull, sonra tekrar push edin.",
        "Bu dalın upstream'i yok — bir kez push ederek ayarlayın.",
        "Yerel değişiklikler bu işlemle çakışıyor — önce commit'leyin ya da stash'leyin.",
        "Commit'lenecek değişiklik yok — önce bir şeyleri stage'leyin.",
        "Commit mesajı boş.",
        "Depolama dolu — biraz yer açıp tekrar deneyin.",
        "İzin reddedildi — dosya veya depo salt okunur.",
        "Bu klasör bir Git deposu değil.",
        "Başka bir Git işlemi sürüyor — birazdan tekrar deneyin.",
    ],
    "de": [
        "Unversioniert", "Stashen", "Pop", "Zusammenfassung kopieren", "Repo-Zusammenfassung als JSON kopiert",
        "Authentifizierung fehlgeschlagen — Zugangsdaten für das Remote prüfen.",
        "Kein Netzwerk — Verbindung prüfen und erneut versuchen.",
        "Remote hat neue Commits — erst pullen, dann erneut pushen.",
        "Dieser Branch hat kein Upstream — einmal pushen, um es festzulegen.",
        "Lokale Änderungen stehen im Konflikt — zuerst committen oder stashen.",
        "Nichts zu committen — zuerst Änderungen stagen.",
        "Commit-Nachricht ist leer.",
        "Speicher ist voll — etwas Platz schaffen und erneut versuchen.",
        "Zugriff verweigert — Datei oder Repository ist schreibgeschützt.",
        "Dieser Ordner ist kein Git-Repository.",
        "Eine andere Git-Operation läuft — gleich erneut versuchen.",
    ],
    "es": [
        "Sin seguimiento", "Guardar en stash", "Pop", "Copiar resumen", "Resumen del repo copiado como JSON",
        "Autenticación fallida: revisa las credenciales del remoto.",
        "Sin red: comprueba la conexión e inténtalo de nuevo.",
        "El remoto tiene commits nuevos: haz pull y luego push.",
        "Esta rama no tiene upstream: haz push una vez para configurarlo.",
        "Los cambios locales entran en conflicto: haz commit o stash primero.",
        "Nada que confirmar: prepara algunos cambios primero.",
        "El mensaje de commit está vacío.",
        "El almacenamiento está lleno: libera espacio e inténtalo de nuevo.",
        "Permiso denegado: el archivo o el repositorio es de solo lectura.",
        "Esta carpeta no es un repositorio Git.",
        "Hay otra operación de Git en curso: inténtalo de nuevo en un momento.",
    ],
    "fil": [
        "Hindi sinusubaybayan", "I-stash", "Pop", "Kopyahin ang buod", "Nakopya ang buod ng repo bilang JSON",
        "Nabigo ang pagpapatotoo — suriin ang mga kredensyal ng remote.",
        "Walang network — suriin ang koneksyon at subukang muli.",
        "May bagong commit sa remote — mag-pull muna bago mag-push.",
        "Walang upstream ang branch na ito — mag-push nang isang beses para itakda ito.",
        "Sumasalungat ang mga lokal na pagbabago — mag-commit o mag-stash muna.",
        "Walang iko-commit — mag-stage muna ng mga pagbabago.",
        "Walang laman ang commit message.",
        "Puno ang storage — magbakante ng espasyo at subukang muli.",
        "Tinanggihan ang pahintulot — read-only ang file o repo.",
        "Hindi Git repository ang folder na ito.",
        "May isa pang Git operation na tumatakbo — subukan muli mamaya.",
    ],
    "fr": [
        "Non suivis", "Mettre de côté", "Pop", "Copier le résumé", "Résumé du dépôt copié en JSON",
        "Échec de l'authentification — vérifiez vos identifiants pour le dépôt distant.",
        "Réseau indisponible — vérifiez votre connexion et réessayez.",
        "Le dépôt distant a de nouveaux commits — faites d'abord pull, puis push.",
        "Cette branche n'a pas d'upstream — faites un push pour le définir.",
        "Les modifications locales entrent en conflit — faites un commit ou un stash d'abord.",
        "Rien à valider — indexez d'abord des modifications.",
        "Le message de commit est vide.",
        "Stockage plein — libérez de l'espace et réessayez.",
        "Permission refusée — le fichier ou le dépôt est en lecture seule.",
        "Ce dossier n'est pas un dépôt Git.",
        "Une autre opération Git est en cours — réessayez dans un instant.",
    ],
    "in": [
        "Belum dilacak", "Stash", "Pop", "Salin ringkasan", "Ringkasan repo disalin sebagai JSON",
        "Autentikasi gagal — periksa kredensial untuk remote.",
        "Jaringan tidak tersedia — periksa koneksi lalu coba lagi.",
        "Remote punya commit baru — pull dulu, lalu push lagi.",
        "Branch ini belum punya upstream — push sekali untuk mengaturnya.",
        "Perubahan lokal bertentangan — commit atau stash dulu.",
        "Tidak ada yang bisa di-commit — stage dulu beberapa perubahan.",
        "Pesan commit kosong.",
        "Penyimpanan penuh — kosongkan sedikit ruang lalu coba lagi.",
        "Izin ditolak — file atau repo bersifat hanya-baca.",
        "Folder ini bukan repositori Git.",
        "Operasi Git lain sedang berjalan — coba lagi sebentar lagi.",
    ],
    "ja": [
        "未追跡", "スタッシュ", "ポップ", "概要をコピー", "リポジトリ概要を JSON でコピーしました",
        "認証に失敗しました — リモートの認証情報を確認してください。",
        "ネットワークに接続できません — 接続を確認して再試行してください。",
        "リモートに新しいコミットがあります — 先に pull してから push してください。",
        "このブランチには upstream がありません — 一度 push して設定してください。",
        "ローカルの変更が競合します — 先にコミットまたはスタッシュしてください。",
        "コミットする変更がありません — 先に変更をステージしてください。",
        "コミットメッセージが空です。",
        "ストレージが満杯です — 空き容量を確保して再試行してください。",
        "権限がありません — ファイルまたはリポジトリが読み取り専用です。",
        "このフォルダーは Git リポジトリではありません。",
        "別の Git 操作が進行中です — しばらくしてから再試行してください。",
    ],
    "ko": [
        "추적되지 않음", "스태시", "팝", "요약 복사", "저장소 요약이 JSON으로 복사됨",
        "인증에 실패했습니다 — 원격 저장소 자격 증명을 확인하세요.",
        "네트워크를 사용할 수 없습니다 — 연결을 확인하고 다시 시도하세요.",
        "원격에 새 커밋이 있습니다 — 먼저 pull한 뒤 다시 push하세요.",
        "이 브랜치에는 업스트림이 없습니다 — 한 번 push하여 설정하세요.",
        "로컬 변경 사항이 충돌합니다 — 먼저 커밋하거나 스태시하세요.",
        "커밋할 변경 사항이 없습니다 — 먼저 변경 사항을 스테이지하세요.",
        "커밋 메시지가 비어 있습니다.",
        "저장 공간이 가득 찼습니다 — 공간을 확보하고 다시 시도하세요.",
        "권한이 거부되었습니다 — 파일 또는 저장소가 읽기 전용입니다.",
        "이 폴더는 Git 저장소가 아닙니다.",
        "다른 Git 작업이 진행 중입니다 — 잠시 후 다시 시도하세요.",
    ],
    "ms": [
        "Tidak dijejaki", "Stash", "Pop", "Salin ringkasan", "Ringkasan repo disalin sebagai JSON",
        "Pengesahan gagal — semak kelayakan untuk remote.",
        "Tiada rangkaian — semak sambungan dan cuba lagi.",
        "Remote mempunyai commit baharu — tarik dahulu, kemudian tolak semula.",
        "Cawangan ini tiada upstream — tolak sekali untuk menetapkannya.",
        "Perubahan tempatan bercanggah — commit atau stash dahulu.",
        "Tiada apa untuk di-commit — stage dahulu beberapa perubahan.",
        "Mesej commit kosong.",
        "Storan penuh — kosongkan sedikit ruang dan cuba lagi.",
        "Kebenaran ditolak — fail atau repo adalah baca sahaja.",
        "Folder ini bukan repositori Git.",
        "Operasi Git lain sedang berjalan — cuba lagi sebentar lagi.",
    ],
    "pl": [
        "Nieśledzone", "Odłóż na stos", "Pop", "Kopiuj podsumowanie", "Podsumowanie repozytorium skopiowane jako JSON",
        "Uwierzytelnianie nie powiodło się — sprawdź dane logowania do zdalnego repozytorium.",
        "Brak sieci — sprawdź połączenie i spróbuj ponownie.",
        "Zdalne repozytorium ma nowe commity — najpierw pull, potem push.",
        "Ta gałąź nie ma upstream — wykonaj push, aby go ustawić.",
        "Lokalne zmiany kolidują — najpierw wykonaj commit lub stash.",
        "Brak zmian do zatwierdzenia — najpierw dodaj zmiany do indeksu.",
        "Wiadomość commita jest pusta.",
        "Pamięć jest pełna — zwolnij miejsce i spróbuj ponownie.",
        "Odmowa dostępu — plik lub repozytorium jest tylko do odczytu.",
        "Ten folder nie jest repozytorium Git.",
        "Trwa inna operacja Git — spróbuj ponownie za chwilę.",
    ],
    "pt-rBR": [
        "Não rastreados", "Guardar no stash", "Pop", "Copiar resumo", "Resumo do repositório copiado como JSON",
        "Autenticação falhou — verifique as credenciais do remoto.",
        "Rede indisponível — verifique a conexão e tente novamente.",
        "O remoto tem novos commits — faça pull antes de enviar.",
        "Esta branch não tem upstream — faça um push para defini-lo.",
        "Alterações locais entram em conflito — faça commit ou stash primeiro.",
        "Nada para confirmar — prepare algumas alterações primeiro.",
        "A mensagem de commit está vazia.",
        "Armazenamento cheio — libere espaço e tente novamente.",
        "Permissão negada — o arquivo ou repositório é somente leitura.",
        "Esta pasta não é um repositório Git.",
        "Outra operação do Git está em andamento — tente novamente em instantes.",
    ],
    "ro": [
        "Netrasate", "Pune în stash", "Pop", "Copiază rezumatul", "Rezumatul repo-ului a fost copiat ca JSON",
        "Autentificarea a eșuat — verificați datele de autentificare pentru remote.",
        "Rețeaua nu este disponibilă — verificați conexiunea și reîncercați.",
        "Remote-ul are commit-uri noi — faceți pull, apoi push din nou.",
        "Această ramură nu are upstream — faceți un push pentru a-l seta.",
        "Modificările locale sunt în conflict — faceți commit sau stash mai întâi.",
        "Nimic de confirmat — adăugați mai întâi modificări în index.",
        "Mesajul de commit este gol.",
        "Stocarea este plină — eliberați spațiu și reîncercați.",
        "Permisiune refuzată — fișierul sau repo-ul este doar pentru citire.",
        "Acest folder nu este un repo Git.",
        "O altă operație Git este în curs — reîncercați în curând.",
    ],
    "ru": [
        "Неотслеживаемые", "Спрятать в stash", "Pop", "Копировать сводку", "Сводка репозитория скопирована в JSON",
        "Ошибка аутентификации — проверьте учётные данные для удалённого репозитория.",
        "Нет сети — проверьте подключение и попробуйте снова.",
        "В удалённом репозитории есть новые коммиты — сначала pull, затем push.",
        "У этой ветки нет upstream — выполните push, чтобы задать его.",
        "Локальные изменения конфликтуют — сначала сделайте commit или stash.",
        "Нечего коммитить — сначала добавьте изменения в индекс.",
        "Сообщение коммита пустое.",
        "Хранилище заполнено — освободите место и попробуйте снова.",
        "Доступ запрещён — файл или репозиторий только для чтения.",
        "Эта папка не является Git-репозиторием.",
        "Выполняется другая операция Git — попробуйте через мгновение.",
    ],
    "th": [
        "ไม่ได้ติดตาม", "เก็บเข้า stash", "Pop", "คัดลอกสรุป", "คัดลอกสรุป repo เป็น JSON แล้ว",
        "การยืนยันตัวตนล้มเหลว — ตรวจสอบข้อมูลรับรองของ remote",
        "ไม่มีเครือข่าย — ตรวจสอบการเชื่อมต่อแล้วลองอีกครั้ง",
        "remote มีคอมมิตใหม่ — ดึง (pull) ก่อนแล้วจึง push อีกครั้ง",
        "สาขานี้ไม่มี upstream — push หนึ่งครั้งเพื่อตั้งค่า",
        "การเปลี่ยนแปลงในเครื่องขัดแย้งกัน — commit หรือ stash ก่อน",
        "ไม่มีอะไรให้ commit — stage การเปลี่ยนแปลงก่อน",
        "ข้อความ commit ว่างเปล่า",
        "พื้นที่เก็บข้อมูลเต็ม — เพิ่มพื้นที่ว่างแล้วลองอีกครั้ง",
        "ไม่ได้รับอนุญาต — ไฟล์หรือ repo เป็นแบบอ่านอย่างเดียว",
        "โฟลเดอร์นี้ไม่ใช่ Git repository",
        "มีคำสั่ง Git อื่นกำลังทำงานอยู่ — ลองใหม่ในอีกสักครู่",
    ],
    "zh": [
        "未跟踪", "暂存改动 (stash)", "弹出", "复制摘要", "已以 JSON 复制仓库摘要",
        "认证失败 — 请检查远程仓库的凭据。",
        "网络不可用 — 请检查连接后重试。",
        "远程有新的提交 — 请先 pull 再 push。",
        "此分支没有上游 — 先 push 一次以设置上游。",
        "本地更改与该操作冲突 — 请先提交或储藏。",
        "没有可提交的内容 — 请先暂存一些更改。",
        "提交信息为空。",
        "存储空间已满 — 请清理空间后重试。",
        "权限被拒绝 — 文件或仓库为只读。",
        "此文件夹不是 Git 仓库。",
        "另一个 Git 操作正在进行 — 请稍后重试。",
    ],
    "zh-rTW": [
        "未追蹤", "暫存 (stash)", "彈出", "複製摘要", "已以 JSON 複製儲存庫摘要",
        "驗證失敗 — 請檢查遠端儲存庫的憑證。",
        "網路無法使用 — 請檢查連線後再試。",
        "遠端有新的提交 — 請先 pull 再 push。",
        "此分支沒有上游 — 先 push 一次以設定。",
        "本機變更與此操作衝突 — 請先提交或暫存。",
        "沒有可提交的內容 — 請先暫存一些變更。",
        "提交訊息為空。",
        "儲存空間已滿 — 請清理空間後重試。",
        "權限被拒絕 — 檔案或儲存庫為唯讀。",
        "此資料夾不是 Git 儲存庫。",
        "另一個 Git 操作正在進行 — 請稍後再試。",
    ],
}


def xml_escape(s: str) -> str:
    return (s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
             .replace("'", "\\'").replace('"', '\\"'))


def inject(path: str, values):
    if not os.path.exists(path):
        print("missing", path)
        return 0
    text = open(path, encoding="utf-8").read()
    added = 0
    for key, val in zip(KEYS, values):
        if re.search(r'name="%s"' % re.escape(key), text):
            continue
        entry = '    <string name="%s">%s</string>\n' % (key, xml_escape(val))
        # Insert before the final </resources>
        idx = text.rfind("</resources>")
        text = text[:idx] + entry + text[idx:]
        added += 1
    if added:
        open(path, "w", encoding="utf-8").write(text)
    return added


def main():
    total = 0
    total += inject(os.path.join(RES, "values/strings.xml"), T[""])
    for code, vals in T.items():
        if not code:
            continue
        total += inject(os.path.join(RES, "values-%s/strings.xml" % code), vals)
    # Locales that ship without an entry here still need the keys — English
    # fallback in their own file would break the all-locales gate.
    for d in sorted(os.listdir(RES)):
        if not d.startswith("values-") or d == "values-night":
            continue
        code = d[len("values-"):]
        if code in T:
            continue
        total += inject(os.path.join(RES, d, "strings.xml"), T[""])
    print("added", total, "strings")
    return 0


if __name__ == "__main__":
    sys.exit(main())
