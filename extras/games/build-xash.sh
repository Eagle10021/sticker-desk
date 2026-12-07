#!/bin/bash
# Builds Xash3D FWGS (an open-source Half-Life engine) and hlsdk-portable (the Half-Life game code) for
# the R51: 32-bit Debian 13, Pentium M. The game data comes from an owned copy of Half-Life (Steam).
# Usage: build-xash.sh <xash3d-fwgs checkout> <hlsdk-portable checkout> [output dir]
set -euo pipefail
XASH=$(realpath "$1")
HLSDK=$(realpath "$2")
HERE=$(realpath "$(dirname "$0")")
OUT=$(realpath -m "${3:-$HERE/../../build/xash-out}")
mkdir -p "$OUT"
docker run --rm -v "$XASH":/xash:ro -v "$HLSDK":/hlsdk:ro -v "$OUT":/out i386/debian:trixie bash -euc '
  apt-get update -qq
  apt-get install -y -qq --no-install-recommends gcc g++ make cmake python3 pkg-config libsdl2-dev libfreetype-dev \
    libopus-dev libbz2-dev libvorbis-dev libopusfile-dev libogg-dev libfontconfig-dev
  export CFLAGS="-march=pentium-m -mtune=pentium-m -mfpmath=sse -O2" CXXFLAGS="-march=pentium-m -mtune=pentium-m -mfpmath=sse -O2"
  cp -a /xash /tmp/xash && cd /tmp/xash
  python3 waf configure -T release
  python3 waf build
  rm -rf /out/xash && python3 waf install --destdir=/out/xash
  cp -a /hlsdk /tmp/hlsdk && cd /tmp/hlsdk
  cmake -B build -DCMAKE_BUILD_TYPE=Release -DGAMEDIR=valve -DCMAKE_INSTALL_PREFIX=/out/xash
  cmake --build build -j'"$(nproc)"'
  cmake --install build
  chown -R '"$(id -u):$(id -g)"' /out
'
find "$OUT/xash" -maxdepth 3 | sed "s|$OUT/xash||" | sort | head -60
