#!/bin/sh
# aarch64 sdkmanager installer — extracted from minis-android-sdk-setup
# Uses lzhiyong/android-sdk-tools mirror for cmdline-tools

set -eu

CMDLINE_TOOLS_VERSION="11.0"
CMDLINE_TOOLS_URL="https://github.com/lzhiyong/android-sdk-tools/releases/download/cmdline-tools-$CMDLINE_TOOLS_VERSION/cmdline-tools-$CMDLINE_TOOLS_VERSION-linux-aarch64.tar.gz"

DEST_DIR="/usr/local/share/minis-android/cmdline-tools/latest"
mkdir -p "$DEST_DIR"

log() { echo "[sdkmanager] $*"; }

download() {
    local url=$1 out=$2
    log "Downloading from $url"
    if curl -fL --connect-timeout 30 --max-time 300 -o "$out" "$url"; then
        return 0
    fi
    return 1
}

verify() {
    local path=$1
    [ -x "$path/bin/sdkmanager" ] && "$path/bin/sdkmanager" --version 2>/dev/null | grep -q "11.0"
}

if download "$CMDLINE_TOOLS_URL" "/tmp/cmdline-tools.tar.gz"; then
    log "Extracting cmdline-tools"
    tar -xzf /tmp/cmdline-tools.tar.gz -C "$DEST_DIR" --strip-components=1
    if verify "$DEST_DIR"; then
        log "sdkmanager $CMDLINE_TOOLS_VERSION installed"
        rm -f /tmp/cmdline-tools.tar.gz
        exit 0
    fi
    log "Verification failed"
    rm -rf "$DEST_DIR"/*
fi

log "ERROR: Failed to install sdkmanager"
exit 1