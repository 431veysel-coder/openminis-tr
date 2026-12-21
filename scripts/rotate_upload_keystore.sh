#!/usr/bin/env bash
# [T-signing-key-out-of-repo] Upload keystore rotasyonu (imza anahtarı değiştirme).
#
# Üretir: yeni PKCS#12 keystore (openssl; JDK gerekmez), SHA-256 sertifika
# parmak izini src/android/signing-cert.sha256 dosyasına yazar ve GitHub Actions
# secret'larını günceller (MINIS_UPLOAD_KEYSTORE_BASE64 / KEY_ALIAS /
# STORE_PASSWORD / KEY_PASSWORD). GITHUB_TOKEN + pynacl (pip install pynacl) gerekir.
#
# Kullanım:
#   GITHUB_TOKEN=... GITHUB_REPOSITORY=owner/repo bash scripts/rotate_upload_keystore.sh
#   ... --dry-run       # sadece keystore üret + parmak izini yaz, secret'a dokunma
#
# UYARI: imza kimliği değişir → eski imzayla yüklü uygulamalar yeni APK'yı
# ÜZERİNE KURAMAZ (UpdateChecker kurulu sertifikayı sabitler). Kullanıcıların
# uygulamayı yeniden kurması gerekir. Ayrıntı: docs/KEYSTORE-ROTATION.md
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT_DIR="${OUT_DIR:-/var/minis/shared/config-backup/keystore-rotation-$(date +%Y%m%d-%H%M%S)}"
ALIAS="${ALIAS:-minis-upload}"
DRY=0
[ "${1:-}" = "--dry-run" ] && DRY=1

mkdir -p "$OUT_DIR" && chmod 700 "$OUT_DIR"
cd "$OUT_DIR"

PASS="$(python3 -c "import secrets,string; print(''.join(secrets.choice(string.ascii_letters+string.digits) for _ in range(32)))")"
umask 077
printf '%s' "$PASS" > .pass

openssl req -x509 -newkey rsa:2048 -nodes -keyout upload.key -out upload.crt -days 10000 \
  -subj "/CN=Minis X Ultra/OU=Android/O=Minis X Ultra/C=TR" \
  -addext "keyUsage=critical,digitalSignature" -addext "extendedKeyUsage=codeSigning" 2>/dev/null
openssl pkcs12 -export -out upload.p12 -inkey upload.key -in upload.crt -name "$ALIAS" -passout "pass:$PASS" 2>/dev/null

SHA="$(openssl x509 -in upload.crt -noout -fingerprint -sha256 | sed 's/.*=//' | tr -d ':' | tr 'A-F' 'a-f')"
PIN_FILE="$ROOT/src/android/signing-cert.sha256"
{ printf '# Pinned SHA-256 of the APK signing certificate (rotated %s)\n' "$(date -u +%Y-%m-%d)"; echo "$SHA"; } > "$PIN_FILE"
echo "new keystore : $OUT_DIR/upload.p12 (alias $ALIAS)"
echo "cert SHA-256 : $SHA"
echo "pinned in    : $PIN_FILE"

if [ "$DRY" = "1" ]; then
  echo "--dry-run: secrets NOT updated. Copy upload.p12 + .pass to a safe vault."
  exit 0
fi

: "${GITHUB_TOKEN:?GITHUB_TOKEN required}"
: "${GITHUB_REPOSITORY:?GITHUB_REPOSITORY required (owner/repo)}"
python3 - "$OUT_DIR" "$ALIAS" <<'PY'
import base64, json, os, subprocess, sys
from nacl import encoding, public

out_dir, alias = sys.argv[1], sys.argv[2]
repo = os.environ["GITHUB_REPOSITORY"]
token = os.environ["GITHUB_TOKEN"]

def api(method, path, data=None):
    cmd = ["curl", "-sS", "-m", "30", "-X", method,
           "-H", f"Authorization: Bearer {token}", "-H", "Accept: application/vnd.github+json",
           f"https://api.github.com{path}"]
    if data is not None:
        cmd += ["-d", json.dumps(data)]
    out = subprocess.run(cmd, capture_output=True, text=True).stdout
    return json.loads(out) if out.strip() else {}

pk = api("GET", f"/repos/{repo}/actions/secrets/public-key")
sealed = public.SealedBox(public.PublicKey(base64.b64decode(pk["key"]), encoding.RawEncoder))
pwd = open(os.path.join(out_dir, ".pass")).read().strip()
vals = {
    "MINIS_UPLOAD_KEYSTORE_BASE64": base64.b64encode(open(os.path.join(out_dir, "upload.p12"), "rb").read()).decode(),
    "MINIS_UPLOAD_STORE_PASSWORD": pwd,
    "MINIS_UPLOAD_KEY_ALIAS": alias,
    "MINIS_UPLOAD_KEY_PASSWORD": pwd,
}
for name, val in vals.items():
    enc = sealed.encrypt(val.encode())
    r = api("PUT", f"/repos/{repo}/actions/secrets/{name}",
            {"encrypted_value": base64.b64encode(enc).decode(), "key_id": pk["key_id"]})
    print(name, "updated" if not r.get("message") else r.get("message"))
PY
echo "secrets updated. Commit src/android/signing-cert.sha256 and re-run the Android APK workflow."
