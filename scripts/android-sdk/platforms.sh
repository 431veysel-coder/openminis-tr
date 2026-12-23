#!/bin/sh
# Android platform installer (android-35, android-36) — uses sdkmanager
# Requires sdkmanager.sh to be run first

set -eu

SDKMANAGER="/usr/local/share/minis-android/cmdline-tools/latest/bin/sdkmanager"
PLATFORMS="android-35 android-36"

log() { echo "[platforms] $*"; }

if [ ! -x "$SDKMANAGER" ]; then
    log "ERROR: sdkmanager not found at $SDKMANAGER"
    log "Run sdkmanager.sh first"
    exit 1
fi

# Accept licenses
yes | "$SDKMANAGER" --licenses >/dev/null 2>&1 || true

for platform in $PLATFORMS; do
    log "Installing $platform"
    if "$SDKMANAGER" "$platform" >/dev/null 2>&1; then
        log "$platform installed"
    else
        log "WARNING: $platform install failed (may already exist)"
    fi
done

# Verify
for platform in $PLATFORMS; do
    if [ -f "/usr/local/share/minis-android/platforms/$platform/android.jar" ]; then
        log "Verified: $platform"
    else
        log "WARNING: $platform android.jar not found"
    fi
done