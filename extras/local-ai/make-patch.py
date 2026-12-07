#!/usr/bin/env python3
"""Writes sse2.patch: SSE2-only fast paths for llama.cpp, for processors without SSE3 (the Pentium M).

Usage: make-patch.py <clean llama.cpp git checkout>. The checkout is copied, edited and diffed; it is not changed.
"""
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

HSUM = """
// Sum of the four lanes. SSE3 has hadd; plain SSE2 (Pentium M and the like) uses shuffles.
static inline float ggml_sse_hsum_ps(__m128 v) {
#if defined(__SSE3__)
    const __m128 t0 = _mm_hadd_ps(v, v);
    return _mm_cvtss_f32(_mm_hadd_ps(t0, t0));
#else
    const __m128 t0 = _mm_add_ps(v, _mm_movehl_ps(v, v));
    return _mm_cvtss_f32(_mm_add_ss(t0, _mm_shuffle_ps(t0, t0, 1)));
#endif
}
"""

DOT = """#elif defined(__SSE2__)
    // SSE2 only: widen the int8 values to int16 and use pmaddwd.
    __m128 acc = _mm_setzero_ps();
    const __m128i zero = _mm_setzero_si128();

    for (; ib < nb; ++ib) {
        __m128i sum = zero;
#if defined(GGML_SSE2_LOADL)
        // 8-byte loads: 34-byte blocks make 16-byte loads straddle cache lines, which is slow on the Pentium M.
        for (int h = 0; h < 32; h += 8) {
            __m128i a = _mm_loadl_epi64((const __m128i *)(x[ib].qs + h));
            __m128i b = _mm_loadl_epi64((const __m128i *)(y[ib].qs + h));
            a = _mm_srai_epi16(_mm_unpacklo_epi8(a, a), 8);
            b = _mm_srai_epi16(_mm_unpacklo_epi8(b, b), 8);
            sum = _mm_add_epi32(sum, _mm_madd_epi16(a, b));
        }
#else
        for (int h = 0; h < 2; ++h) {
            const __m128i a = _mm_loadu_si128((const __m128i *)x[ib].qs + h);
            const __m128i b = _mm_loadu_si128((const __m128i *)y[ib].qs + h);
            const __m128i sa = _mm_cmpgt_epi8(zero, a);
            const __m128i sb = _mm_cmpgt_epi8(zero, b);
            sum = _mm_add_epi32(sum, _mm_madd_epi16(_mm_unpacklo_epi8(a, sa), _mm_unpacklo_epi8(b, sb)));
            sum = _mm_add_epi32(sum, _mm_madd_epi16(_mm_unpackhi_epi8(a, sa), _mm_unpackhi_epi8(b, sb)));
        }
#endif
        const __m128 d = _mm_set1_ps(GGML_CPU_FP16_TO_FP32(x[ib].d) * GGML_CPU_FP16_TO_FP32(y[ib].d));
        acc = _mm_add_ps(acc, _mm_mul_ps(d, _mm_cvtepi32_ps(sum)));
    }

    sumf = ggml_sse2_hsum(acc);
"""

SSE2_HSUM_C = """
#if defined(__SSE2__) && !defined(__AVX__)
static inline float ggml_sse2_hsum(__m128 v) {
    const __m128 t0 = _mm_add_ps(v, _mm_movehl_ps(v, v));
    return _mm_cvtss_f32(_mm_add_ss(t0, _mm_shuffle_ps(t0, t0, 1)));
}
#endif
"""


def replace_once(text, old, new):
    assert text.count(old) == 1, old[:60]
    return text.replace(old, new)


def main():
    source = Path(sys.argv[1]).resolve()
    out = Path(__file__).resolve().parent / "sse2.patch"
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp) / "llama"
        shutil.copytree(source / "ggml" / "src" / "ggml-cpu", work / "ggml" / "src" / "ggml-cpu")
        subprocess.run(["git", "init", "-q"], cwd=work, check=True)
        subprocess.run(["git", "add", "-A"], cwd=work, check=True)

        simd = work / "ggml/src/ggml-cpu/simd-mappings.h"
        t = simd.read_text()
        t = replace_once(t, "#elif defined(__SSE3__)\n\n#define GGML_SIMD\n",
                         "#elif defined(__SSE3__) || defined(__SSE2__)\n\n#define GGML_SIMD\n" + HSUM)
        t = replace_once(t, "    const __m128 t0 = _mm_hadd_ps(x[0], x[0]);                    \\\n"
                            "    res = (ggml_float) _mm_cvtss_f32(_mm_hadd_ps(t0, t0));        \\\n",
                         "    res = (ggml_float) ggml_sse_hsum_ps(x[0]);                    \\\n")
        simd.write_text(t)

        quants = work / "ggml/src/ggml-cpu/arch/x86/quants.c"
        t = quants.read_text()
        start = t.index("void ggml_vec_dot_q8_0_q8_0(")
        t = t[:start] + SSE2_HSUM_C + "\n" + t[start:]
        start = t.index("void ggml_vec_dot_q8_0_q8_0(")
        end = t.index("    for (; ib < nb; ++ib) {\n        int sumi = 0;", start)
        block = t[start:end]
        cut = block.rstrip().rfind("#endif")
        t = t[:start] + block[:cut] + DOT + block[cut:] + t[end:]
        quants.write_text(t)

        diff = subprocess.run(["git", "diff"], cwd=work, check=True, capture_output=True, text=True).stdout
    out.write_text(diff)
    print(f"wrote {out}")


if __name__ == "__main__":
    main()
