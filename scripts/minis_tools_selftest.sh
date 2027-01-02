#!/bin/bash
# minis-tools self-test — exercises the Bölüm 3/5/7/8 tools in an isolated sandbox root.
set -u

ROOT="$(cd "$(dirname "$0")/../src/android/app/src/main/assets/default_mount/usr/local" && pwd)"
export PYTHONPATH="$ROOT/lib"
export MINIS_TOOLS_ROOT="$(mktemp -d /tmp/minis-tools-root.XXXXXX)"
export MINIS_HOME="$(mktemp -d /tmp/minis-tools-home.XXXXXX)"
export MINIS_LANG=en
mkdir -p "$MINIS_TOOLS_ROOT/workspace"
echo hello > "$MINIS_TOOLS_ROOT/workspace/a.txt"
PASS=0
FAIL=0
T="python3 -m minis_tools.cli"

t() { # t <name> <expected-regex> <args...>
  local name="$1"; local want="$2"; shift 2
  local out
  out="$($T "$@" 2>&1)"
  if grep -qE -- "$want" <<<"$out"; then
    PASS=$((PASS + 1)); printf 'ok   %s\n' "$name"
  else
    FAIL=$((FAIL + 1)); printf 'FAIL %s\n     want: %s\n     got : %s\n' "$name" "$want" "$(head -c 300 <<<"$out" | tr '\n' '|')"
  fi
}

# ── Bölüm 3 ──
t "tools overview"      "minis-snapshot"          --list
t "snapshot create"     "snapshot 's1' created"   snapshot create s1
t "snapshot list"       "s1"                      snapshot list
echo "more" >> "$MINIS_TOOLS_ROOT/workspace/a.txt"; echo b > "$MINIS_TOOLS_ROOT/workspace/b.txt"
$T snapshot create s2 >/dev/null 2>&1
t "snapshot diff"       "files: \+1 -0 ~1"        snapshot diff s1 s2
t "snapshot restore"    "restored 's1'"           snapshot restore s1
if [ -f "$MINIS_TOOLS_ROOT/workspace/b.txt" ]; then FAIL=$((FAIL+1)); echo "FAIL restore removed b.txt"; else PASS=$((PASS+1)); echo "ok   restore rolled back b.txt"; fi
t "snapshot fork"       "forked 's1'"             snapshot fork s1 fork1
t "lock hold"           "held: bash"              lock hold bash
t "lock list"           "bash"                    lock list
t "lock profile save"   "saved"                   lock profile save prof1
t "lock profile list"   "prof1"                   lock profile list
t "lock release"        "released: bash"          lock release bash
t "fs-policy allow"     "^ALLOW"                  fs-policy check "$MINIS_TOOLS_ROOT/workspace/a.txt"
t "fs-policy deny"      "^DENY"                   fs-policy check /etc/shadow
t "enclave create"      "created \(locked\)"      enclave create v1
printf 'secret-data' | $T enclave write v1 k.txt >/dev/null 2>&1
t "enclave read"        "secret-data"             enclave read v1 k.txt
t "enclave lock"        "locked \(data sealed\)"  enclave lock v1
t "enclave status"      "locked"                  enclave status v1
t "enclave list"        "v1"                      enclave list
t "apt-cache limit"     "^[0-9]+$"                apt-cache limit
t "apt-cache size"      "deb"                     apt-cache size
t "health quick"        "checks passed|dpkg-audit" health check --quick
t "ws export"           "exported"                ws export workspace --output "$MINIS_TOOLS_ROOT/w.minisws"
t "ws import"           "imported"                ws import "$MINIS_TOOLS_ROOT/w.minisws" --name wcopy
if [ -f "$MINIS_TOOLS_ROOT/workspaces/wcopy/a.txt" ]; then PASS=$((PASS+1)); echo "ok   ws import extracted a.txt"; else FAIL=$((FAIL+1)); echo "FAIL ws import missing a.txt"; fi
t "ws list"             "wcopy|fork1"             ws list

# ── Bölüm 7 ──
t "role-market list"    "Analist|role|Mühendis"   role-market search analist
cat > "$MINIS_TOOLS_ROOT/role-src.json" <<'JSON'
{"name":"Test Uzmani","description":"test","prompt":"Kisa cevap ver."}
JSON
t "role-market publish2" "published"              role-market publish "$MINIS_TOOLS_ROOT/role-src.json"
t "role-market install"  "installed role"         role-market install "$MINIS_TOOLS_ROOT/role-src.json"
t "role-market verify"   "ok|verified"            role-market verify "Test Uzmani"
t "role-market remove"   "removed role"           role-market remove "Test Uzmani"
t "team suggest"         "suggested team"         team suggest "kripto piyasa analizi"
t "team stats"           "suggestions|öneri"      team stats
t "role stats"           "collab|suggested|no role" role stats
t "role optimize"        "optimization|weak|no weak" role optimize
t "role report"          "report written"         role report --out "$MINIS_TOOLS_ROOT/report.md"
t "role version snap"    "snapshot"               role version snapshot --label v1
t "role version list"    "v1"                     role version list
t "role ab start"        "created"                role ab start t1 --a "A prompt" --b "B prompt" --tasks "g1"
t "role ab report"       "winner|A/B"             role ab report t1
t "collab run"           "model unavailable|synthesis|recorded|\[" collab run --roles "Ajan,Analist" --topic "deneme"
t "chain create"         "created"                chain create c1 --steps "Ajan:gorev1|Analist:gorev2" --fallback "Ajan:Analist"
t "chain show"           "fallback"               chain show c1

# ── Bölüm 8 ──
t "root status"          "no active root|ACTIVE"  root status
t "root grant"           "granted"                root grant --duration 60s --allow "pm,id"
t "root status active"   "ACTIVE"                 root status
t "root deny"            "not in the grant allow|denied" root exec -- rm -rf /tmp/x
t "root revoke"          "revoked"                root revoke
t "audit show"           "root|no matching"       audit show --kind root
t "audit export"         "exported"               audit export --out "$MINIS_TOOLS_ROOT/audit.csv"
t "permissions record"   ""                       permissions record shizuku minis-shizuku-cli exec
t "permissions timeline" "shizuku|izin|no permission" permissions timeline --layer shizuku
t "permissions anomalies" "anomal|no anomalies"   permissions anomalies
t "security score"       "score|security"         security score --json
t "cve report"           "no scan|findings"       cve report
t "privacy map"          "workspace"              privacy map
t "privacy score"        "privacy score"          privacy score
t "privacy policy add"   "added"                  privacy policy add --workspace workspace --after 30d --action delete
t "parental init"        "initialised"            parental init --pin 1234
t "parental lock"        "locked under profile"   parental lock --profile kids --layers root,shizuku
t "parental check"       "denied"                 parental check "android-su -c id"
t "parental unlock"      "unlocked"               parental unlock --pin 1234 --minutes 5
t "parental check open"  ""                       parental check "android-su -c id"
t "parental off"         "disabled"               parental off --pin 1234
t "org-policy define"    "defined"                org-policy define corp --deny "curl.*\|" --confirm "docker\s" --network allow
t "org-policy list"      "corp"                   org-policy list
t "org-policy apply"     "applied pack"           org-policy apply corp
t "org-policy report"    "report"                 org-policy report --out "$MINIS_TOOLS_ROOT/org.md"
t "skillify from-history" "name:|usage"           skillify create --from-history 5 --skill demo-skill
t "screen-rec list"      "no recordings|frames"   screen-rec list
t "screens list"         "INFINIX|device|display"  screens list
t "role-league"          "role league|no role"    role-league
t "vpn profile add"      "added"                  vpn profile add p1 --host 127.0.0.1 --port 8080
t "vpn profile list"     "p1"                     vpn profile list
t "vpn off"              "cleared"                vpn off
t "netmon status"        "interfaces|proxy|firewall" netmon status
t "profile-auto add"     "rule|kural"             profile-auto add pa1 --profile default --every 300
t "profile-auto list"    "pa1"                    profile-auto list
t "macro add"            "step added"             macro add m1 tap 10 20
t "macro show"           "tap 10 20"              macro show m1
t "macro list"           "m1"                     macro list
t "flow create"          "saved"                  flow create f1 --template cleanup
t "flow run dry"         "flow ok|dry"            flow run f1 --dry-run
t "template save"        "saved"                  template save t1 --body 'Merhaba {{name}}'
t "template render"      "Merhaba Dunya"          template render t1 --var name=Dunya
t "sensors read"         "battery="               sensors read
t "sensors alert add"    "alert added"            sensors alert add battery below 10
t "sensors alert list"   "battery below 10"       sensors alert list
t "browser-bridge status" "bridge|reachable|unavailable" browser-bridge status
t "backup create"        "created"                backup create --name b1
t "backup list"          "b1.minisbak"            backup list
t "backup verify"        "verified"               backup verify b1
t "backup restore dry"   "would restore"          backup restore b1 --dry-run
t "a11y-audit check"     "a11y|nodes|service"     a11y-audit check
t "live-screen status"   "live_screen|host status" live-screen status
t "live-screen set"      "queued"                 live-screen set --fps 30
t "live-screen check"    "thresholds|fps|battery" live-screen check

# ── Bölüm 10 — Termux köprüsü (ayrı uygulama/uid; sshd 8022) ──
t "termux help"            "durum|yol-haritasi"      termux --help
t "termux durum"           "sshd|DURUM|Termux"       termux durum
t "termux durum json"      '"sshd_port"'            termux durum --json
t "termux roadmap"         "ADIM 1|yol-haritasi|yol haritası" termux yol-haritasi
t "termux yetki"           "Termux:API|termux-api"   termux yetki
t "termux bagla"           "sshd|bagla|bağlan"       termux bagla
t "termux izin"            "pil_muafiyeti|izin"      termux izin
t "termux baglanti"        "port|ssh"                termux baglanti
t "termux otomatik kapali"  "sshd|kurulum"            termux otomatik

echo
echo "passed: $PASS  failed: $FAIL"
rm -rf "$MINIS_TOOLS_ROOT" "$MINIS_HOME"
[ "$FAIL" -eq 0 ]
