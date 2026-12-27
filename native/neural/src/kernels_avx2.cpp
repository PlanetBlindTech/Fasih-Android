// x86-64 with AVX2 and FMA: only for tests and tools on a computer; phones get the ARM kernels.
#include "kernels.h"
#if defined(__AVX2__) && defined(__FMA__)
#include <immintrin.h>
#define FN_ISA avx2
#define FN_PMR 8
namespace fneural { namespace avx2 {
struct V {
  __m256 v;
  static const int N = 8;
  static V load(const float* p) { return {_mm256_loadu_ps(p)}; }
  static void store(float* p, V a) { _mm256_storeu_ps(p, a.v); }
  static V load_half(const uint16_t* p) { return {_mm256_cvtph_ps(_mm_loadu_si128((const __m128i*)p))}; }
  static V set(float x) { return {_mm256_set1_ps(x)}; }
  static V zero() { return {_mm256_setzero_ps()}; }
  static V fma(V a, V b, V c) { return {_mm256_fmadd_ps(a.v, b.v, c.v)}; }
  static V max(V a, V b) { return {_mm256_max_ps(a.v, b.v)}; }
  static V min(V a, V b) { return {_mm256_min_ps(a.v, b.v)}; }
  static V round_int(V a) { return {_mm256_round_ps(a.v, _MM_FROUND_TO_NEAREST_INT | _MM_FROUND_NO_EXC)}; }
  static V pow2(V n) { return {_mm256_castsi256_ps(_mm256_slli_epi32(_mm256_add_epi32(_mm256_cvtps_epi32(n.v), _mm256_set1_epi32(127)), 23))}; }
  static float sum(V a) {
    __m128 s = _mm_add_ps(_mm256_castps256_ps128(a.v), _mm256_extractf128_ps(a.v, 1));
    s = _mm_add_ps(s, _mm_movehl_ps(s, s));
    return _mm_cvtss_f32(_mm_add_ss(s, _mm_shuffle_ps(s, s, 1)));
  }
  static void quantize(const float* x, int k, float r, int32_t z, int8_t* q) {
    const __m256 vr = _mm256_set1_ps(r);
    const __m256i vz = _mm256_set1_epi32(z);
    int i = 0;
    for (; i + 8 <= k; i += 8) {
      const __m256i a = _mm256_add_epi32(_mm256_cvtps_epi32(_mm256_mul_ps(_mm256_loadu_ps(x + i), vr)), vz);
      const __m128i b = _mm_packs_epi32(_mm256_castsi256_si128(a), _mm256_extracti128_si256(a, 1));
      _mm_storel_epi64((__m128i*)(q + i), _mm_packs_epi16(b, b));
    }
    for (; i < k; ++i) { const int32_t a = _mm_cvtss_si32(_mm_set_ss(x[i] * r)) + z; q[i] = int8_t(a < -128 ? -128 : a > 127 ? 127 : a); }
  }
};
static inline V operator+(V a, V b) { return {_mm256_add_ps(a.v, b.v)}; }
static inline V operator-(V a, V b) { return {_mm256_sub_ps(a.v, b.v)}; }
static inline V operator*(V a, V b) { return {_mm256_mul_ps(a.v, b.v)}; }
}}  // namespace
#include "kernels_impl.h"
namespace fneural { namespace avx2 {
static void gemm(int m, int k, const float* a, ptrdiff_t lda, const float* B, const float* bias, bool first, float* y, ptrdiff_t ldy) {
  switch (m) {
    case 6: return gemm_mp<6, 2>(k, a, lda, B, bias, first, y, ldy);
    case 5: return gemm_mp<5, 2>(k, a, lda, B, bias, first, y, ldy);
    case 4: return gemm_mp<4, 2>(k, a, lda, B, bias, first, y, ldy);
    case 3: return gemm_mp<3, 2>(k, a, lda, B, bias, first, y, ldy);
    case 2: return gemm_mp<2, 2>(k, a, lda, B, bias, first, y, ldy);
    case 1: return gemm_mp<1, 2>(k, a, lda, B, bias, first, y, ldy);
  }
}
template <int M>
static void q_m(int k4, const int8_t* a, ptrdiff_t lda, const int8_t* B, const int32_t* sum, const float* sw, const float* bias,
                const float* sa, const int32_t* zp, float* y, ptrdiff_t ldy) {
  __m256i r[M][2];
  for (int m = 0; m < M; ++m) r[m][0] = r[m][1] = _mm256_setzero_si256();
  for (int k = 0; k < k4; ++k, B += 32) {
    const __m256i b0 = _mm256_cvtepi8_epi16(_mm_loadu_si128((const __m128i*)B)), b1 = _mm256_cvtepi8_epi16(_mm_loadu_si128((const __m128i*)(B + 16)));
    for (int m = 0; m < M; ++m) {
      int32_t w;
      __builtin_memcpy(&w, a + m * lda + k * 4, 4);
      const __m256i x = _mm256_broadcastq_epi64(_mm_cvtepi8_epi16(_mm_cvtsi32_si128(w)));
      r[m][0] = _mm256_add_epi32(r[m][0], _mm256_madd_epi16(x, b0));
      r[m][1] = _mm256_add_epi32(r[m][1], _mm256_madd_epi16(x, b1));
    }
  }
  const __m256i s = _mm256_loadu_si256((const __m256i*)sum);
  const __m256 w = _mm256_loadu_ps(sw), c = _mm256_loadu_ps(bias);
  for (int m = 0; m < M; ++m) {
    __m256i h = _mm256_permute4x64_epi64(_mm256_hadd_epi32(r[m][0], r[m][1]), 0xD8);
    h = _mm256_sub_epi32(h, _mm256_mullo_epi32(s, _mm256_set1_epi32(zp[m])));
    _mm256_storeu_ps(y + m * ldy, _mm256_fmadd_ps(_mm256_cvtepi32_ps(h), _mm256_mul_ps(_mm256_set1_ps(sa[m]), w), c));
  }
}
static void qgemm(int m, int k4, const int8_t* a, ptrdiff_t lda, const int8_t* B, const int32_t* sum, const float* sw,
                  const float* bias, const float* sa, const int32_t* zp, float* y, ptrdiff_t ldy) {
  switch (m) {
    case 4: return q_m<4>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
    case 3: return q_m<3>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
    case 2: return q_m<2>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
    case 1: return q_m<1>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
  }
}
}  // namespace avx2
const Kernels* kernels_avx2() {
  using namespace avx2;
  static const Kernels t = {"avx2", 16, 6, gemm, 8, 4, qgemm, k_quantize, k_dwconv, k_gelu, k_relu, k_layernorm, k_mul_add, k_mul, k_add, k_exp, k_polar, k_elu, k_look, k_blend, FN_PMR, k_pgemm, 0, false, nullptr, nullptr};
  return &t;
}
}  // namespace fneural
#else
namespace fneural { const Kernels* kernels_avx2() { return nullptr; } }
#endif
