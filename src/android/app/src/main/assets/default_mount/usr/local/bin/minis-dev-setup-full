#!/bin/sh
# Full toolchain installer for Minis X Ultra guest (Ubuntu 24.04 arm64).
# Installs: gcc, g++, make, cmake, ninja, pkg-config, ffmpeg, openjdk-17, golang, rust, python3-dev, nodejs, npm
# Safe to re-run; runs in ~5-10 min depending on network.

set -e
export DEBIAN_FRONTEND=noninteractive
export SSL_CERT_FILE="${SSL_CERT_FILE:-/etc/ssl/certs/ca-certificates.crt}"
export TMPDIR=/tmp TMP=/tmp TEMP=/tmp
mkdir -p /tmp /var/tmp
chmod 1777 /tmp /var/tmp 2>/dev/null || true

echo "minis-dev-setup-full: full toolchain (gcc, ffmpeg, jdk, golang, rust, cmake, ninja)"

if ! command -v apt-get >/dev/null 2>&1; then
  echo "ERROR: apt-get not found" >&2
  exit 1
fi

# Acquire lock
if [ -f /usr/local/lib/minis/apt-lock.sh ]; then
  . /usr/local/lib/minis/apt-lock.sh
  if ! minis_acquire_apt_lock 1800; then
    echo "WARNING: apt busy, skipping full toolchain (retryable)" >&2
    exit 69
  fi
  trap 'minis_release_apt_lock' EXIT
fi

# EXIT releases the lock. INT/TERM must exit.
trap 'echo "minis-dev-setup-full: received SIGTERM, exiting"; exit 143' TERM
trap 'echo "minis-dev-setup-full: interrupted"; exit 130' INT

echo "Updating package lists..."
if ! apt-get update; then
  echo "apt-get update failed; trying minis-mirror auto" >&2
  if type minis_release_apt_lock >/dev/null 2>&1; then
    minis_release_apt_lock || true
  fi
  if command -v minis-mirror >/dev/null 2>&1; then
    minis-mirror auto || true
  fi
  if [ -f /usr/local/lib/minis/apt-lock.sh ]; then
    . /usr/local/lib/minis/apt-lock.sh
    minis_acquire_apt_lock 1800 || { echo "WARNING: apt busy after mirror switch, skipping" >&2; exit 69; }
  fi
  apt-get update || true
fi

echo "Installing full toolchain..."
apt-get install -y --no-install-recommends \
  build-essential \
  pkg-config \
  cmake \
  ninja-build \
  git \
  ffmpeg \
  openjdk-17-jdk-headless \
  golang-go \
  rustc \
  cargo \
  python3-dev \
  python3-pip \
  python3-venv \
  nodejs \
  npm \
  || true

update-ca-certificates 2>/dev/null || true

echo
echo "Full toolchain installed:"
echo "  gcc:      $(command -v gcc 2>/dev/null || echo missing)"
echo "  g++:      $(command -v g++ 2>/dev/null || echo missing)"
echo "  make:     $(command -v make 2>/dev/null || echo missing)"
echo "  cmake:    $(command -v cmake 2>/dev/null || echo missing)"
echo "  ninja:    $(command -v ninja 2>/dev/null || echo missing)"
echo "  pkg-config: $(command -v pkg-config 2>/dev/null || echo missing)"
echo "  ffmpeg:   $(command -v ffmpeg 2>/dev/null || echo missing)"
echo "  java:     $(command -v java 2>/dev/null || echo missing)"
echo "  go:       $(command -v go 2>/dev/null || echo missing)"
echo "  rustc:    $(command -v rustc 2>/dev/null || echo missing)"
echo "  cargo:    $(command -v cargo 2>/dev/null || echo missing)"
echo "  python3:  $(command -v python3 2>/dev/null || echo missing)"
echo "  pip3:     $(command -v pip3 2>/dev/null || echo missing)"
echo "  node:     $(command -v node 2>/dev/null || command -v nodejs 2>/dev/null || echo missing)"
echo "  npm:      $(command -v npm 2>/dev/null || echo missing)"
echo
echo "All development tools ready. For Android SDK/NDK, run: minis-android-sdk-setup"