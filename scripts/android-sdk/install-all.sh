#!/bin/sh
# Main orchestrator for minis-android-sdk-setup
# Runs all modules in dependency order

set -eu

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"

log() { echo "[android-sdk-setup] $*"; }

run_module() {
    local name=$1 script=$2
    log "=== $name ==="
    if "$SCRIPT_DIR/$script"; then
        log "$name: OK"
    else
        log "$name: FAILED"
        return 1
    fi
}

# Order matters: sdkmanager -> aapt2 -> platforms -> ndk -> cmake
run_module "sdkmanager" "sdkmanager.sh" || exit 1
run_module "aapt2" "aapt2.sh" || exit 1
run_module "platforms" "platforms.sh" || exit 1
run_module "ndk" "ndk.sh" || exit 1
run_module "cmake" "cmake.sh" || exit 1

# Setup profile.d
SDK_ROOT="/usr/local/share/minis-android"
cat > /etc/profile.d/minis-android-sdk.sh <<EOF
export TMPDIR=/tmp
export TMP=/tmp
export TEMP=/tmp
export ANDROID_HOME=$SDK_ROOT
export ANDROID_SDK_ROOT=$SDK_ROOT
export ANDROID_NDK_HOME=$SDK_ROOT/ndk/29.0.14206865
export ANDROID_NDK_ROOT=$SDK_ROOT/ndk/29.0.14206865
export PATH="\$PATH:\$ANDROID_HOME/cmdline-tools/latest/bin:\$ANDROID_HOME/platform-tools:\$ANDROID_HOME/build-tools/35.0.0:\$ANDROID_HOME/cmake/3.31.6/bin:\$ANDROID_HOME/cmake/3.22.1/bin"
EOF

log "Android SDK setup complete"
log "Re-open shell or: . /etc/profile.d/minis-android-sdk.sh"