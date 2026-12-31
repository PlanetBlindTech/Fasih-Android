// Fasih Neural: the arithmetic kernels. One table of functions per processor type; the best one the processor can run is
// picked once, when the library is first used. Every table gives the same results within float rounding, and every kernel
// treats each row (one frame) by itself, so cutting the work into batches or threads never changes a result.
#pragma once
#include <cstddef>
#include <cstdint>

namespace fneural {

struct Kernels {
  const char* name;
  // y[m][0..nr) = c + a[m][0..k) * B, for one panel of nr outputs. B is packed [k][nr]. `first`: start from bias, else
  // from what y holds (long rows are done in blocks of k that stay in the fast cache). m <= mr.
  int nr, mr;
  void (*gemm)(int m, int k, const float* a, ptrdiff_t lda, const float* B, const float* bias, bool first, float* y,
               ptrdiff_t ldy);
  // the same with 8-bit weights and rows: B is packed [k/4][qnr][4], rows are quantized (q = x / sa + zp) and padded to
  // a multiple of 4. y = (q*B - zp*sum(B)) * sa * sw + bias
  int qnr, qmr;
  void (*qgemm)(int m, int k4, const int8_t* a, ptrdiff_t lda, const int8_t* B, const int32_t* sum, const float* sw,
                const float* bias, const float* sa, const int32_t* zp, float* y, ptrdiff_t ldy);
  void (*quantize)(const float* x, int k, int8_t* q, float* sa, int32_t* zp);
  // depthwise convolution over time: y[t][c] = b[c] + sum_k w[k][c] * x[t+k][c], rows packed (stride C)
  void (*dwconv)(int rows, int K, int C, const float* x, const float* w, const float* b, float* y);
  void (*gelu)(float* x, int n);
  void (*relu)(float* x, int n);
  void (*layernorm)(const float* x, float* y, const float* g, const float* b, int C, float eps);
  void (*mul_add)(const float* x, const float* g, const float* r, float* y, int n);  // y = x*g + r
  void (*mul)(const float* x, const float* g, float* y, int n);                      // y = x*g
  void (*add)(const float* x, float* y, int n);                                      // y += x
  void (*exp)(float* x, int n);
  void (*polar)(const float* mag, const float* phase, float* re, float* im, int n);
  void (*elu)(float* x, int n);                                                      // x < 0 ? e^x - 1 : x
  // attention over n remembered rows of H numbers (H a multiple of 8): p[j] = sum_i q[i] K[j][i]; y[i] = sum_j p[j] V[j][i],
  // added to what y holds when these are not the `first` rows
  void (*look)(const float* q, const float* K, int n, int H, float* p);
  void (*blend)(const float* p, const float* V, int n, int H, bool first, float* y);
  // gemm over weights that stay in the file: panels of 8 outputs on every processor, 32-bit floats or 16-bit ones (`half`)
  int pmr;
  void (*pgemm)(int m, int k, const float* a, ptrdiff_t lda, const void* B, bool half, const float* bias, bool first, float* y,
                ptrdiff_t ldy);
  // The same for ARM, up to hmr rows whose numbers are first packed side by side (for one row: as they are), so that one
  // register feeds several rows. Newer processors do it in 16-bit floats, twice as many at once; those sums are carried
  // over to 32 bits every 32 steps, which keeps the result within about 70 dB. Null elsewhere.
  int hmr;
  bool halves;                                                                       // these work in 16-bit floats
  void (*hpack)(int m, int k, const float* a, ptrdiff_t lda, void* p);
  void (*hgemm)(int m, int k, const void* p, const void* B, bool half, const float* bias, bool first, float* y, ptrdiff_t ldy);
};

const Kernels* kernels_scalar();
const Kernels* kernels_avx2();     // x86-64 with AVX2 and FMA (tests on a computer); null elsewhere
const Kernels* kernels_neon();     // ARM 32 and 64 bit; null elsewhere
const Kernels* kernels_fp16();     // ARM 64 bit with the dot product and 16-bit float arithmetic; null elsewhere
const Kernels* kernels_dotprod();  // ARM with the 8-bit dot product (Cortex-A55, A75 and later); null elsewhere

// the best table this processor can run, or the named one if it can run it (tests; null = best)
const Kernels* pick_kernels(const char* name = nullptr);

}  // namespace fneural
