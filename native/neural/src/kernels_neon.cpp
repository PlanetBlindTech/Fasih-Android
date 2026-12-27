#include "kernels.h"
#if defined(__ARM_NEON)
#define FN_ISA neon
#include "kernels_arm.h"
#include "kernels_lanes.h"
namespace fneural { namespace neon {
// 8-bit product without the dot instruction (Cortex-A53, A72, A73 and older). Two groups of 4 go into each 16-bit sum:
// 127 * 128 * 2 fits.
template <int M>
static void q_m(int k4, const int8_t* a, ptrdiff_t lda, const int8_t* B, const int32_t* sum, const float* sw, const float* bias,
                const float* sa, const int32_t* zp, float* y, ptrdiff_t ldy) {
  int32x4_t r[M][4];
  for (int m = 0; m < M; ++m) for (int j = 0; j < 4; ++j) r[m][j] = vdupq_n_s32(0);
  int k = 0;
  for (; k + 2 <= k4; k += 2, B += 64) {
    for (int m = 0; m < M; ++m) {
      const int32x2_t w = vreinterpret_s32_s8(vld1_s8(a + m * lda + k * 4));
      const int8x8_t x0 = vreinterpret_s8_s32(vdup_lane_s32(w, 0)), x1 = vreinterpret_s8_s32(vdup_lane_s32(w, 1));
      for (int j = 0; j < 4; ++j)
        r[m][j] = vpadalq_s16(r[m][j], vmlal_s8(vmull_s8(vld1_s8(B + 8 * j), x0), vld1_s8(B + 32 + 8 * j), x1));
    }
  }
  if (k < k4)
    for (int m = 0; m < M; ++m) {
      int32_t w;
      __builtin_memcpy(&w, a + m * lda + k * 4, 4);
      const int8x8_t x = vreinterpret_s8_s32(vdup_n_s32(w));
      for (int j = 0; j < 4; ++j) r[m][j] = vpadalq_s16(r[m][j], vmull_s8(vld1_s8(B + 8 * j), x));
    }
  for (int m = 0; m < M; ++m)
    for (int h = 0; h < 2; ++h) {
      const int32x4_t p = r[m][2 * h], q = r[m][2 * h + 1];
      const int32x4_t s = vcombine_s32(vpadd_s32(vget_low_s32(p), vget_high_s32(p)), vpadd_s32(vget_low_s32(q), vget_high_s32(q)));
      q_out(s, sum + 4 * h, sw + 4 * h, bias + 4 * h, sa[m], zp[m], y + m * ldy + 4 * h);
    }
}
static void qgemm(int m, int k4, const int8_t* a, ptrdiff_t lda, const int8_t* B, const int32_t* sum, const float* sw,
                  const float* bias, const float* sa, const int32_t* zp, float* y, ptrdiff_t ldy) {
  switch (m) {
#if defined(__aarch64__)
    case 4: return q_m<4>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
    case 3: return q_m<3>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
#endif
    case 2: return q_m<2>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
    case 1: return q_m<1>(k4, a, lda, B, sum, sw, bias, sa, zp, y, ldy);
  }
}
#if defined(__aarch64__)
static const int QMR = 4;
#else
static const int QMR = 2;
#endif
}  // namespace neon
const Kernels* kernels_neon() {
  using namespace neon;
  static const Kernels t = {"neon", 8, FMR, gemm, 8, QMR, qgemm, k_quantize, k_dwconv, k_gelu, k_relu, k_layernorm, k_mul_add, k_mul, k_add, k_exp, k_polar, k_elu, k_look, k_blend, FN_PMR, k_pgemm, FN_PMR, false, l_pack, l_gemm};
  return &t;
}
}  // namespace fneural
#else
namespace fneural { const Kernels* kernels_neon() { return nullptr; } }
#endif
