// ARM 64 bit with 16-bit float arithmetic (Cortex-A55, A75 and later): the kernels of the dot product table, and a float
// matrix product that does eight numbers at once instead of four.
#include "kernels.h"
#if defined(__aarch64__) && defined(__ARM_FEATURE_FP16_VECTOR_ARITHMETIC)
#include <arm_neon.h>
namespace fneural { namespace fp16 {

static void hpack(int m, int k, const float* a, ptrdiff_t lda, void* p) {
  const int S = m == 1 ? 1 : m <= 8 ? 8 : 16;                       // [k][S], so that one register holds a step of 8 rows
  float16_t* q = static_cast<float16_t*>(p);
  if (S == 1) {
    int i = 0;
    for (; i + 8 <= k; i += 8) vst1q_f16(q + i, vcvt_high_f16_f32(vcvt_f16_f32(vld1q_f32(a + i)), vld1q_f32(a + i + 4)));
    for (; i < k; ++i) q[i] = float16_t(a[i]);
    return;
  }
  for (int r = 0; r < S; r += 4) {
    const float* x[4];
    static const float none[4] = {0, 0, 0, 0};
    for (int j = 0; j < 4; ++j) x[j] = r + j < m ? a + (r + j) * lda : nullptr;
    int i = 0;
    for (; i + 4 <= k; i += 4) {
      const float32x4_t v0 = vld1q_f32(x[0] ? x[0] + i : none), v1 = vld1q_f32(x[1] ? x[1] + i : none),
                        v2 = vld1q_f32(x[2] ? x[2] + i : none), v3 = vld1q_f32(x[3] ? x[3] + i : none);
      const float16x4_t h0 = vcvt_f16_f32(v0), h1 = vcvt_f16_f32(v1), h2 = vcvt_f16_f32(v2), h3 = vcvt_f16_f32(v3);
      const float16x4_t t0 = vzip1_f16(h0, h2), t1 = vzip2_f16(h0, h2), t2 = vzip1_f16(h1, h3), t3 = vzip2_f16(h1, h3);
      vst1_f16(q + (i + 0) * S + r, vzip1_f16(t0, t2));
      vst1_f16(q + (i + 1) * S + r, vzip2_f16(t0, t2));
      vst1_f16(q + (i + 2) * S + r, vzip1_f16(t1, t3));
      vst1_f16(q + (i + 3) * S + r, vzip2_f16(t1, t3));
    }
    for (; i < k; ++i) for (int j = 0; j < 4; ++j) q[i * S + r + j] = x[j] ? float16_t(x[j][i]) : float16_t(0);
  }
}

template <bool HALF>
static inline float16x8_t weight(const uint8_t* B, int i) {
  if (HALF) return vld1q_f16(reinterpret_cast<const float16_t*>(B + size_t(i) * 16));
  const float* w = reinterpret_cast<const float*>(B + size_t(i) * 32);
  return vcvt_high_f16_f32(vcvt_f16_f32(vld1q_f32(w)), vld1q_f32(w + 4));
}
static inline void carry(float32x4_t* y, float16x8_t r) {
  y[0] = vaddq_f32(y[0], vcvt_f32_f16(vget_low_f16(r)));
  y[1] = vaddq_f32(y[1], vcvt_high_f32_f16(r));
}

template <bool HALF>
static void one(int k, const float16_t* a, const uint8_t* B, float32x4_t* y) {
  for (int i = 0; i < k;) {
    const int e = i + 64 < k ? i + 64 : k;                          // four sums of 16 steps
    float16x8_t r0 = vdupq_n_f16(0), r1 = r0, r2 = r0, r3 = r0;
    for (; i + 4 <= e; i += 4) {
      __builtin_prefetch(B + size_t(i + 40) * (HALF ? 16 : 32));
      const float16x4_t x = vld1_f16(a + i);
      r0 = vfmaq_lane_f16(r0, weight<HALF>(B, i), x, 0);
      r1 = vfmaq_lane_f16(r1, weight<HALF>(B, i + 1), x, 1);
      r2 = vfmaq_lane_f16(r2, weight<HALF>(B, i + 2), x, 2);
      r3 = vfmaq_lane_f16(r3, weight<HALF>(B, i + 3), x, 3);
    }
    for (; i < e; ++i) r0 = vfmaq_n_f16(r0, weight<HALF>(B, i), a[i]);
    carry(y, vaddq_f16(r0, r1));
    carry(y, vaddq_f16(r2, r3));
  }
}

template <int M, bool HALF>
static void many(int k, const float16_t* a, const uint8_t* B, float32x4_t* y) {
  const int S = M <= 8 ? 8 : 16;
  for (int i = 0; i < k;) {
    const int e = i + 32 < k ? i + 32 : k;
    float16x8_t r[16];
    for (int m = 0; m < M; ++m) r[m] = vdupq_n_f16(0);
    for (; i < e; ++i) {
      const float16x8_t b = weight<HALF>(B, i), x = vld1q_f16(a + i * S);
#define FN_1(m, v, l) if (M > m) r[m] = vfmaq_laneq_f16(r[m], b, v, l);
      FN_1(0, x, 0) FN_1(1, x, 1) FN_1(2, x, 2) FN_1(3, x, 3) FN_1(4, x, 4) FN_1(5, x, 5) FN_1(6, x, 6) FN_1(7, x, 7)
      if (M > 8) {
        const float16x8_t z = vld1q_f16(a + i * S + 8);
        FN_1(8, z, 0) FN_1(9, z, 1) FN_1(10, z, 2) FN_1(11, z, 3) FN_1(12, z, 4) FN_1(13, z, 5) FN_1(14, z, 6) FN_1(15, z, 7)
      }
#undef FN_1
    }
    for (int m = 0; m < M; ++m) carry(y + 2 * m, r[m]);
  }
}

template <bool HALF>
static void pick(int m, int k, const float16_t* a, const uint8_t* B, float32x4_t* y) {
  switch (m) {
#define FN_M(M) case M: return many<M, HALF>(k, a, B, y);
    FN_M(2) FN_M(3) FN_M(4) FN_M(5) FN_M(6) FN_M(7) FN_M(8) FN_M(9) FN_M(10) FN_M(11) FN_M(12) FN_M(13) FN_M(14) FN_M(15) FN_M(16)
#undef FN_M
    default: return one<HALF>(k, a, B, y);
  }
}
static void hgemm(int m, int k, const void* p, const void* B, bool half, const float* bias, bool first, float* y, ptrdiff_t ldy) {
  float32x4_t s[32];
  for (int i = 0; i < m; ++i)
    for (int j = 0; j < 2; ++j) s[2 * i + j] = vld1q_f32((first ? bias : y + i * ldy) + 4 * j);
  const float16_t* a = static_cast<const float16_t*>(p);
  if (half) pick<true>(m, k, a, static_cast<const uint8_t*>(B), s);
  else pick<false>(m, k, a, static_cast<const uint8_t*>(B), s);
  for (int i = 0; i < m; ++i)
    for (int j = 0; j < 2; ++j) vst1q_f32(y + i * ldy + 4 * j, s[2 * i + j]);
}
}  // namespace fp16
const Kernels* kernels_fp16() {
  static const Kernels t = [] {
    Kernels k = *kernels_dotprod();
    k.name = "fp16"; k.hmr = 16; k.halves = true; k.hpack = fp16::hpack; k.hgemm = fp16::hgemm;
    return k;
  }();
  return &t;
}
}  // namespace fneural
#else
namespace fneural { const Kernels* kernels_fp16() { return nullptr; } }
#endif
