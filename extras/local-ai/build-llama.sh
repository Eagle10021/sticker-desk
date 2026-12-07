#!/bin/bash
# Builds llama.cpp for the R51: 32-bit Debian 13, Pentium M (SSE2, no SSE3, no AVX), one static binary each.
# sse2.patch adds SSE2-only fast paths (llama.cpp's x86 code otherwise needs SSE3 or newer for them).
# Usage: build-llama.sh <llama.cpp source dir> [output dir]
set -euo pipefail
SRC=$(realpath "$1")
HERE=$(realpath "$(dirname "$0")")
OUT=$(realpath -m "${2:-$HERE/../../build/local-ai}")
mkdir -p "$OUT"
docker run --rm -v "$SRC":/src:ro -v "$HERE":/patches:ro -v "$OUT":/out i386/debian:trixie bash -euc '
  apt-get update -qq && apt-get install -y -qq --no-install-recommends cmake g++ make patch ca-certificates >/dev/null
  cp -a /src /tmp/llama && cd /tmp/llama && rm -rf build && patch -p1 < /patches/sse2.patch
  FLAGS="-march=pentium-m -mtune=pentium-m -mfpmath=sse -O2 '"${EXTRA_FLAGS:-}"'"
  cmake -S . -B build -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
    -DGGML_NATIVE=OFF -DGGML_CPU_ALL_VARIANTS=OFF -DGGML_BACKEND_DL=OFF \
    -DGGML_SSE42=OFF -DGGML_AVX=OFF -DGGML_AVX2=OFF -DGGML_AVX512=OFF -DGGML_FMA=OFF -DGGML_F16C=OFF \
    -DGGML_BMI2=OFF -DGGML_AVX_VNNI=OFF -DGGML_OPENMP=OFF -DLLAMA_CURL=OFF -DLLAMA_OPENSSL=OFF \
    -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF \
    -DCMAKE_C_FLAGS="$FLAGS" -DCMAKE_CXX_FLAGS="$FLAGS" >/out/cmake.log
  cmake --build build -j'"$(nproc)"' --target llama-server llama-cli llama-bench > /out/make.log 2>&1 || { tail -40 /out/make.log; exit 1; }
  for b in llama-server llama-cli llama-bench; do strip -o /out/$b build/bin/$b; done
  cp build/bin/llama-bench /out/llama-bench.debug  # with symbols, for perf
  chown -R '"$(id -u):$(id -g)"' /out
'
ls -la "$OUT"
