#include "kernels.h"
#if defined(__ARM_NEON) && defined(__ARM_FEATURE_DOTPROD)
#define FN_ISA dotprod
#include "kernels_arm.h"
#include "kernels_lanes.h"
namespace fneural { namespace dotprod {
#if defined(__aarch64__)
static const int QMR = 8;
#else
static const int QMR = 4;
#endif
template <int M>
static void q_m(int k4, const int8_t* a, ptrdiff_t lda, const int8_t* B, const int32_t* sum, const float* sw, const float* bias,
                const float* sa, const int32_t* zp, float* y, ptrdiff_t ldy) {
  int32x4_t r[M][2];
  for (int m = 0; m < M; ++m) r[m][0] = r[m][1] = vdupq_n_s32(0);
  int k = 0;
#if defined(__aarch64__)
  for (; k + 4 <= k4; k += 4) {
    int8x16_t x[M];
    for (int m = 0; m < M; ++m) x[m] = vld1q_s8(a + m * lda + k * 4);
#define FN_STEP(L)                                                    \
    { const int8x16_t b0 = vld1q_s8(B), b1 = vld1q_s8(B + 16); B += 32; \
      for (int m = 0; m < M; ++m) { r[m][0] = vdotq_laneq_s32(r[m][0], b0, x[m], L); r[m][1] = vdotq_laneq_s32(r[m][1], b1, x[m], L); } }
    FN_STEP(0) FN_STEP(1) FN_STEP(2) FN_STEP(3)
#undef FN_STEP
  }
#else
  for (; k + 2 <= k4; k += 2) {
    int8x8_t x[M];
    for (int m = 0; m < M; ++m) x[m] = vld1_s8(a + m * lda + k * 4);
#define FN_STEP(L)                                                    \
    { const int8x16_t b0 = vld1q_s8(B), b1 = vld1q_s8(B + 16); B += 32; \
      for (int m = 0; m < M; ++m) { r[m][0] = vdotq_lane_s32(r[m][0], b0, x[m], L); r[m][1] = vdotq_lane_s32(r[m][1], b1, x[m], L); } }
    FN_STEP(0) FN_STEP(1)
#undef FN_STEP
  }
#endif
  for (; k < k4; ++k, B += 32) {
    const int8x16_t b0 = vld1q_s8(B), b1 = vld1q_s8(B + 16);
    for (int m = 0; m < M; ++m) {
      int32_t w;
      __builtin_memcpy(&w, a + m * lda + k * 4, 4);
      const int8x16_t x = vreinterpretq_s8_s32(vdupq_n_s32(w));
      r[m][0] = vdotq_s32(r[m][0], b0, x);
      r[m][1] = vdotq_s32(r[m][1], b1, x);
    }
  }
  for (int m = 0; m < M; ++m)
    for (int h = 0; h < 2; ++h) q_out(r[m][h], sum + 4 * h, sw + 4 * h, bias + 4 * h, sa[m], zp[m], y + m * ldy + 4 * h);
}
static void qgemm(int m, int k4, const int8_t* a, ptrdiff_t lda, const int8_t* B, const int32_t* sum, const float* sw,
                  const float* bias, const float* sa, const int32_t* zp, float* y, ptrdiff_t ldy) {
  switch (m) {
#if defined(__aarch64__)
    case 8: return q_m<8>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
    case 7: return q_m<7>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
    case 6: return q_m<6>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
    case 5: return q_m<5>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
#endif
    case 4: return q_m<4>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
    case 3: return q_m<3>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
    case 2: return q_m<2>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
    case 1: return q_m<1>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
  }
}
}  // namespace dotprod
const Kernels* kernels_dotprod() {
  using namespace dotprod;
  static const Kernels t = {"dotprod", 8, FMR, gemm, 8, QMR, qgemm, k_quantize, k_dwconv, k_gelu, k_relu, k_layernorm, k_mul_add, k_mul, k_add, k_exp, k_polar, k_elu, k_look, k_blend, FN_PMR, k_pgemm, FN_PMR, false, l_pack, l_gemm};
  return &t;
}
}  // namespace fneural
#else
namespace fneural { const Kernels* kernels_dotprod() { return nullptr; } }
#endif
