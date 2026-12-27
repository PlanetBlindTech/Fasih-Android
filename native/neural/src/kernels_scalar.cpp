// Plain C++: runs on anything, and is the reference the other kernels are tested against.
#define FN_ISA scalar
#include <cmath>
#include <algorithm>
#include <cstdint>
#include <cstddef>
namespace fneural { namespace scalar {
struct V {
  float v;
  static const int N = 1;
  static V load(const float* p) { return {*p}; }
  static void store(float* p, V a) { *p = a.v; }
  static V load_half(const uint16_t* p) {
    const uint32_t h = *p, m = (h & 0x7FFFu) << 13;
    float f;
    __builtin_memcpy(&f, &m, 4);
    f *= 5.192296858534828e33f;                                                     // 2^112
    return {h & 0x8000u ? -f : f};
  }
  static V set(float x) { return {x}; }
  static V zero() { return {0.0f}; }
  static V fma(V a, V b, V c) { return {a.v * b.v + c.v}; }
  static V max(V a, V b) { return {a.v > b.v ? a.v : b.v}; }
  static V min(V a, V b) { return {a.v < b.v ? a.v : b.v}; }
  static V round_int(V a) { return {std::nearbyintf(a.v)}; }
  static V pow2(V n) { return {std::ldexp(1.0f, int(n.v))}; }
  static float sum(V a) { return a.v; }
  static void quantize(const float* x, int k, float r, int32_t z, int8_t* q) {
    for (int i = 0; i < k; ++i) q[i] = int8_t(std::max(-128L, std::min(127L, std::lrintf(x[i] * r) + long(z))));
  }
};
static inline V operator+(V a, V b) { return {a.v + b.v}; }
static inline V operator-(V a, V b) { return {a.v - b.v}; }
static inline V operator*(V a, V b) { return {a.v * b.v}; }
}}  // namespace
#include "kernels_impl.h"
namespace fneural { namespace scalar {
static void gemm(int m, int k, const float* a, ptrdiff_t lda, const float* B, const float* bias, bool first, float* y, ptrdiff_t ldy) {
  for (int i = 0; i < m; ++i) gemm_mp<1, 8>(k, a + i * lda, lda, B, bias, first, y + i * ldy, ldy);
}
static void qgemm(int m, int k4, const int8_t* a, ptrdiff_t lda, const int8_t* B, const int32_t* sum, const float* sw,
                  const float* bias, const float* sa, const int32_t* zp, float* y, ptrdiff_t ldy) {
  for (int i = 0; i < m; ++i)
    for (int j = 0; j < 8; ++j) {
      int32_t s = 0;
      for (int k = 0; k < k4; ++k)
        for (int l = 0; l < 4; ++l) s += int32_t(a[i * lda + k * 4 + l]) * B[(k * 8 + j) * 4 + l];
      y[i * ldy + j] = float(s - zp[i] * sum[j]) * (sa[i] * sw[j]) + bias[j];
    }
}
}  // namespace scalar
const Kernels* kernels_scalar() {
  using namespace scalar;
  static const Kernels t = {"scalar", 8, 1, gemm, 8, 1, qgemm, k_quantize, k_dwconv, k_gelu, k_relu, k_layernorm, k_mul_add, k_mul, k_add, k_exp, k_polar, k_elu, k_look, k_blend, FN_PMR, k_pgemm, 0, false, nullptr, nullptr};
  return &t;
}
}  // namespace fneural
