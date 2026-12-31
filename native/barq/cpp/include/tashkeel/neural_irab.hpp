#pragma once

#include "bit_fst.hpp"
#include "cpu_check.hpp"
#include "format.hpp"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <memory>
#include <vector>

#if defined(__AVX2__)
#include <immintrin.h>
#elif defined(__ARM_NEON)
#include <arm_neon.h>
#endif

namespace tashkeel {

struct NeuralIrabTokInput {
    uint32_t word_id;
    uint16_t hashes[4];
    uint8_t part_id;
    uint8_t pos_id;
    uint8_t hard_boundary; // 1 if start of a new hard sentence (BK_HARD or idx==0)
    uint8_t need_core;     // 1 iff the word has several readings to choose from
    uint8_t need_pron;     // 1 iff n>=2, last char is S_KAF/S_HEH, and any candidate has CF_SUFFIX
    float dense[48];
};

// One reading (inner vowelling) of a word, as the reading head sees it.
struct CoreCand {
    uint16_t core_h;   // compute_core_hash of the reading
    uint16_t pat;      // hash of its vowel pattern
    uint8_t vf;        // verb / passive / suffix bits
    uint8_t pos;       // part of speech
    float prior;       // score so far, relative to the best reading, in nats
    float lex;         // lexical score, relative to the best reading, in nats
};

struct NeuralIrabWorkspace {
    std::vector<float> core_q;    // [W, CORE_DIM], words with need_core only
    std::vector<float> h_cur;     // [L, D]
    std::vector<float> h_norm;    // [L, D]
    std::vector<float> qkv;       // [L, 2*D] (glru_in: [u_fwd, u_bwd, g_fwd, g_bwd])
    std::vector<float> attn_out;  // [L, D]   (glru_rec output / conv_pw out)
    std::vector<float> ffn_mid;   // [L, D_FF]
    std::vector<float> attn_sc;   // [L]      (per-token act scales)
    std::vector<uint8_t> act_u8;  // [L * max(D, D_FF)]
    std::vector<float> end_logp;  // [W, 15]
    std::vector<float> fam_logp;  // [W, 5]
    std::vector<float> tan_logp;  // [W, 2]
    std::vector<float> pron_logp; // [W, 4]
};

// BARQ-Lightning V8 (LightningBiIrab, NRAB version=2):
// Pure O(L) L2-resident Dilated Depthwise-Conv + Bidirectional Gated Linear Recurrence (Bi-GLRU)
// with tiled 4-token AVX2 INT8 GEMM (zero exp/tanh in backbone).
class NeuralIrabModel {
public:
    static constexpr size_t D_WORD = 32;
    static constexpr size_t D_HASH = 32;
    static constexpr size_t D_FEAT = 32;
    static constexpr size_t D_PART = 16;
    static constexpr size_t D_POS  = 16;
    static constexpr size_t D_FEAT_IN = 48 + D_PART + D_POS; // 80
    static constexpr size_t D_MODEL_V2 = D_WORD + D_HASH + D_FEAT; // 96
    static constexpr size_t D_REC_V2 = 48;
    static constexpr size_t CORE_DIM = 32;
    static constexpr size_t MAX_CHUNK = 256;
    static constexpr size_t CHUNK_STRIDE = 224;

    struct QuantLinear {
        size_t in_dim = 0;
        size_t out_dim = 0;
        const int8_t* w = nullptr;        // [out_dim, in_dim], values clamped to [-64, 63]
        const float* scale = nullptr;     // [out_dim]
        const int32_t* zp_sum = nullptr;  // [out_dim] = 128 * sum_k w[r, k]
        const float* bias = nullptr;      // [out_dim]
        const int8_t* packed = nullptr;   // the weights in the order of the AVX2 and dotprod kernels
    };

    struct Layer {
        const float* norm1_g = nullptr;
        const float* dw_conv_w = nullptr; // [CONV_K, D]
        const float* dw_conv_b = nullptr; // [D]
        QuantLinear conv_pw;              // D -> D
        const float* norm2_g = nullptr;
        QuantLinear glru_in;              // D -> 2*D ([u_fwd, u_bwd, g_fwd, g_bwd])
        QuantLinear glru_out;             // D -> D
        const float* norm3_g = nullptr;
        QuantLinear ffn_up;               // D -> D_FF
        QuantLinear ffn_down;             // D_FF -> D
        bool conv = true;                 // light layers leave out the convolution, the widening part, or both
        size_t ff = 0;                    // width of the widening part, 0 = none
    };

    void clear() {
        valid_ = false;
        layers_.clear();
        packed_.reset();
        wid_to_row_ = nullptr;
        w2r_bits_ = nullptr;
        w2r_super_ = nullptr;
        w2r_nz_ = nullptr;
        w2r_nz_count_ = 0;
        crf_trans_ = nullptr;
        core_emb_ = nullptr;
        hash_mask_ = 0;
    }

    bool valid() const { return valid_; }
    const float* crf_trans() const { return crf_trans_; }
    bool has_core() const { return core_emb_ != nullptr; }

    // Log-probabilities of the n readings of word number i.
    void score_cores(const NeuralIrabWorkspace& ws, size_t i, uint32_t word_id, const uint16_t* hashes, const CoreCand* c, int n, float* logp) const {
        const uint32_t key = core_letters_ ? (hashes[3] | (static_cast<uint32_t>(hashes[2]) << 16)) : word_id;
        const float* q = ws.core_q.data() + i * CORE_DIM;
        float lg[8];
        for (int k = 0; k < n; ++k) {
            const uint32_t row = core_row(key, c[k].core_h);
            int8_t ce[CORE_DIM];
            core_unpack(core_emb_ + static_cast<size_t>(row) * (CORE_DIM / 2u), ce);
            const float s = dot4(q, ce, core_scale_[0],
                                 pat_emb_ + static_cast<size_t>(c[k].pat & (CORE_PAT_ROWS - 1u)) * CORE_DIM, core_scale_[1],
                                 vf_emb_ + static_cast<size_t>(c[k].vf) * CORE_DIM, core_scale_[2],
                                 cpos_emb_ + static_cast<size_t>(c[k].pos & 15u) * CORE_DIM, core_scale_[3]);
            lg[k] = s + static_cast<float>(core_bias_[row]) * core_scale_[4] + core_scale_[5] * c[k].prior + core_scale_[6] * c[k].lex;
        }
        log_softmax_row(lg, logp, static_cast<size_t>(n));
    }

    bool init(const uint8_t* blob, size_t blob_size) {
        clear();
        if (!blob || blob_size < sizeof(NeuralIrabHeader)) return false;
        const auto* hdr = reinterpret_cast<const NeuralIrabHeader*>(blob);
        if (hdr->magic != NEURAL_IRAB_MAGIC || hdr->version != 2) return false;
        d_model_ = hdr->d_model;
        n_layers_ = hdr->n_layers;
        d_rec_ = hdr->n_heads;
        d_ff_ = hdr->d_ff;
        conv_k_ = hdr->conv_kernel;
        vocab_size_ = hdr->vocab_size;
        word_emb_rows_ = hdr->word_emb_rows;
        hash_buckets_ = hdr->hash_buckets;
        hash_mask_ = (hash_buckets_ > 0u && (hash_buckets_ & (hash_buckets_ - 1u)) == 0u)
                         ? static_cast<uint32_t>(hash_buckets_ - 1u)
                         : 0u;
        n_dense_ = hdr->n_dense_feat;

        if (d_model_ != D_MODEL_V2 || d_rec_ != D_REC_V2 || d_ff_ == 0 || d_ff_ > 4096u || (d_ff_ % 32) != 0) return false;
        if (conv_k_ != 5 || n_dense_ != 48 || n_layers_ == 0 || n_layers_ > 16u) return false;
        if (word_emb_rows_ == 0 || hash_buckets_ == 0) return false;

        uint64_t off = 64;
        const uint64_t blob_sz = static_cast<uint64_t>(blob_size);
        auto align64 = [](uint64_t x) -> uint64_t { return (x + 63ull) & ~uint64_t(63ull); };
        auto take = [&](uint64_t bytes) -> const uint8_t* {
            off = align64(off);
            if (off > blob_sz || bytes > blob_sz - off) return nullptr;
            const uint8_t* p = blob + static_cast<size_t>(off);
            off += bytes;
            return p;
        };
        auto take_f32 = [&](uint64_t cnt) -> const float* {
            return reinterpret_cast<const float*>(take(cnt * sizeof(float)));
        };
        auto take_ql = [&](QuantLinear& ql, size_t in_d, size_t out_d) -> bool {
            ql.in_dim = in_d;
            ql.out_dim = out_d;
            ql.w = reinterpret_cast<const int8_t*>(take(static_cast<uint64_t>(out_d) * in_d));
            ql.scale = take_f32(static_cast<uint64_t>(out_d));
            ql.zp_sum = reinterpret_cast<const int32_t*>(take(static_cast<uint64_t>(out_d) * sizeof(int32_t)));
            ql.bias = take_f32(static_cast<uint64_t>(out_d));
            return ql.w && ql.scale && ql.zp_sum && ql.bias;
        };

        if ((hdr->reserved & NRAB_FLAG_SPARSE_W2R) != 0u) {
            const auto* sh = reinterpret_cast<const SparseW2RHeader*>(take(sizeof(SparseW2RHeader)));
            if (!sh || static_cast<uint64_t>(sh->bitmap_words) * 64u < vocab_size_ ||
                static_cast<uint64_t>(sh->super_blocks) * 256u < vocab_size_) {
                clear();
                return false;
            }
            w2r_bits_ = reinterpret_cast<const uint64_t*>(take(static_cast<uint64_t>(sh->bitmap_words) * sizeof(uint64_t)));
            w2r_super_ = reinterpret_cast<const uint32_t*>(take(static_cast<uint64_t>(sh->super_blocks) * sizeof(uint32_t)));
            w2r_nz_ = reinterpret_cast<const uint16_t*>(take(static_cast<uint64_t>(sh->num_nonzero) * sizeof(uint16_t)));
            w2r_nz_count_ = sh->num_nonzero;
            wid_to_row_ = nullptr;
            if (!w2r_bits_ || !w2r_super_ || !w2r_nz_) {
                clear();
                return false;
            }
        } else {
            wid_to_row_ = reinterpret_cast<const uint16_t*>(take(static_cast<uint64_t>(vocab_size_) * sizeof(uint16_t)));
            if (!wid_to_row_) {
                clear();
                return false;
            }
        }
        const float* ws = take_f32(1);
        word_emb_ = reinterpret_cast<const int8_t*>(take(static_cast<uint64_t>(word_emb_rows_) * D_WORD));
        const float* hs = take_f32(1);
        hash_emb_ = reinterpret_cast<const int8_t*>(take(static_cast<uint64_t>(hash_buckets_) * D_HASH));
        part_emb_ = take_f32(32 * D_PART);
        pos_emb_  = take_f32(16 * D_POS);
        feat_w_   = take_f32(D_FEAT * D_FEAT_IN);
        feat_b_   = take_f32(D_FEAT);
        if (!ws || !word_emb_ || !hs || !hash_emb_ || !part_emb_ || !pos_emb_ || !feat_w_ || !feat_b_) {
            clear();
            return false;
        }
        word_emb_scale_ = *ws;
        hash_emb_scale_ = *hs;

        layers_.resize(n_layers_);
        for (size_t l = 0; l < n_layers_; ++l) {
            Layer& ly = layers_[l];
            ly.ff = d_ff_;
            if ((hdr->reserved & NRAB_FLAG_LAYERS) != 0u) {
                uint16_t v = 0;
                std::memcpy(&v, blob + NRAB_LAYERS_AT + 2u * l, 2);
                ly.conv = (v & NRAB_LAYER_NO_CONV) == 0u;
                ly.ff = v & static_cast<uint16_t>(~NRAB_LAYER_NO_CONV);
                if (ly.ff > d_ff_ || (ly.ff % 32) != 0) { clear(); return false; }
            }
            if (ly.conv) {
                ly.norm1_g = take_f32(d_model_);
                ly.dw_conv_w = take_f32(conv_k_ * d_model_);
                ly.dw_conv_b = take_f32(d_model_);
                if (!ly.norm1_g || !ly.dw_conv_w || !ly.dw_conv_b) { clear(); return false; }
                if (!take_ql(ly.conv_pw, d_model_, d_model_)) { clear(); return false; }
            }
            ly.norm2_g = take_f32(d_model_);
            if (!ly.norm2_g) { clear(); return false; }
            if (!take_ql(ly.glru_in, d_model_, 2 * d_model_)) { clear(); return false; }
            if (!take_ql(ly.glru_out, d_model_, d_model_)) { clear(); return false; }
            if (ly.ff == 0) continue;
            ly.norm3_g = take_f32(d_model_);
            if (!ly.norm3_g) { clear(); return false; }
            if (!take_ql(ly.ffn_up, d_model_, ly.ff)) { clear(); return false; }
            if (!take_ql(ly.ffn_down, ly.ff, d_model_)) { clear(); return false; }
        }

#if BARQ_PACKED
        size_t need = 0;
#if !defined(__AVX2__)
        if (dot_kind_ != 0) {
#else
        {
#endif
        auto each = [&](auto&& f) {
            for (Layer& ly : layers_) for (QuantLinear* q : {&ly.conv_pw, &ly.glru_in, &ly.glru_out, &ly.ffn_up, &ly.ffn_down}) if (q->w != nullptr) f(*q);
        };
        each([&](QuantLinear& q) { need += q.in_dim * q.out_dim; });
        packed_.reset(new PackedBlock[need / sizeof(PackedBlock)]);
        int8_t* at = packed_[0].b;
        each([&](QuantLinear& q) {
            pack_weights(q.w, q.in_dim, q.out_dim, at);
            q.packed = at;
            at += q.in_dim * q.out_dim;
        });
        }
#endif

        norm_final_g_ = take_f32(d_model_);
        w_end_  = take_f32(NUM_DIACRITICS * d_model_);
        b_end_  = take_f32(NUM_DIACRITICS);
        w_fam_  = take_f32(5 * d_model_);
        b_fam_  = take_f32(5);
        w_tan_  = take_f32(2 * d_model_);
        b_tan_  = take_f32(2);
        w_pron_ = take_f32(4 * d_model_);
        b_pron_ = take_f32(4);
        crf_trans_ = take_f32(NUM_DIACRITICS * NUM_DIACRITICS);

        if (!norm_final_g_ || !w_end_ || !b_end_ || !w_fam_ || !b_fam_ || !w_tan_ || !b_tan_ || !w_pron_ || !b_pron_ || !crf_trans_) {
            clear();
            return false;
        }
        if ((hdr->reserved & NRAB_FLAG_CORE) != 0u) {
            const uint32_t* rows = reinterpret_cast<const uint32_t*>(take(sizeof(uint32_t)));
            if (!rows || *rows == 0u || (*rows & (*rows - 1u)) != 0u) { clear(); return false; }
            core_mask_ = *rows - 1u;
            core_letters_ = (hdr->reserved & NRAB_FLAG_LETTERS) != 0u;
            core_scale_ = take_f32(7);   // four tables, bias, weights of the two priors
            w_core_ = take_f32(CORE_DIM * d_model_);
            b_core_ = take_f32(CORE_DIM);
            core_bias_ = reinterpret_cast<const int8_t*>(take(*rows));
            pat_emb_ = reinterpret_cast<const int8_t*>(take(static_cast<uint64_t>(CORE_PAT_ROWS) * CORE_DIM));
            vf_emb_ = reinterpret_cast<const int8_t*>(take(256u * CORE_DIM));
            cpos_emb_ = reinterpret_cast<const int8_t*>(take(16u * CORE_DIM));
            const uint8_t* ce = take(static_cast<uint64_t>(*rows) * (CORE_DIM / 2u));
            if (!core_scale_ || !w_core_ || !b_core_ || !core_bias_ || !pat_emb_ || !vf_emb_ || !cpos_emb_ || !ce) { clear(); return false; }
            core_emb_ = ce;
        }
        valid_ = true;
        return true;
    }

    void forward(const NeuralIrabTokInput* toks, size_t W, NeuralIrabWorkspace& ws) const {
        if (!valid_ || W == 0) return;
        ws.end_logp.resize(W * NUM_DIACRITICS);
        ws.fam_logp.resize(W * 5);
        ws.tan_logp.resize(W * 2);
        ws.pron_logp.resize(W * 4);
        if (has_core()) ws.core_q.resize(W * CORE_DIM);

        size_t s = 0;
        while (s < W) {
            size_t e = s + 1;
            while (e < W && !toks[e].hard_boundary) ++e;
            const size_t seg_len = e - s;
            if (seg_len <= MAX_CHUNK) {
                forward_segment(toks + s, seg_len, 0, seg_len, s, ws);
            } else {
                size_t cur = 0;
                while (cur < seg_len) {
                    size_t wlen = std::min<size_t>(MAX_CHUNK, seg_len - cur);
                    size_t keep_s = (cur == 0) ? 0 : (MAX_CHUNK - CHUNK_STRIDE) / 2;
                    size_t keep_e = (cur + wlen >= seg_len) ? wlen : (wlen - (MAX_CHUNK - CHUNK_STRIDE) / 2);
                    forward_segment(toks + s + cur, wlen, keep_s, keep_e, s + cur, ws);
                    if (cur + wlen >= seg_len) break;
                    cur += CHUNK_STRIDE;
                }
            }
            s = e;
        }
    }

private:
    uint32_t core_row(uint32_t key, uint16_t core_h) const {
        uint32_t h = key * 2654435761u + static_cast<uint32_t>(core_h) * 2246822519u;
        h ^= h >> 15;
        h *= 2654435769u;
        return (h >> 12) & core_mask_;
    }

    static inline void core_unpack(const uint8_t* p, int8_t* o) {
        for (size_t k = 0; k < CORE_DIM / 2u; ++k) {
            o[k] = static_cast<int8_t>(((p[k] & 15) ^ 8) - 8);
            o[k + CORE_DIM / 2u] = static_cast<int8_t>(((p[k] >> 4) ^ 8) - 8);
        }
    }

#if !defined(__AVX2__) && defined(__ARM_NEON)
    static inline float32x4_t neon_fma_f32(float32x4_t acc, float32x4_t a, float32x4_t b) {
#if defined(__aarch64__) || defined(__ARM_FEATURE_FMA)
        return vfmaq_f32(acc, a, b);
#else
        return vmlaq_f32(acc, a, b);
#endif
    }

    static inline float neon_hsum_f32(float32x4_t v) {
#if defined(__aarch64__)
        return vaddvq_f32(v);
#else
        float32x2_t s = vadd_f32(vget_low_f32(v), vget_high_f32(v));
        return vget_lane_f32(vpadd_f32(s, s), 0);
#endif
    }

    static inline float neon_hmax_f32(float32x4_t v) {
#if defined(__aarch64__)
        return vmaxvq_f32(v);
#else
        float32x2_t m = vmax_f32(vget_low_f32(v), vget_high_f32(v));
        return vget_lane_f32(vpmax_f32(m, m), 0);
#endif
    }

    static inline int16x8_t neon_vmlal_high_s8(int16x8_t p, int8x16_t x, int8x16_t w) {
#if defined(__aarch64__)
        return vmlal_high_s8(p, x, w);
#else
        return vmlal_s8(p, vget_high_s8(x), vget_high_s8(w));
#endif
    }

    static inline int32x4_t neon_vpaddq_s32(int32x4_t a, int32x4_t b) {
#if defined(__aarch64__)
        return vpaddq_s32(a, b);
#else
        return vcombine_s32(vpadd_s32(vget_low_s32(a), vget_high_s32(a)),
                            vpadd_s32(vget_low_s32(b), vget_high_s32(b)));
#endif
    }

    static inline int32x4_t neon_round_s32(float32x4_t v) {
#if defined(__aarch64__)
        return vcvtnq_s32_f32(v);
#else
        const float32x4_t adj = vbslq_f32(vcltq_f32(v, vdupq_n_f32(0.0f)),
                                          vdupq_n_f32(-0.5f), vdupq_n_f32(0.5f));
        return vcvtq_s32_f32(vaddq_f32(v, adj));
#endif
    }

    static inline int32x4_t neon_round_nonneg_s32(float32x4_t v) {
#if defined(__aarch64__)
        return vcvtnq_s32_f32(v);
#else
        return vcvtq_s32_f32(vaddq_f32(v, vdupq_n_f32(0.5f)));
#endif
    }
#endif

    // q . (a*sa + b*sb + c*sc + d*sd)
    static inline float dot4(const float* q, const int8_t* a, float sa, const int8_t* b, float sb,
                             const int8_t* c, float sc, const int8_t* d, float sd) {
#if defined(__AVX2__)
        __m256 ra = _mm256_setzero_ps(), rb = ra, rc = ra, rd = ra;
        for (size_t k = 0; k < CORE_DIM; k += 8) {
            const __m256 vq = _mm256_loadu_ps(q + k);
            auto cv = [](const int8_t* x) { return _mm256_cvtepi32_ps(_mm256_cvtepi8_epi32(_mm_loadl_epi64(reinterpret_cast<const __m128i*>(x)))); };
            ra = _mm256_fmadd_ps(vq, cv(a + k), ra);
            rb = _mm256_fmadd_ps(vq, cv(b + k), rb);
            rc = _mm256_fmadd_ps(vq, cv(c + k), rc);
            rd = _mm256_fmadd_ps(vq, cv(d + k), rd);
        }
        const __m256 h1 = _mm256_hadd_ps(ra, rb), h2 = _mm256_hadd_ps(rc, rd), h3 = _mm256_hadd_ps(h1, h2);
        __m128 v = _mm_add_ps(_mm256_castps256_ps128(h3), _mm256_extractf128_ps(h3, 1));
        v = _mm_mul_ps(v, _mm_setr_ps(sa, sb, sc, sd));
        v = _mm_hadd_ps(v, v);
        return _mm_cvtss_f32(_mm_hadd_ps(v, v));
#elif defined(__ARM_NEON)
        float32x4_t ra = vdupq_n_f32(0.0f), rb = ra, rc = ra, rd = ra;
        auto mla = [](float32x4_t r, float32x4_t q0, float32x4_t q1, const int8_t* x) {
            const int16x8_t w = vmovl_s8(vld1_s8(x));
            r = neon_fma_f32(r, q0, vcvtq_f32_s32(vmovl_s16(vget_low_s16(w))));
            return neon_fma_f32(r, q1, vcvtq_f32_s32(vmovl_s16(vget_high_s16(w))));
        };
        for (size_t k = 0; k < CORE_DIM; k += 8) {
            const float32x4_t q0 = vld1q_f32(q + k), q1 = vld1q_f32(q + k + 4);
            ra = mla(ra, q0, q1, a + k);
            rb = mla(rb, q0, q1, b + k);
            rc = mla(rc, q0, q1, c + k);
            rd = mla(rd, q0, q1, d + k);
        }
        return neon_hsum_f32(ra) * sa + neon_hsum_f32(rb) * sb + neon_hsum_f32(rc) * sc + neon_hsum_f32(rd) * sd;
#else
        float ra = 0.0f, rb = 0.0f, rc = 0.0f, rd = 0.0f;
        for (size_t k = 0; k < CORE_DIM; ++k) {
            ra += q[k] * static_cast<float>(a[k]);
            rb += q[k] * static_cast<float>(b[k]);
            rc += q[k] * static_cast<float>(c[k]);
            rd += q[k] * static_cast<float>(d[k]);
        }
        return ra * sa + rb * sb + rc * sc + rd * sd;
#endif
    }

    static inline float relu6_scalar(float x) {
        return x <= 0.0f ? 0.0f : (x >= 6.0f ? 6.0f : x);
    }

    static inline void relu6_inplace(float* x, size_t n) {
#if defined(__AVX2__)
        const __m256 z = _mm256_setzero_ps();
        const __m256 six = _mm256_set1_ps(6.0f);
        size_t i = 0;
        for (; i + 8 <= n; i += 8) {
            __m256 v = _mm256_loadu_ps(x + i);
            v = _mm256_min_ps(six, _mm256_max_ps(z, v));
            _mm256_storeu_ps(x + i, v);
        }
        const size_t rem = n - i;
        for (size_t j = 0; j < (rem & 7u); ++j) x[i + j] = relu6_scalar(x[i + j]);
#elif defined(__ARM_NEON)
        const float32x4_t z = vdupq_n_f32(0.0f);
        const float32x4_t six = vdupq_n_f32(6.0f);
        size_t i = 0;
        for (; i + 4 <= n; i += 4) {
            float32x4_t v = vld1q_f32(x + i);
            v = vminq_f32(six, vmaxq_f32(z, v));
            vst1q_f32(x + i, v);
        }
        for (; i < n; ++i) x[i] = relu6_scalar(x[i]);
#else
        for (size_t i = 0; i < n; ++i) x[i] = relu6_scalar(x[i]);
#endif
    }

    static inline void rmsnorm_batch(const float* X, const float* g, float* Y, size_t L, size_t D) {
#if defined(__AVX2__)
        for (size_t t = 0; t < L; ++t) {
            const float* x = X + t * D;
            float* y = Y + t * D;
            __m256 acc = _mm256_setzero_ps();
            for (size_t i = 0; i < D; i += 8) {
                __m256 v = _mm256_loadu_ps(x + i);
                acc = _mm256_fmadd_ps(v, v, acc);
            }
            __m128 lo = _mm256_castps256_ps128(acc);
            __m128 hi = _mm256_extractf128_ps(acc, 1);
            __m128 s = _mm_add_ps(lo, hi);
            s = _mm_hadd_ps(s, s);
            s = _mm_hadd_ps(s, s);
            float ss = _mm_cvtss_f32(s);
            __m256 vinv = _mm256_set1_ps(1.0f / std::sqrt(ss / static_cast<float>(D) + 1e-5f));
            for (size_t i = 0; i < D; i += 8) {
                __m256 v = _mm256_loadu_ps(x + i);
                __m256 vg = _mm256_loadu_ps(g + i);
                _mm256_storeu_ps(y + i, _mm256_mul_ps(_mm256_mul_ps(v, vinv), vg));
            }
        }
#elif defined(__ARM_NEON)
        for (size_t t = 0; t < L; ++t) {
            const float* x = X + t * D;
            float* y = Y + t * D;
            float32x4_t acc = vdupq_n_f32(0.0f);
            for (size_t i = 0; i < D; i += 4) {
                float32x4_t v = vld1q_f32(x + i);
                acc = neon_fma_f32(acc, v, v);
            }
            float ss = neon_hsum_f32(acc);
            float32x4_t vinv = vdupq_n_f32(1.0f / std::sqrt(ss / static_cast<float>(D) + 1e-5f));
            for (size_t i = 0; i < D; i += 4) {
                float32x4_t v = vld1q_f32(x + i);
                float32x4_t vg = vld1q_f32(g + i);
                vst1q_f32(y + i, vmulq_f32(vmulq_f32(v, vinv), vg));
            }
        }
#else
        for (size_t t = 0; t < L; ++t) {
            const float* x = X + t * D;
            float* y = Y + t * D;
            float ss = 0.0f;
            for (size_t i = 0; i < D; ++i) ss += x[i] * x[i];
            float inv = 1.0f / std::sqrt(ss / static_cast<float>(D) + 1e-5f);
            for (size_t i = 0; i < D; ++i) y[i] = x[i] * inv * g[i];
        }
#endif
    }

    static inline float fast_exp_neg(float x) {
        if (x < -18.0f) return 0.0f;
        const float kf = std::floor(x * 1.4426950408889634f + 0.5f);
        const int32_t k = static_cast<int32_t>(kf);
        const float r = x - kf * 0.6931471805599453f;
        float p = 1.0f + r * (1.0f + r * (0.5f + r * (0.16666667f + r * 0.041666668f)));
        int32_t bits = 0;
        std::memcpy(&bits, &p, sizeof(bits));
        bits += static_cast<int32_t>(static_cast<uint32_t>(k) << 23);
        std::memcpy(&p, &bits, sizeof(p));
        return p;
    }

    static inline float fast_log_ge1(float x) {
        if (!(x > 1.0f)) return 0.0f;
        uint32_t bits = 0;
        std::memcpy(&bits, &x, sizeof(bits));
        int32_t exp_val = static_cast<int32_t>((bits >> 23) & 0xFFu) - 127;
        bits = (bits & 0x007FFFFFu) | 0x3F800000u;
        float m = 1.0f;
        std::memcpy(&m, &bits, sizeof(m));
        if (m >= 1.41421356f) {
            m *= 0.5f;
            ++exp_val;
        }
        const float u = (m - 1.0f) / (m + 1.0f);
        const float u2 = u * u;
        const float poly = 1.0f + u2 * (0.33333334f + u2 * (0.20000000f + u2 * 0.14285715f));
        return static_cast<float>(exp_val) * 0.69314718f + 2.0f * u * poly;
    }

    static inline void log_softmax_row(const float* logits, float* out, size_t C) {
        if (C == 2) {
            const float mx = (logits[0] >= logits[1]) ? logits[0] : logits[1];
            const float mn = (logits[0] >= logits[1]) ? logits[1] : logits[0];
            const float lse = mx + fast_log_ge1(1.0f + fast_exp_neg(mn - mx));
            out[0] = logits[0] - lse;
            out[1] = logits[1] - lse;
            return;
        }
        float mx = logits[0];
        for (size_t i = 1; i < C; ++i) if (logits[i] > mx) mx = logits[i];
        float sum = 0.0f;
        for (size_t i = 0; i < C; ++i) sum += fast_exp_neg(logits[i] - mx);
        const float lse = mx + fast_log_ge1(sum);
        for (size_t i = 0; i < C; ++i) out[i] = logits[i] - lse;
    }

    static inline void rmsnorm_quantize_u8(const float* X, const float* g, uint8_t* X_u8, float* act_scale,
                                           size_t L, size_t D) {
        alignas(32) float yn_buf[128];
#if defined(__AVX2__)
        const __m256 abs_mask = _mm256_castsi256_ps(_mm256_set1_epi32(0x7FFFFFFF));
        const __m256i perm = _mm256_setr_epi32(0, 4, 1, 5, 2, 6, 3, 7);

        for (size_t t = 0; t < L; ++t) {
            const float* x = X + t * D;
            uint8_t* xu = X_u8 + t * D;
            __m256 acc = _mm256_setzero_ps();
            for (size_t k = 0; k < D; k += 8) {
                __m256 v = _mm256_loadu_ps(x + k);
                acc = _mm256_fmadd_ps(v, v, acc);
            }
            __m128 lo = _mm256_castps256_ps128(acc);
            __m128 hi = _mm256_extractf128_ps(acc, 1);
            __m128 s = _mm_add_ps(lo, hi);
            s = _mm_hadd_ps(s, s);
            s = _mm_hadd_ps(s, s);
            const float inv_rms = 1.0f / std::sqrt(_mm_cvtss_f32(s) / static_cast<float>(D) + 1e-5f);
            const __m256 vinv_rms = _mm256_set1_ps(inv_rms);

            __m256 vmax = _mm256_setzero_ps();
            for (size_t k = 0; k < D; k += 8) {
                __m256 yn = _mm256_mul_ps(_mm256_mul_ps(_mm256_loadu_ps(x + k), vinv_rms), _mm256_loadu_ps(g + k));
                _mm256_store_ps(yn_buf + k, yn);
                vmax = _mm256_max_ps(vmax, _mm256_and_ps(yn, abs_mask));
            }
            __m128 m4 = _mm_max_ps(_mm256_castps256_ps128(vmax), _mm256_extractf128_ps(vmax, 1));
            m4 = _mm_max_ps(m4, _mm_shuffle_ps(m4, m4, _MM_SHUFFLE(1, 0, 3, 2)));
            m4 = _mm_max_ps(m4, _mm_shuffle_ps(m4, m4, _MM_SHUFFLE(2, 3, 0, 1)));
            float max_abs = _mm_cvtss_f32(m4);
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 128, D);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            const __m256 vinv = _mm256_set1_ps(127.0f / max_abs);
            for (size_t k = 0; k < D; k += 32) {
                __m256i q0 = _mm256_cvtps_epi32(_mm256_mul_ps(_mm256_load_ps(yn_buf + k + 0),  vinv));
                __m256i q1 = _mm256_cvtps_epi32(_mm256_mul_ps(_mm256_load_ps(yn_buf + k + 8),  vinv));
                __m256i q2 = _mm256_cvtps_epi32(_mm256_mul_ps(_mm256_load_ps(yn_buf + k + 16), vinv));
                __m256i q3 = _mm256_cvtps_epi32(_mm256_mul_ps(_mm256_load_ps(yn_buf + k + 24), vinv));
                __m256i packed = _mm256_xor_si256(_mm256_packs_epi16(_mm256_packs_epi32(q0, q1), _mm256_packs_epi32(q2, q3)), _mm256_set1_epi8(-128));
                _mm256_storeu_si256(reinterpret_cast<__m256i*>(xu + k), _mm256_permutevar8x32_epi32(packed, perm));
            }
        }
#elif defined(__ARM_NEON)
        const float32x4_t zero = vdupq_n_f32(0.0f);
        const int32x4_t i_min = vdupq_n_s32(-128), i_max = vdupq_n_s32(127), i_off = vdupq_n_s32(128);
        for (size_t t = 0; t < L; ++t) {
            const float* x = X + t * D;
            uint8_t* xu = X_u8 + t * D;
            float32x4_t acc = zero;
            for (size_t k = 0; k < D; k += 4) {
                float32x4_t v = vld1q_f32(x + k);
                acc = neon_fma_f32(acc, v, v);
            }
            const float inv_rms = 1.0f / std::sqrt(neon_hsum_f32(acc) / static_cast<float>(D) + 1e-5f);
            const float32x4_t vinv_rms = vdupq_n_f32(inv_rms);
            float32x4_t vmax = zero;
            for (size_t k = 0; k < D; k += 4) {
                float32x4_t yn = vmulq_f32(vmulq_f32(vld1q_f32(x + k), vinv_rms), vld1q_f32(g + k));
                vst1q_f32(yn_buf + k, yn);
                vmax = vmaxq_f32(vmax, vabsq_f32(yn));
            }
            float max_abs = neon_hmax_f32(vmax);
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 128, D);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            const float32x4_t vinv = vdupq_n_f32(127.0f / max_abs);
            for (size_t k = 0; k < D; k += 8) {
                int32x4_t q0 = neon_round_s32(vmulq_f32(vld1q_f32(yn_buf + k + 0), vinv));
                int32x4_t q1 = neon_round_s32(vmulq_f32(vld1q_f32(yn_buf + k + 4), vinv));
                q0 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, q0)), i_off);
                q1 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, q1)), i_off);
                vst1_u8(xu + k, vqmovun_s16(vcombine_s16(vqmovn_s32(q0), vqmovn_s32(q1))));
            }
        }
#else
        for (size_t t = 0; t < L; ++t) {
            const float* x = X + t * D;
            uint8_t* xu = X_u8 + t * D;
            float ss = 0.0f;
            for (size_t k = 0; k < D; ++k) ss += x[k] * x[k];
            const float inv_rms = 1.0f / std::sqrt(ss / static_cast<float>(D) + 1e-5f);
            float max_abs = 0.0f;
            for (size_t k = 0; k < D; ++k) {
                float yn = (x[k] * inv_rms) * g[k];
                yn_buf[k] = yn;
                float a = std::fabs(yn);
                if (a > max_abs) max_abs = a;
            }
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 128, D);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            const float inv = 127.0f / max_abs;
            for (size_t k = 0; k < D; ++k) {
                int q = static_cast<int>(std::lrintf(yn_buf[k] * inv));
                if (q < -128) q = -128;
                else if (q > 127) q = 127;
                xu[k] = static_cast<uint8_t>(q + 128);
            }
        }
#endif
    }

#if defined(__AVX2__)
    static inline __m128 hsum4_ps(__m256 a0, __m256 a1, __m256 a2, __m256 a3) {
        __m256 s01 = _mm256_hadd_ps(a0, a1);
        __m256 s23 = _mm256_hadd_ps(a2, a3);
        __m256 s0123 = _mm256_hadd_ps(s01, s23);
        return _mm_add_ps(_mm256_castps256_ps128(s0123), _mm256_extractf128_ps(s0123, 1));
    }
#endif

    // out = (weights x input) * scale + bias, added to Y or stored there. The inputs of the layers that follow a ReLU
    // cannot be negative (NONNEG): the AVX2 build has them as 0..127, everything else is stored with an offset of 128.
#if BARQ_DOT
    static inline const int dot_kind_ = dot_kind();
#endif
#if BARQ_PACKED
    // The weights stand in blocks of 32 outputs: four neighbouring inputs of output 0, of output 1, and so on. Sums
    // stay in their lanes, so there is nothing to add up across a register.
    static constexpr size_t BLOCK = 32;
    static void pack_weights(const int8_t* w, size_t in_d, size_t out_d, int8_t* o) {
        for (size_t r = 0; r < out_d; r += BLOCK) {
            for (size_t k = 0; k < in_d; k += 4) {
                for (size_t q = 0; q < BLOCK; ++q, o += 4) std::memcpy(o, w + (r + q) * in_d + k, 4);
            }
        }
    }
#endif
#if BARQ_PACKED && !defined(__AVX2__)
    // ARM64 with dotprod: 32 outputs of one or two words at a time, every sum four products per instruction
    // (clang before 16, as in NDK 25, has no ".arch_extension dotprod": there the function itself is given the instruction)
#if defined(__clang__) && __clang_major__ < 16
#define BARQ_DOT_FN __attribute__((target("dotprod")))
#else
#define BARQ_DOT_FN
#endif
    template <size_t T>
    BARQ_DOT_FN static inline void qlinear_dot(const QuantLinear& ql, const uint8_t* x, const float* sc, float* Y, bool accumulate) {
        const size_t in_d = ql.in_dim, out_d = ql.out_dim;
        const uint8x16_t flip = vdupq_n_u8(128);
        const int8_t* w = ql.packed;
#if defined(__clang__) && __clang_major__ < 16
#define BARQ_SDOT(a, w, x, lane) __asm__("sdot %0.4s, %1.16b, %2.4b[" #lane "]" : "+w"(a) : "w"(w), "w"(x))
#elif defined(__clang__)
#define BARQ_SDOT(a, w, x, lane) __asm__(".arch_extension dotprod\n\tsdot %0.4s, %1.16b, %2.4b[" #lane "]" : "+w"(a) : "w"(w), "w"(x))
#else
#define BARQ_SDOT(a, w, x, lane) __asm__(".arch armv8.2-a+dotprod\n\tsdot %0.4s, %1.16b, %2.4b[" #lane "]" : "+w"(a) : "w"(w), "w"(x))
#endif
#define BARQ_EIGHT(f) f(0) f(1) f(2) f(3) f(4) f(5) f(6) f(7)
        for (size_t r = 0; r < out_d; r += BLOCK) {
#define BARQ_ZERO(i) int32x4_t a##i = vdupq_n_s32(0), b##i = a##i;
            BARQ_EIGHT(BARQ_ZERO)
#undef BARQ_ZERO
            for (size_t k = 0; k < in_d; k += 16, w += 4 * 4 * BLOCK) {
                const int8x16_t x0 = vreinterpretq_s8_u8(veorq_u8(vld1q_u8(x + k), flip));
                const int8x16_t x1 = T == 2 ? vreinterpretq_s8_u8(veorq_u8(vld1q_u8(x + (T - 1) * in_d + k), flip)) : x0;
#define BARQ_LANE0(i) { const int8x16_t v = vld1q_s8(w + 16 * i); BARQ_SDOT(a##i, v, x0, 0); if (T == 2) BARQ_SDOT(b##i, v, x1, 0); }
#define BARQ_LANE1(i) { const int8x16_t v = vld1q_s8(w + 128 + 16 * i); BARQ_SDOT(a##i, v, x0, 1); if (T == 2) BARQ_SDOT(b##i, v, x1, 1); }
#define BARQ_LANE2(i) { const int8x16_t v = vld1q_s8(w + 256 + 16 * i); BARQ_SDOT(a##i, v, x0, 2); if (T == 2) BARQ_SDOT(b##i, v, x1, 2); }
#define BARQ_LANE3(i) { const int8x16_t v = vld1q_s8(w + 384 + 16 * i); BARQ_SDOT(a##i, v, x0, 3); if (T == 2) BARQ_SDOT(b##i, v, x1, 3); }
                BARQ_EIGHT(BARQ_LANE0)
                BARQ_EIGHT(BARQ_LANE1)
                BARQ_EIGHT(BARQ_LANE2)
                BARQ_EIGHT(BARQ_LANE3)
#undef BARQ_LANE0
#undef BARQ_LANE1
#undef BARQ_LANE2
#undef BARQ_LANE3
            }
            auto put = [&](size_t o, float* y, float act, int32x4_t d) {
                float32x4_t base = vld1q_f32(ql.bias + o);
                if (accumulate) base = vaddq_f32(base, vld1q_f32(y + o));
                vst1q_f32(y + o, vfmaq_f32(base, vcvtq_f32_s32(d), vmulq_f32(vdupq_n_f32(act), vld1q_f32(ql.scale + o))));
            };
#define BARQ_PUT(i) { put(r + 4 * i, Y, sc[0], a##i); if (T == 2) put(r + 4 * i, Y + out_d, sc[T - 1], b##i); }
            BARQ_EIGHT(BARQ_PUT)
#undef BARQ_PUT
#undef BARQ_EIGHT
#undef BARQ_SDOT
        }
    }
#endif
#if defined(__AVX2__)

    static inline __m256i four(const uint8_t* p) {
        int32_t v;
        std::memcpy(&v, p, 4);
        return _mm256_set1_epi32(v);
    }

#if BARQ_DOT
    // acc += four products (input 0..255 x weight) per lane, exact, in one instruction. Written as assembler text so that
    // the rest of the build needs no flag for it; only processors for which dot_kind() says so get here.
    template <int KIND>
    static inline __m256i dot(__m256i acc, __m256i p, const __m256i* v) {
        if (KIND == 1) __asm__("%{vex%} vpdpbusd %2, %1, %0" : "+x"(acc) : "x"(p), "m"(*v));
        else __asm__("%{evex%} vpdpbusd %2, %1, %0" : "+x"(acc) : "x"(p), "m"(*v));
        return acc;
    }
#endif

    // KIND 0: AVX2 only; 1 and 2: the processor has the dot product instruction (AVX-VNNI, AVX512-VNNI). Same numbers.
    template <bool NONNEG, size_t T, int KIND>
    static inline void qlinear_tokens(const QuantLinear& ql, const uint8_t* x, const float* sc, float* Y, bool accumulate) {
        const size_t in_d = ql.in_dim, out_d = ql.out_dim;
        const __m256i ones = _mm256_set1_epi16(1);
        const int8_t* w = ql.packed;
        for (size_t r = 0; r < out_d; r += BLOCK) {
            // named, not arrays, so that every compiler keeps them in registers
            __m256i a0 = _mm256_setzero_si256(), a1 = a0, a2 = a0, a3 = a0, b0 = a0, b1 = a0, b2 = a0, b3 = a0;
            const __m256i* v = reinterpret_cast<const __m256i*>(w);
            const uint8_t* x1 = x + in_d;
#if BARQ_DOT
            if (KIND != 0) {
                for (size_t k = 0; k < in_d; k += 4, v += 4) {
                    const __m256i p = four(x + k);
                    a0 = dot<KIND>(a0, p, v); a1 = dot<KIND>(a1, p, v + 1); a2 = dot<KIND>(a2, p, v + 2); a3 = dot<KIND>(a3, p, v + 3);
                    if (T == 2) {
                        const __m256i q = four(x1 + k);
                        b0 = dot<KIND>(b0, q, v); b1 = dot<KIND>(b1, q, v + 1); b2 = dot<KIND>(b2, q, v + 2); b3 = dot<KIND>(b3, q, v + 3);
                    }
                }
            } else
#endif
            if (NONNEG) {      // 4 x 127 x 64 fits 16 bits
                for (size_t k = 0; k < in_d; k += 8, v += 8) {
                    const __m256i p = four(x + k), q = four(x + k + 4);
                    a0 = _mm256_add_epi32(a0, _mm256_madd_epi16(_mm256_add_epi16(_mm256_maddubs_epi16(p, v[0]), _mm256_maddubs_epi16(q, v[4])), ones));
                    a1 = _mm256_add_epi32(a1, _mm256_madd_epi16(_mm256_add_epi16(_mm256_maddubs_epi16(p, v[1]), _mm256_maddubs_epi16(q, v[5])), ones));
                    a2 = _mm256_add_epi32(a2, _mm256_madd_epi16(_mm256_add_epi16(_mm256_maddubs_epi16(p, v[2]), _mm256_maddubs_epi16(q, v[6])), ones));
                    a3 = _mm256_add_epi32(a3, _mm256_madd_epi16(_mm256_add_epi16(_mm256_maddubs_epi16(p, v[3]), _mm256_maddubs_epi16(q, v[7])), ones));
                    if (T == 2) {
                        const __m256i r1 = four(x1 + k), s1 = four(x1 + k + 4);
                        b0 = _mm256_add_epi32(b0, _mm256_madd_epi16(_mm256_add_epi16(_mm256_maddubs_epi16(r1, v[0]), _mm256_maddubs_epi16(s1, v[4])), ones));
                        b1 = _mm256_add_epi32(b1, _mm256_madd_epi16(_mm256_add_epi16(_mm256_maddubs_epi16(r1, v[1]), _mm256_maddubs_epi16(s1, v[5])), ones));
                        b2 = _mm256_add_epi32(b2, _mm256_madd_epi16(_mm256_add_epi16(_mm256_maddubs_epi16(r1, v[2]), _mm256_maddubs_epi16(s1, v[6])), ones));
                        b3 = _mm256_add_epi32(b3, _mm256_madd_epi16(_mm256_add_epi16(_mm256_maddubs_epi16(r1, v[3]), _mm256_maddubs_epi16(s1, v[7])), ones));
                    }
                }
            } else {
                for (size_t k = 0; k < in_d; k += 4, v += 4) {
                    const __m256i p = four(x + k);
                    a0 = _mm256_add_epi32(a0, _mm256_madd_epi16(_mm256_maddubs_epi16(p, v[0]), ones));
                    a1 = _mm256_add_epi32(a1, _mm256_madd_epi16(_mm256_maddubs_epi16(p, v[1]), ones));
                    a2 = _mm256_add_epi32(a2, _mm256_madd_epi16(_mm256_maddubs_epi16(p, v[2]), ones));
                    a3 = _mm256_add_epi32(a3, _mm256_madd_epi16(_mm256_maddubs_epi16(p, v[3]), ones));
                    if (T == 2) {
                        const __m256i q = four(x1 + k);
                        b0 = _mm256_add_epi32(b0, _mm256_madd_epi16(_mm256_maddubs_epi16(q, v[0]), ones));
                        b1 = _mm256_add_epi32(b1, _mm256_madd_epi16(_mm256_maddubs_epi16(q, v[1]), ones));
                        b2 = _mm256_add_epi32(b2, _mm256_madd_epi16(_mm256_maddubs_epi16(q, v[2]), ones));
                        b3 = _mm256_add_epi32(b3, _mm256_madd_epi16(_mm256_maddubs_epi16(q, v[3]), ones));
                    }
                }
            }
            auto put = [&](size_t o, float* y, float act, __m256i d) {
                if (!NONNEG) d = _mm256_sub_epi32(d, _mm256_loadu_si256(reinterpret_cast<const __m256i*>(ql.zp_sum + o)));
                __m256 base = _mm256_loadu_ps(ql.bias + o);
                if (accumulate) base = _mm256_add_ps(base, _mm256_loadu_ps(y + o));
                _mm256_storeu_ps(y + o, _mm256_fmadd_ps(_mm256_cvtepi32_ps(d), _mm256_mul_ps(_mm256_set1_ps(act), _mm256_loadu_ps(ql.scale + o)), base));
            };
            put(r, Y, sc[0], a0); put(r + 8, Y, sc[0], a1); put(r + 16, Y, sc[0], a2); put(r + 24, Y, sc[0], a3);
            if (T == 2) {
                float* y1 = Y + out_d;
                put(r, y1, sc[1], b0); put(r + 8, y1, sc[1], b1); put(r + 16, y1, sc[1], b2); put(r + 24, y1, sc[1], b3);
            }
            w += BLOCK * in_d;
        }
    }

    template <bool NONNEG, int KIND>
    static inline void qlinear_all(const QuantLinear& ql, float* Y, size_t L, const NeuralIrabWorkspace& ws, bool accumulate) {
        const size_t in_d = ql.in_dim, out_d = ql.out_dim;
        size_t t = 0;
        for (; t + 2 <= L; t += 2) qlinear_tokens<NONNEG, 2, KIND>(ql, ws.act_u8.data() + t * in_d, ws.attn_sc.data() + t, Y + t * out_d, accumulate);
        if (t < L) qlinear_tokens<NONNEG, 1, KIND>(ql, ws.act_u8.data() + t * in_d, ws.attn_sc.data() + t, Y + t * out_d, accumulate);
    }
#endif

    template <bool NONNEG>
    static inline void qlinear_batch_preq(const QuantLinear& ql, float* Y, size_t L, NeuralIrabWorkspace& ws, bool accumulate) {
#if defined(__AVX2__)
#if BARQ_DOT
        if (dot_kind_ == 1) return qlinear_all<NONNEG, 1>(ql, Y, L, ws, accumulate);
        if (dot_kind_ == 2) return qlinear_all<NONNEG, 2>(ql, Y, L, ws, accumulate);
#endif
        qlinear_all<NONNEG, 0>(ql, Y, L, ws, accumulate);
#elif defined(__ARM_NEON)
        const size_t in_d = ql.in_dim, out_d = ql.out_dim;
#if BARQ_PACKED
        if (dot_kind_ != 0) {
            size_t t = 0;
            for (; t + 2 <= L; t += 2) qlinear_dot<2>(ql, ws.act_u8.data() + t * in_d, ws.attn_sc.data() + t, Y + t * out_d, accumulate);
            if (t < L) qlinear_dot<1>(ql, ws.act_u8.data() + t * in_d, ws.attn_sc.data() + t, Y + t * out_d, accumulate);
            return;
        }
#endif
        const uint8x16_t flip = vdupq_n_u8(128);
        for (size_t t = 0; t < L; ++t) {
            const uint8_t* xt = ws.act_u8.data() + t * in_d;
            const float32x4_t st = vdupq_n_f32(ws.attn_sc[t]);
            float* yt = Y + t * out_d;
            for (size_t r = 0; r < out_d; r += 4) {
                int32x4_t a[4];
                for (auto& v : a) v = vdupq_n_s32(0);
                for (size_t k = 0; k < in_d; k += 32) {
                    const int8x16_t x0 = vreinterpretq_s8_u8(veorq_u8(vld1q_u8(xt + k), flip));
                    const int8x16_t x1 = vreinterpretq_s8_u8(veorq_u8(vld1q_u8(xt + k + 16), flip));
                    for (size_t q = 0; q < 4; ++q) {      // 4 x 127 x 64 fits 16 bits
                        const int8_t* w = ql.w + (r + q) * in_d + k;
                        const int8x16_t w0 = vld1q_s8(w), w1 = vld1q_s8(w + 16);
                        int16x8_t p = vmull_s8(vget_low_s8(x0), vget_low_s8(w0));
                        p = neon_vmlal_high_s8(p, x0, w0);
                        p = vmlal_s8(p, vget_low_s8(x1), vget_low_s8(w1));
                        p = neon_vmlal_high_s8(p, x1, w1);
                        a[q] = vpadalq_s16(a[q], p);
                    }
                }
                const int32x4_t sum = neon_vpaddq_s32(neon_vpaddq_s32(a[0], a[1]), neon_vpaddq_s32(a[2], a[3]));
                float32x4_t base = vld1q_f32(ql.bias + r);
                if (accumulate) base = vaddq_f32(base, vld1q_f32(yt + r));
                vst1q_f32(yt + r, neon_fma_f32(base, vcvtq_f32_s32(sum), vmulq_f32(st, vld1q_f32(ql.scale + r))));
            }
        }
#else
        const size_t in_d = ql.in_dim, out_d = ql.out_dim;
        for (size_t t = 0; t < L; ++t) {
            const uint8_t* xt = ws.act_u8.data() + t * in_d;
            const float st = ws.attn_sc[t];
            float* yt = Y + t * out_d;
            for (size_t r = 0; r < out_d; ++r) {
                const int8_t* wr = ql.w + r * in_d;
                int32_t acc = 0;
                for (size_t k = 0; k < in_d; ++k) {
                    acc += static_cast<int32_t>(xt[k]) * static_cast<int32_t>(wr[k]);
                }
                float v = static_cast<float>(acc - ql.zp_sum[r]) * (st * ql.scale[r]) + ql.bias[r];
                yt[r] = accumulate ? yt[r] + v : v;
            }
        }
#endif
    }

    static inline void relu6_quantize_u8(const float* X, size_t L, size_t in_d, uint8_t* X_u8, float* act_scale) {
#if defined(__AVX2__)
        const __m256 z = _mm256_setzero_ps();
        const __m256 six = _mm256_set1_ps(6.0f);
        const __m256i perm = _mm256_setr_epi32(0, 4, 1, 5, 2, 6, 3, 7);

        for (size_t t = 0; t < L; ++t) {
            const float* x = X + t * in_d;
            uint8_t* xu = X_u8 + t * in_d;
            __m256 vmax = z;
            for (size_t k = 0; k < in_d; k += 8) {
                __m256 v = _mm256_min_ps(six, _mm256_max_ps(z, _mm256_loadu_ps(x + k)));
                vmax = _mm256_max_ps(vmax, v);
            }
            __m128 m4 = _mm_max_ps(_mm256_castps256_ps128(vmax), _mm256_extractf128_ps(vmax, 1));
            m4 = _mm_max_ps(m4, _mm_shuffle_ps(m4, m4, _MM_SHUFFLE(1, 0, 3, 2)));
            m4 = _mm_max_ps(m4, _mm_shuffle_ps(m4, m4, _MM_SHUFFLE(2, 3, 0, 1)));
            float max_abs = _mm_cvtss_f32(m4);
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 0, in_d);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            const __m256 vinv = _mm256_set1_ps(127.0f / max_abs);
            for (size_t k = 0; k < in_d; k += 32) {
                __m256 r0 = _mm256_min_ps(six, _mm256_max_ps(z, _mm256_loadu_ps(x + k + 0)));
                __m256 r1 = _mm256_min_ps(six, _mm256_max_ps(z, _mm256_loadu_ps(x + k + 8)));
                __m256 r2 = _mm256_min_ps(six, _mm256_max_ps(z, _mm256_loadu_ps(x + k + 16)));
                __m256 r3 = _mm256_min_ps(six, _mm256_max_ps(z, _mm256_loadu_ps(x + k + 24)));
                __m256i q0 = _mm256_cvtps_epi32(_mm256_mul_ps(r0, vinv));
                __m256i q1 = _mm256_cvtps_epi32(_mm256_mul_ps(r1, vinv));
                __m256i q2 = _mm256_cvtps_epi32(_mm256_mul_ps(r2, vinv));
                __m256i q3 = _mm256_cvtps_epi32(_mm256_mul_ps(r3, vinv));
                __m256i packed = _mm256_packus_epi16(_mm256_packs_epi32(q0, q1), _mm256_packs_epi32(q2, q3));
                _mm256_storeu_si256(reinterpret_cast<__m256i*>(xu + k), _mm256_permutevar8x32_epi32(packed, perm));
            }
        }
#elif defined(__ARM_NEON)
        const float32x4_t zero = vdupq_n_f32(0.0f);
        const float32x4_t six = vdupq_n_f32(6.0f);
        const int32x4_t i_min = vdupq_n_s32(0), i_max = vdupq_n_s32(127), i_off = vdupq_n_s32(128);
        for (size_t t = 0; t < L; ++t) {
            const float* x = X + t * in_d;
            uint8_t* xu = X_u8 + t * in_d;
            float32x4_t vmax = zero;
            for (size_t k = 0; k < in_d; k += 4) {
                vmax = vmaxq_f32(vmax, vminq_f32(six, vmaxq_f32(zero, vld1q_f32(x + k))));
            }
            float max_abs = neon_hmax_f32(vmax);
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 128, in_d);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            const float32x4_t vinv = vdupq_n_f32(127.0f / max_abs);
            for (size_t k = 0; k < in_d; k += 8) {
                float32x4_t r0 = vminq_f32(six, vmaxq_f32(zero, vld1q_f32(x + k + 0)));
                float32x4_t r1 = vminq_f32(six, vmaxq_f32(zero, vld1q_f32(x + k + 4)));
                int32x4_t q0 = neon_round_nonneg_s32(vmulq_f32(r0, vinv));
                int32x4_t q1 = neon_round_nonneg_s32(vmulq_f32(r1, vinv));
                q0 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, q0)), i_off);
                q1 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, q1)), i_off);
                vst1_u8(xu + k, vqmovun_s16(vcombine_s16(vqmovn_s32(q0), vqmovn_s32(q1))));
            }
        }
#else
        for (size_t t = 0; t < L; ++t) {
            const float* x = X + t * in_d;
            uint8_t* xu = X_u8 + t * in_d;
            float max_abs = 0.0f;
            for (size_t k = 0; k < in_d; ++k) {
                float a = relu6_scalar(x[k]);
                if (a > max_abs) max_abs = a;
            }
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 128, in_d);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            float inv = 127.0f / max_abs;
            for (size_t k = 0; k < in_d; ++k) {
                int q = static_cast<int>(std::lrintf(relu6_scalar(x[k]) * inv));
                if (q < 0) q = 0;
                else if (q > 127) q = 127;
                xu[k] = static_cast<uint8_t>(q + 128);
            }
        }
#endif
    }

    static inline void dw_conv_dilated_quantize_u8(const float* X, const float* W_kd, const float* b,
                                                   uint8_t* X_u8, float* act_scale, size_t L, size_t D, int dil) {
        alignas(32) float tmp_buf[128];
#if defined(__AVX2__)
        const __m256 z = _mm256_setzero_ps();
        const __m256 six = _mm256_set1_ps(6.0f);
        const __m256i perm = _mm256_setr_epi32(0, 4, 1, 5, 2, 6, 3, 7);
        for (size_t t = 0; t < L; ++t) {
            uint8_t* xu = X_u8 + t * D;
            const int i0 = static_cast<int>(t) - 2 * dil;
            const int i1 = static_cast<int>(t) - dil;
            const int i2 = static_cast<int>(t);
            const int i3 = static_cast<int>(t) + dil;
            const int i4 = static_cast<int>(t) + 2 * dil;
            const float* p0 = (i0 >= 0) ? (X + static_cast<size_t>(i0) * D) : nullptr;
            const float* p1 = (i1 >= 0) ? (X + static_cast<size_t>(i1) * D) : nullptr;
            const float* p2 = X + static_cast<size_t>(i2) * D;
            const float* p3 = (i3 < static_cast<int>(L)) ? (X + static_cast<size_t>(i3) * D) : nullptr;
            const float* p4 = (i4 < static_cast<int>(L)) ? (X + static_cast<size_t>(i4) * D) : nullptr;

            __m256 vmax = z;
            for (size_t c = 0; c < D; c += 8) {
                __m256 sum = _mm256_loadu_ps(b + c);
                if (p0) sum = _mm256_fmadd_ps(_mm256_loadu_ps(p0 + c), _mm256_loadu_ps(W_kd + 0 * D + c), sum);
                if (p1) sum = _mm256_fmadd_ps(_mm256_loadu_ps(p1 + c), _mm256_loadu_ps(W_kd + 1 * D + c), sum);
                sum = _mm256_fmadd_ps(_mm256_loadu_ps(p2 + c), _mm256_loadu_ps(W_kd + 2 * D + c), sum);
                if (p3) sum = _mm256_fmadd_ps(_mm256_loadu_ps(p3 + c), _mm256_loadu_ps(W_kd + 3 * D + c), sum);
                if (p4) sum = _mm256_fmadd_ps(_mm256_loadu_ps(p4 + c), _mm256_loadu_ps(W_kd + 4 * D + c), sum);
                sum = _mm256_min_ps(six, _mm256_max_ps(z, sum));
                _mm256_store_ps(tmp_buf + c, sum);
                vmax = _mm256_max_ps(vmax, sum);
            }
            __m128 m4 = _mm_max_ps(_mm256_castps256_ps128(vmax), _mm256_extractf128_ps(vmax, 1));
            m4 = _mm_max_ps(m4, _mm_shuffle_ps(m4, m4, _MM_SHUFFLE(1, 0, 3, 2)));
            m4 = _mm_max_ps(m4, _mm_shuffle_ps(m4, m4, _MM_SHUFFLE(2, 3, 0, 1)));
            float max_abs = _mm_cvtss_f32(m4);
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 0, D);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            const __m256 vinv = _mm256_set1_ps(127.0f / max_abs);
            for (size_t c = 0; c < D; c += 32) {
                __m256i q0 = _mm256_cvtps_epi32(_mm256_mul_ps(_mm256_load_ps(tmp_buf + c + 0), vinv));
                __m256i q1 = _mm256_cvtps_epi32(_mm256_mul_ps(_mm256_load_ps(tmp_buf + c + 8), vinv));
                __m256i q2 = _mm256_cvtps_epi32(_mm256_mul_ps(_mm256_load_ps(tmp_buf + c + 16), vinv));
                __m256i q3 = _mm256_cvtps_epi32(_mm256_mul_ps(_mm256_load_ps(tmp_buf + c + 24), vinv));
                __m256i packed = _mm256_packus_epi16(_mm256_packs_epi32(q0, q1), _mm256_packs_epi32(q2, q3));
                _mm256_storeu_si256(reinterpret_cast<__m256i*>(xu + c), _mm256_permutevar8x32_epi32(packed, perm));
            }
        }
#elif defined(__ARM_NEON)
        const float32x4_t zero = vdupq_n_f32(0.0f);
        const float32x4_t six = vdupq_n_f32(6.0f);
        const int32x4_t i_min = vdupq_n_s32(0), i_max = vdupq_n_s32(127), i_off = vdupq_n_s32(128);
        for (size_t t = 0; t < L; ++t) {
            uint8_t* xu = X_u8 + t * D;
            const int i0 = static_cast<int>(t) - 2 * dil;
            const int i1 = static_cast<int>(t) - dil;
            const int i2 = static_cast<int>(t);
            const int i3 = static_cast<int>(t) + dil;
            const int i4 = static_cast<int>(t) + 2 * dil;
            const float* p0 = (i0 >= 0) ? (X + static_cast<size_t>(i0) * D) : nullptr;
            const float* p1 = (i1 >= 0) ? (X + static_cast<size_t>(i1) * D) : nullptr;
            const float* p2 = X + static_cast<size_t>(i2) * D;
            const float* p3 = (i3 < static_cast<int>(L)) ? (X + static_cast<size_t>(i3) * D) : nullptr;
            const float* p4 = (i4 < static_cast<int>(L)) ? (X + static_cast<size_t>(i4) * D) : nullptr;

            float32x4_t vmax = zero;
            for (size_t c = 0; c < D; c += 4) {
                float32x4_t sum = vld1q_f32(b + c);
                if (p0) sum = neon_fma_f32(sum, vld1q_f32(p0 + c), vld1q_f32(W_kd + 0 * D + c));
                if (p1) sum = neon_fma_f32(sum, vld1q_f32(p1 + c), vld1q_f32(W_kd + 1 * D + c));
                sum = neon_fma_f32(sum, vld1q_f32(p2 + c), vld1q_f32(W_kd + 2 * D + c));
                if (p3) sum = neon_fma_f32(sum, vld1q_f32(p3 + c), vld1q_f32(W_kd + 3 * D + c));
                if (p4) sum = neon_fma_f32(sum, vld1q_f32(p4 + c), vld1q_f32(W_kd + 4 * D + c));
                sum = vminq_f32(six, vmaxq_f32(zero, sum));
                vst1q_f32(tmp_buf + c, sum);
                vmax = vmaxq_f32(vmax, sum);
            }
            float max_abs = neon_hmax_f32(vmax);
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 128, D);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            const float32x4_t vinv = vdupq_n_f32(127.0f / max_abs);
            for (size_t c = 0; c < D; c += 8) {
                int32x4_t q0 = neon_round_nonneg_s32(vmulq_f32(vld1q_f32(tmp_buf + c + 0), vinv));
                int32x4_t q1 = neon_round_nonneg_s32(vmulq_f32(vld1q_f32(tmp_buf + c + 4), vinv));
                q0 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, q0)), i_off);
                q1 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, q1)), i_off);
                vst1_u8(xu + c, vqmovun_s16(vcombine_s16(vqmovn_s32(q0), vqmovn_s32(q1))));
            }
        }
#else
        for (size_t t = 0; t < L; ++t) {
            uint8_t* xu = X_u8 + t * D;
            for (size_t c = 0; c < D; ++c) tmp_buf[c] = b[c];
            for (int k = 0; k < 5; ++k) {
                int src_t = static_cast<int>(t) + (k - 2) * dil;
                if (src_t >= 0 && src_t < static_cast<int>(L)) {
                    const float* xs = X + static_cast<size_t>(src_t) * D;
                    const float* wk = W_kd + static_cast<size_t>(k) * D;
                    for (size_t c = 0; c < D; ++c) tmp_buf[c] += xs[c] * wk[c];
                }
            }
            float max_abs = 0.0f;
            for (size_t c = 0; c < D; ++c) {
                float v = relu6_scalar(tmp_buf[c]);
                tmp_buf[c] = v;
                if (v > max_abs) max_abs = v;
            }
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 128, D);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            float inv = 127.0f / max_abs;
            for (size_t c = 0; c < D; ++c) {
                int q = static_cast<int>(std::lrintf(tmp_buf[c] * inv));
                if (q < 0) q = 0;
                else if (q > 127) q = 127;
                xu[c] = static_cast<uint8_t>(q + 128);
            }
        }
#endif
    }

    static inline void fp32_linear_row(const float* W, const float* b, const float* x, float* y, size_t in_d, size_t out_d) {
#if defined(__AVX2__)
        auto hsum_ps = [](__m256 v) -> float {
            __m128 hi = _mm256_extractf128_ps(v, 1);
            __m128 lo = _mm256_castps256_ps128(v);
            __m128 s = _mm_add_ps(lo, hi);
            s = _mm_hadd_ps(s, s);
            s = _mm_hadd_ps(s, s);
            return _mm_cvtss_f32(s);
        };
        size_t r = 0;
        for (; r + 4 <= out_d; r += 4) {
            const float* w0 = W + (r + 0) * in_d;
            const float* w1 = W + (r + 1) * in_d;
            const float* w2 = W + (r + 2) * in_d;
            const float* w3 = W + (r + 3) * in_d;
            __m256 a0 = _mm256_setzero_ps(), a1 = _mm256_setzero_ps();
            __m256 a2 = _mm256_setzero_ps(), a3 = _mm256_setzero_ps();
            size_t k = 0;
            for (; k + 8 <= in_d; k += 8) {
                const __m256 vx = _mm256_loadu_ps(x + k);
                a0 = _mm256_fmadd_ps(_mm256_loadu_ps(w0 + k), vx, a0);
                a1 = _mm256_fmadd_ps(_mm256_loadu_ps(w1 + k), vx, a1);
                a2 = _mm256_fmadd_ps(_mm256_loadu_ps(w2 + k), vx, a2);
                a3 = _mm256_fmadd_ps(_mm256_loadu_ps(w3 + k), vx, a3);
            }
            __m128 hs4 = _mm_add_ps(_mm_loadu_ps(b + r), hsum4_ps(a0, a1, a2, a3));
            if (k < in_d) {
                alignas(16) float tmp[4];
                _mm_store_ps(tmp, hs4);
                const size_t krem = (in_d - k) & 7u;
                for (size_t j = 0; j < krem; ++j) {
                    const float xv = x[k + j];
                    tmp[0] += w0[k + j] * xv;
                    tmp[1] += w1[k + j] * xv;
                    tmp[2] += w2[k + j] * xv;
                    tmp[3] += w3[k + j] * xv;
                }
                hs4 = _mm_load_ps(tmp);
            }
            _mm_storeu_ps(y + r, hs4);
        }
        const size_t tail = out_d - r;
        if (tail == 3) {
            const float* w0 = W + (r + 0) * in_d;
            const float* w1 = W + (r + 1) * in_d;
            const float* w2 = W + (r + 2) * in_d;
            __m256 a0 = _mm256_setzero_ps(), a1 = _mm256_setzero_ps(), a2 = _mm256_setzero_ps();
            size_t k = 0;
            for (; k + 8 <= in_d; k += 8) {
                const __m256 vx = _mm256_loadu_ps(x + k);
                a0 = _mm256_fmadd_ps(_mm256_loadu_ps(w0 + k), vx, a0);
                a1 = _mm256_fmadd_ps(_mm256_loadu_ps(w1 + k), vx, a1);
                a2 = _mm256_fmadd_ps(_mm256_loadu_ps(w2 + k), vx, a2);
            }
            alignas(16) float hs[4];
            _mm_store_ps(hs, hsum4_ps(a0, a1, a2, _mm256_setzero_ps()));
            float s0 = b[r + 0] + hs[0], s1 = b[r + 1] + hs[1], s2 = b[r + 2] + hs[2];
            for (; k < in_d; ++k) {
                const float xv = x[k];
                s0 += w0[k] * xv;
                s1 += w1[k] * xv;
                s2 += w2[k] * xv;
            }
            y[r + 0] = s0; y[r + 1] = s1; y[r + 2] = s2;
        } else if (tail == 2) {
            const float* w0 = W + (r + 0) * in_d;
            const float* w1 = W + (r + 1) * in_d;
            __m256 a0 = _mm256_setzero_ps(), a1 = _mm256_setzero_ps();
            size_t k = 0;
            for (; k + 8 <= in_d; k += 8) {
                const __m256 vx = _mm256_loadu_ps(x + k);
                a0 = _mm256_fmadd_ps(_mm256_loadu_ps(w0 + k), vx, a0);
                a1 = _mm256_fmadd_ps(_mm256_loadu_ps(w1 + k), vx, a1);
            }
            float s0 = b[r + 0] + hsum_ps(a0);
            float s1 = b[r + 1] + hsum_ps(a1);
            for (; k < in_d; ++k) {
                const float xv = x[k];
                s0 += w0[k] * xv;
                s1 += w1[k] * xv;
            }
            y[r + 0] = s0; y[r + 1] = s1;
        } else if (tail == 1) {
            const float* wr = W + r * in_d;
            __m256 vacc = _mm256_setzero_ps();
            size_t k = 0;
            for (; k + 8 <= in_d; k += 8) {
                vacc = _mm256_fmadd_ps(_mm256_loadu_ps(wr + k), _mm256_loadu_ps(x + k), vacc);
            }
            float acc = b[r] + hsum_ps(vacc);
            for (; k < in_d; ++k) acc += wr[k] * x[k];
            y[r] = acc;
        }
#elif defined(__ARM_NEON)
        size_t r = 0;
        for (; r + 4 <= out_d; r += 4) {
            const float* w0 = W + (r + 0) * in_d;
            const float* w1 = W + (r + 1) * in_d;
            const float* w2 = W + (r + 2) * in_d;
            const float* w3 = W + (r + 3) * in_d;
            float32x4_t a0 = vdupq_n_f32(0.0f), a1 = a0, a2 = a0, a3 = a0;
            size_t k = 0;
            for (; k + 4 <= in_d; k += 4) {
                const float32x4_t vx = vld1q_f32(x + k);
                a0 = neon_fma_f32(a0, vld1q_f32(w0 + k), vx);
                a1 = neon_fma_f32(a1, vld1q_f32(w1 + k), vx);
                a2 = neon_fma_f32(a2, vld1q_f32(w2 + k), vx);
                a3 = neon_fma_f32(a3, vld1q_f32(w3 + k), vx);
            }
            float s0 = b[r + 0] + neon_hsum_f32(a0);
            float s1 = b[r + 1] + neon_hsum_f32(a1);
            float s2 = b[r + 2] + neon_hsum_f32(a2);
            float s3 = b[r + 3] + neon_hsum_f32(a3);
            for (; k < in_d; ++k) {
                const float xv = x[k];
                s0 += w0[k] * xv;
                s1 += w1[k] * xv;
                s2 += w2[k] * xv;
                s3 += w3[k] * xv;
            }
            y[r + 0] = s0;
            y[r + 1] = s1;
            y[r + 2] = s2;
            y[r + 3] = s3;
        }
        for (; r < out_d; ++r) {
            const float* wr = W + r * in_d;
            float32x4_t vacc = vdupq_n_f32(0.0f);
            size_t k = 0;
            for (; k + 4 <= in_d; k += 4) {
                vacc = neon_fma_f32(vacc, vld1q_f32(wr + k), vld1q_f32(x + k));
            }
            float acc = b[r] + neon_hsum_f32(vacc);
            for (; k < in_d; ++k) acc += wr[k] * x[k];
            y[r] = acc;
        }
#else
        for (size_t r = 0; r < out_d; ++r) {
            const float* wr = W + r * in_d;
            float acc = b[r];
            for (size_t k = 0; k < in_d; ++k) acc += wr[k] * x[k];
            y[r] = acc;
        }
#endif
    }

    // Fused Bidirectional Gated Linear Recurrence (48 fwd + 48 bwd = 96 channels) + ReLU6 + uint8 quantize
    static inline void bi_glru_sweep_quantize_u8(const float* in_2d, float* fwd_buf, uint8_t* X_u8,
                                                 float* act_scale, size_t L, size_t D) {
        const size_t R = D_REC_V2; // 48
        const size_t D2 = 2 * D;   // 192
#if defined(__AVX2__)
        const __m256 c_096 = _mm256_set1_ps(0.96f);
        const __m256 c_05  = _mm256_set1_ps(0.5f);
        const __m256 c_10  = _mm256_set1_ps(1.0f);
        const __m256 c_20  = _mm256_set1_ps(2.0f);
        const __m256 z     = _mm256_setzero_ps();
        const __m256 six   = _mm256_set1_ps(6.0f);
        const __m256 abs_m = _mm256_castsi256_ps(_mm256_set1_epi32(0x7FFFFFFF));
        const __m256i perm  = _mm256_setr_epi32(0, 4, 1, 5, 2, 6, 3, 7);

        auto hmax8 = [](__m256 v) -> float {
            __m128 m4 = _mm_max_ps(_mm256_castps256_ps128(v), _mm256_extractf128_ps(v, 1));
            m4 = _mm_max_ps(m4, _mm_shuffle_ps(m4, m4, _MM_SHUFFLE(1, 0, 3, 2)));
            m4 = _mm_max_ps(m4, _mm_shuffle_ps(m4, m4, _MM_SHUFFLE(2, 3, 0, 1)));
            return _mm_cvtss_f32(m4);
        };

        // Forward sweep (48 = 6 x 8 floats kept in YMM registers); store clamped rf0..5 + per-token fwd max
        __m256 hf0 = z, hf1 = z, hf2 = z, hf3 = z, hf4 = z, hf5 = z;
        for (size_t t = 0; t < L; ++t) {
            const float* uf = in_2d + t * D2;
            const float* gf = uf + D;
            float* fdst = fwd_buf + t * R;

            auto step_fwd = [&](size_t off, __m256& h) -> __m256 {
                __m256 g = _mm256_loadu_ps(gf + off);
                __m256 den = _mm256_add_ps(c_10, _mm256_and_ps(g, abs_m));
                __m256 rcp = _mm256_rcp_ps(den);
                rcp = _mm256_mul_ps(rcp, _mm256_fnmadd_ps(den, rcp, c_20));
                __m256 a = _mm256_mul_ps(c_096, _mm256_fmadd_ps(_mm256_mul_ps(c_05, g), rcp, c_05));
                __m256 u = _mm256_loadu_ps(uf + off);
                h = _mm256_fmadd_ps(a, _mm256_sub_ps(h, u), u);
                __m256 r = _mm256_min_ps(six, _mm256_max_ps(z, h));
                _mm256_storeu_ps(fdst + off, r);
                return r;
            };
            __m256 rf0 = step_fwd(0,  hf0);
            __m256 rf1 = step_fwd(8,  hf1);
            __m256 rf2 = step_fwd(16, hf2);
            __m256 rf3 = step_fwd(24, hf3);
            __m256 rf4 = step_fwd(32, hf4);
            __m256 rf5 = step_fwd(40, hf5);
            __m256 mx01 = _mm256_max_ps(rf0, rf1);
            __m256 mx23 = _mm256_max_ps(rf2, rf3);
            __m256 mx45 = _mm256_max_ps(rf4, rf5);
            act_scale[t] = hmax8(_mm256_max_ps(_mm256_max_ps(mx01, mx23), mx45));
        }

        // Backward sweep + direct in-register uint8 quantization into ws.act_u8 (zero 2nd write/read of bwd!)
        __m256 hb0 = z, hb1 = z, hb2 = z, hb3 = z, hb4 = z, hb5 = z;
        for (size_t ti = L; ti > 0; --ti) {
            const size_t t = ti - 1;
            const float* ub = in_2d + t * D2 + R;
            const float* gb = in_2d + t * D2 + D + R;

            auto step_bwd = [&](size_t off, __m256& h) -> __m256 {
                __m256 g = _mm256_loadu_ps(gb + off);
                __m256 den = _mm256_add_ps(c_10, _mm256_and_ps(g, abs_m));
                __m256 rcp = _mm256_rcp_ps(den);
                rcp = _mm256_mul_ps(rcp, _mm256_fnmadd_ps(den, rcp, c_20));
                __m256 a = _mm256_mul_ps(c_096, _mm256_fmadd_ps(_mm256_mul_ps(c_05, g), rcp, c_05));
                __m256 u = _mm256_loadu_ps(ub + off);
                h = _mm256_fmadd_ps(a, _mm256_sub_ps(h, u), u);
                return _mm256_min_ps(six, _mm256_max_ps(z, h));
            };
            __m256 rb0 = step_bwd(0,  hb0);
            __m256 rb1 = step_bwd(8,  hb1);
            __m256 rb2 = step_bwd(16, hb2);
            __m256 rb3 = step_bwd(24, hb3);
            __m256 rb4 = step_bwd(32, hb4);
            __m256 rb5 = step_bwd(40, hb5);

            __m256 mb01 = _mm256_max_ps(rb0, rb1);
            __m256 mb23 = _mm256_max_ps(rb2, rb3);
            __m256 mb45 = _mm256_max_ps(rb4, rb5);
            const float max_b = hmax8(_mm256_max_ps(_mm256_max_ps(mb01, mb23), mb45));
            const float max_abs = (act_scale[t] >= max_b) ? act_scale[t] : max_b;
            uint8_t* xu = X_u8 + t * D;
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 0, D);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            const __m256 vinv = _mm256_set1_ps(127.0f / max_abs);
            const float* fsrc = fwd_buf + t * R;
            __m256 rf0 = _mm256_loadu_ps(fsrc + 0);
            __m256 rf1 = _mm256_loadu_ps(fsrc + 8);
            __m256 rf2 = _mm256_loadu_ps(fsrc + 16);
            __m256 rf3 = _mm256_loadu_ps(fsrc + 24);
            __m256 rf4 = _mm256_loadu_ps(fsrc + 32);
            __m256 rf5 = _mm256_loadu_ps(fsrc + 40);

            auto pack32 = [&](__m256 r0, __m256 r1, __m256 r2, __m256 r3, uint8_t* dst) {
                __m256i q0 = _mm256_cvtps_epi32(_mm256_mul_ps(r0, vinv));
                __m256i q1 = _mm256_cvtps_epi32(_mm256_mul_ps(r1, vinv));
                __m256i q2 = _mm256_cvtps_epi32(_mm256_mul_ps(r2, vinv));
                __m256i q3 = _mm256_cvtps_epi32(_mm256_mul_ps(r3, vinv));
                __m256i packed = _mm256_packus_epi16(_mm256_packs_epi32(q0, q1), _mm256_packs_epi32(q2, q3));
                _mm256_storeu_si256(reinterpret_cast<__m256i*>(dst), _mm256_permutevar8x32_epi32(packed, perm));
            };
            pack32(rf0, rf1, rf2, rf3, xu + 0);
            pack32(rf4, rf5, rb0, rb1, xu + 32);
            pack32(rb2, rb3, rb4, rb5, xu + 64);
        }
#elif defined(__ARM_NEON) && defined(__aarch64__)
        const float32x4_t c_096 = vdupq_n_f32(0.96f);
        const float32x4_t c_05  = vdupq_n_f32(0.5f);
        const float32x4_t c_10  = vdupq_n_f32(1.0f);
        const float32x4_t z     = vdupq_n_f32(0.0f);
        const float32x4_t six   = vdupq_n_f32(6.0f);
        const int32x4_t i_min = vdupq_n_s32(0), i_max = vdupq_n_s32(127), i_off = vdupq_n_s32(128);

        float32x4_t hf[12];
        for (int b = 0; b < 12; ++b) hf[b] = z;
        for (size_t t = 0; t < L; ++t) {
            const float* ut = in_2d + t * D2;
            const float* gt = ut + D;
            float* fdst = fwd_buf + t * R;
            float32x4_t vmax = z;
            for (int b = 0; b < 12; ++b) {
                const size_t ch = static_cast<size_t>(b) * 4u;
                float32x4_t g = vld1q_f32(gt + ch);
                float32x4_t u = vld1q_f32(ut + ch);
                float32x4_t den = vaddq_f32(c_10, vabsq_f32(g));
                float32x4_t rcp = vrecpeq_f32(den);
                rcp = vmulq_f32(vrecpsq_f32(den, rcp), rcp);
                float32x4_t a = vmulq_f32(c_096, vfmaq_f32(c_05, vmulq_f32(c_05, g), rcp));
                hf[b] = vfmaq_f32(u, a, vsubq_f32(hf[b], u));
                float32x4_t r = vminq_f32(six, vmaxq_f32(z, hf[b]));
                vst1q_f32(fdst + ch, r);
                vmax = vmaxq_f32(vmax, r);
            }
            act_scale[t] = vmaxvq_f32(vmax);
        }

        float32x4_t hb[12];
        for (int b = 0; b < 12; ++b) hb[b] = z;
        for (size_t ti = L; ti > 0; --ti) {
            const size_t t = ti - 1;
            const float* ut = in_2d + t * D2 + R;
            const float* gt = in_2d + t * D2 + D + R;
            float32x4_t rb[12];
            float32x4_t vmax = z;
            for (int b = 0; b < 12; ++b) {
                const size_t ch = static_cast<size_t>(b) * 4u;
                float32x4_t g = vld1q_f32(gt + ch);
                float32x4_t u = vld1q_f32(ut + ch);
                float32x4_t den = vaddq_f32(c_10, vabsq_f32(g));
                float32x4_t rcp = vrecpeq_f32(den);
                rcp = vmulq_f32(vrecpsq_f32(den, rcp), rcp);
                float32x4_t a = vmulq_f32(c_096, vfmaq_f32(c_05, vmulq_f32(c_05, g), rcp));
                hb[b] = vfmaq_f32(u, a, vsubq_f32(hb[b], u));
                rb[b] = vminq_f32(six, vmaxq_f32(z, hb[b]));
                vmax = vmaxq_f32(vmax, rb[b]);
            }
            const float max_b = vmaxvq_f32(vmax);
            const float max_abs = (act_scale[t] >= max_b) ? act_scale[t] : max_b;
            uint8_t* xu = X_u8 + t * D;
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 128, D);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            const float32x4_t vinv = vdupq_n_f32(127.0f / max_abs);
            const float* fsrc = fwd_buf + t * R;
            for (size_t k = 0; k < R; k += 8) {
                int32x4_t q0 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, vcvtnq_s32_f32(vmulq_f32(vld1q_f32(fsrc + k + 0), vinv)))), i_off);
                int32x4_t q1 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, vcvtnq_s32_f32(vmulq_f32(vld1q_f32(fsrc + k + 4), vinv)))), i_off);
                vst1_u8(xu + k, vqmovun_s16(vcombine_s16(vqmovn_s32(q0), vqmovn_s32(q1))));
            }
            for (int b = 0; b < 12; b += 2) {
                int32x4_t q0 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, vcvtnq_s32_f32(vmulq_f32(rb[b + 0], vinv)))), i_off);
                int32x4_t q1 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, vcvtnq_s32_f32(vmulq_f32(rb[b + 1], vinv)))), i_off);
                vst1_u8(xu + R + static_cast<size_t>(b) * 4u, vqmovun_s16(vcombine_s16(vqmovn_s32(q0), vqmovn_s32(q1))));
            }
        }
#elif defined(__ARM_NEON)
        const float32x4_t c_096 = vdupq_n_f32(0.96f);
        const float32x4_t c_05  = vdupq_n_f32(0.5f);
        const float32x4_t c_10  = vdupq_n_f32(1.0f);
        const float32x4_t z     = vdupq_n_f32(0.0f);
        const float32x4_t six   = vdupq_n_f32(6.0f);
        const int32x4_t i_min = vdupq_n_s32(0), i_max = vdupq_n_s32(127), i_off = vdupq_n_s32(128);

        alignas(16) float hf_mem[48] = {};
        for (size_t t = 0; t < L; ++t) {
            const float* ut = in_2d + t * D2;
            const float* gt = ut + D;
            float* fdst = fwd_buf + t * R;
            float32x4_t vmax = z;
            for (size_t ch = 0; ch < R; ch += 4u) {
                float32x4_t g = vld1q_f32(gt + ch);
                float32x4_t u = vld1q_f32(ut + ch);
                float32x4_t den = vaddq_f32(c_10, vabsq_f32(g));
                float32x4_t rcp = vrecpeq_f32(den);
                rcp = vmulq_f32(vrecpsq_f32(den, rcp), rcp);
                float32x4_t a = vmulq_f32(c_096, neon_fma_f32(c_05, vmulq_f32(c_05, g), rcp));
                float32x4_t h = vld1q_f32(hf_mem + ch);
                h = neon_fma_f32(u, a, vsubq_f32(h, u));
                vst1q_f32(hf_mem + ch, h);
                float32x4_t r = vminq_f32(six, vmaxq_f32(z, h));
                vst1q_f32(fdst + ch, r);
                vmax = vmaxq_f32(vmax, r);
            }
            act_scale[t] = neon_hmax_f32(vmax);
        }

        alignas(16) float hb_mem[48] = {};
        alignas(16) float rb_mem[48];
        for (size_t ti = L; ti > 0; --ti) {
            const size_t t = ti - 1;
            const float* ut = in_2d + t * D2 + R;
            const float* gt = in_2d + t * D2 + D + R;
            float32x4_t vmax = z;
            for (size_t ch = 0; ch < R; ch += 4u) {
                float32x4_t g = vld1q_f32(gt + ch);
                float32x4_t u = vld1q_f32(ut + ch);
                float32x4_t den = vaddq_f32(c_10, vabsq_f32(g));
                float32x4_t rcp = vrecpeq_f32(den);
                rcp = vmulq_f32(vrecpsq_f32(den, rcp), rcp);
                float32x4_t a = vmulq_f32(c_096, neon_fma_f32(c_05, vmulq_f32(c_05, g), rcp));
                float32x4_t h = vld1q_f32(hb_mem + ch);
                h = neon_fma_f32(u, a, vsubq_f32(h, u));
                vst1q_f32(hb_mem + ch, h);
                float32x4_t r = vminq_f32(six, vmaxq_f32(z, h));
                vst1q_f32(rb_mem + ch, r);
                vmax = vmaxq_f32(vmax, r);
            }
            const float max_b = neon_hmax_f32(vmax);
            const float max_abs = (act_scale[t] >= max_b) ? act_scale[t] : max_b;
            uint8_t* xu = X_u8 + t * D;
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 128, D);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            const float32x4_t vinv = vdupq_n_f32(127.0f / max_abs);
            const float* fsrc = fwd_buf + t * R;
            for (size_t k = 0; k < R; k += 8) {
                int32x4_t q0 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, neon_round_nonneg_s32(vmulq_f32(vld1q_f32(fsrc + k + 0), vinv)))), i_off);
                int32x4_t q1 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, neon_round_nonneg_s32(vmulq_f32(vld1q_f32(fsrc + k + 4), vinv)))), i_off);
                vst1_u8(xu + k, vqmovun_s16(vcombine_s16(vqmovn_s32(q0), vqmovn_s32(q1))));
            }
            for (size_t k = 0; k < R; k += 8) {
                int32x4_t q0 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, neon_round_nonneg_s32(vmulq_f32(vld1q_f32(rb_mem + k + 0), vinv)))), i_off);
                int32x4_t q1 = vaddq_s32(vminq_s32(i_max, vmaxq_s32(i_min, neon_round_nonneg_s32(vmulq_f32(vld1q_f32(rb_mem + k + 4), vinv)))), i_off);
                vst1_u8(xu + R + k, vqmovun_s16(vcombine_s16(vqmovn_s32(q0), vqmovn_s32(q1))));
            }
        }
#else
        float hf[48] = {};
        for (size_t t = 0; t < L; ++t) {
            const float* uf = in_2d + t * D2;
            const float* gf = uf + D;
            float* fdst = fwd_buf + t * R;
            float max_f = 0.0f;
            for (size_t c = 0; c < R; ++c) {
                float g = gf[c];
                float a = 0.96f * (0.5f + 0.5f * g / (1.0f + std::fabs(g)));
                hf[c] = a * hf[c] + (1.0f - a) * uf[c];
                float rv = relu6_scalar(hf[c]);
                fdst[c] = rv;
                if (rv > max_f) max_f = rv;
            }
            act_scale[t] = max_f;
        }
        float hb[48] = {};
        float rb[48];
        for (size_t ti = L; ti > 0; --ti) {
            const size_t t = ti - 1;
            const float* ub = in_2d + t * D2 + R;
            const float* gb = in_2d + t * D2 + D + R;
            float max_b = 0.0f;
            for (size_t c = 0; c < R; ++c) {
                float g = gb[c];
                float a = 0.96f * (0.5f + 0.5f * g / (1.0f + std::fabs(g)));
                hb[c] = a * hb[c] + (1.0f - a) * ub[c];
                float rv = relu6_scalar(hb[c]);
                rb[c] = rv;
                if (rv > max_b) max_b = rv;
            }
            float max_abs = (act_scale[t] >= max_b) ? act_scale[t] : max_b;
            uint8_t* xu = X_u8 + t * D;
            if (max_abs < 1e-8f) {
                act_scale[t] = 0.0f;
                std::memset(xu, 128, D);
                continue;
            }
            act_scale[t] = max_abs / 127.0f;
            float inv = 127.0f / max_abs;
            const float* fsrc = fwd_buf + t * R;
            for (size_t c = 0; c < R; ++c) {
                int q = static_cast<int>(std::lrintf(fsrc[c] * inv));
                if (q < 0) q = 0; else if (q > 127) q = 127;
                xu[c] = static_cast<uint8_t>(q + 128);
            }
            for (size_t c = 0; c < R; ++c) {
                int q = static_cast<int>(std::lrintf(rb[c] * inv));
                if (q < 0) q = 0; else if (q > 127) q = 127;
                xu[R + c] = static_cast<uint8_t>(q + 128);
            }
        }
#endif
    }

    void forward_segment(const NeuralIrabTokInput* toks, size_t L, size_t keep_s, size_t keep_e,
                         size_t global_off, NeuralIrabWorkspace& ws) const {
        const size_t D = d_model_;
        const size_t DF = d_ff_;

        ws.h_cur.resize(L * D);
        ws.h_norm.resize(L * D);
        ws.qkv.resize(L * 2 * D);
        ws.attn_out.resize(L * D_REC_V2);
        ws.ffn_mid.resize(L * DF);
        ws.attn_sc.resize(L);
        ws.act_u8.resize(L * std::max(D, DF));

        float feat_in[D_FEAT_IN];
        for (size_t t = 0; t < L; ++t) {
            const NeuralIrabTokInput& ti = toks[t];
            float* out = ws.h_cur.data() + t * D;

            uint16_t row = 0;
            if (ti.word_id < vocab_size_) {
                if (w2r_bits_) {
                    const uint32_t wid = ti.word_id;
                    const uint32_t w_end = wid >> 6;
                    const uint32_t rem = wid & 63u;
                    const uint64_t wcur = w2r_bits_[w_end];
                    if (((wcur >> rem) & 1ULL) != 0ULL) {
                        const uint32_t r = rank256_popcnt(w2r_bits_, w2r_super_, wid, wcur);
                        if (r < w2r_nz_count_) row = w2r_nz_[r];
                    }
                } else {
                    row = wid_to_row_[ti.word_id];
                }
            }
            if (row >= word_emb_rows_) row = 0;
            const int8_t* we = word_emb_ + static_cast<size_t>(row) * D_WORD;
            const uint32_t hm = hash_mask_;
            const int8_t* h0 = hash_emb_ + static_cast<size_t>(hm ? (ti.hashes[0] & hm) : (ti.hashes[0] % hash_buckets_)) * D_HASH;
            const int8_t* h1 = hash_emb_ + static_cast<size_t>(hm ? (ti.hashes[1] & hm) : (ti.hashes[1] % hash_buckets_)) * D_HASH;
            const int8_t* h2 = hash_emb_ + static_cast<size_t>(hm ? (ti.hashes[2] & hm) : (ti.hashes[2] % hash_buckets_)) * D_HASH;
            const int8_t* h3 = hash_emb_ + static_cast<size_t>(hm ? (ti.hashes[3] & hm) : (ti.hashes[3] % hash_buckets_)) * D_HASH;
            float* ho = out + D_WORD;
#if defined(__AVX2__)
            const __m256 vws = _mm256_set1_ps(word_emb_scale_);
            const __m256 vhs = _mm256_set1_ps(hash_emb_scale_);
            for (size_t k = 0; k < 32; k += 8) {
                __m256i vw = _mm256_cvtepi8_epi32(_mm_loadl_epi64(reinterpret_cast<const __m128i*>(we + k)));
                _mm256_storeu_ps(out + k, _mm256_mul_ps(_mm256_cvtepi32_ps(vw), vws));
                __m256i s0 = _mm256_cvtepi8_epi32(_mm_loadl_epi64(reinterpret_cast<const __m128i*>(h0 + k)));
                __m256i s1 = _mm256_cvtepi8_epi32(_mm_loadl_epi64(reinterpret_cast<const __m128i*>(h1 + k)));
                __m256i s2 = _mm256_cvtepi8_epi32(_mm_loadl_epi64(reinterpret_cast<const __m128i*>(h2 + k)));
                __m256i s3 = _mm256_cvtepi8_epi32(_mm_loadl_epi64(reinterpret_cast<const __m128i*>(h3 + k)));
                __m256i hs = _mm256_add_epi32(_mm256_add_epi32(s0, s1), _mm256_add_epi32(s2, s3));
                _mm256_storeu_ps(ho + k, _mm256_mul_ps(_mm256_cvtepi32_ps(hs), vhs));
            }
#elif defined(__ARM_NEON)
            const float32x4_t vws = vdupq_n_f32(word_emb_scale_);
            const float32x4_t vhs = vdupq_n_f32(hash_emb_scale_);
            for (size_t k = 0; k < 32; k += 8) {
                const int16x8_t w16 = vmovl_s8(vld1_s8(we + k));
                vst1q_f32(out + k,     vmulq_f32(vcvtq_f32_s32(vmovl_s16(vget_low_s16(w16))), vws));
                vst1q_f32(out + k + 4, vmulq_f32(vcvtq_f32_s32(vmovl_s16(vget_high_s16(w16))), vws));
                const int16x8_t hs01 = vaddq_s16(vmovl_s8(vld1_s8(h0 + k)), vmovl_s8(vld1_s8(h1 + k)));
                const int16x8_t hs23 = vaddq_s16(vmovl_s8(vld1_s8(h2 + k)), vmovl_s8(vld1_s8(h3 + k)));
                const int16x8_t hs = vaddq_s16(hs01, hs23);
                vst1q_f32(ho + k,     vmulq_f32(vcvtq_f32_s32(vmovl_s16(vget_low_s16(hs))), vhs));
                vst1q_f32(ho + k + 4, vmulq_f32(vcvtq_f32_s32(vmovl_s16(vget_high_s16(hs))), vhs));
            }
#else
            for (size_t k = 0; k < D_WORD; ++k) out[k] = static_cast<float>(we[k]) * word_emb_scale_;
            for (size_t k = 0; k < D_HASH; ++k) {
                int32_t s = static_cast<int32_t>(h0[k]) + static_cast<int32_t>(h1[k]) +
                            static_cast<int32_t>(h2[k]) + static_cast<int32_t>(h3[k]);
                ho[k] = static_cast<float>(s) * hash_emb_scale_;
            }
#endif

            std::memcpy(feat_in, ti.dense, 48 * sizeof(float));
            uint8_t pid = ti.part_id < 32 ? ti.part_id : 0;
            uint8_t psid = ti.pos_id < 16 ? ti.pos_id : 0;
            std::memcpy(feat_in + 48, part_emb_ + pid * D_PART, D_PART * sizeof(float));
            std::memcpy(feat_in + 64, pos_emb_ + psid * D_POS, D_POS * sizeof(float));
            float* fo = out + D_WORD + D_HASH;
            fp32_linear_row(feat_w_, feat_b_, feat_in, fo, D_FEAT_IN, D_FEAT);
            relu6_inplace(fo, D_FEAT);
        }

        for (size_t l = 0; l < n_layers_; ++l) {
            const Layer& ly = layers_[l];
            const int dil = 1 << static_cast<int>(l & 3u);      // reach 1, 2, 4, 8, and from the start again

            // 1. RMSNorm -> Fused (Dilated Depthwise Conv1D + ReLU6 + u8 quant) -> Pointwise Conv + Residual
            if (ly.conv) {
                rmsnorm_batch(ws.h_cur.data(), ly.norm1_g, ws.h_norm.data(), L, D);
                dw_conv_dilated_quantize_u8(ws.h_norm.data(), ly.dw_conv_w, ly.dw_conv_b,
                                            ws.act_u8.data(), ws.attn_sc.data(), L, D, dil);
                qlinear_batch_preq<true>(ly.conv_pw, ws.h_cur.data(), L, ws, true);
            }

            // 2. RMSNorm + Quantize -> glru_in (D -> 2*D) -> Fused Bi-GLRU + ReLU6 + Quantize -> glru_out (D -> D) + Residual
            rmsnorm_quantize_u8(ws.h_cur.data(), ly.norm2_g, ws.act_u8.data(), ws.attn_sc.data(), L, D);
            qlinear_batch_preq<false>(ly.glru_in, ws.qkv.data(), L, ws, false);
            bi_glru_sweep_quantize_u8(ws.qkv.data(), ws.attn_out.data(), ws.act_u8.data(), ws.attn_sc.data(), L, D);
            qlinear_batch_preq<true>(ly.glru_out, ws.h_cur.data(), L, ws, true);

            // 3. RMSNorm + Quantize -> ffn_up (D -> D_FF) -> Fused (ReLU6 + u8 quant) -> ffn_down (D_FF -> D) + Residual
            if (ly.ff == 0) continue;
            rmsnorm_quantize_u8(ws.h_cur.data(), ly.norm3_g, ws.act_u8.data(), ws.attn_sc.data(), L, D);
            qlinear_batch_preq<false>(ly.ffn_up, ws.ffn_mid.data(), L, ws, false);
            relu6_quantize_u8(ws.ffn_mid.data(), L, ly.ff, ws.act_u8.data(), ws.attn_sc.data());
            qlinear_batch_preq<true>(ly.ffn_down, ws.h_cur.data(), L, ws, true);
        }

        float logits[16];
        auto emit_heads = [&](const float* hn, size_t t_idx) {
            const size_t gi = global_off + t_idx;

            fp32_linear_row(w_end_, b_end_, hn, logits, D, NUM_DIACRITICS);
            log_softmax_row(logits, ws.end_logp.data() + gi * NUM_DIACRITICS, NUM_DIACRITICS);

            fp32_linear_row(w_fam_, b_fam_, hn, logits, D, 5);
            log_softmax_row(logits, ws.fam_logp.data() + gi * 5, 5);

            fp32_linear_row(w_tan_, b_tan_, hn, logits, D, 2);
            log_softmax_row(logits, ws.tan_logp.data() + gi * 2, 2);

            float* p_out = ws.pron_logp.data() + gi * 4;
            if (toks[t_idx].need_pron != 0) {
                fp32_linear_row(w_pron_, b_pron_, hn, logits, D, 4);
                log_softmax_row(logits, p_out, 4);
            } else {
                p_out[0] = p_out[1] = p_out[2] = p_out[3] = 0.0f;
            }
            if (toks[t_idx].need_core != 0 && core_emb_) fp32_linear_row(w_core_, b_core_, hn, ws.core_q.data() + gi * CORE_DIM, D, CORE_DIM);
        };
        alignas(32) float hn[D_MODEL_V2];
        for (size_t t = keep_s; t < keep_e; ++t) {
            rmsnorm_batch(ws.h_cur.data() + t * D, norm_final_g_, hn, 1, D);
            emit_heads(hn, t);
        }
    }

    bool valid_ = false;
    size_t d_model_ = 0;
    size_t n_layers_ = 0;
    size_t d_rec_ = 0;
    size_t d_ff_ = 0;
    size_t conv_k_ = 0;
    uint32_t vocab_size_ = 0;
    uint16_t word_emb_rows_ = 0;
    uint16_t hash_buckets_ = 0;
    uint32_t hash_mask_ = 0;
    uint16_t n_dense_ = 0;

    const uint16_t* wid_to_row_ = nullptr;
    const uint64_t* w2r_bits_ = nullptr;
    const uint32_t* w2r_super_ = nullptr;
    const uint16_t* w2r_nz_ = nullptr;
    uint32_t w2r_nz_count_ = 0;
    float word_emb_scale_ = 0.0f;
    const int8_t* word_emb_ = nullptr;
    float hash_emb_scale_ = 0.0f;
    const int8_t* hash_emb_ = nullptr;
    const float* part_emb_ = nullptr;
    const float* pos_emb_ = nullptr;
    const float* feat_w_ = nullptr;
    const float* feat_b_ = nullptr;

    std::vector<Layer> layers_;
    struct alignas(64) PackedBlock { int8_t b[64]; };
    std::unique_ptr<PackedBlock[]> packed_;
    const float* norm_final_g_ = nullptr;
    const float* w_end_ = nullptr;
    const float* b_end_ = nullptr;
    const float* w_fam_ = nullptr;
    const float* b_fam_ = nullptr;
    const float* w_tan_ = nullptr;
    const float* b_tan_ = nullptr;
    const float* w_pron_ = nullptr;
    const float* b_pron_ = nullptr;
    const float* crf_trans_ = nullptr;

    // Reading head
    static constexpr uint32_t CORE_PAT_ROWS = 4096;
    uint32_t core_mask_ = 0;
    bool core_letters_ = false;
    const float* core_scale_ = nullptr;
    const float* w_core_ = nullptr;
    const float* b_core_ = nullptr;
    const int8_t* core_bias_ = nullptr;
    const uint8_t* core_emb_ = nullptr;   // signed 4-bit values, column k with column k + 16
    const int8_t* pat_emb_ = nullptr;
    const int8_t* vf_emb_ = nullptr;
    const int8_t* cpos_emb_ = nullptr;
};

} // namespace tashkeel
