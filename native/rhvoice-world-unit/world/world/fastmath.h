// Fasih 3.1.2: exp, log, and exp(a)*(cos b, sin b) for whole arrays, two numbers at a time (SSE2, which every 64-bit
// x86 processor has, or, in Fasih for Android, NEON on 64-bit ARM). Within about 2 units in the last place of the C
// library's, and several times faster. Elsewhere (32-bit ARM, whose NEON has no double precision) the C library's own
// functions are used.
#ifndef FASIH_FASTMATH_H
#define FASIH_FASTMATH_H
#include <math.h>
#include <stddef.h>
#if defined(FASIH_NO_SIMD)
#elif defined(__SSE2__)
#define FASIH_SIMD2 1
#include <emmintrin.h>
#elif defined(__aarch64__) && defined(__ARM_NEON)
#define FASIH_SIMD2 1
#include <arm_neon.h>
#endif

namespace fasih_math {
#if defined(FASIH_SIMD2)
// two doubles, and their bits as two integers: the few operations needed here
#if defined(__SSE2__)
typedef __m128d v2d; typedef __m128i v2i;
inline v2d all(double x) { return _mm_set1_pd(x); }
inline v2i alli(long long x) { return _mm_set1_epi64x(x); }
inline v2d load(const double *p) { return _mm_loadu_pd(p); }
inline void store(double *p, v2d x) { _mm_storeu_pd(p, x); }
inline void store1(double *p, v2d x) { _mm_store_sd(p, x); }
inline v2d add(v2d a, v2d b) { return _mm_add_pd(a, b); }
inline v2d sub(v2d a, v2d b) { return _mm_sub_pd(a, b); }
inline v2d mul(v2d a, v2d b) { return _mm_mul_pd(a, b); }
inline v2d div(v2d a, v2d b) { return _mm_div_pd(a, b); }
inline v2d least(v2d a, v2d b) { return _mm_min_pd(a, b); }
inline v2d most(v2d a, v2d b) { return _mm_max_pd(a, b); }
inline v2d lows(v2d a, v2d b) { return _mm_unpacklo_pd(a, b); }
inline v2d highs(v2d a, v2d b) { return _mm_unpackhi_pd(a, b); }
inline v2d turned(v2d a) { return _mm_shuffle_pd(a, a, 1); }
inline v2i bits(v2d a) { return _mm_castpd_si128(a); }
inline v2d number(v2i a) { return _mm_castsi128_pd(a); }
inline v2i addi(v2i a, v2i b) { return _mm_add_epi64(a, b); }
inline v2i subi(v2i a, v2i b) { return _mm_sub_epi64(a, b); }
inline v2i andi(v2i a, v2i b) { return _mm_and_si128(a, b); }
inline v2i xori(v2i a, v2i b) { return _mm_xor_si128(a, b); }
template <int n> inline v2i left(v2i a) { return _mm_slli_epi64(a, n); }
// the numbers of b where the integer q is odd, those of a elsewhere
inline v2d if_odd(v2i q, v2d a, v2d b) {
  const v2i o = _mm_cmpeq_epi32(_mm_and_si128(q, _mm_set1_epi64x(1)), _mm_set1_epi64x(1));
  const v2d m = _mm_castsi128_pd(_mm_shuffle_epi32(o, _MM_SHUFFLE(2, 2, 0, 0)));
  return _mm_or_pd(_mm_and_pd(m, b), _mm_andnot_pd(m, a));
}
// a >> 52, signed: as a number, and shifted back into the place of an exponent
inline v2d exponent(v2i a, v2i *back) {
  const v2i hi = _mm_srai_epi32(_mm_shuffle_epi32(a, _MM_SHUFFLE(3, 3, 3, 1)), 20);
  *back = _mm_slli_epi64(_mm_unpacklo_epi32(hi, _mm_setzero_si128()), 52);
  return _mm_cvtepi32_pd(hi);
}
#else
typedef float64x2_t v2d; typedef int64x2_t v2i;
inline v2d all(double x) { return vdupq_n_f64(x); }
inline v2i alli(long long x) { return vdupq_n_s64(x); }
inline v2d load(const double *p) { return vld1q_f64(p); }
inline void store(double *p, v2d x) { vst1q_f64(p, x); }
inline void store1(double *p, v2d x) { vst1q_lane_f64(p, x, 0); }
inline v2d add(v2d a, v2d b) { return vaddq_f64(a, b); }
inline v2d sub(v2d a, v2d b) { return vsubq_f64(a, b); }
inline v2d mul(v2d a, v2d b) { return vmulq_f64(a, b); }
inline v2d div(v2d a, v2d b) { return vdivq_f64(a, b); }
inline v2d least(v2d a, v2d b) { return vminq_f64(a, b); }
inline v2d most(v2d a, v2d b) { return vmaxq_f64(a, b); }
inline v2d lows(v2d a, v2d b) { return vzip1q_f64(a, b); }
inline v2d highs(v2d a, v2d b) { return vzip2q_f64(a, b); }
inline v2d turned(v2d a) { return vextq_f64(a, a, 1); }
inline v2i bits(v2d a) { return vreinterpretq_s64_f64(a); }
inline v2d number(v2i a) { return vreinterpretq_f64_s64(a); }
inline v2i addi(v2i a, v2i b) { return vaddq_s64(a, b); }
inline v2i subi(v2i a, v2i b) { return vsubq_s64(a, b); }
inline v2i andi(v2i a, v2i b) { return vandq_s64(a, b); }
inline v2i xori(v2i a, v2i b) { return veorq_s64(a, b); }
template <int n> inline v2i left(v2i a) { return vshlq_n_s64(a, n); }
inline v2d if_odd(v2i q, v2d a, v2d b) { return vbslq_f64(vtstq_s64(q, vdupq_n_s64(1)), b, a); }
inline v2d exponent(v2i a, v2i *back) {
  const v2i e = vshrq_n_s64(a, 52);
  *back = vshlq_n_s64(e, 52);
  return vcvtq_f64_s64(e);
}
#endif

inline v2d exp2d(v2d x) {
  x = least(most(x, all(-700.0)), all(700.0));
  const v2d magic = all(6755399441055744.0);
  const v2d t = add(mul(x, all(1.4426950408889634074)), magic);
  const v2d k = sub(t, magic);
  v2d r = sub(x, mul(k, all(6.93145751953125e-1)));
  r = sub(r, mul(k, all(1.42860682030941723212e-6)));
  static const double c[] = {1.0/6227020800.0, 1.0/479001600.0, 1.0/39916800.0, 1.0/3628800.0, 1.0/362880.0, 1.0/40320.0,
    1.0/5040.0, 1.0/720.0, 1.0/120.0, 1.0/24.0, 1.0/6.0, 0.5, 1.0, 1.0};
  v2d p = all(c[0]);
  for (int i = 1; i < 14; ++i) p = add(mul(p, r), all(c[i]));
  return number(addi(bits(p), left<52>(bits(t))));
}

// for positive, normal numbers
inline v2d log2d(v2d x) {
  const v2i b = bits(x);
  v2i eb;                                                                            // from sqrt(1/2)
  const v2d k = exponent(subi(b, alli(0x3FE6A09E667F3BCDLL)), &eb);
  const v2d m = number(subi(b, eb));                                                 // sqrt(1/2) to sqrt(2)
  const v2d one = all(1.0);
  const v2d f = div(sub(m, one), add(m, one));
  const v2d s = mul(f, f);
  static const double c[] = {1.0/21.0, 1.0/19.0, 1.0/17.0, 1.0/15.0, 1.0/13.0, 1.0/11.0, 1.0/9.0, 1.0/7.0, 0.2, 1.0/3.0};
  v2d p = all(c[0]);
  for (int i = 1; i < 10; ++i) p = add(mul(p, s), all(c[i]));
  const v2d f2 = add(f, f);
  const v2d l = add(f2, mul(f2, mul(p, s)));
  return add(add(l, mul(k, all(1.42860682030941723212e-6))), mul(k, all(6.93145751953125e-1)));
}

inline void sincos2d(v2d x, v2d *sn, v2d *cs) {
  const v2d magic = all(6755399441055744.0);
  const v2d t = add(mul(x, all(0.63661977236758134308)), magic);
  const v2d k = sub(t, magic);
  v2d r = sub(x, mul(k, all(1.57079632673412561417e+00)));
  r = sub(r, mul(k, all(6.07710050650619224932e-11)));
  const v2d z = mul(r, r);
  static const double S[] = {1.0/355687428096000.0, -1.0/1307674368000.0, 1.0/6227020800.0, -1.0/39916800.0, 1.0/362880.0, -1.0/5040.0, 1.0/120.0, -1.0/6.0};
  static const double C[] = {1.0/20922789888000.0, -1.0/87178291200.0, 1.0/479001600.0, -1.0/3628800.0, 1.0/40320.0, -1.0/720.0, 1.0/24.0, -0.5};
  v2d a = all(S[0]), b = all(C[0]);
  for (int i = 1; i < 8; ++i) {
    a = add(mul(a, z), all(S[i]));
    b = add(mul(b, z), all(C[i]));
  }
  a = add(r, mul(r, mul(z, a)));
  b = add(all(1.0), mul(z, b));
  const v2i q = bits(t);
  const v2d s = if_odd(q, a, b), c = if_odd(q, b, a);
  *sn = number(xori(bits(s), left<62>(andi(q, alli(2)))));
  *cs = number(xori(bits(c), left<62>(andi(addi(q, alli(1)), alli(2)))));
}
#endif

// y[i] = exp(x[i] * scale)
inline void exp_array(const double *x, double scale, double *y, int n) {
  int i = 0;
#if defined(FASIH_SIMD2)
  const v2d s = all(scale);
  for (; i + 2 <= n; i += 2) store(y + i, exp2d(mul(load(x + i), s)));
  if (i < n) { store1(y + i, exp2d(all(x[i] * scale))); ++i; }
#endif
  for (; i < n; ++i) y[i] = exp(x[i] * scale);
}

// y[i] = log(x[i]) / 2, x positive
inline void half_log_array(const double *x, double *y, int n) {
  int i = 0;
#if defined(FASIH_SIMD2)
  const v2d h = all(0.5), floor_ = all(1e-300);
  for (; i + 2 <= n; i += 2) store(y + i, mul(log2d(most(load(x + i), floor_)), h));
  if (i < n) { store1(y + i, mul(log2d(most(all(x[i]), floor_)), h)); ++i; }
#endif
  for (; i < n; ++i) y[i] = log(x[i]) / 2.0;
}

// out[i] = exp(in[i][0] / size) * (cos(in[i][1] / size), sin(in[i][1] / size))
inline void polar_array(const double (*in)[2], double size, double (*out)[2], int n) {
  for (int i = 0; i < n; ++i) {
#if defined(FASIH_SIMD2)
    const int j = i + 1 < n ? i + 1 : i;
    const v2d s = all(size), A = load(in[i]), B = load(in[j]);
    const v2d e = exp2d(div(lows(A, B), s));
    v2d sn, cs;
    sincos2d(div(highs(A, B), s), &sn, &cs);
    sn = mul(sn, e); cs = mul(cs, e);
    store(out[i], lows(cs, sn));
    if (j != i) store(out[j], highs(cs, sn));
    i = j;
#else
    const double e = exp(in[i][0] / size), a = in[i][1] / size;
    out[i][0] = e * cos(a); out[i][1] = e * sin(a);
#endif
  }
}

// one pass of a radix-2 transform over n complex numbers (pairs in p), blocks of 2*h, w the twiddle factors of the pass
inline void butterflies(double *p, size_t n, size_t h, const double *w) {
  for (size_t i = 0; i < n; i += 2 * h) {
    double *u = p + 2 * i, *v = u + 2 * h;
    for (size_t j = 0; j < 2 * h; j += 2) {
#if defined(FASIH_SIMD2)
      // (a + ib)(c + id): the sums with real and imaginary part side by side
      const v2d V = load(v + j), X = load(u + j), W = load(w + j);
      const v2i minus = bits(lows(all(-0.0), all(0.0)));
      const v2d Y = add(mul(V, lows(W, W)), number(xori(bits(mul(turned(V), highs(W, W))), minus)));
      store(u + j, add(X, Y));
      store(v + j, sub(X, Y));
#else
      const double c = w[j], d = w[j + 1], r = v[j] * c - v[j + 1] * d, m = v[j] * d + v[j + 1] * c;
      v[j] = u[j] - r; v[j + 1] = u[j + 1] - m; u[j] += r; u[j + 1] += m;
#endif
    }
  }
}
}
#endif
