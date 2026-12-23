#!/bin/sh
# aarch64 NDK r29 installer — extracted from minis-android-sdk-setup
# Pinned: NDK_REV=29.0.14206865

set -eu

NDK_REV="29.0.14206865"
NDK_DIR="/usr/local/share/minis-android/ndk/$NDK_REV"
NDK_URL="https://github.com/lzhiyong/android-sdk-tools/releases/download/ndk-$NDK_REV/ndk-$NDK_REV-linux-aarch64.tar.gz"

mkdir -p "$NDK_DIR"

log() { echo "[ndk] $*"; }

download() {
    local url=$1 out=$2
    log "Downloading from $url"
    if curl -fL --connect-timeout 30 --max-time 600 -o "$out" "$url"; then
        return 0
    fi
    return 1
}

verify() {
    local dir=$1
    # Check clang exists and is aarch64
    [ -x "$dir/toolchains/llvm/prebuilt/linux-aarch64/bin/clang" ] || return 1
    # Check version matches pinned
    local ver=$("$dir/toolchains/llvm/prebuilt/linux-aarch64/bin/clang" --version 2>/dev/null | head -1)
    echo "$ver" | grep -q "$NDK_REV"
}

if download "$NDK_URL" "/tmp/ndk.tar.gz"; then
    log "Extracting NDK $NDK_REV"
    tar -xzf /tmp/ndk.tar.gz -C "$NDK_DIR" --strip-components=1
    if verify "$NDK_DIR"; then
        log "NDK r29 ($NDK_REV) aarch64 installed"
        rm -f /tmp/ndk.tar.gz
        exit 0
    fi
    log "NDK verification failed"
    rm -rf "$NDK_DIR"
fi

log "ERROR: Failed to install NDK r29 aarch64"
exit 1