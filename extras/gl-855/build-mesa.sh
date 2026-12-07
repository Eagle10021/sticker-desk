#!/bin/bash
# Builds Mesa 21.3's classic i915 driver (its i830 part drives the 830/845/855/865 chips, dropped from
# Mesa in 22.0) for 32-bit Debian 13, as a separate GL vendor library under /usr/local/lib/sticker-gl,
# so Debian's own Mesa stays as it is. Softpipe is built as the fallback for anything else.
# Usage: build-mesa.sh <mesa-21.3.x source dir> [output dir]
set -euo pipefail
SRC=$(realpath "$1")
HERE=$(realpath "$(dirname "$0")")
OUT=$(realpath -m "${2:-$HERE/../../build/gl-855}")
mkdir -p "$OUT"
docker run --rm -v "$SRC":/src:ro -v "$OUT":/out i386/debian:trixie bash -euc '
  apt-get update -qq
  apt-get install -y -qq --no-install-recommends meson ninja-build pkg-config gcc g++ python3-mako bison flex \
    libdrm-dev libexpat1-dev zlib1g-dev libx11-dev libxext-dev libxfixes-dev libxdamage-dev libxshmfence-dev \
    libxxf86vm-dev libx11-xcb-dev libxcb1-dev libxcb-glx0-dev libxcb-dri2-0-dev libxcb-dri3-dev libxcb-present-dev \
    libxcb-sync-dev libxcb-shm0-dev libxcb-xfixes0-dev libxcb-randr0-dev libxrandr-dev libglvnd-dev patchelf >/dev/null 2>&1
  cp -a /src /tmp/mesa && cd /tmp/mesa
  # GCC 14 turned some old warnings into errors; this code is from 2022.
  FLAGS="-march=pentium-m -mtune=pentium-m -mfpmath=sse -O2 -Wno-error=incompatible-pointer-types -Wno-error=int-conversion -Wno-error=implicit-function-declaration"
  meson setup build --prefix=/usr/local/lib/sticker-gl --libdir=lib --buildtype=release \
    -Dc_args="$FLAGS" -Dcpp_args="-march=pentium-m -mtune=pentium-m -mfpmath=sse -O2" \
    -Ddri-drivers=i915 -Dgallium-drivers=swrast -Dvulkan-drivers= -Dllvm=disabled \
    -Dplatforms=x11 -Dglx=dri -Dglvnd=true -Degl=disabled -Dgbm=disabled -Dgles1=disabled -Dgles2=disabled \
    -Dshared-glapi=enabled -Dosmesa=false -Dvalgrind=disabled -Dlibunwind=disabled -Dzstd=disabled \
    -Dgallium-vdpau=disabled -Dgallium-va=disabled -Dgallium-xvmc=disabled -Dgallium-omx=disabled \
    -Dgallium-nine=false -Dgallium-opencl=disabled -Dxlib-lease=disabled -Dbuild-tests=false \
    -Ddri-drivers-path=/usr/local/lib/sticker-gl/dri > /out/meson.log 2>&1 || { tail -30 /out/meson.log; exit 1; }
  ninja -C build > /out/ninja.log 2>&1 || { grep -B2 -A8 "error" /out/ninja.log | head -60; exit 1; }
  rm -rf /out/root && DESTDIR=/out/root ninja -C build install > /out/install.log 2>&1
  cd /out/root/usr/local/lib/sticker-gl/lib
  # glvnd picks the vendor library by name: libGLX_amber.so.0, chosen with __GLX_VENDOR_LIBRARY_NAME=amber.
  # It finds its own libglapi here, not Debian'"'"'s newer one.
  # Its own name must change too, or ldconfig links Debian'"'"'s libGLX_mesa.so.0 name to it.
  cp -L libGLX_mesa.so.0 libGLX_amber.so.0
  patchelf --set-soname libGLX_amber.so.0 --set-rpath /usr/local/lib/sticker-gl/lib libGLX_amber.so.0
  for f in ../dri/*.so; do [ -L "$f" ] || patchelf --set-rpath /usr/local/lib/sticker-gl/lib "$f"; done
  strip --strip-unneeded libGLX_amber.so.0 libglapi.so.0* ../dri/*.so 2>/dev/null || true
  chown -R '"$(id -u):$(id -g)"' /out
'
find "$OUT/root" -type f -o -type l | sed "s|$OUT/root||" | sort
