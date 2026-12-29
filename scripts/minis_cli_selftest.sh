#!/bin/bash
# minis CLI self-test — exercises the bundled CLI end-to-end in an isolated MINIS_HOME.
# Run in the sandbox (python3 present) or in CI on a Linux runner:
#   bash scripts/minis_cli_selftest.sh
set -u

ROOT="$(cd "$(dirname "$0")/../src/android/app/src/main/assets/default_mount/usr/local" && pwd)"
export PYTHONPATH="$ROOT/lib"
export MINIS_HOME="$(mktemp -d /tmp/minis-selftest.XXXXXX)"
export MINIS_NO_AUDIT=1
export MINIS_LANG=en
BIN="python3 -m minis_cli.main"
PASS=0
FAIL=0
rbaccheck() { $BIN user add v2 --role viewer >/dev/null 2>&1; MINIS_USER=v2 $BIN policy check "netstat -ant" 2>&1; }

t() { # t <name> <expected-substring> <args...>
  local name="$1"; local want="$2"; shift 2
  local out
  out="$($BIN "$@" 2>&1)"
  if grep -qE -- "$want" <<<"$out"; then
    PASS=$((PASS + 1)); printf 'ok   %s\n' "$name"
  else
    FAIL=$((FAIL + 1)); printf 'FAIL %s\n     want: %s\n     got : %s\n' "$name" "$want" "$(head -c 400 <<<"$out" | tr '\n' '|')"
  fi
}

# core
t "version"            "minis 1.0.0"          version
t "help overview"      "Security & audit"     help
t "help --examples"    "common mistakes"      help exec --examples
t "tr help"            "Çekirdek"             --lang tr help
t "policy deny"        "DENY"                 policy check "rm -rf /"
t "policy allow"       "ALLOW"                policy check "ls -la"
t "policy explain"     "matched rule"         policy explain "rm -rf /"
t "policy explain ok"  "no rule matched"      policy explain "ls -la"

# exec + audit + metrics
t "exec echo"          "merhaba"              exec -- echo merhaba
t "exec dry-run"       "dry-run"              exec --dry-run -- rm -rf /tmp/zzz
t "audit verify"       "OK"                   audit verify
t "audit list"         "echo merhaba"         audit list --limit 20
t "metrics"            "success rate"         metrics
t "metrics otel"       "resourceMetrics"      metrics export

# history / aliases / palette
t "history list"       "echo merhaba"         history list
t "history search"     "echo merhaba"         history search merhaba
t "alias add"          "alias @gs"            alias add gs "git status --short"
t "alias list"         "@gs"                  alias list
t "alias run"          "^ ?M |^\?\? |scripts/minis_cli_selftest|fatal: not a git" alias run gs
t "palette add"        "added"                palette add disk "df -h /"
t "palette list"       "disk"                 palette list

# vault
printf 'abc123secret' | $BIN secret set MYKEY >/dev/null 2>&1
t "secret get"         "abc123secret"         secret get MYKEY
t "secret list hides"  "MYKEY"                secret list
out=$($BIN secret list 2>&1); if grep -qF "abc123secret" <<<"$out"; then FAIL=$((FAIL+1)); echo "FAIL secret list leaks value"; else PASS=$((PASS+1)); echo "ok   secret list hides value"; fi
t "secret run inject"  "^12$"                 secret run --env MYK=MYKEY -- sh -c 'printf %s "${#MYK}"'

# simulate / explain / debug
t "simulate"           "apt install jq"       simulate "rm -rf /tmp/x && apt-get install -y jq"
t "explain"            "not on PATH|command" explain --exit 127 --stderr "command not found" --no-run
t "debug bridges"      "minis-ps"             debug --bridges

# script / recipe / record / replay
t "script new"         "created"              script new demo
t "script check"       "steps"                script check "$MINIS_HOME/scripts/demo.minis"
t "script run"         "\[1/2\]"               script run "$MINIS_HOME/scripts/demo.minis" --set TARGET=/tmp --dry-run
t "recipe save"        "saved recipe 't1'"    recipe save t1 --desc test -- echo one ";;" echo two
t "recipe list"        "t1"                   recipe list
t "recipe run"         "\[1/2\]"               recipe run t1 --dry-run
t "recipe import"      "installed built-in"   recipe import sandbox-health
t "record start"       "started"              record start demo
t "record add"         "one"                  record add demo echo one
t "record stop"        "stopped"              record stop demo
t "replay"             "\[1/1\]"               replay demo --dry-run

# cron / watch
t "cron add"           "added cron job"       cron add j1 --schedule "every:3600" -- echo tick
t "cron list"          "j1"                   cron list
t "cron run"           "tick"                 cron run --id j1
t "watch list"         "no event hooks|hooks"   watch list

# iac
t "init template"      "wrote"                init --template devstack --out "$MINIS_HOME/minis.yaml" --force
t "plan"               "plan"                 plan -f "$MINIS_HOME/minis.yaml"
t "drift json"         "in_sync"              drift -f "$MINIS_HOME/minis.yaml" --json
t "synthesize"         "version: 1"           synthesize --template python-node --print
t "synthesize goal"    "version: 1"           synthesize "python ve node hazır" --print

# ai offline
t "ask offline"        "minis logs"          ask --offline "logları göster"
t "do dry-run"         "plan"                 do "disk kullanımını göster" --dry-run --offline 2>/dev/null || true
t "learn"             "no repeated|proposals" learn
t "suggest"            "next step"           suggest

# logs / remote / ecosystem
t "logs add"           ""                     logs add info "selftest line"
t "logs read"          "selftest line"        logs -n 20 --source cli
t "mcp list"           "minis_websearch|count" mcp list
t "pkg install"        "installed minis-hello" pkg install minis-hello --yes
t "pkg list"           "minis-hello"          pkg list
t "pkg verify"         "minis-hello"          pkg verify minis-hello
t "pkg rm"             "removed"              pkg rm minis-hello
t "release show"       "channel"              release show
t "release channel"    "beta"                 release channel beta
t "raw status"         "token"                raw status
t "raw disable"        "disabled"            raw disable
t "raw enable"         "enabled"             raw enable
t "tunnel add"         "added"                tunnel add web 18080:127.0.0.1:18081
t "tunnel list"        "web"                  tunnel list
t "tunnel rm"          "removed"              tunnel rm web
t "fleet list"         "fleet"               fleet list
t "run-q local"        "on=local"            run-q --on local -- echo hi
t "sessions tabs"      "tabs"                sessions tabs
t "ssh config"         "Host minis-phone"     ssh config
t "user add"           "viewer"               user add guest --role viewer
t "user list"          "guest"                user list
rbac=$($BIN user add v2 --role viewer >/dev/null 2>&1; MINIS_USER=v2 $BIN policy check "netstat -ant" 2>&1)
if grep -qE "DENY" <<<"$rbac"; then PASS=$((PASS+1)); echo "ok   rbac viewer deny"; else FAIL=$((FAIL+1)); echo "FAIL rbac viewer deny: $rbac"; fi

# completion + voice status + status
t "completion bash"    "_minis_complete"      completion bash
t "completion cands"   "policy"               completion --candidates --prefix pol
t "voice status"       "TTS"                  voice status
t "status"             "audit"                status
t "json mode"          '"version": "1.0.0"'   --json version

echo
echo "passed: $PASS  failed: $FAIL"
rm -rf "$MINIS_HOME"
[ "$FAIL" -eq 0 ]
