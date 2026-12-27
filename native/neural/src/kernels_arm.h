// ARM NEON, 32 and 64 bit. Included by kernels_neon.cpp and kernels_dotprod.cpp, which is compiled with the dot product on.
#include <arm_neon.h>
#include "kernels.h"
#if defined(__aarch64__)
#define FN_PMR 8
#else
#define FN_PMR 4
#endif
namespace fneural { namespace FN_ISA {
struct V {
  float32x4_t v;
  static const int N = 4;
  static V load(const float* p) { return {vld1q_f32(p)}; }
  static void store(float* p, V a) { vst1q_f32(p, a.v); }
  static V load_half(const uint16_t* p) {
#if defined(__aarch64__)
    return {vcvt_f32_f16(vreinterpret_f16_u16(vld1_u16(p)))};
#else
    const uint32x4_t h = vmovl_u16(vld1_u16(p));
    const float32x4_t m = vmulq_n_f32(vreinterpretq_f32_u32(vshlq_n_u32(vandq_u32(h, vdupq_n_u32(0x7FFFu)), 13)), 5.192296858534828e33f);
    return {vreinterpretq_f32_u32(vorrq_u32(vreinterpretq_u32_f32(m), vshlq_n_u32(vandq_u32(h, vdupq_n_u32(0x8000u)), 16)))};
#endif
  }
  static V set(float x) { return {vdupq_n_f32(x)}; }
  static V zero() { return {vdupq_n_f32(0.0f)}; }
  static V max(V a, V b) { return {vmaxq_f32(a.v, b.v)}; }
  static V min(V a, V b) { return {vminq_f32(a.v, b.v)}; }
#if defined(__aarch64__)
  static V fma(V a, V b, V c) { return {vfmaq_f32(c.v, a.v, b.v)}; }
  static V round_int(V a) { return {vrndnq_f32(a.v)}; }
  static float sum(V a) { return vaddvq_f32(a.v); }
  static int32x4_t to_int(float32x4_t a) { return vcvtnq_s32_f32(a); }
#else
  static V fma(V a, V b, V c) { return {vmlaq_f32(c.v, a.v, b.v)}; }                 // every ARMv7 NEON has it
  static int32x4_t to_int(float32x4_t a) {                                          // nearest: add 0.5 with a's sign, cut
    const uint32x4_t s = vandq_u32(vreinterpretq_u32_f32(a), vdupq_n_u32(0x80000000u));
    return vcvtq_s32_f32(vaddq_f32(a, vreinterpretq_f32_u32(vorrq_u32(s, vreinterpretq_u32_f32(vdupq_n_f32(0.5f))))));
  }
  static V round_int(V a) { return {vcvtq_f32_s32(to_int(a.v))}; }
  static float sum(V a) {
    float32x2_t s = vadd_f32(vget_low_f32(a.v), vget_high_f32(a.v));
    return vget_lane_f32(vpadd_f32(s, s), 0);
  }
#endif
  static V pow2(V n) { return {vreinterpretq_f32_s32(vshlq_n_s32(vaddq_s32(to_int(n.v), vdupq_n_s32(127)), 23))}; }
  static void quantize(const float* x, int k, float r, int32_t z, int8_t* q) {
    const float32x4_t vr = vdupq_n_f32(r);
    const int16x8_t vz = vdupq_n_s16(int16_t(z));
    int i = 0;
    for (; i + 8 <= k; i += 8) {
      const int32x4_t a = to_int(vmulq_f32(vld1q_f32(x + i), vr)), b = to_int(vmulq_f32(vld1q_f32(x + i + 4), vr));
      vst1_s8(q + i, vqmovn_s16(vqaddq_s16(vcombine_s16(vqmovn_s32(a), vqmovn_s32(b)), vz)));
    }
    for (; i < k; ++i) {
      const int32_t a = vgetq_lane_s32(to_int(vdupq_n_f32(x[i] * r)), 0) + z;
      q[i] = int8_t(a < -128 ? -128 : a > 127 ? 127 : a);
    }
  }
};
static inline V operator+(V a, V b) { return {vaddq_f32(a.v, b.v)}; }
static inline V operator-(V a, V b) { return {vsubq_f32(a.v, b.v)}; }
static inline V operator*(V a, V b) { return {vmulq_f32(a.v, b.v)}; }

// the end of the 8-bit product: remove the zero point, scale, add the bias
static inline void q_out(int32x4_t r, const int32_t* sum, const float* sw, const float* bias, float sa, int32_t zp, float* y) {
  const int32x4_t h = vmlsq_s32(r, vld1q_s32(sum), vdupq_n_s32(zp));
  const float32x4_t f = vcvtq_f32_s32(h), w = vmulq_n_f32(vld1q_f32(sw), sa);
#if defined(__aarch64__)
  vst1q_f32(y, vfmaq_f32(vld1q_f32(bias), f, w));
#else
  vst1q_f32(y, vmlaq_f32(vld1q_f32(bias), f, w));
#endif
}
}}  // namespace
#include "kernels_impl.h"
namespace fneural { namespace FN_ISA {
static void gemm(int m, int k, const float* a, ptrdiff_t lda, const float* B, const float* bias, bool first, float* y, ptrdiff_t ldy) {
  switch (m) {
#if defined(__aarch64__)
    case 8: return gemm_mp<8, 2>(k, a, lda, B, bias, first, y, ldy);
    case 7: return gemm_mp<7, 2>(k, a, lda, B, bias, first, y, ldy);
    case 6: return gemm_mp<6, 2>(k, a, lda, B, bias, first, y, ldy);
    case 5: return gemm_mp<5, 2>(k, a, lda, B, bias, first, y, ldy);
#endif
    case 4: return gemm_mp<4, 2>(k, a, lda, B, bias, first, y, ldy);
    case 3: return gemm_mp<3, 2>(k, a, lda, B, bias, first, y, ldy);
    case 2: return gemm_mp<2, 2>(k, a, lda, B, bias, first, y, ldy);
    case 1: return gemm_mp<1, 2>(k, a, lda, B, bias, first, y, ldy);
  }
}
#if defined(__aarch64__)
static const int FMR = 8;
#else
static const int FMR = 4;
#endif
}}  // namespace
