// ARM, 32-bit floats: the packed matrix product. Each step reads the weights once and multiplies them by one lane for each
// row, with fewer loads than one per product; older in-order processors gain half as much speed again.
namespace fneural { namespace FN_ISA {

static void l_pack(int m, int k, const float* a, ptrdiff_t lda, void* q) {
  float* p = static_cast<float*>(q);
  if (m == 1) { __builtin_memcpy(p, a, sizeof(float) * size_t(k)); return; }
  const int S = m <= 4 ? 4 : 8;
  for (int r = 0; r < S; r += 4) {
    static const float none[4] = {0, 0, 0, 0};
    int i = 0;
    for (; i + 4 <= k; i += 4) {
      float32x4_t v[4];
      for (int j = 0; j < 4; ++j) v[j] = vld1q_f32(r + j < m ? a + (r + j) * lda + i : none);
      const float32x4x2_t t = vzipq_f32(v[0], v[2]), u = vzipq_f32(v[1], v[3]);
      const float32x4x2_t x = vzipq_f32(t.val[0], u.val[0]), y = vzipq_f32(t.val[1], u.val[1]);
      vst1q_f32(p + (i + 0) * S + r, x.val[0]);
      vst1q_f32(p + (i + 1) * S + r, x.val[1]);
      vst1q_f32(p + (i + 2) * S + r, y.val[0]);
      vst1q_f32(p + (i + 3) * S + r, y.val[1]);
    }
    for (; i < k; ++i) for (int j = 0; j < 4; ++j) p[i * S + r + j] = r + j < m ? a[(r + j) * lda + i] : 0.0f;
  }
}

template <bool HALF>
static inline float32x4_t l_weight(const uint8_t* B, int i) {
  return HALF ? V::load_half(reinterpret_cast<const uint16_t*>(B) + i).v : V::load(reinterpret_cast<const float*>(B) + i).v;
}
#if defined(__aarch64__)
#define FN_LANE(r, b, x, l) vfmaq_laneq_f32(r, b, x, l)
#else
#define FN_LANE(r, b, x, l) vmlaq_lane_f32(r, b, l < 2 ? vget_low_f32(x) : vget_high_f32(x), l & 1)
#endif

template <bool HALF>
static void l_one(int k, const float* a, const uint8_t* B, float32x4_t* y) {
  float32x4_t r[4][2];
  for (int j = 0; j < 4; ++j) r[j][0] = r[j][1] = vdupq_n_f32(0.0f);
  int i = 0;
  for (; i + 4 <= k; i += 4) {
    __builtin_prefetch(B + size_t(i + 48) * (HALF ? 16 : 32));
    const float32x4_t x = vld1q_f32(a + i);
#define FN_1(l) r[l][0] = FN_LANE(r[l][0], l_weight<HALF>(B, (i + l) * 8), x, l); r[l][1] = FN_LANE(r[l][1], l_weight<HALF>(B, (i + l) * 8 + 4), x, l);
    FN_1(0) FN_1(1) FN_1(2) FN_1(3)
#undef FN_1
  }
  for (; i < k; ++i)
    for (int p = 0; p < 2; ++p) r[0][p] = vmlaq_n_f32(r[0][p], l_weight<HALF>(B, i * 8 + 4 * p), a[i]);
  for (int p = 0; p < 2; ++p) y[p] = vaddq_f32(y[p], vaddq_f32(vaddq_f32(r[0][p], r[1][p]), vaddq_f32(r[2][p], r[3][p])));
}

template <int M, bool HALF>
static void l_many(int k, const float* a, const uint8_t* B, float32x4_t* y) {
  const int S = M <= 4 ? 4 : 8;
  float32x4_t r[8][2];
  for (int m = 0; m < M; ++m) for (int p = 0; p < 2; ++p) r[m][p] = y[2 * m + p];
  for (int i = 0; i < k; ++i) {
    const float32x4_t b0 = l_weight<HALF>(B, i * 8), b1 = l_weight<HALF>(B, i * 8 + 4), x = vld1q_f32(a + i * S);
#define FN_1(m, v, l) if (M > m) { r[m][0] = FN_LANE(r[m][0], b0, v, l); r[m][1] = FN_LANE(r[m][1], b1, v, l); }
    FN_1(0, x, 0) FN_1(1, x, 1) FN_1(2, x, 2) FN_1(3, x, 3)
    if (M > 4) {
      const float32x4_t z = vld1q_f32(a + i * S + 4);
      FN_1(4, z, 0) FN_1(5, z, 1) FN_1(6, z, 2) FN_1(7, z, 3)
    }
#undef FN_1
  }
  for (int m = 0; m < M; ++m) for (int p = 0; p < 2; ++p) y[2 * m + p] = r[m][p];
}

template <bool HALF>
static void l_pick(int m, int k, const float* a, const uint8_t* B, float32x4_t* y) {
  switch (m) {
#define FN_M(M) case M: return l_many<M, HALF>(k, a, B, y);
#if defined(__aarch64__)
    FN_M(8) FN_M(7) FN_M(6) FN_M(5)
#endif
    FN_M(4) FN_M(3) FN_M(2)
#undef FN_M
    default: return l_one<HALF>(k, a, B, y);
  }
}
static void l_gemm(int m, int k, const void* p, const void* B, bool half, const float* bias, bool first, float* y, ptrdiff_t ldy) {
  float32x4_t s[16];
  for (int i = 0; i < m; ++i)
    for (int j = 0; j < 2; ++j) s[2 * i + j] = vld1q_f32((first ? bias : y + i * ldy) + 4 * j);
  if (half) l_pick<true>(m, k, static_cast<const float*>(p), static_cast<const uint8_t*>(B), s);
  else l_pick<false>(m, k, static_cast<const float*>(p), static_cast<const uint8_t*>(B), s);
  for (int i = 0; i < m; ++i)
    for (int j = 0; j < 2; ++j) vst1q_f32(y + i * ldy + 4 * j, s[2 * i + j]);
}
#undef FN_LANE
}}  // namespace
