#!/bin/sh
# aarch64 CMake installer — extracted from minis-android-sdk-setup
# Version: 3.22.1 (Android compatible) and 3.31.6 (latest)

set -eu

CMAKE_VER="3.22.1"
CMAKE_URL="https://github.com/lzhiyong/android-sdk-tools/releases/download/cmake-$CMAKE_VER/cmake-$CMAKE_VER-linux-aarch64.tar.gz"

CMAKE_VER_LATEST="3.31.6"
CMAKE_LATEST_URL="https://github.com/lzhiyong/android-sdk-tools/releases/download/cmake-$CMAKE_VER_LATEST/cmake-$CMAKE_VER_LATEST-linux-aarch64.tar.gz"

DEST_BASE="/usr/local/share/minis-android/cmake"
mkdir -p "$DEST_BASE"

log() { echo "[cmake] $*"; }

download() {
    local url=$1 out=$2
    log "Downloading from $url"
    if curl -fL --connect-timeout 30 --max-time 300 -o "$out" "$url"; then
        return 0
    fi
    return 1
}

verify() {
    local dir=$1 expected=$2
    [ -x "$dir/bin/cmake" ] && "$dir/bin/cmake" --version 2>/dev/null | head -1 | grep -q "$expected"
}

# Install 3.22.1 (required for AGP compatibility)
if download "$CMAKE_URL" "/tmp/cmake.tar.gz"; then
    log "Extracting CMake $CMAKE_VER"
    tar -xzf /tmp/cmake.tar.gz -C "$DEST_BASE" --strip-components=1
    if verify "$DEST_BASE/$CMAKE_VER" "$CMAKE_VER"; then
        log "CMake $CMAKE_VER installed"
        rm -f /tmp/cmake.tar.gz
    else
        log "CMake $CMAKE_VER verification failed"
        rm -rf "$DEST_BASE/$CMAKE_VER"
    fi
fi

# Install 3.31.6 (latest)
if download "$CMAKE_LATEST_URL" "/tmp/cmake-latest.tar.gz"; then
    log "Extracting CMake $CMAKE_VER_LATEST"
    tar -xzf /tmp/cmake-latest.tar.gz -C "$DEST_BASE" --strip-components=1 2>/dev/null || {
        mkdir -p "$DEST_BASE/$CMAKE_VER_LATEST"
        tar -xzf /tmp/cmake-latest.tar.gz -C "$DEST_BASE/$CMAKE_VER_LATEST" --strip-components=1
    }
    if verify "$DEST_BASE/$CMAKE_VER_LATEST" "$CMAKE_VER_LATEST"; then
        log "CMake $CMAKE_VER_LATEST installed"
        rm -f /tmp/cmake-latest.tar.gz
    else
        log "CMake $CMAKE_VER_LATEST verification failed"
        rm -rf "$DEST_BASE/$CMAKE_VER_LATEST"
    fi
fi

log "CMake installation complete"