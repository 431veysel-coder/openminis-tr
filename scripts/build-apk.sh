#!/usr/bin/env bash
# [T-apk-oneclick] Tek komutla release APK üret:
#   ./scripts/build-apk.sh            # ön kontrol + preflight + assembleRelease + dist/
#   ./scripts/build-apk.sh --no-preflight   # preflight atla (acele modu)
#   ./scripts/build-apk.sh --check     # yalnız ön koşulları denetle, derleme yok
#
# Ön koşullar: ANDROID_HOME/ANDROID_SDK_ROOT (platform + build-tools), JDK 17+, gradlew.
# İmza: MINIS_UPLOAD_* env ya da src/android/signing.properties; yoksa debug anahtarı
# (yalnız yerel kurulum için — UpdateChecker farklı imzayı yerinde güncelleyemez).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
NO_PREFLIGHT=0
CHECK_ONLY=0
for a in "$@"; do
  case "$a" in
    --no-preflight) NO_PREFLIGHT=1 ;;
    --check) CHECK_ONLY=1 ;;
    -h|--help)
      sed -n '1,12p' "$0" | sed 's/^# \{0,1\}//'
      exit 0 ;;
  esac
done

err() { echo "HATA: $*" >&2; exit 1; }
ok()  { echo "  ✓ $*"; }
warn(){ echo "  ! $*" >&2; }

echo "== 1) JDK"
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
command -v "$JAVA_BIN" >/dev/null 2>&1 || command -v java >/dev/null 2>&1 || err "java bulunamadı — JDK 17 gerekli"
JVER="$(java -version 2>&1 | grep -v '^Picked up' | head -1)"
echo "  $JVER"
case "$JVER" in
  *"17."*|*"21."*) ok "JDK 17+ uygun" ;;
  *) warn "JDK 17 önerilir (bulunan: $JVER)" ;;
esac

echo "== 2) Android SDK"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -n "$SDK" ] || err "ANDROID_HOME / ANDROID_SDK_ROOT tanımlı değil"
[ -d "$SDK" ] || err "SDK dizini yok: $SDK"
ls "$SDK/platforms" >/dev/null 2>&1 || warn "platforms/ altında android-* platformu yok"
ls "$SDK/build-tools" >/dev/null 2>&1 || warn "build-tools/ altında sürüm yok (aapt2 gerekir)"
ok "SDK: $SDK"
[ -f "$ROOT/src/android/local.properties" ] && ok "local.properties mevcut" || warn "src/android/local.properties yok (gradle SDK'yı env'den okur)"

echo "== 3) İmza"
if [ -n "${MINIS_UPLOAD_KEYSTORE_BASE64:-}" ] && [ -n "${MINIS_UPLOAD_STORE_PASSWORD:-}" ]; then
  ok "CI tarzı MINIS_UPLOAD_* secrets tanımlı"
elif [ -f "$ROOT/src/android/signing.properties" ]; then
  ok "src/android/signing.properties mevcut"
else
  warn "imza tanımı yok — debug anahtarıyla imzalanır (yalnız yerel kurulum; güncelleme yolu yok)"
fi

echo "== 4) Gradle"
[ -x "$ROOT/src/android/gradlew" ] || err "src/android/gradlew yok/çalıştırılabilir değil"
ok "gradlew hazır"

if [ "$CHECK_ONLY" = "1" ]; then
  echo "== --check: tüm ön koşullar OK (derleme yapılmadı)"
  exit 0
fi

if [ "$NO_PREFLIGHT" != "1" ]; then
  echo "== 5) preflight (L0: sözdizimi/paket/simge)"
  python3 scripts/preflight.py --quiet || err "preflight başarısız — önce düzeltin"
  ok "preflight temiz"
fi

echo "== 6) assembleRelease"
( cd src/android && ./gradlew :app:assembleRelease --parallel --stacktrace )

APK="src/android/app/build/outputs/apk/release/app-release.apk"
[ -f "$APK" ] || err "APK üretilmedi: $APK"
mkdir -p dist
NAME="${MINIS_APK_NAME:-minis-x-ultra-release.apk}"
cp -f "$APK" "dist/$NAME"
SIZE="$(du -h "dist/$NAME" | cut -f1)"
echo
echo "== 7) Bitti"
ok "APK: dist/$NAME  ($SIZE)"
echo "  Kurulum:  adb install -r dist/$NAME"
echo "  CI üretimi: Actions → 'Build Minis X Ultra APK' → artık 'minis-ultra-apk'"
