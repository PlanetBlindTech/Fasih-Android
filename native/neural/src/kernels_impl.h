// The kernels written once over a small vector type V; each processor's file defines V and includes this one.
// V: static N; load, store, set, zero; operators + - *; fma(a,b,c)=a*b+c; min, max; round_int; pow2(n) = 2^n for
// integral n; sum(v).
#include <cmath>
#include <cstring>
#include <algorithm>
#include "kernels.h"
#ifndef FN_PMR
#define FN_PMR 1
#endif

namespace fneural {
namespace FN_ISA {

static inline V poly_gelu(V x) {
  // x * P(t), t = 2(x/5)^2 - 1, is erf(x/sqrt 2) on [-5, 5]; the largest error of the whole function is 2.2e-6
  static const float c[] = {0.28272756f, -0.140593433f, 0.10304305f, -0.0808625387f, 0.0628480648f,
                             -0.0466972484f, 0.0330239098f, -0.0218796417f, 0.0122540326f, -0.00591164798f,
                             0.00409352907f, -0.00299385624f, 0.000948126515f};
  const int d = int(sizeof c / sizeof *c) - 1;
  const V z = V::max(V::min(x, V::set(5.0f)), V::set(-5.0f));
  const V t = V::fma(z * z, V::set(2.0f / 25.0f), V::set(-1.0f));
  V r = V::set(c[d]);
  for (int i = d - 1; i >= 0; --i) r = V::fma(r, t, V::set(c[i]));
  const V e = V::max(V::min(z * r, V::set(1.0f)), V::set(-1.0f));
  const V h = x * V::set(0.5f);
  return V::fma(h, e, h);
}

static inline V poly_exp(V x) {
  x = V::max(V::min(x, V::set(88.0f)), V::set(-87.0f));
  const V n = V::round_int(x * V::set(1.44269504088896341f));
  V r = V::fma(n, V::set(-0.693359375f), x);
  r = V::fma(n, V::set(2.12194440e-4f), r);
  V p = V::set(1.9875691500e-4f);
  p = V::fma(p, r, V::set(1.3981999507e-3f));
  p = V::fma(p, r, V::set(8.3334519073e-3f));
  p = V::fma(p, r, V::set(4.1665795894e-2f));
  p = V::fma(p, r, V::set(1.6666665459e-1f));
  p = V::fma(p, r, V::set(5.0000001201e-1f));
  p = V::fma(p, r, V::set(1.0f));
  p = V::fma(p, r, V::set(1.0f));
  return p * V::pow2(n);
}

// sine and cosine: r = x - n*pi in [-pi/2, pi/2], sign from the parity of n
static inline void poly_sincos(V x, V& s, V& c) {
  const V n = V::round_int(x * V::set(0.318309886183790672f));
  V r = V::fma(n, V::set(-3.140625f), x);
  r = V::fma(n, V::set(-9.67502593994140625e-4f), r);
  r = V::fma(n, V::set(-1.509957990978376432e-7f), r);
  const V h = V::round_int(n * V::set(0.5f));
  const V odd = V::fma(h, V::set(-2.0f), n);                                   // -1, 0 or 1
  const V sg = V::fma(odd * odd, V::set(-2.0f), V::set(1.0f));
  const V u = r * r;
  V a = V::set(-2.40816256e-08f);
  a = V::fma(a, u, V::set(2.75365534e-06f));
  a = V::fma(a, u, V::set(-0.000198410884f));
  a = V::fma(a, u, V::set(0.00833333278f));
  a = V::fma(a, u, V::set(-0.166666667f));
  s = V::fma(a * u, r, r) * sg;
  V b = V::set(2.00539906e-09f);
  b = V::fma(b, u, V::set(-2.75350417e-07f));
  b = V::fma(b, u, V::set(2.48013117e-05f));
  b = V::fma(b, u, V::set(-0.00138888874f));
  b = V::fma(b, u, V::set(0.0416666666f));
  b = V::fma(b, u, V::set(-0.5f));
  c = V::fma(b, u, V::set(1.0f)) * sg;
}

template <class F>
static inline void each(float* x, int n, F f) {
  int i = 0;
  for (; i + V::N <= n; i += V::N) V::store(x + i, f(V::load(x + i)));
  if (i < n) {
    float t[V::N] = {0};
    std::memcpy(t, x + i, sizeof(float) * size_t(n - i));
    V::store(t, f(V::load(t)));
    std::memcpy(x + i, t, sizeof(float) * size_t(n - i));
  }
}

static void k_gelu(float* x, int n) { each(x, n, [](V v) { return poly_gelu(v); }); }
static void k_relu(float* x, int n) { each(x, n, [](V v) { return V::max(v, V::set(0.0f)); }); }
static void k_exp(float* x, int n) { each(x, n, [](V v) { return poly_exp(v); }); }

static void k_elu(float* x, int n) {
  each(x, n, [](V v) { const V z = V::set(0.0f); return poly_exp(V::min(v, z)) - V::set(1.0f) + V::max(v, z); });
}

// Four rows at a time, so that no sum waits for the one before it; each is added up as if it were alone.
static void k_look(const float* q, const float* K, int n, int H, float* p) {
  int j = 0;
  for (; j + 4 <= n; j += 4, K += 4 * ptrdiff_t(H)) {
    V a[4], b[4];
    for (int l = 0; l < 4; ++l) a[l] = b[l] = V::zero();
    int i = 0;
    for (; i + 2 * V::N <= H; i += 2 * V::N) {
      const V x = V::load(q + i), z = V::load(q + i + V::N);
      for (int l = 0; l < 4; ++l) {
        const float* k = K + ptrdiff_t(l) * H + i;
        a[l] = V::fma(x, V::load(k), a[l]);
        b[l] = V::fma(z, V::load(k + V::N), b[l]);
      }
    }
    for (; i < H; i += V::N) for (int l = 0; l < 4; ++l) a[l] = V::fma(V::load(q + i), V::load(K + ptrdiff_t(l) * H + i), a[l]);
    for (int l = 0; l < 4; ++l) p[j + l] = V::sum(a[l] + b[l]);
  }
  for (; j < n; ++j, K += H) {
    V a = V::zero(), b = V::zero();
    int i = 0;
    for (; i + 2 * V::N <= H; i += 2 * V::N) {
      a = V::fma(V::load(q + i), V::load(K + i), a);
      b = V::fma(V::load(q + i + V::N), V::load(K + i + V::N), b);
    }
    for (; i < H; i += V::N) a = V::fma(V::load(q + i), V::load(K + i), a);
    p[j] = V::sum(a + b);
  }
}

// The sums stay in registers from the first row to the last.
template <int P>
static inline void blend_part(const float* p, const float* W, int n, int H, float* y) {
  V r[P];
  for (int l = 0; l < P; ++l) r[l] = V::load(y + l * V::N);
  for (int j = 0; j < n; ++j, W += H) {
    if (p[j] < 1e-12f) continue;
    const V v = V::set(p[j]);
    for (int l = 0; l < P; ++l) r[l] = V::fma(v, V::load(W + l * V::N), r[l]);
  }
  for (int l = 0; l < P; ++l) V::store(y + l * V::N, r[l]);
}
static void k_blend(const float* p, const float* W, int n, int H, bool first, float* y) {
  if (first) for (int i = 0; i < H; ++i) y[i] = 0.0f;
  int i = 0;
  for (; i + 8 * V::N <= H; i += 8 * V::N) blend_part<8>(p, W + i, n, H, y + i);
  for (; i < H; i += V::N) blend_part<1>(p, W + i, n, H, y + i);
}

// One panel of 8 outputs for M rows. A single row is done four steps at a time, so that it does not wait for itself.
template <int M, bool HALF>
static inline void pgemm_m(int k, const float* a, ptrdiff_t lda, const void* B, const float* bias, bool first, float* y, ptrdiff_t ldy) {
  const int P = 8 / V::N;
  const float* w = static_cast<const float*>(B);
  const uint16_t* h = static_cast<const uint16_t*>(B);
  const auto weight = [&](int i) { return HALF ? V::load_half(h + i) : V::load(w + i); };
  V r[M][P];
  for (int m = 0; m < M; ++m)
    for (int p = 0; p < P; ++p) r[m][p] = V::load((first ? bias : y + m * ldy) + p * V::N);
  int i = 0;
  if (M == 1) {
    const int U = P == 1 ? 8 : 4;
    V u[U][P];
    for (int j = 1; j < U; ++j) for (int p = 0; p < P; ++p) u[j][p] = V::zero();
    for (int p = 0; p < P; ++p) u[0][p] = r[0][p];
    for (; i + U <= k; i += U) {
#if defined(__GNUC__)
      __builtin_prefetch(static_cast<const char*>(B) + (i + 40) * (HALF ? 16 : 32));
#endif
      for (int j = 0; j < U; ++j) {
        const V x = V::set(a[i + j]);
        for (int p = 0; p < P; ++p) u[j][p] = V::fma(x, weight((i + j) * 8 + p * V::N), u[j][p]);
      }
    }
    for (int j = U / 2; j; j /= 2)
      for (int l = 0; l < j; ++l) for (int p = 0; p < P; ++p) u[l][p] = u[l][p] + u[l + j][p];
    for (int p = 0; p < P; ++p) r[0][p] = u[0][p];
  }
  for (; i < k; ++i) {
    V b[P];
    for (int p = 0; p < P; ++p) b[p] = weight(i * 8 + p * V::N);
    for (int m = 0; m < M; ++m) {
      const V x = V::set(a[m * lda + i]);
      for (int p = 0; p < P; ++p) r[m][p] = V::fma(x, b[p], r[m][p]);
    }
  }
  for (int m = 0; m < M; ++m)
    for (int p = 0; p < P; ++p) V::store(y + m * ldy + p * V::N, r[m][p]);
}
template <bool HALF>
static inline void pgemm_h(int m, int k, const float* a, ptrdiff_t lda, const void* B, const float* bias, bool first, float* y, ptrdiff_t ldy) {
#define FN_ROWS(M) case M: return pgemm_m<M, HALF>(k, a, lda, B, bias, first, y, ldy);
  switch (m) {
#if FN_PMR >= 12
    FN_ROWS(12) FN_ROWS(11) FN_ROWS(10) FN_ROWS(9)
#endif
#if FN_PMR >= 8
    FN_ROWS(8) FN_ROWS(7) FN_ROWS(6) FN_ROWS(5)
#endif
#if FN_PMR >= 4
    FN_ROWS(4) FN_ROWS(3) FN_ROWS(2)
#endif
    FN_ROWS(1)
  }
#undef FN_ROWS
}
static void k_pgemm(int m, int k, const float* a, ptrdiff_t lda, const void* B, bool half, const float* bias, bool first, float* y, ptrdiff_t ldy) {
  if (half) pgemm_h<true>(m, k, a, lda, B, bias, first, y, ldy);
  else pgemm_h<false>(m, k, a, lda, B, bias, first, y, ldy);
}

static void k_polar(const float* mag, const float* ph, float* re, float* im, int n) {
  int i = 0;
  V s, c;
  for (; i + V::N <= n; i += V::N) {
    poly_sincos(V::load(ph + i), s, c);
    const V m = V::load(mag + i);
    V::store(re + i, m * c);
    V::store(im + i, m * s);
  }
  if (i < n) {
    float p[V::N] = {0}, a[V::N], b[V::N];
    std::memcpy(p, ph + i, sizeof(float) * size_t(n - i));
    poly_sincos(V::load(p), s, c);
    V::store(a, c);
    V::store(b, s);
    for (int j = 0; i + j < n; ++j) { re[i + j] = mag[i + j] * a[j]; im[i + j] = mag[i + j] * b[j]; }
  }
}

static void k_layernorm(const float* x, float* y, const float* g, const float* b, int C, float eps) {
  const int e = C - C % V::N;
  V a = V::zero();
  for (int i = 0; i < e; i += V::N) a = a + V::load(x + i);
  float m = V::sum(a);
  for (int i = e; i < C; ++i) m += x[i];
  m /= float(C);
  const V vm = V::set(m);
  V s = V::zero();
  for (int i = 0; i < e; i += V::N) { const V d = V::load(x + i) - vm; s = V::fma(d, d, s); }
  float v = V::sum(s);
  for (int i = e; i < C; ++i) v += (x[i] - m) * (x[i] - m);
  const float r = 1.0f / std::sqrt(v / float(C) + eps);
  const V vr = V::set(r);
  for (int i = 0; i < e; i += V::N) V::store(y + i, V::fma((V::load(x + i) - vm) * vr, V::load(g + i), V::load(b + i)));
  for (int i = e; i < C; ++i) y[i] = (x[i] - m) * r * g[i] + b[i];
}

static void k_mul_add(const float* x, const float* g, const float* r, float* y, int n) {
  int i = 0;
  for (; i + V::N <= n; i += V::N) V::store(y + i, V::fma(V::load(x + i), V::load(g + i), V::load(r + i)));
  for (; i < n; ++i) y[i] = x[i] * g[i] + r[i];
}

static void k_mul(const float* x, const float* g, float* y, int n) {
  int i = 0;
  for (; i + V::N <= n; i += V::N) V::store(y + i, V::load(x + i) * V::load(g + i));
  for (; i < n; ++i) y[i] = x[i] * g[i];
}

static void k_add(const float* x, float* y, int n) {
  int i = 0;
  for (; i + V::N <= n; i += V::N) V::store(y + i, V::load(y + i) + V::load(x + i));
  for (; i < n; ++i) y[i] += x[i];
}

static void k_dwconv(int rows, int K, int C, const float* x, const float* w, const float* b, float* y) {
  const int S = 4 * V::N;
  for (int t = 0; t < rows; ++t) {
    const float* xt = x + ptrdiff_t(t) * C;
    float* yt = y + ptrdiff_t(t) * C;
    int c = 0;
    for (; c + S <= C; c += S) {
      V a0 = V::load(b + c), a1 = V::load(b + c + V::N), a2 = V::load(b + c + 2 * V::N), a3 = V::load(b + c + 3 * V::N);
      const float *xp = xt + c, *wp = w + c;
      for (int k = 0; k < K; ++k, xp += C, wp += C) {
        a0 = V::fma(V::load(xp), V::load(wp), a0);
        a1 = V::fma(V::load(xp + V::N), V::load(wp + V::N), a1);
        a2 = V::fma(V::load(xp + 2 * V::N), V::load(wp + 2 * V::N), a2);
        a3 = V::fma(V::load(xp + 3 * V::N), V::load(wp + 3 * V::N), a3);
      }
      V::store(yt + c, a0); V::store(yt + c + V::N, a1); V::store(yt + c + 2 * V::N, a2); V::store(yt + c + 3 * V::N, a3);
    }
    for (; c + V::N <= C; c += V::N) {
      V a = V::load(b + c);
      for (int k = 0; k < K; ++k) a = V::fma(V::load(xt + ptrdiff_t(k) * C + c), V::load(w + ptrdiff_t(k) * C + c), a);
      V::store(yt + c, a);
    }
    for (; c < C; ++c) {
      float a = b[c];
      for (int k = 0; k < K; ++k) a += xt[ptrdiff_t(k) * C + c] * w[ptrdiff_t(k) * C + c];
      yt[c] = a;
    }
  }
}

static void k_quantize(const float* x, int k, int8_t* q, float* sa, int32_t* zp) {
  // one scale and zero point per row, over its own range (which always holds 0, so 0 stays exact)
  V lo = V::zero(), hi = V::zero();
  int i = 0;
  for (; i + V::N <= k; i += V::N) { const V v = V::load(x + i); lo = V::min(lo, v); hi = V::max(hi, v); }
  float l[V::N], h[V::N], mn = 0, mx = 0;
  V::store(l, lo); V::store(h, hi);
  for (int j = 0; j < V::N; ++j) { mn = std::min(mn, l[j]); mx = std::max(mx, h[j]); }
  for (; i < k; ++i) { mn = std::min(mn, x[i]); mx = std::max(mx, x[i]); }
  float s = (mx - mn) / 254.0f;
  if (!(s > 1e-20f) || !std::isfinite(s)) s = 1.0f;
  const int32_t z = std::max(-127, std::min(127, int32_t(std::lrintf(-127.0f - mn / s))));
  V::quantize(x, k, 1.0f / s, z, q);
  const int32_t pad = (4 - k % 4) % 4;
  for (int j = 0; j < pad; ++j) q[k + j] = 0;                 // the weights there are 0
  *sa = s;
  *zp = z;
}

// float matrix product: M rows by P vectors of outputs, all in registers
template <int M, int P>
static inline void gemm_mp(int k, const float* a, ptrdiff_t lda, const float* B, const float* bias, bool first, float* y,
                           ptrdiff_t ldy) {
  V r[M][P];
  for (int m = 0; m < M; ++m)
    for (int p = 0; p < P; ++p) r[m][p] = V::load((first ? bias : y + m * ldy) + p * V::N);
  for (int i = 0; i < k; ++i, B += P * V::N) {
    V b[P];
    for (int p = 0; p < P; ++p) b[p] = V::load(B + p * V::N);
    for (int m = 0; m < M; ++m) {
      const V x = V::set(a[m * lda + i]);
      for (int p = 0; p < P; ++p) r[m][p] = V::fma(x, b[p], r[m][p]);
    }
  }
  for (int m = 0; m < M; ++m)
    for (int p = 0; p < P; ++p) V::store(y + m * ldy + p * V::N, r[m][p]);
}

}  // namespace FN_ISA
}  // namespace fneural
