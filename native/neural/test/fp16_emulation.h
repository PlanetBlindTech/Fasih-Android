// The 16-bit float product of the ARM kernels, imitated on a computer (each step rounded to 16 bits), to measure what it costs.
#pragma once
#include <cstdlib>
#include <immintrin.h>
#include "kernels.h"
namespace fneural {
static inline __m256 half8(__m256 x) { return _mm256_cvtph_ps(_mm256_cvtps_ph(x, 0)); }
static int emu_block = std::getenv("BLOCK") ? std::atoi(std::getenv("BLOCK")) : 32;
static void emu_pack(int m, int k, const float* a, ptrdiff_t lda, void* p) {
  float* q = static_cast<float*>(p);
  for (int i = 0; i < k; ++i) for (int r = 0; r < m; ++r) q[i * m + r] = _mm256_cvtss_f32(half8(_mm256_set1_ps(a[r * lda + i])));
}
static void emu_gemm(int m, int k, const void* p, const void* B, bool half, const float* bias, bool first, float* y, ptrdiff_t ldy) {
  const float* a = static_cast<const float*>(p);
  for (int r = 0; r < m; ++r) {
    __m256 s = _mm256_loadu_ps(first ? bias : y + r * ldy);
    for (int i = 0; i < k;) {
      const int e = i + emu_block < k ? i + emu_block : k;
      __m256 t = _mm256_setzero_ps();
      for (; i < e; ++i) {
        const __m256 b = half ? _mm256_cvtph_ps(_mm_loadu_si128((const __m128i*)((const uint16_t*)B + i * 8))) : half8(_mm256_loadu_ps((const float*)B + i * 8));
        t = half8(_mm256_fmadd_ps(b, _mm256_set1_ps(a[i * m + r]), t));
      }
      s = _mm256_add_ps(s, t);
    }
    _mm256_storeu_ps(y + r * ldy, s);
  }
}
static const Kernels* kernels_emulated() {
  static Kernels k = *kernels_avx2();
  k.name = "fp16 emulation"; k.hmr = 16; k.halves = false; k.hpack = emu_pack; k.hgemm = emu_gemm;
  return &k;
}
}  // namespace fneural
