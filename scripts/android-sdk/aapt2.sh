#!/bin/sh
# aarch64 aapt2 installer — extracted from minis-android-sdk-setup
# Mirrors: lzhiyong/android-sdk-tools (GitHub releases) → dl.google.com

set -eu

# Version pinning: must match minis-android-sdk-setup
BUILD_TOOLS_REV="35.0.0"
AAPT2_VERSION="8.3.0"

# Mirror ladder
GH_REPO="lzhiyong/android-sdk-tools"
AAPT2_URL_GH="https://github.com/$GH_REPO/releases/download/aapt2-$AAPT2_VERSION/aapt2-$AAPT2_VERSION-linux-aarch64.tar.gz"
AAPT2_URL_GOOGLE="https://dl.google.com/android/repository/build-tools_${BUILD_TOOLS_REV}-linux.tar.gz"

DEST_DIR="/usr/local/share/minis-android/aapt2"
mkdir -p "$DEST_DIR"

log() { echo "[aapt2] $*"; }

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
    [ -x "$path/aapt2" ] && "$path/aapt2" version 2>/dev/null | grep -q "$AAPT2_VERSION"
}

# Try GitHub mirror first
if download "$AAPT2_URL_GH" "/tmp/aapt2.tar.gz"; then
    log "Extracting from GitHub mirror"
    tar -xzf /tmp/aapt2.tar.gz -C "$DEST_DIR" --strip-components=1
    if verify "$DEST_DIR"; then
        log "aapt2 $AAPT2_VERSION installed from GitHub mirror"
        rm -f /tmp/aapt2.tar.gz
        exit 0
    fi
    log "GitHub mirror verification failed, trying Google"
    rm -rf "$DEST_DIR"/*
fi

# Fallback to Google (might be x86_64, will fail on aarch64)
if download "$AAPT2_URL_GOOGLE" "/tmp/build-tools.tar.gz"; then
    log "Extracting from Google"
    tar -xzf /tmp/build-tools.tar.gz -C "$DEST_DIR" --strip-components=2 android-$BUILD_TOOLS_REV/aapt2 2>/dev/null || true
    if verify "$DEST_DIR"; then
        log "aapt2 installed from Google"
        rm -f /tmp/build-tools.tar.gz
        exit 0
    fi
    log "Google aapt2 not aarch64 compatible"
    rm -rf "$DEST_DIR"/*
fi

log "ERROR: Failed to install aarch64 aapt2"
exit 1