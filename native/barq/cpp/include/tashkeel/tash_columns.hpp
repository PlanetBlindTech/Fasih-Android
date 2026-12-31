#pragma once
// TASH_COMP_COLUMNS (method 6): lossless container designed around the structure of a TASH image and decoding speed.
//  1. Values that follow from others (offsets, ranks, hash keys, popcount tables, zero-point sums) are not stored.
//  2. The rest is split into homogeneous byte columns. A column is decoded by one tight loop.
//  3. Columns are coded with prefix codes of at most 11 bits, chosen by small contexts. A symbol costs one table
//     lookup and a shift: no multiplication, no data-dependent branch. Every column is cut into four lanes that are
//     decoded together, so the lookup latencies overlap.
//  4. Columns whose symbols are often near certain use a state coder (tANS), which can spend less than one bit on a symbol.
// Each section is described once by a template that runs as decoder (tc::Dec) or as encoder (tools/pack_columns.cpp).

#include "tashkeel/format.hpp"
#include "tashkeel/bit_fst.hpp"
#include "tashkeel/tash_prefilter.hpp"
#include "tashkeel/tiny_inflate.hpp"

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <memory>
#include <chrono>
#include <thread>
#include <vector>

#if defined(__GNUC__) || defined(__clang__)
#define TASH_TC_INLINE inline
#define TASH_TC_LAMBDA
#else
#define TASH_TC_INLINE inline
#define TASH_TC_LAMBDA
#endif

namespace tashkeel {
namespace tc {

enum SecKind : uint32_t { SK_TPF = 0, SK_FST = 1, SK_WORDS = 2, SK_CBG = 3, SK_NEURAL = 4, SK_TREES = 5, SK_VAL = 6, SK_WMODEL = 7, SK_CMODEL = 8, SK_EXTRA = 9, SK_FMODEL = 10, SK_NEURAL2 = 11, SK_READ = 12 };

constexpr uint32_t MAX_LOG = 11;       // longest code; five symbols fit into one 64-bit refill
constexpr uint32_t LANES = 4;
constexpr size_t LANE_MIN = 64;        // shorter columns use a single lane

// ans: the group uses the state coder below instead of prefix codes; for columns whose symbols are often near certain.
struct GroupSpec { uint32_t nctx, nsym; bool ans = false; };
struct GRef { uint32_t g; };
template <size_t N> constexpr GRef gbase(const GroupSpec (&)[N], size_t k) { return GRef{static_cast<uint32_t>(k)}; }

struct ByteReader {
    const uint8_t* p = nullptr;
    size_t n = 0, pos = 0;
    bool ok = true;
    uint32_t u8() { if (pos >= n) { ok = false; return 0; } return p[pos++]; }
    uint32_t u32() { uint32_t v = 0; if (pos > n || n - pos < 4) { ok = false; return 0; } std::memcpy(&v, p + pos, 4); pos += 4; return v; }
    uint32_t var() {
        uint32_t v = 0;
        for (uint32_t s = 0; s < 35; s += 7) { const uint32_t b = u8(); v |= (b & 0x7Fu) << (s & 31u); if (!(b & 0x80u)) return v; }
        ok = false; return 0;
    }
};

// Code lengths -> table indexed by the next `log` bits (first bit in bit 0). Entry: symbol << 8 | length.
// Length 15 marks the only symbol of a table; it takes no bits.
inline bool build_prefix_table(const uint8_t* len, uint32_t nsym, uint32_t log, uint16_t* out) {
    const uint32_t size = 1u << log;
    uint32_t cnt[16] = {}, next[17] = {};
    for (uint32_t s = 0; s < nsym; ++s) ++cnt[len[s]];
    if (cnt[15]) {
        for (uint32_t s = 0; s < nsym; ++s) if (len[s] == 15u) { std::fill(out, out + size, static_cast<uint16_t>(s << 8)); return true; }
    }
    uint32_t code = 0;
    for (uint32_t l = 1; l <= log; ++l) { next[l] = code; code = (code + cnt[l]) << 1; }
    for (uint32_t l = log + 1u; l < 15u; ++l) if (cnt[l]) return false;
    if (code != size * 2u) return false;                  // the code must be complete
    for (uint32_t s = 0; s < nsym; ++s) {
        const uint32_t l = len[s];
        if (l == 0u) continue;
        uint32_t c = next[l]++, r = 0;
        for (uint32_t i = 0; i < l; ++i) { r = (r << 1) | (c & 1u); c >>= 1; }
        const uint16_t e = static_cast<uint16_t>((s << 8) | l);
        for (uint32_t i = r; i < size; i += 1u << l) out[i] = e;
    }
    return true;
}

// State coder (tANS): the tables of a group have one size, so that the state carries over from table to table. A step reads
// the entry of the state (new state base | bits to read << 16 | symbol << 24) and adds the next bits to the base.
// freq: slots of every symbol, adding up to the table size.
constexpr uint32_t ans_spread(uint32_t size) { return (size >> 1) + (size >> 3) + 3u; }      // odd for size >= 16
constexpr uint32_t ANS_MIN_LOG = 5;
inline bool build_ans_table(const uint16_t* freq, uint32_t nsym, uint32_t log, uint32_t* out) {
    const uint32_t size = 1u << log, step = ans_spread(size);
    uint32_t sum = 0, p = 0;
    for (uint32_t s = 0; s < nsym; ++s) sum += freq[s];
    if (sum != size || log < ANS_MIN_LOG) return false;
    for (uint32_t s = 0; s < nsym; ++s) for (uint32_t i = 0; i < freq[s]; ++i) { out[p] = s << 24; p = (p + step) & (size - 1u); }
    uint32_t next[256];
    for (uint32_t s = 0; s < nsym; ++s) next[s] = freq[s];
    for (uint32_t u = 0; u < size; ++u) {
        const uint32_t s = out[u] >> 24, x = next[s]++;
        uint32_t nb = 0;
        while ((x << nb) < size) ++nb;
        out[u] = (s << 24) | (nb << 16) | ((x << nb) - size);
    }
    return true;
}

// Model  : [u32 hdr_comp][u32 hdr_raw][deflated hdr]   hdr = context maps + code lengths or slot counts + side parameters
// Stream : [u32 column bytes][u32 raw-bit bytes][columns][raw bits, 8 bytes of padding included]
struct GroupTables { const uint16_t* map = nullptr; const uint16_t* tab = nullptr; const uint32_t* ans = nullptr; uint32_t log = 0; };
class Model {
public:
    ByteReader side;               // parameters written by the encoder (already inflated)
    GroupTables grp[20];

    // Returns the number of bytes consumed, 0 on error.
    size_t open(const uint8_t* src, size_t len, const GroupSpec* gs, size_t ng) {
        ByteReader h{src, len};
        const uint32_t hc = h.u32(), hr = h.u32();
        if (!h.ok || hr > (1u << 22) || hc > len - 8u || ng > 20u) return 0;
        hdr_.resize(hr);
        size_t w = 0;
        if (!tiny_inflate_raw(src + 8, hc, hdr_.data(), hr, &w) || w != hr) return 0;
        side = ByteReader{hdr_.data(), hr};
        size_t total = 0, ents = 0, aents = 0, mo[20], to[20];
        for (size_t g = 0; g < ng; ++g) {
            const uint32_t nt = side.u8(), log = side.u8();
            if (!side.ok || nt == 0u || nt > 32u || log == 0u || log > MAX_LOG) return 0;
            nt_[g] = nt; grp[g].log = log;
            size_t& e = gs[g].ans ? aents : ents;
            mo[g] = total; to[g] = e;
            total += gs[g].nctx; e += static_cast<size_t>(nt) << log;
        }
        map_.reset(new uint16_t[total]);
        tab_.reset(new uint16_t[ents]);
        ans_.reset(new uint32_t[aents]);
        uint8_t ln[256];
        uint16_t fq[256];
        for (size_t g = 0; g < ng; ++g) {
            uint16_t* mp = map_.get() + mo[g];
            uint16_t* tb = gs[g].ans ? nullptr : tab_.get() + to[g];
            uint32_t* ab = gs[g].ans ? ans_.get() + to[g] : nullptr;
            grp[g].map = mp; grp[g].tab = tb; grp[g].ans = ab;
            for (uint32_t c = 0; c < gs[g].nctx; ++c) {
                const uint32_t m = nt_[g] > 1u ? side.u8() : 0u;
                if (m >= nt_[g]) return 0;
                mp[c] = static_cast<uint16_t>(m << grp[g].log);
            }
            for (uint32_t t = 0; t < nt_[g]; ++t) {
                if (ab) {
                    for (uint32_t s = 0; s < gs[g].nsym; ++s) { const uint32_t v = side.u8(); fq[s] = static_cast<uint16_t>(v < 224u ? v : ((v - 224u) << 8) | side.u8()); }
                    if (!side.ok || !build_ans_table(fq, gs[g].nsym, grp[g].log, ab + (static_cast<size_t>(t) << grp[g].log))) return 0;
                    continue;
                }
                for (uint32_t s = 0; s < gs[g].nsym; s += 2u) { const uint32_t v = side.u8(); ln[s] = v & 15u; if (s + 1u < gs[g].nsym) ln[s + 1u] = static_cast<uint8_t>(v >> 4); }
                if (!side.ok || !build_prefix_table(ln, gs[g].nsym, grp[g].log, tb + (static_cast<size_t>(t) << grp[g].log))) return 0;
            }
        }
        return 8u + static_cast<size_t>(hc);
    }
private:
    uint32_t nt_[20] = {};
    std::vector<uint8_t> hdr_;
    std::unique_ptr<uint16_t[]> map_, tab_;
    std::unique_ptr<uint32_t[]> ans_;
};

#ifndef TASH_TC_ARENA_BLOCK
#define TASH_TC_ARENA_BLOCK (size_t(1) << 20)
#endif
// Stage times of the decoder, for tools/pack_columns.cpp only.
#ifdef TASH_TC_PROFILE
struct Prof { double t[64] = {}; std::chrono::steady_clock::time_point a; void go() { a = std::chrono::steady_clock::now(); } void at(int k) { const auto b = std::chrono::steady_clock::now(); t[k] += std::chrono::duration<double, std::milli>(b - a).count(); a = b; } };
inline Prof& prof() { static Prof p; return p; }
#define TASH_P0 prof().go()
#define TASH_P(k) prof().at(k)
#else
#define TASH_P0 ((void)0)
#define TASH_P(k) ((void)0)
#endif
inline void cpu_pause() {
#if defined(TASH_CRC_CLMUL)
    _mm_pause();
#elif (defined(__aarch64__) || (defined(__arm__) && __ARM_ARCH >= 7)) && (defined(__GNUC__) || defined(__clang__))
    __asm__ __volatile__("yield");
#endif
}
// Waiting for another worker: a short spin first, because giving up the time slice is a system call.
struct Backoff { uint32_t n = 0; void operator()() { if (++n < 2000u) cpu_pause(); else std::this_thread::yield(); } };
// Scratch memory of one worker, reused by all sections it decodes: fresh pages are expensive.
class Arena {
public:
    void* get(size_t bytes) {
        bytes = (bytes + 63u) & ~size_t(63);
        while (cur_ < blocks_.size() && used_ + bytes > blocks_[cur_].n) { ++cur_; used_ = 0; }
        if (cur_ == blocks_.size()) { const size_t n = std::max<size_t>(bytes, TASH_TC_ARENA_BLOCK); std::unique_ptr<uint8_t[]> o(new uint8_t[n]); uint8_t* const q = o.get(); blocks_.push_back(Block{std::move(o), q, n}); used_ = 0; }
        void* p = blocks_[cur_].p + used_;
        used_ += bytes;
#ifdef TASH_LOAD_TIMING
        size_t t = used_;
        for (size_t i = 0; i < cur_; ++i) t += blocks_[i].n;
        high = std::max(high, t);
#endif
        return p;
    }
#ifdef TASH_LOAD_TIMING
    size_t high = 0;
#endif
    void reset() { cur_ = 0; used_ = 0; }
    // Memory of the caller to be used first; free_all() lets go of it.
    void adopt(uint8_t* p, size_t n) { free_all(); if (TASH_TC_ARENA_BLOCK > 1u) blocks_.push_back(Block{nullptr, p, n}); }      // block size 1: every buffer on the heap, for sanitizers
    void free_all() { blocks_.clear(); blocks_.shrink_to_fit(); reset(); }
    struct Scope {
        Arena& a; size_t c, u;
        explicit Scope(Arena& x) : a(x), c(x.cur_), u(x.used_) {}
        ~Scope() { a.cur_ = c; a.used_ = u; }
        Scope(const Scope&) = delete;
        Scope& operator=(const Scope&) = delete;
    };
private:
    struct Block { std::unique_ptr<uint8_t[]> own; uint8_t* p; size_t n; };
    std::vector<Block> blocks_;
    size_t cur_ = 0, used_ = 0;
};
inline Arena& arena() { static thread_local Arena a; return a; }

// Uninitialised scratch array with room for 16 more elements; lives until the enclosing Arena::Scope ends.
template <class T> struct Buf {
    T* p = nullptr;
    Buf() = default;
    explicit Buf(size_t k) : p(static_cast<T*>(arena().get((k + 16u) * sizeof(T)))) {}
    T& operator[](size_t i) { return p[i]; }
    const T& operator[](size_t i) const { return p[i]; }
    T* data() { return p; }
    const T* data() const { return p; }
};
// Eight copies of a byte, for expanding per-item values to variable-length lists without a branch.
TASH_TC_INLINE void splat8(uint8_t* d, uint32_t v) { const uint64_t x = static_cast<uint64_t>(v) * 0x0101010101010101ull; std::memcpy(d, &x, 8); }

inline uint32_t bitlen(uint32_t v) { uint32_t n = 0; while (v) { ++n; v >>= 1; } return n; }
inline uint32_t zz(int32_t v) { return (static_cast<uint32_t>(v) << 1) ^ static_cast<uint32_t>(v >> 31); }
inline int32_t unzz(uint32_t v) { return static_cast<int32_t>(v >> 1) ^ -static_cast<int32_t>(v & 1u); }

// Token for unsigned v < 2^24: [0,16) direct, then 2 mantissa bits per octave + raw low bits.
constexpr uint32_t TOK_N = 16 + 20 * 4;
struct TokTables {
    uint32_t base[256] = {};
    uint8_t bits[256] = {};
    TokTables() { for (uint32_t c = 0; c < TOK_N; ++c) { bits[c] = static_cast<uint8_t>(c < 16u ? 0u : ((c - 16u) >> 2) + 2u); base[c] = c < 16u ? c : (4u | ((c - 16u) & 3u)) << bits[c]; } }
};
inline const TokTables& tok_tables() { static const TokTables t; return t; }
inline uint32_t tok_of(uint32_t v, uint32_t& lo, uint32_t& n) {
    n = 0; lo = 0;
    if (v < 16u) return v;
    const uint32_t bl = bitlen(v);
    n = bl - 3u; lo = v & ((1u << n) - 1u);
    return 16u + ((bl - 5u) << 2) + ((v >> n) & 3u);
}

TASH_TC_INLINE uint64_t load64(const uint8_t* p) { uint64_t v; std::memcpy(&v, p, 8); return v; }

struct Dec {
    static constexpr bool ENC = false;
    const GroupTables* grp = nullptr;
    ByteReader* side = nullptr;
    const uint8_t* base = nullptr;         // columns
    size_t cur = 0, end = 0;               // byte positions inside the columns
    const uint8_t* rb = nullptr;           // raw bits
    uint64_t rpos = 0, rlim = 0;
    size_t rbytes = 0;
    bool ok = true;

    bool open(Model& m, const uint8_t* src, size_t len) {
        ByteReader h{src, len};
        const uint32_t nc = h.u32(), nr = h.u32();
        if (!h.ok || nr < 8u || 8ull + nc + nr != len) return false;
        grp = m.grp; side = &m.side;
        base = src + 8; end = nc;
        rb = base + nc; rbytes = nr; rlim = nr - 8u;
        return true;
    }

    // Decodes a[0, n). ctx(i, prev, k): prev = a[i - 1], or init at the start of a lane; k = position inside the lane.
    template <class F> TASH_TC_INLINE void pass(GRef gr, uint8_t* a, size_t n, uint32_t init, F ctx) { run<false>(gr, a, n, init, ctx); }
    // The same for groups with the state coder; every lane starts with 16 bits of state and must end in state 0.
    template <class F> TASH_TC_INLINE void pass_ans(GRef gr, uint8_t* a, size_t n, uint32_t init, F ctx) { run<true>(gr, a, n, init, ctx); }
    template <bool ANS, class F>
    TASH_TC_INLINE void run(GRef gr, uint8_t* a, size_t n, uint32_t init, F ctx) {
        if (n == 0u) return;
        const bool wide = n >= LANE_MIN;
        size_t st[LANES + 1u] = {cur, 0, 0, 0, 0};
        if (wide) {
            if (!ok || end - cur < 12u) { ok = false; std::memset(a, 0, n); return; }
            uint32_t l[3];
            std::memcpy(l, base + cur, 12);
            st[0] = cur + 12u;
            for (uint32_t i = 0; i < 3u; ++i) { st[i + 1u] = st[i] + l[i]; if (st[i + 1u] > end) { ok = false; std::memset(a, 0, n); return; } }
        }
        const uint16_t* const mp = grp[gr.g].map;
        const uint16_t* const tb = grp[gr.g].tab;
        const uint32_t* const ab = grp[gr.g].ans;
        (void)tb; (void)ab;
        const uint64_t mask = (1ull << grp[gr.g].log) - 1u;
        const uint8_t* const bs = base;
        const size_t lim = end;                       // eight readable bytes follow the columns
#define TASH_LOAD(p) (load64(bs + std::min<size_t>(static_cast<size_t>((p) >> 3), lim)) >> ((p) & 7u))
#define TASH_STEP(w, s, v, x, i, k) if constexpr (ANS) { \
            const uint32_t e_ = ab[mp[ctx((i), v, (k))] + x], nb_ = (e_ >> 16) & 31u; v = e_ >> 24; \
            x = (e_ & 0xFFFFu) + static_cast<uint32_t>(w & ~(~0ull << nb_)); w >>= nb_; s += nb_; a[(i)] = static_cast<uint8_t>(v); \
        } else { const uint32_t e_ = tb[mp[ctx((i), v, (k))] + (w & mask)]; v = e_ >> 8; w >>= (e_ & 63u); s += e_; a[(i)] = static_cast<uint8_t>(v); }
        const size_t m = wide ? n / LANES : 0u;
        uint64_t p3 = static_cast<uint64_t>(st[wide ? 3 : 0]) * 8u;
        uint32_t v3 = init, x0 = 0, x1 = 0, x2 = 0, x3 = 0;
#define TASH_START(l) if constexpr (ANS) { x##l = static_cast<uint32_t>(TASH_LOAD(p##l) & mask); p##l += 16u; }
        TASH_START(3)
        size_t k = 0;
        if (wide) {
            uint64_t p0 = static_cast<uint64_t>(st[0]) * 8u, p1 = static_cast<uint64_t>(st[1]) * 8u, p2 = static_cast<uint64_t>(st[2]) * 8u;
            uint32_t v0 = init, v1 = init, v2 = init;
            TASH_START(0) TASH_START(1) TASH_START(2)
#define TASH_LANE(l) { uint64_t w = TASH_LOAD(p##l); uint32_t s = 0; \
            TASH_STEP(w, s, v##l, x##l, m * l + k, k) TASH_STEP(w, s, v##l, x##l, m * l + k + 1u, k + 1u) TASH_STEP(w, s, v##l, x##l, m * l + k + 2u, k + 2u) \
            TASH_STEP(w, s, v##l, x##l, m * l + k + 3u, k + 3u) TASH_STEP(w, s, v##l, x##l, m * l + k + 4u, k + 4u) p##l += s & 255u; }
            for (; k + 5u <= m; k += 5u) { TASH_LANE(0) TASH_LANE(1) TASH_LANE(2) TASH_LANE(3) }
#undef TASH_LANE
#define TASH_LANE(l) { uint64_t w = TASH_LOAD(p##l); uint32_t s = 0; TASH_STEP(w, s, v##l, x##l, m * l + k, k) p##l += s & 255u; }
            for (; k < m; ++k) { TASH_LANE(0) TASH_LANE(1) TASH_LANE(2) TASH_LANE(3) }
#undef TASH_LANE
            ok = ok && ((p0 + 7u) >> 3) == st[1] && ((p1 + 7u) >> 3) == st[2] && ((p2 + 7u) >> 3) == st[3] && (x0 | x1 | x2) == 0u;
        }
        for (size_t i = wide ? m * 3u + k : 0u; i < n; ++i, ++k) { uint64_t w = TASH_LOAD(p3); uint32_t s = 0; TASH_STEP(w, s, v3, x3, i, k) p3 += s & 255u; }
#undef TASH_STEP
#undef TASH_START
#undef TASH_LOAD
        ok = ok && x3 == 0u;
        cur = static_cast<size_t>((p3 + 7u) >> 3);
        if (cur > end) { ok = false; cur = end; }
    }
    // n <= 24 raw bits
    TASH_TC_INLINE void bits(uint32_t n, uint32_t& v) {
        v = static_cast<uint32_t>((load64(rb + std::min(rpos >> 3, rlim)) >> (rpos & 7u)) & ((1ull << n) - 1ull));
        rpos += n;
    }
    void nibbles(uint8_t* a, size_t n) {
        uint64_t q = rpos;
        const uint8_t* const r = rb;
        const uint64_t lim = rlim;
        size_t i = 0;
        for (; i + 12u <= n; i += 12u, q += 48u) {
            const uint64_t w = load64(r + std::min(q >> 3, lim)) >> (q & 7u);
            for (uint32_t k = 0; k < 12u; ++k) a[i + k] = static_cast<uint8_t>((w >> (k * 4u)) & 15u);
        }
        for (; i < n; ++i, q += 4u) a[i] = static_cast<uint8_t>((load64(r + std::min(q >> 3, lim)) >> (q & 7u)) & 15u);
        rpos = q;
    }
    void side_u32(uint32_t& v) { v = side->u32(); }
    void side_u8(uint32_t& v) { v = side->u8(); }
    void side_var(uint32_t& v) { v = side->var(); }
    bool done() const { return ok && cur == end && ((rpos + 7u) >> 3) + 8u == rbytes && side->ok; }
};

// Array of tokenised integers; ctx sees the previous token.
template <class IO, class F>
TASH_TC_INLINE void pass_uint(IO& io, GRef g, uint32_t* v, size_t n, uint32_t init, F ctx) {
    Arena::Scope scope(arena());
    Buf<uint8_t> t(n);
    uint32_t lo = 0, k = 0;
    if (IO::ENC) for (size_t i = 0; i < n; ++i) t[i] = static_cast<uint8_t>(tok_of(v[i], lo, k));
    io.pass(g, t.data(), n, init, ctx);
    const TokTables& T = tok_tables();
    IO& r = io;
    for (size_t i = 0; i < n; ++i) {
        const uint32_t c = t[i];
        if (IO::ENC) (void)tok_of(v[i], lo, k);
        r.bits(T.bits[c], lo);
        if (!IO::ENC) v[i] = T.base[c] + lo;
    }
}
// Column of flags, eight per symbol.
template <class IO> void pass_bits(IO& io, GRef g, uint8_t* a, size_t n, uint32_t c) {
    const size_t nb = (n + 7u) >> 3;
    Arena::Scope scope(arena());
    Buf<uint8_t> t(nb);
    if (IO::ENC) { std::memset(t.data(), 0, nb); for (size_t i = 0; i < n; ++i) t[i >> 3] = static_cast<uint8_t>(t[i >> 3] | ((a[i] & 1u) << (i & 7u))); }
    io.pass(g, t.data(), nb, 0, [=](size_t, uint32_t, size_t) TASH_TC_LAMBDA { return c; });
    if (!IO::ENC) {
        for (size_t i = 0; i < (n >> 3); ++i) {
            const uint64_t m = (static_cast<uint64_t>(t[i]) * 0x0101010101010101ull) & 0x8040201008040201ull;   // byte k keeps bit k
            const uint64_t y = ((m + 0x7F7F7F7F7F7F7F7Full) >> 7) & 0x0101010101010101ull;
            std::memcpy(a + i * 8u, &y, 8);
        }
        for (size_t i = n & ~size_t(7); i < n; ++i) a[i] = (t[i >> 3] >> (i & 7u)) & 1u;
    }
}
template <class IO> TASH_TC_INLINE void raw4(IO& io, uint8_t* a, size_t n) { io.nibbles(a, n); }

// ---------------------------------------------------------------------------------------------- letter contexts
// The letters of a word say much about its diacritics: an alef carries none, the last letter fixes most endings. The
// trie decoder therefore leaves a context for every word in the word's own (still empty) row of the word table.
// A state sums up a prefix: bits 0-19 positions of alefs before the last letter, 20-21 place of a leading article,
// 22-23 last letter but one (1 = yeh, 2 = waw), 24-29 last letter.
constexpr uint32_t L_ALEF = 6, L_LAM = 29, L_WAW = 33, L_YEH = 35, L_NONE = 38, ST_ART = 1u << 30;
// State of the children of a node except for their own letter; ST_ART asks for the article mark if that is a lam.
TASH_TC_INLINE uint32_t state_base(uint32_t p, uint32_t depth) {
    const uint32_t last = (p >> 24) & 63u, alef = static_cast<uint32_t>(last == L_ALEF);
    const uint32_t in_mask = alef & static_cast<uint32_t>(depth - 1u < 20u), art = alef & static_cast<uint32_t>(depth - 1u < 3u) & static_cast<uint32_t>((p & (3u << 20)) == 0u);
    return (p & 0x3FFFFFu) | (in_mask << ((depth - 1u) & 31u)) | ((static_cast<uint32_t>(last == L_YEH) | (static_cast<uint32_t>(last == L_WAW) << 1)) << 22) | (art << 30);
}
TASH_TC_INLINE uint32_t state_add(uint32_t base, uint32_t letter, uint32_t depth) {
    return (base & ~ST_ART) | (letter << 24) | (((base >> 30) & static_cast<uint32_t>(letter == L_LAM)) * ((depth & 3u) << 20));
}
// Context of a word: its length, alefs, article, last letter but one, and a class of its last letter.
inline uint32_t state_key(uint32_t st, uint32_t word_len) {
    static constexpr uint8_t CLS[64] = {0, 0, 0, 0, 0, 0, 3, 1, 1, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 6, 0, 5, 7, 0, 4};
    return (st & 0xFFFFFFu) | (word_len << 24) | (static_cast<uint32_t>(CLS[(st >> 24) & 63u]) << 29);
}
constexpr uint32_t state_flags(uint32_t st) { return ((st >> 24) & 63u) | ((st & (3u << 20)) ? 64u : 0u); }
constexpr uint32_t MAX_CTX = 8192;
struct CtxMap {
    std::vector<uint32_t> key;                       // sorted keys; the position is the context
    std::vector<uint16_t> slots = std::vector<uint16_t>(2u * MAX_CTX, 0xFFFFu);
    static uint32_t slot(uint32_t k) { return (k * 0x9E3779B1u) >> 18; }
    static_assert(2u * MAX_CTX == 1u << 14, "slot() yields 14 bits");
    bool build() {
        if (key.empty() || key.size() > MAX_CTX) return false;
        for (size_t i = 0; i < key.size(); ++i) { uint32_t h = slot(key[i]); while (slots[h] != 0xFFFFu) h = (h + 1u) & (2u * MAX_CTX - 1u); slots[h] = static_cast<uint16_t>(i); }
        return true;
    }
    TASH_TC_INLINE uint32_t find(uint32_t k) const {
        for (uint32_t h = slot(k);; h = (h + 1u) & (2u * MAX_CTX - 1u)) { const uint32_t i = slots[h]; if (i == 0xFFFFu) return 0u; if (key[i] == k) return i; }
    }
    TASH_TC_INLINE void row(uint8_t* r, uint32_t st, uint32_t word_len) const { const uint32_t c = find(state_key(st, word_len)); r[0] = static_cast<uint8_t>(c); r[1] = static_cast<uint8_t>(c >> 8); r[2] = static_cast<uint8_t>(state_flags(st)); }
};

// ---------------------------------------------------------------------------------------------- FST
static constexpr GroupSpec FST_G[] = {
    {40 * 16 * 4, 16, true}, // 0 node flags (terminal, has child, tail, only child) | own letter, previous node flags, depth class
    {40, 39},             // 1 letter of an only child | own letter
    {40, 39},             // 2 child count - 2 | own letter
    {40 * 40 * 4, 38, true}, // 3 child letter | own letter, previous sibling (39 = none), children left
    {40, 64},             // 4 tail length | own letter
    {40 * 40, 38},        // 5 tail letter | previous two letters
};
constexpr size_t FST_NG = 6;

// The header, the nodes above the parts and the states of the first nodes of the parts.
struct Trunk {
    FstV5Header h{};
    uint32_t nterm = 0, first = 0, last = 0, depth = 0;          // terminal nodes of the trie; the level [first, last) is split
    std::vector<uint32_t> state;                                 // of the nodes [0, last)
    uint8_t* blob = nullptr;
    uint8_t *term = nullptr, *term_s = nullptr, *hasc = nullptr, *hasc_s = nullptr, *inn = nullptr, *tails = nullptr;
    size_t sb = 0;
    uint8_t* rows = nullptr;                                     // three bytes per word of this trie
};
constexpr uint64_t FST_CM = (1ull << 38) - 1ull;
inline uint8_t next_letter(uint64_t& m) { const uint32_t c = static_cast<uint32_t>(m) ? portable_ctz32(static_cast<uint32_t>(m)) : 32u + portable_ctz32(static_cast<uint32_t>(m >> 32)); m &= m - 1ull; return static_cast<uint8_t>(c); }
// Flags of a run of nodes into the two bitmaps; neighbouring parts share words. Writes 8 bytes after f[n - 1].
inline void put_flags(const Trunk& K, uint8_t* f, uint32_t n, uint32_t g) {
    auto put = [&](uint32_t word, uint64_t a, uint64_t b) {
        reinterpret_cast<std::atomic<uint64_t>*>(K.term)[word].fetch_or(a, std::memory_order_relaxed);
        reinterpret_cast<std::atomic<uint64_t>*>(K.hasc)[word].fetch_or(b, std::memory_order_relaxed);
    };
    std::memset(f + n, 0, 8);
    uint64_t a = 0, b = 0;
    uint32_t sh = g & 63u, w = g >> 6;
    for (uint32_t v = 0; v < n; v += 8u) {
        const uint64_t x = load64(f + v);
        const uint64_t t = ((x & 0x0101010101010101ull) * 0x0102040810204080ull) >> 56, c = (((x >> 1) & 0x0101010101010101ull) * 0x0102040810204080ull) >> 56;
        a |= t << sh; b |= c << sh; sh += 8u;
        if (sh >= 64u) { sh -= 64u; put(w++, a, b); a = t >> (8u - sh); b = c >> (8u - sh); }
    }
    if (a | b) put(w, a, b);
}
inline uint32_t bit_at(const uint8_t* b, uint32_t v) { return static_cast<uint32_t>((b[v >> 3] >> (v & 7u)) & 1u); }
template <class IO> bool code_trunk(IO& io, Trunk& K, uint8_t* blob, uint64_t blob_len, const CtxMap* cm, uint8_t* rows, uint64_t max_words) {
    FstV5Header& h = K.h;
    if (blob_len < 24 || (reinterpret_cast<uintptr_t>(blob) & 7u) != 0u) return false;
    if (IO::ENC) std::memcpy(&h, blob, 24);
    io.side_u32(h.num_nodes); io.side_u32(h.num_internal); io.side_u32(h.num_words);
    io.side_u32(h.tails_bytes); io.side_u32(h.bitmap_words); io.side_u32(h.super_blocks);
    const uint64_t bw = static_cast<uint64_t>(h.bitmap_words) * 8u, sb = (static_cast<uint64_t>(h.super_blocks) * 4u + 7u) & ~7ull;
    const uint64_t in_b = static_cast<uint64_t>(h.num_internal) * 8u;
    if (24u + 2u * bw + 2u * sb + in_b + h.tails_bytes != blob_len || h.num_nodes == 0 || h.num_words > max_words ||
        static_cast<uint64_t>(h.bitmap_words) * 64u < h.num_nodes) return false;
    if (!IO::ENC) std::memcpy(blob, &h, 24);
    K.blob = blob; K.sb = static_cast<size_t>(sb); K.rows = rows;
    K.term = blob + 24; K.term_s = K.term + bw; K.hasc = K.term_s + sb; K.hasc_s = K.hasc + bw; K.inn = K.hasc_s + sb; K.tails = K.inn + in_b;
    io.side_u32(K.nterm); io.side_u32(K.first); io.side_u32(K.last); io.side_u8(K.depth);
    if (K.first > K.last || K.last > h.num_nodes || K.last > (1u << 20) || K.nterm > h.num_words || K.first == 0u) return false;
    K.state.assign(K.last, L_NONE << 24);
    std::vector<uint8_t> dep(K.last, 0);
    uint32_t i = 0, t = 0, o = 0, nw = 0;
    for (uint32_t v = 0; v < K.first; ++v) {
        uint32_t f = IO::ENC ? (bit_at(K.term, v) | (bit_at(K.hasc, v) << 1)) : 0u;
        io.side_u8(f);
        uint8_t fl[16] = {static_cast<uint8_t>(f & 3u)};
        if (!IO::ENC) {
            put_flags(K, fl, 1, v);
            if (f & 1u) { if (nw >= K.nterm) return false; cm->row(rows + static_cast<size_t>(nw++) * 3u, K.state[v], dep[v]); }
        }
        if (!(f & 2u)) continue;
        if (i >= h.num_internal) return false;
        uint64_t nd = 0;
        if (IO::ENC) std::memcpy(&nd, K.inn + static_cast<size_t>(i) * 8u, 8);
        uint32_t lo = static_cast<uint32_t>(nd), hi = static_cast<uint32_t>(nd >> 32);
        io.side_u32(lo); io.side_u32(hi);
        nd = (static_cast<uint64_t>(hi) << 32) | lo;
        if (!IO::ENC) std::memcpy(K.inn + static_cast<size_t>(i) * 8u, &nd, 8);
        ++i;
        const uint32_t base = state_base(K.state[v], dep[v]);
        if (uint64_t m = nd & FST_CM) {
            uint64_t c = nd >> 38;
            for (; m; ++c) { const uint8_t x = next_letter(m); if (c >= K.last || c <= v) return false; K.state[c] = state_add(base, x, dep[v]); dep[c] = static_cast<uint8_t>(dep[v] + 1u); }
            continue;
        }
        uint32_t L = IO::ENC ? K.tails[o] : 0u, st = K.state[v];
        io.side_u8(L);
        if (static_cast<uint64_t>(o) + L + 4u > h.tails_bytes || K.nterm + t >= h.num_words || L > 24u) return false;
        for (uint32_t k = 0; k < L; ++k) {
            uint32_t c = IO::ENC ? K.tails[o + 1u + k] : 0u;
            io.side_u8(c);
            if (!IO::ENC) K.tails[o + 1u + k] = static_cast<uint8_t>(c);
            st = state_add(state_base(st, dep[v] + k), c & 63u, dep[v] + k);
        }
        const uint32_t wid = K.nterm + t++;
        if (!IO::ENC) {
            K.tails[o] = static_cast<uint8_t>(L); for (uint32_t k = 0; k < 3u; ++k) K.tails[o + 1u + L + k] = static_cast<uint8_t>(wid >> (k * 8u));
            cm->row(rows + static_cast<size_t>(wid) * 3u, st, dep[v] + L);
        }
        o += L + 4u;
    }
    for (uint32_t v = K.first; v < K.last; ++v) if (dep[v] != K.depth) return false;
    return true;
}

// Nodes are in BFS order, so the trie is coded level by level. The nodes of one level are split into K ranges; the
// subtrees below a range are contiguous in every deeper level, so the parts decode independently.
constexpr uint32_t TAIL_BATCH = 8192;
template <class IO> bool code_fst(IO& io, const Trunk& K, uint32_t first, uint32_t last, const CtxMap* cm) {
    const FstV5Header& h = K.h;
    uint8_t *const term = K.term, *const hasc = K.hasc, *const inn = K.inn, *const tails = K.tails;
    if (first < K.first || first > last || last > K.last) return false;
    const uint32_t nterm = K.nterm;
    constexpr uint64_t CM = FST_CM;
    auto letter = [](uint64_t& m) { return next_letter(m); };
    auto node = [&](uint32_t i) { uint64_t v; std::memcpy(&v, inn + static_cast<size_t>(i) * 8u, 8); return v; };
    auto bit = [](const uint8_t* b, uint32_t v) { return bit_at(b, v); };
    // where the part starts in every level: node, internal node, tail, tail byte, terminal node
    struct Level { uint32_t v = 0, i = 0, t = 0, o = 0, w = 0; };
    std::vector<Level> lev;
    uint32_t depth = K.depth, N = 0, NI = 0, NT = 0, nl = 0, W = 0;     // W = nodes of the widest level
    std::vector<uint8_t> ow0;                                       // encoder: letters of all nodes
    if (IO::ENC) {
        const uint32_t G = h.num_nodes;
        std::vector<Level> at(static_cast<size_t>(G) + 1u);
        ow0.assign(G, 38);
        for (uint32_t v = 0; v < G; ++v) {
            Level a = at[v];
            a.w += bit(term, v);
            if (bit(hasc, v)) {
                uint64_t m = node(a.i) & CM; uint32_t c = static_cast<uint32_t>(node(a.i) >> 38);
                ++a.i;
                if (m == 0u) { ++a.t; a.o += tails[a.o] + 4u; }
                else while (m) { ow0[c++] = letter(m); }
            }
            a.v = v + 1u; at[v + 1u] = a;
        }
        if (nterm != at[G].w || nterm + static_cast<uint64_t>(at[G].t) != h.num_words || at[G].o != h.tails_bytes || at[G].i != h.num_internal) return false;
        for (uint32_t a = first, b = last; a < b;) {
            lev.push_back(at[a]);
            N += b - a; W = std::max(W, b - a); NI += at[b].i - at[a].i; NT += at[b].t - at[a].t;
            uint32_t c0 = 0, c1 = 0;
            for (uint32_t i = at[a].i; i < at[b].i; ++i) if (uint64_t m = node(i) & CM) { const uint32_t c = static_cast<uint32_t>(node(i) >> 38); if (c1 == 0u) c0 = c; c1 = c; while (m) { (void)letter(m); ++c1; } }
            a = c0; b = c1;
        }
        nl = static_cast<uint32_t>(lev.size());
    }
    io.side_u32(N); io.side_u32(NI); io.side_u32(NT); io.side_u32(W); io.side_u8(nl);
    if (N > h.num_nodes || W > N || last - first > W || NI > h.num_internal || NT > NI || last - first > N) return false;
    lev.resize(static_cast<size_t>(nl) + 1u);
    for (uint32_t d = 0; d < nl; ++d) { io.side_var(lev[d].v); io.side_var(lev[d].i); io.side_var(lev[d].t); io.side_var(lev[d].o); io.side_var(lev[d].w); }
    // The scratch holds two levels and one batch of tails, however large the part is.
    const size_t R = static_cast<size_t>(W) + 40u, TC = std::min<size_t>(NT, static_cast<size_t>(TAIL_BATCH) + W);
    Buf<uint8_t> own(R), own2(R), l1(W), cnt(W), lm(R), c1(W), c2(W), ps(R), rem(R), po(R);      // own, st: this level, own2, st2: the next one
    Buf<uint32_t> tnode(TC);
    Buf<uint64_t> mset(W);
    Buf<uint8_t> fi(W), oi(W), to(TC);                               // flags and own letters of a level's internal nodes, own letters of tail nodes
    Buf<uint8_t> f0(W);                                             // flags of the level
    Buf<uint32_t> st(R), st2(R), sb(W), tst(TC), wst(W);            // states: nodes, internal nodes of the level, tail nodes, terminal nodes of the level
    static_assert(sizeof(uint32_t) * 8u == 32u, "eight states are filled at a time");
    uint32_t done = 0, n = last - first, ii = 0, nt = 0, nt0 = 0, d0 = 0, bad = 0;      // done = nodes of the levels above
    for (uint32_t i = 0; i < n; ++i) { st[i] = K.state[first + i]; own[i] = static_cast<uint8_t>(st[i] >> 24); }
    uint32_t tl_end[256];                                           // tails up to the end of each level
    // tails of the levels [d0, d1): letters followed by the word id; ids continue after the terminal nodes
    auto code_tails = [&](uint32_t d1) -> bool {
        Arena::Scope batch(arena());
        TASH_P0;
        Buf<uint8_t> tl(nt);
        if (IO::ENC) for (uint32_t d = d0, k = 0; d < d1; ++d) for (uint32_t o = lev[d].o; k < tl_end[d]; ++k) { if ((node(tnode[k]) >> 38) != o) return false; tl[k] = tails[o]; o += tl[k] + 4u; }
        const uint8_t* top = to.data();
        io.pass(gbase(FST_G, 4), tl.data(), nt, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(top[i]); });
        uint64_t nc = 0;
        for (uint32_t k = 0; k < nt; ++k) nc += tl[k];
        Buf<uint8_t> ch(static_cast<size_t>(nc)), qp(static_cast<size_t>(nc) + 64u), qo(static_cast<size_t>(nc) + 64u);
        {
            size_t o = 0;
            const uint64_t steps = 0x0202020202020100ull;
            for (uint32_t k = 0; k < nt; ++k) {
                const uint32_t L = tl[k];
                std::memcpy(qp.data() + o, &steps, 8); splat8(qo.data() + o, to[k]);
                if (L > 8u) { std::memset(qp.data() + o + 8u, 2, 56); std::memset(qo.data() + o + 8u, to[k], 56); }
                if (L > 64u) return false;
                o += L;
            }
        }
        if (IO::ENC) { size_t o = 0; for (uint32_t d = d0, k = 0; d < d1; ++d) for (uint32_t r = lev[d].o; k < tl_end[d]; ++k) { std::memcpy(ch.data() + o, tails + r + 1u, tl[k]); o += tl[k]; r += tl[k] + 4u; } }
        const uint8_t *qpp = qp.data(), *qop = qo.data(), *chp = ch.data();
        io.pass(gbase(FST_G, 5), ch.data(), static_cast<size_t>(nc), 39, [=](size_t i, uint32_t pv, size_t k) TASH_TC_LAMBDA -> uint32_t {
            const uint32_t q = qpp[i];
            if (q == 0u) return qop[i] * 40u + 39u;
            return pv * 40u + (q == 1u ? qop[i] : (k >= 2u ? chp[i - 2u] : 39u));
        });
        size_t o = 0;
        for (uint32_t d = d0, k = 0; d < d1; ++d) {
            uint64_t off = lev[d].o;
            uint32_t wid = nterm + lev[d].t;
            const uint32_t dep = K.depth + d;
            for (; k < tl_end[d]; ++k, ++wid) {
                const uint32_t L = tl[k];
                if (off + L + 4u > h.tails_bytes || wid >= h.num_words || dep + L > 31u) return false;
                uint8_t* t = tails + off;
                if (IO::ENC) { if (read_u24(t + 1u + L) != wid) return false; }
                else {
                    const uint64_t nd = off << 38;
                    std::memcpy(inn + static_cast<size_t>(tnode[k]) * 8u, &nd, 8);
                    t[0] = static_cast<uint8_t>(L); std::memcpy(t + 1, ch.data() + o, L);
                    uint32_t x = tst[k];
                    for (uint32_t j = 0; j < L; ++j) x = state_add(state_base(x, dep + j), ch[o + j] & 63u, dep + j);
                    cm->row(K.rows + static_cast<size_t>(wid) * 3u, x, dep + L);
                    t[1u + L] = static_cast<uint8_t>(wid); t[2u + L] = static_cast<uint8_t>(wid >> 8); t[3u + L] = static_cast<uint8_t>(wid >> 16);
                }
                o += L; off += L + 4u;
            }
        }
        TASH_P(28);
        nt0 += nt; nt = 0; d0 = d1;
        return true;
    };
    for (uint32_t d = 0; n != 0u; ++d, ++depth) {
        if (d >= nl) return false;
        const Level L = lev[d];
        const uint32_t dc = depth < 3u ? 0u : (depth < 5u ? 1u : (depth < 7u ? 2u : 3u));
        const uint8_t* const ow = own.data();
        uint8_t* const f = f0.data();
        if (L.v > h.num_nodes || n > h.num_nodes - L.v || L.i > h.num_internal) return false;
        const uint64_t child0 = d + 1u < nl ? lev[d + 1u].v : 0u;    // image position of local node hi
        if (IO::ENC) {
            uint32_t q = L.i;
            for (uint32_t i = 0; i < n; ++i) {
                uint32_t t = bit(term, L.v + i) | (bit(hasc, L.v + i) << 1);
                if (t & 2u) { const uint64_t nd = node(q++) & CM; if (nd == 0u) t |= 4u; else if ((nd & (nd - 1u)) == 0u) t |= 8u; }
                f[i] = static_cast<uint8_t>(t);
            }
        }
        TASH_P0;
        io.pass_ans(gbase(FST_G, 0), f, n, 0, [=](size_t i, uint32_t pv, size_t) TASH_TC_LAMBDA { return (ow[i] * 16u + pv) * 4u + dc; });
        TASH_P(20);
        // only children and child counts
        uint32_t n1 = 0, nm = 0;
        for (uint32_t i = 0; i < n; ++i) {
            const uint32_t t = f[i];
            c1[n1] = ow[i]; c2[nm] = ow[i];
            n1 += t >> 3; nm += static_cast<uint32_t>((t & 14u) == 2u);
        }
        uint32_t tot = 0;
        if (IO::ENC) {
            uint32_t q = L.i, a = 0, b = 0;
            for (uint32_t i = 0; i < n; ++i) if (f[i] & 2u) {
                uint64_t nd = node(q++) & CM;
                if (f[i] & 8u) l1[a++] = letter(nd);
                else if (nd) { uint32_t c = 0; while (nd) { lm[tot++] = letter(nd); ++c; } cnt[b++] = static_cast<uint8_t>(c - 2u); }
            }
            tot = 0;
        }
        TASH_P(21);
        const uint8_t *c1p = c1.data(), *c2p = c2.data();
        io.pass(gbase(FST_G, 1), l1.data(), n1, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(c1p[i]); });
        io.pass(gbase(FST_G, 2), cnt.data(), nm, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(c2p[i]); });
        TASH_P(22);
        for (uint32_t k = 0; k < nm; ++k) {
            const uint32_t c = cnt[k] + 2u;
            if (c > 38u || static_cast<uint64_t>(n1) + tot + c > W) return false;
            if (c <= 8u) {
                // children left (at most 3, counted down) and first-sibling flag, as eight-byte patterns
                splat8(po.data() + tot, c2[k]);
                const uint64_t r = 0x0001020303030303ull >> ((8u - c) * 8u), one = 1;
                std::memcpy(rem.data() + tot, &r, 8);
                std::memcpy(ps.data() + tot, &one, 8);
            } else {
                for (uint32_t j = 0; j < c; ++j) { po[tot + j] = c2[k]; ps[tot + j] = 0; rem[tot + j] = static_cast<uint8_t>(std::min<uint32_t>(c - j, 4u) - 1u); }
                ps[tot] = 1;
            }
            tot += c;
        }
        const uint32_t kids = n1 + tot;
        if (kids > W || static_cast<uint64_t>(done) + n + kids > N) return false;
        TASH_P(23);
        const uint8_t *pop = po.data(), *psp = ps.data(), *rp = rem.data();
        io.pass_ans(gbase(FST_G, 3), lm.data(), tot, 39, [=](size_t i, uint32_t pv, size_t) TASH_TC_LAMBDA { return (pop[i] * 40u + (psp[i] ? 39u : pv)) * 4u + rp[i]; });
        TASH_P(24);
        // child sets of the nodes with several children
        {
            uint32_t m = 0, pr = 0;
            for (uint32_t j = 0; j < tot; ++j) { const uint32_t x = lm[j]; bad |= static_cast<uint32_t>(x >= 38u) | (static_cast<uint32_t>(x <= pr) & (ps[j] ^ 1u)); pr = x; }
            for (uint32_t k = 0; k < nm; ++k) {
                const uint32_t c = cnt[k] + 2u;
                uint64_t w = (1ull << (lm[m] & 63u)) | (1ull << (lm[m + 1u] & 63u)) | (static_cast<uint64_t>(c > 2u) << (lm[m + 2u] & 63u)) | (static_cast<uint64_t>(c > 3u) << (lm[m + 3u] & 63u));
                for (uint32_t j = 4; j < c; ++j) w |= 1ull << (lm[m + j] & 63u);
                mset[k] = w; m += c;
            }
        }
        TASH_P(25);
        // internal nodes in order: tail, only child, otherwise several children
        uint32_t ni = 0;
        for (uint32_t i = 0; i < n; ++i) { const uint32_t t = f[i]; fi[ni] = static_cast<uint8_t>(t); oi[ni] = ow[i]; sb[ni] = st[i]; ni += (t >> 1) & 1u; bad |= static_cast<uint32_t>((t & 14u) == 12u || (t & 14u) == 14u || (t & 14u) == 4u || (t & 14u) == 8u); }
        uint32_t tn = 0;
        for (uint32_t i = 0; i < ni; ++i) tn += (fi[i] >> 2) & 1u;
        if (bad || ni > NI - ii || ni > h.num_internal - L.i || static_cast<uint64_t>(nt0) + nt + tn > NT || nt + tn > TC) return false;
        uint8_t* const row = inn + static_cast<size_t>(L.i) * 8u;
        uint32_t a = 0, b = 0, m = 0, next = 0;
        for (uint32_t i = 0; i < ni; ++i) {
            const uint32_t t = fi[i], tail = (t >> 2) & 1u, only = (t >> 3) & 1u, many = (tail | only) ^ 1u;
            const uint32_t c = many ? cnt[b] + 2u : only;
            const uint64_t set = many ? mset[b] : (static_cast<uint64_t>(only) << (l1[a] & 63u));
            const uint8_t* const src = many ? lm.data() + m : l1.data() + a;
            std::memcpy(own2.data() + next, src, 8);
            if (c > 8u) std::memcpy(own2.data() + next + 8u, src + 8, 32);
            bad |= only & static_cast<uint32_t>(l1[a] >= 38u);
            const uint64_t nd = ((child0 + next) << 38) | set;
            tnode[nt] = L.i + i; to[nt] = oi[i]; tst[nt] = sb[i];
            if (!IO::ENC) {
                const uint32_t x = state_base(sb[i], depth);
                uint32_t* const y = st2.data() + next;
                for (uint32_t j = 0; j < 8u; ++j) y[j] = x;
                for (uint32_t j = 8; j < c; ++j) y[j] = x;
            }
            if (IO::ENC) { if (!tail && node(L.i + i) != nd) return false; }
            else std::memcpy(row + static_cast<size_t>(i) * 8u, &nd, 8);
            nt += tail; a += only; b += many; m += many ? c : 0u; next += c;
        }
        ii += ni;
        if (bad) return false;
        if (!IO::ENC) {
            uint32_t* const y = st2.data();
            const uint8_t* const ol = own2.data();
            const uint32_t art = (depth & 3u) << 20;
            for (uint32_t j = 0; j < next; ++j) y[j] = (y[j] & ~ST_ART) | (static_cast<uint32_t>(ol[j]) << 24) | ((ol[j] == L_LAM && (y[j] & ST_ART)) ? art : 0u);
            uint32_t nw = 0;
            for (uint32_t i = 0; i < n; ++i) { wst[nw] = st[i]; nw += f[i] & 1u; }
            if (L.w > nterm || nw > nterm - L.w) return false;
            for (uint32_t i = 0; i < nw; ++i) cm->row(K.rows + (static_cast<size_t>(L.w) + i) * 3u, wst[i], depth);
            put_flags(K, f, n, L.v);
        }
        tl_end[d] = nt;
        done += n; n = next;
        std::swap(own, own2); std::swap(st, st2);
        TASH_P(26);
        if ((nt >= TAIL_BATCH || n == 0u) && !code_tails(d + 1u)) return false;
    }
    if (done != N || ii != NI || nt0 != NT) return false;
    return true;
}
inline bool finish_fst(const Trunk& K) {
    return detail::pf_build_popcnt_superblocks(K.term, K.h.bitmap_words, K.h.super_blocks, K.term_s, K.sb) &&
           detail::pf_build_popcnt_superblocks(K.hasc, K.h.bitmap_words, K.h.super_blocks, K.hasc_s, K.sb);
}

// --------------------------------------------------------------------------------- word meta + candidates
constexpr uint32_t R_HI = 222, R_NEXT = 255;          // core symbols: rank below 222, 222 + (rank - 222) / 256, next new core
static constexpr GroupSpec WORD_G[] = {
    {256, 256},               // 0 (role flags, word length) pair of a run | previous pair
    {256 * 9, 16},            // 1 candidate count - 1 and valency flag | pair, previous count
    {1, 256},                 // 2 repeat-core flags, eight per symbol
    {MAX_CTX, 256},           // 3 core symbol of the first candidate | letter context
    {16 * 256, 256},          // 4 core symbol of another candidate | size of the context's list, previous core symbol of the word
    {2, 256},                 // 5 low byte of a rank from 222 on
    {8 * 128, 256, true},     // 6 ending/flags at j = 0 | cc, last letter, article
    {8 * 2 * 256, 256, true}, // 7 ending/flags at j > 0 | cc, repeat, previous candidate's
    {8 * 256, 256, true},     // 8 first log-prob (value list 0, 255 = escape) | cc, ending/flags
    {8 * 8 * 32, 256, true},  // 9 log-prob step, cc > 2 (value list 1) | cc, j, previous log-prob class
    {1024, 256, true},        // 10 log-prob step, cc == 2 (value list 2) | first log-prob
    {3, 256},                 // 11 escaped value >> 4 (the low 4 bits are stored raw) | list
    {256, TOK_N},             // 12 run length - 1 | pair
    {4 * 256, 256},           // 13 key of a letter context | byte, the same byte of the previous key
    {2, 64},                  // 14 groups of a list | dictionary or context lists
    {2 * 32, TOK_N},          // 15 values in a group | kind, group
    {2 * 32, TOK_N},          // 16 step between the values of a group | kind, log2 size of the group
};
constexpr size_t WORD_NG = 17;


// Lists of numbers, each cut into groups with increasing values.
struct GroupedLists {
    std::vector<uint32_t> groups, group_n, v;            // groups of every list, values of every group, all values
    std::vector<uint32_t> start;                         // list i = v[start[i] .. start[i + 1])
};
template <class IO> bool code_lists(IO& io, GroupedLists& L, uint32_t nl, uint32_t kind) {
    uint32_t ng = static_cast<uint32_t>(L.group_n.size()), np = static_cast<uint32_t>(L.v.size());
    io.side_u32(ng); io.side_u32(np);
    if (nl == 0u || ng > (1u << 16) || np > (1u << 20)) return false;
    Buf<uint32_t> d(np);
    Buf<uint8_t> gn(nl), gi(ng), gl(np);
    if (IO::ENC) {
        uint32_t x = 0;
        for (uint32_t c = 0; c < nl; ++c) { if (L.groups[c] > 63u) return false; gn[c] = static_cast<uint8_t>(L.groups[c]); }
        for (uint32_t g = 0; g < ng; ++g) { uint32_t q = 0; for (uint32_t i = 0; i < L.group_n[g]; ++i, ++x) { d[x] = L.v[x] - q; q = L.v[x] + 1u; } }
    } else { L.groups.resize(nl); L.group_n.resize(ng); L.v.resize(np); }
    io.pass(gbase(WORD_G, 14), gn.data(), nl, 0, [=](size_t, uint32_t, size_t) TASH_TC_LAMBDA { return kind; });
    uint32_t x = 0;
    for (uint32_t c = 0; c < nl; ++c) { if (gn[c] > ng - x) return false; for (uint32_t i = 0; i < gn[c]; ++i) gi[x++] = static_cast<uint8_t>(std::min(i, 31u)); }
    if (x != ng) return false;
    const uint8_t *const gip = gi.data(), *const glp = gl.data();
    pass_uint(io, gbase(WORD_G, 15), L.group_n.data(), ng, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return kind * 32u + gip[i]; });
    x = 0;
    for (uint32_t g = 0; g < ng; ++g) { const uint32_t n1 = L.group_n[g]; if (n1 > np - x) return false; std::memset(gl.data() + x, static_cast<int>(bitlen(n1)), n1); x += n1; }
    if (x != np) return false;
    pass_uint(io, gbase(WORD_G, 16), d.data(), np, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return kind * 32u + glp[i]; });
    if (!IO::ENC) {
        for (uint32_t c = 0; c < nl; ++c) L.groups[c] = gn[c];
        x = 0;
        for (uint32_t g = 0; g < ng; ++g) { uint32_t q = 0; for (uint32_t i = 0; i < L.group_n[g]; ++i, ++x) { L.v[x] = (q + d[x]) & 0xFFFFFu; q = L.v[x] + 1u; } }
    }
    L.start.assign(static_cast<size_t>(nl) + 1u, 0u);
    uint32_t g = 0; x = 0;
    for (uint32_t c = 0; c < nl; ++c) { L.start[c] = x; for (uint32_t i = 0; i < L.groups[c]; ++i) x += L.group_n[g++]; }
    L.start[nl] = x;
    return true;
}
struct WordParams {
    uint8_t pair_rf[256] = {}, pair_wl[256] = {};
    // Cores seen with each letter context, grouped by falling log2 of their count, by offset inside a group.
    CtxMap map;
    GroupedLists dict, list;              // cores by word length; places in the dictionary of the length, by context
    std::vector<uint32_t> start, core;    // resolved list of context c = core[start[c] .. start[c + 1])
    std::vector<uint8_t> size_class;      // log2 of the list size
    uint32_t lp_n[3] = {};
    uint16_t lp[3][256] = {};             // increasing lists of the most frequent log-prob values / steps
};
template <class IO> bool code_word_params(IO& io, WordParams& P) {
    uint32_t n = 0;
    if (IO::ENC) for (uint32_t i = 0; i < 256u; ++i) if (P.pair_wl[i]) n = i + 1u;
    io.side_var(n);
    if (n > 256u) return false;
    for (uint32_t i = 0; i < n; ++i) { uint32_t a = P.pair_rf[i], b = P.pair_wl[i]; io.side_u8(a); io.side_u8(b); if (b == 0u || b > 31u) return false; P.pair_rf[i] = static_cast<uint8_t>(a); P.pair_wl[i] = static_cast<uint8_t>(b); }
    {
        uint32_t nc = static_cast<uint32_t>(P.map.key.size());
        io.side_u32(nc);
        if (nc == 0u || nc > MAX_CTX) return false;
        Buf<uint8_t> kb(nc);
        if (!IO::ENC) P.map.key.resize(nc);
        for (uint32_t k = 0; k < 4u; ++k) {
            if (IO::ENC) for (uint32_t c = 0; c < nc; ++c) kb[c] = static_cast<uint8_t>(P.map.key[c] >> (k * 8u));
            io.pass(gbase(WORD_G, 13), kb.data(), nc, 0, [=](size_t, uint32_t pv, size_t) TASH_TC_LAMBDA { return k * 256u + pv; });
            if (!IO::ENC) for (uint32_t c = 0; c < nc; ++c) P.map.key[c] = (k ? P.map.key[c] : 0u) | (static_cast<uint32_t>(kb[c]) << (k * 8u));
        }
        if (!code_lists(io, P.dict, 32u, 0u) || !code_lists(io, P.list, nc, 1u)) return false;
        P.start = P.list.start;
        P.size_class.resize(nc);
        P.core.resize(P.list.v.size());
        for (uint32_t c = 0; c < nc; ++c) {
            const uint32_t a = P.start[c], b = P.start[c + 1u], l = (P.map.key[c] >> 24) & 31u, d0 = P.dict.start[l], dn = P.dict.start[l + 1u] - d0;
            P.size_class[c] = static_cast<uint8_t>(std::min(bitlen(b - a), 15u));
            for (uint32_t i = a; i < b; ++i) { if (P.list.v[i] >= dn) return false; P.core[i] = P.dict.v[d0 + P.list.v[i]]; }
        }
        if (!P.map.build()) return false;
        P.core.push_back(0u);                                 // target of ranks out of range
    }
    for (uint32_t k = 0; k < 3u; ++k) {
        io.side_var(P.lp_n[k]);
        if (P.lp_n[k] > 255u) return false;
        uint32_t prev = 0;
        for (uint32_t i = 0; i < P.lp_n[k]; ++i) { uint32_t v = P.lp[k][i] - prev; io.side_var(v); prev += v; if (prev > 4095u) return false; P.lp[k][i] = static_cast<uint16_t>(prev); }
    }
    return true;
}

// Words [w0, w1): w0 is a multiple of 32. ctx_rows: letter contexts of all words, for the decoder the word rows themselves.
// Writes base table, local_off / length / count / role flags, the candidates and the presence bits of the valency table.
template <class IO>
bool code_words(IO& io, const WordParams& P, uint8_t* wm, uint32_t n_words, uint8_t* cands, uint32_t n_cands,
                uint32_t w0, uint32_t w1, uint32_t c0, uint32_t c1, uint32_t nxt, const uint8_t* ctx_rows, uint8_t* val_bits) {
    if (w0 > w1 || w1 > n_words || (w0 & 31u) != 0u || c0 > c1 || c1 > n_cands) return false;
#define TASH_G(k) gbase(WORD_G, k)
    const uint32_t n = w1 - w0, M = c1 - c0;
    const size_t base_b = ((static_cast<size_t>((n_words + 31u) >> 5) * 4u) + 7u) & ~size_t(7);
    uint8_t* const ent = wm + base_b + static_cast<size_t>(w0) * 3u;
    uint8_t* const cd = cands + static_cast<size_t>(c0) * 5u;
    if (M < n) return false;
    const uint32_t M1 = M - n;                                 // candidates after the first one of their word
    Buf<uint32_t> co; Buf<uint8_t> cef; Buf<uint16_t> lp(M);
    if (IO::ENC) { co = Buf<uint32_t>(M); cef = Buf<uint8_t>(M); for (uint32_t i = 0; i < M; ++i) { uint64_t v = 0; std::memcpy(&v, cd + static_cast<size_t>(i) * 5u, 5); co[i] = v & 0xFFFFFu; cef[i] = static_cast<uint8_t>(v >> 20); lp[i] = static_cast<uint16_t>(v >> 28); } }
    TASH_P0;
    // role flags and length, as runs
    Buf<uint8_t> pr(n), cc(n);
    {
        std::vector<uint8_t> rp; std::vector<uint32_t> rl;
        uint32_t nr = 0;
        if (IO::ENC) {
            for (uint32_t i = 0; i < n; ++i) { const uint8_t* r = ent + static_cast<size_t>(i) * 3u; uint32_t k = 0; while (k < 255u && !(P.pair_rf[k] == r[2] && P.pair_wl[k] == (r[1] & 31u))) ++k; pr[i] = static_cast<uint8_t>(k); cc[i] = static_cast<uint8_t>(r[1] >> 5); if (i == 0u || pr[i] != pr[i - 1u]) { rp.push_back(pr[i]); rl.push_back(0); } else ++rl.back(); }
            nr = static_cast<uint32_t>(rp.size());
        }
        io.bits(20, nr);
        if (nr > n) return false;
        rp.resize(nr); rl.resize(nr);
        io.pass(TASH_G(0), rp.data(), nr, 0, [](size_t, uint32_t pv, size_t) TASH_TC_LAMBDA { return pv; });
        const uint8_t* rpp = rp.data();
        pass_uint(io, TASH_G(12), rl.data(), nr, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(rpp[i]); });
        uint32_t o = 0;
        for (uint32_t k = 0; k < nr; ++k) { if (rl[k] >= n - o || P.pair_wl[rp[k]] == 0u) return false; if (!IO::ENC) std::memset(pr.data() + o, rp[k], rl[k] + 1u); o += rl[k] + 1u; }
        if (o != n) return false;
    }
    const uint8_t* const prp = pr.data();
    if (IO::ENC) for (uint32_t i = 0; i < n; ++i) cc[i] = static_cast<uint8_t>(cc[i] * 2u + bit_at(val_bits, w0 + i));
    io.pass(TASH_G(1), cc.data(), n, 16, [=](size_t i, uint32_t pv, size_t) TASH_TC_LAMBDA { return prp[i] * 9u + (pv >> 1); });
    if (!IO::ENC) {
        std::memset(cc.data() + n, 0, 8);
        uint8_t* const vb = val_bits + (w0 >> 3);
        for (uint32_t i = 0; i < n; i += 8u) vb[i >> 3] = static_cast<uint8_t>(((load64(cc.data() + i) & 0x0101010101010101ull) * 0x0102040810204080ull) >> 56);
    }
    for (uint32_t i = 0; i < n; ++i) cc[i] = static_cast<uint8_t>(cc[i] >> 1);
    { uint64_t t = 0; uint32_t mx = 0; for (uint32_t i = 0; i < n; ++i) { t += cc[i]; mx |= cc[i]; } if (t != M1 || mx > 7u) return false; }
    // letter contexts, before the rows are overwritten
    Buf<uint16_t> lc(n);
    Buf<uint8_t> lf(n);
    {
        const uint32_t nc = static_cast<uint32_t>(P.map.key.size());
        const uint8_t* const r = ctx_rows + static_cast<size_t>(w0) * 3u;
        for (uint32_t i = 0; i < n; ++i) { const uint32_t c = r[i * 3u] | (static_cast<uint32_t>(r[i * 3u + 1u]) << 8); lc[i] = static_cast<uint16_t>(c < nc ? c : 0u); lf[i] = r[i * 3u + 2u] & 127u; }
    }
    TASH_P(0);
    // per candidate after the first of its word: candidates of the word, first-of-list flag, core class
    Buf<uint8_t> c1n(M1), fst(M1), s0e(M1), e0e(M1), rep(M1);
    Buf<uint16_t> lce(M1);
    auto expand = [&](uint8_t* d, auto f) TASH_TC_LAMBDA { uint32_t k = 0; for (uint32_t i = 0; i < n; ++i) { splat8(d + k, f(i)); k += cc[i]; } };
    expand(c1n.data(), [&](uint32_t i) TASH_TC_LAMBDA { return static_cast<uint32_t>(cc[i]); });
    { uint32_t k = 0; for (uint32_t i = 0; i < n; ++i) { const uint64_t x = lc[i] * 0x0001000100010001ull; std::memcpy(lce.data() + k, &x, 8); std::memcpy(lce.data() + k + 4u, &x, 8); k += cc[i]; } }
    { uint32_t k = 0; const uint64_t one = 1; for (uint32_t i = 0; i < n; ++i) { std::memcpy(fst.data() + k, &one, 8); k += cc[i]; } }
    if (IO::ENC) { uint32_t k = 0, q = 0; for (uint32_t i = 0; i < n; ++i, ++q) for (uint32_t j = 1; j <= cc[i]; ++j) { ++q; rep[k++] = co[q] == co[q - 1u]; } }
    pass_bits(io, TASH_G(2), rep.data(), M1, 0);
    TASH_P(1);
    // core symbols: first candidates, then the others that do not repeat
    Buf<uint8_t> s0(n), s1(M1), lo8(M);
    Buf<uint16_t> pf1(M1), lc1(M1);
    uint32_t nh0 = 0, nh1 = 0;
    if (IO::ENC) {
        uint32_t nx = nxt, q = 0, k1 = 0, h0 = 0;
        std::vector<uint8_t> late;
        for (uint32_t i = 0; i < n; ++i) for (uint32_t j = 0; j <= cc[i]; ++j, ++q) {
            const uint32_t o = co[q];
            if (j && o == co[q - 1u]) continue;
            uint32_t sy = R_NEXT;
            if (o != nx) {
                uint32_t r = 0; const uint32_t a = P.start[lc[i]], b = P.start[lc[i] + 1u];
                while (a + r < b && P.core[a + r] != o) ++r;
                if (a + r == b || r >= R_HI + 32u * 256u) return false;
                sy = r < R_HI ? r : R_HI + ((r - R_HI) >> 8);
                if (r >= R_HI) { const uint8_t l = static_cast<uint8_t>(r - R_HI); if (j) late.push_back(l); else lo8[h0++] = l; }
            }
            if (j == 0u) s0[i] = static_cast<uint8_t>(sy); else s1[k1++] = static_cast<uint8_t>(sy);
            nx = std::max(nx, o + P.pair_wl[pr[i]] - 1u);
        }
        for (uint8_t l : late) lo8[h0++] = l;
    }
    const uint16_t* const lcp = lc.data();
    io.pass(TASH_G(3), s0.data(), n, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(lcp[i]); });
    TASH_P(2);
    expand(s0e.data(), [&](uint32_t i) TASH_TC_LAMBDA { return static_cast<uint32_t>(s0[i]); });
    uint32_t n1 = 0;
    {
        uint32_t seen = 0;                                      // 256 once the word has had a new core after its first one
        for (uint32_t k = 0; k < M1; ++k) {
            const uint32_t nr = (rep[k] ^ 1u) & 1u;
            seen &= fst[k] - 1u;
            lc1[n1] = lce[k]; pf1[n1] = static_cast<uint16_t>(seen | s0e[k]);
            seen |= nr << 8; n1 += nr;
        }
    }
    TASH_P(3);
    const uint16_t *const l1p = lc1.data(), *const fp = pf1.data();
    const uint8_t* const szp = P.size_class.data();
    io.pass(TASH_G(4), s1.data(), n1, 0, [=](size_t i, uint32_t pv, size_t) TASH_TC_LAMBDA { const uint32_t f = fp[i]; return szp[l1p[i]] * 256u + (f < 256u ? f : pv); });
    TASH_P(4);
    for (uint32_t i = 0; i < n; ++i) nh0 += static_cast<uint32_t>(static_cast<uint8_t>(s0[i] - R_HI) < 32u);
    for (uint32_t i = 0; i < n1; ++i) nh1 += static_cast<uint32_t>(static_cast<uint8_t>(s1[i] - R_HI) < 32u);
    io.pass(TASH_G(5), lo8.data(), static_cast<size_t>(nh0) + nh1, 0, [](size_t, uint32_t, size_t) TASH_TC_LAMBDA { return 0u; });
    TASH_P(5);
    // endings and flags
    Buf<uint8_t> ef0(n), ef1(M1);
    if (IO::ENC) { uint32_t q = 0, k = 0; for (uint32_t i = 0; i < n; ++i) { ef0[i] = cef[q++]; for (uint32_t j = 0; j < cc[i]; ++j) ef1[k++] = cef[q++]; } }
    const uint8_t* const ccp = cc.data();
    const uint8_t* const lfp = lf.data();
    io.pass_ans(TASH_G(6), ef0.data(), n, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return ccp[i] * 128u + lfp[i]; });
    expand(e0e.data(), [&](uint32_t i) TASH_TC_LAMBDA { return static_cast<uint32_t>(ef0[i]); });
    const uint8_t *const rpq = rep.data(), *const cnp = c1n.data(), *const fsp = fst.data(), *const eep = e0e.data();
    io.pass_ans(TASH_G(7), ef1.data(), M1, 0, [=](size_t i, uint32_t pv, size_t) TASH_TC_LAMBDA { return (cnp[i] * 2u + rpq[i]) * 256u + (fsp[i] ? eep[i] : pv); });
    TASH_P(6);
    // log-probs: all first candidates, then all second ones, ...
    Buf<uint32_t> pos(n); Buf<uint8_t> t(n), eh2(n), el2(n); Buf<uint16_t> cx(n);
    const uint16_t* const cxp = cx.data();
    auto values = [&](GRef g, uint32_t k, uint32_t m, uint32_t back) {      // back: 0 = absolute values, 1 = steps
        const uint16_t* const list = P.lp[k];
        uint32_t x = 0;
        if (IO::ENC) for (uint32_t i = 0; i < m; ++i) {
            const uint32_t q = pos[i], v = back ? ((lp[q] - lp[q - 1u]) & 0xFFFu) : lp[q];
            const uint16_t* e = list + P.lp_n[k]; const uint16_t* it = std::lower_bound(list, e, v);
            t[i] = (it != e && *it == v) ? static_cast<uint8_t>(it - list) : 255u;
            if (t[i] == 255u) { eh2[x] = static_cast<uint8_t>(v >> 4); el2[x++] = v & 15u; }
        }
        io.pass_ans(g, t.data(), m, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(cxp[i]); });
        x = 0;
        for (uint32_t i = 0; i < m; ++i) x += static_cast<uint32_t>(t[i] == 255u);
        io.pass(TASH_G(11), eh2.data(), x, 0, [=](size_t, uint32_t, size_t) TASH_TC_LAMBDA { return k; });
        raw4(io, el2.data(), x);
        if (IO::ENC) return;
        x = 0;
        uint16_t* const l = lp.data();
        const uint32_t keep = 0u - back;
        for (uint32_t i = 0; i < m; ++i) {
            const uint32_t q = pos[i], esc = static_cast<uint32_t>(t[i] == 255u);
            const uint32_t w = (static_cast<uint32_t>(eh2[x]) << 4) | el2[x];
            const uint32_t v = (list[t[i]] & (esc - 1u)) | (w & (0u - esc));
            x += esc;
            l[q] = static_cast<uint16_t>(((l[static_cast<size_t>(q) - back] & keep) + v) & 0xFFFu);
        }
    };
    { uint32_t q = 0; for (uint32_t i = 0; i < n; ++i) { pos[i] = q; cx[i] = static_cast<uint16_t>(cc[i] * 256u + ef0[i]); q += cc[i] + 1u; } }
    values(TASH_G(8), 0, n, 0);
    { uint32_t m = 0; for (uint32_t i = 0, q = 0; i < n; ++i) { pos[m] = q + 1u; cx[m] = std::min<uint16_t>(lp[q], 1023u); m += static_cast<uint32_t>(cc[i] == 1u); q += cc[i] + 1u; } values(TASH_G(10), 2, m, 1); }
    {
        Buf<uint8_t> c3(n);
        uint32_t m = 0;
        for (uint32_t i = 0, q = 0; i < n; ++i) { pos[m] = q; c3[m] = cc[i]; m += static_cast<uint32_t>(cc[i] >= 2u); q += cc[i] + 1u; }
        for (uint32_t j = 1; j < 8u && m; ++j) {
            uint32_t k = 0;
            for (uint32_t i = 0; i < m; ++i) {
                const uint32_t c = c3[i], q = pos[i];
                cx[k] = static_cast<uint16_t>(((c & 7u) * 8u + j) * 32u + std::min<uint32_t>(31u, lp[q] >> 4)); c3[k] = static_cast<uint8_t>(c); pos[k] = q + 1u;
                k += static_cast<uint32_t>(c >= j);
            }
            m = k;
            values(TASH_G(9), 1, m, 1);
        }
    }
    if (IO::ENC) return true;
    TASH_P(7);
    // word rows and block bases
    uint32_t bad = 0;
    {
        uint32_t ci = c0, blk = c0;
        for (uint32_t i = 0; i < n; ++i) {
            if ((i & 31u) == 0u) { blk = ci; std::memcpy(wm + static_cast<size_t>((w0 + i) >> 5) * 4u, &blk, 4); }
            const uint32_t p = pr[i], c = cc[i];
            uint8_t* row = ent + static_cast<size_t>(i) * 3u;
            bad |= (ci - blk) >> 8;
            row[0] = static_cast<uint8_t>(ci - blk); row[1] = static_cast<uint8_t>(P.pair_wl[p] | (c << 5)); row[2] = P.pair_rf[p];
            ci += c + 1u;
        }
    }
    TASH_P(8);
    // core offsets; NEXT = the position after all cores so far
    constexpr uint32_t NEXT = 1u << 31;
    Buf<uint32_t> o0(n), o1(n1);
    auto resolve = [&](uint32_t* d, const uint8_t* sy, const uint16_t* c, uint32_t m, const uint8_t* lo) {
        const uint32_t *const list = P.core.data(), *const at = P.start.data();
        const uint32_t end = static_cast<uint32_t>(P.core.size()) - 1u;
        uint32_t x = 0;
        for (uint32_t i = 0; i < m; ++i) {
            const uint32_t y = sy[i], big = static_cast<uint32_t>(y - R_HI < 32u);
            const uint32_t r = at[c[i]] + y + ((0u - big) & ((y - R_HI) * 255u + lo[x]));
            x += big;
            d[i] = y == R_NEXT ? NEXT : list[std::min(r, end)];
        }
    };
    resolve(o0.data(), s0.data(), lc.data(), n, lo8.data());
    resolve(o1.data(), s1.data(), lc1.data(), n1, lo8.data() + nh0);
    TASH_P(9);
    uint32_t q = 0, k = 0, k1 = 0;
    auto put = [&](uint32_t at, uint32_t o, uint32_t ef) TASH_TC_LAMBDA {
        const uint64_t v = (o & 0xFFFFFu) | (static_cast<uint64_t>(ef) << 20) | (static_cast<uint64_t>(lp[at]) << 28);
        uint8_t* d = cd + static_cast<size_t>(at) * 5u;
        if (at + 2u < M) std::memcpy(d, &v, 8);                  // the next candidate overwrites the excess
        else if (at < M) std::memcpy(d, &v, 5);
    };
    for (uint32_t i = 0; i < n; ++i) {
        const uint32_t c = cc[i], wl1 = P.pair_wl[pr[i]] - 1u;
        uint32_t o = o0[i];
        o = o == NEXT ? nxt : o;
        put(q, o, ef0[i]);
        nxt = std::max(nxt, o + wl1);
        // The second candidate is computed always and kept only if the word has one; a branch would be a coin toss.
        const uint32_t has = static_cast<uint32_t>(c != 0u);
        uint32_t r = rep[k] & 1u, a = o1[k1];                    // r: same core as the candidate before
        a = a == NEXT ? nxt : a;
        o = r ? o : a;
        put(q + 1u, o, ef1[k]);
        nxt = std::max(nxt, has ? o + wl1 : 0u);
        k += has; k1 += has & (r ^ 1u);
        for (uint32_t j = 2; j <= c; ++j, ++k) {
            r = rep[k] & 1u; a = o1[k1];
            a = a == NEXT ? nxt : a;
            o = r ? o : a;
            put(q + j, o, ef1[k]);
            nxt = std::max(nxt, o + wl1);
            k1 += r ^ 1u;
        }
        q += c + 1u;
    }
    TASH_P(10);
#undef TASH_G
    return bad == 0u && q == M;
}

// ---------------------------------------------------------------------------------------------- trees
static constexpr GroupSpec TREE_G[] = {
    {16, 256},            // 0 leaf flags, eight per symbol | depth
    {16 * 128, 128},      // 1 feature | class, parent feature
    {128 * 2, 128},       // 2 threshold | feature, same as parent
    {16 * 16, TOK_N},     // 3 leaf value (zigzag) | depth, class
};
constexpr size_t TREE_NG = 4;

// Trees with roots[0 .. T), whose nodes start at p0 and end before NN; moves p0 behind them.
template <class IO> bool code_tree_batch(IO& io, uint8_t* roots, uint8_t* nodes, uint32_t T, bool last, uint32_t& p0, uint32_t NN) {
    uint32_t N = 0;
    if (IO::ENC) { N = NN; if (!last) std::memcpy(&N, roots + static_cast<size_t>(T) * 4u, 4); N -= p0; }
    io.side_u32(N);
    if (N > NN - p0 || T > N) return false;
    auto rd = [&](uint32_t i) { uint32_t v; std::memcpy(&v, nodes + static_cast<size_t>(i) * 4u, 4); return v; };
    // Only these last for all levels. Children are numbered in the order of their parents, so their indices need no
    // storage; pos holds subtree sizes first, then positions.
    Buf<uint8_t> cl(N), pf(N); Buf<uint32_t> val(N), pos(N);
    for (uint32_t t = 0; t < T; ++t) {
        uint32_t k = 0;
        if (IO::ENC) { uint32_t r; std::memcpy(&r, roots + static_cast<size_t>(t) * 4u, 4); pos[t] = r; while (!(rd(r) >> 31)) ++r; k = (rd(r) >> 26) & 31u; }
        io.side_u8(k);
        if (k >= 16u) return false;
        cl[t] = static_cast<uint8_t>(k); pf[t] = 127;
    }
    uint32_t lo = 0, hi = T;
    for (uint32_t dep = 0; lo < hi; ++dep) {
        if (dep > 15u) return false;
        const uint32_t n = hi - lo;
        Arena::Scope level(arena());
        Buf<uint8_t> lf(n), ft(IO::ENC ? n : 0u), th(IO::ENC ? n : 0u), a(n), b(n), c(n), d(n); Buf<uint32_t> lv(n);
        if (IO::ENC) for (uint32_t i = lo; i < hi; ++i) { const uint32_t v = rd(pos[i]); lf[i - lo] = static_cast<uint8_t>(v >> 31); ft[i - lo] = (v >> 17) & 127u; th[i - lo] = (v >> 24) & 127u; if (lf[i - lo]) { val[i] = zz(static_cast<int16_t>(v & 0xFFFFu)); if (((v >> 26) & 31u) != cl[i] || ((v >> 16) & 0x3FFu)) return false; } }
        pass_bits(io, gbase(TREE_G, 0), lf.data(), n, dep);
        uint32_t ni = 0, nl = 0;
        for (uint32_t i = lo; i < hi; ++i) {
            const uint32_t l = lf[i - lo];
            a[nl] = cl[i]; if (IO::ENC && l) lv[nl] = val[i];
            b[ni] = cl[i]; c[ni] = pf[i]; if (IO::ENC && !l) d[ni] = ft[i - lo];
            nl += l; ni += l ^ 1u;
        }
        if (static_cast<uint64_t>(hi) + ni * 2ull > N) return false;
        const uint8_t *const ap = a.data(), *const bp = b.data(), *const cp = c.data(), *const dp = d.data();
        io.pass(gbase(TREE_G, 1), d.data(), ni, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return bp[i] * 128u + cp[i]; });
        Buf<uint8_t> e(ni);
        if (IO::ENC) { uint32_t k = 0; for (uint32_t i = lo; i < hi; ++i) if (!lf[i - lo]) e[k++] = th[i - lo]; }
        io.pass(gbase(TREE_G, 2), e.data(), ni, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return dp[i] * 2u + static_cast<uint32_t>(dp[i] == cp[i]); });
        pass_uint(io, gbase(TREE_G, 3), lv.data(), nl, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return dep * 16u + ap[i]; });
        uint32_t x = 0, y = 0, nx = hi;
        for (uint32_t i = lo; i < hi; ++i) {
            const uint32_t l = lf[i - lo], in = l ^ 1u;
            const uint32_t vl = 0x80000000u | (static_cast<uint32_t>(cl[i]) << 26) | static_cast<uint16_t>(unzz(lv[x]));
            const uint32_t vi = (static_cast<uint32_t>(e[y]) << 24) | (static_cast<uint32_t>(d[y]) << 17);
            const uint32_t f = d[y];
            if (IO::ENC && in) { pos[nx] = pos[i] + 1u; pos[nx + 1u] = pos[i] + (rd(pos[i]) & 0x1FFFFu); }
            val[i] = l ? vl : vi;
            cl[nx] = cl[nx + 1u] = cl[i]; pf[nx] = pf[nx + 1u] = static_cast<uint8_t>(f);
            x += l; y += in; nx += in * 2u;
        }
        lo = hi; hi = nx;
    }
    if (hi != N) return false;
    if (IO::ENC) { p0 += N; return true; }
    pos[N] = pos[N + 1u] = 0;
    for (uint32_t i = N, k = N; i-- > 0u;) {
        const uint32_t in = (val[i] >> 31) ^ 1u;
        k -= in * 2u;
        pos[i] = 1u + ((pos[k] + pos[k + 1u]) & (0u - in));
    }
    uint32_t p = p0;
    for (uint32_t t = 0; t < T; ++t) { const uint32_t z = pos[t]; pos[t] = p; std::memcpy(roots + static_cast<size_t>(t) * 4u, &p, 4); p += z; }
    if (p != p0 + N) return false;
    uint32_t big = 0;
    for (uint32_t i = 0, k = T; i < N; ++i) {
        const uint32_t v = val[i], in = (v >> 31) ^ 1u, c = in ? k : N, at = pos[i], dl = (1u + pos[c]) & (0u - in);
        pos[c] = at + 1u; pos[c + 1u] = at + dl;                 // a leaf writes behind the last node
        big |= dl >> 17;
        const uint32_t w = v | dl;
        std::memcpy(nodes + static_cast<size_t>(at) * 4u, &w, 4);
        k += in * 2u;
    }
    p0 = p;
    return big == 0u;
}
// The image keeps every tree in preorder; here the trees of a batch advance together, one depth level at a time.
// A batch fits into the second-level cache.
constexpr uint32_t TREE_BATCH = 24000;
template <class IO> bool code_trees(IO& io, uint8_t* blob, uint64_t len) {
    if (len < 16) return false;
    TreeEnsembleHeader h{};
    if (IO::ENC) std::memcpy(&h, blob, 16);
    io.side_u32(h.num_trees); io.side_u32(h.num_classes); io.side_u32(h.num_nodes);
    { uint32_t b = static_cast<uint32_t>(h.base_score_q); io.side_u32(b); h.base_score_q = static_cast<int32_t>(b); }
    if (16ull + (static_cast<uint64_t>(h.num_trees) + h.num_nodes) * 4u != len || h.num_classes > 16u || h.num_trees > h.num_nodes) return false;
    if (!IO::ENC) std::memcpy(blob, &h, 16);
    uint32_t nb = (h.num_nodes + TREE_BATCH - 1u) / TREE_BATCH, t0 = 0, p0 = 0;
    io.side_u32(nb);
    if (nb == 0u || nb > h.num_trees) return false;
    for (uint32_t k = 0; k < nb; ++k) {
        const uint32_t t1 = static_cast<uint32_t>(static_cast<uint64_t>(h.num_trees) * (k + 1u) / nb);
        Arena::Scope scope(arena());
        if (!code_tree_batch(io, blob + 16 + static_cast<size_t>(t0) * 4u, blob + 16 + static_cast<size_t>(h.num_trees) * 4u, t1 - t0, t1 == h.num_trees, p0, h.num_nodes)) return false;
        t0 = t1;
    }
    return p0 == h.num_nodes;
}

// ---------------------------------------------------------------------------------------------- valency
constexpr uint32_t VAL_CLS = 128;       // dictionary entries used 1..127 times are numbered by first use inside their class
static constexpr GroupSpec VAL_G[] = {
    {4 * 256, 256},       // 0 dictionary byte | column, previous row's byte
    {204, 204, true},     // 1 index high (0..75), or 76 + c = next unused entry of the class with use count c + 1 | previous
    {76, 256},            // 2 index low | high
};
constexpr size_t VAL_NG = 3;
// The presence bits come with the words; whoever finishes last builds their superblocks.
inline bool finish_valency(uint8_t* blob, uint64_t len) {
    CompactValencyDictHeader h{};
    if (len < sizeof(h)) return false;
    std::memcpy(&h, blob, sizeof(h));
    const uint64_t bw = static_cast<uint64_t>(h.bitmap_words) * 8u, sb = (static_cast<uint64_t>(h.super_blocks) * 4u + 7u) & ~7ull;
    return 24u + bw + sb <= len && detail::pf_build_popcnt_superblocks(blob + 24, h.bitmap_words, h.super_blocks, blob + 24 + bw, static_cast<size_t>(sb));
}
template <class IO> bool code_valency(IO& io, uint8_t* blob, uint64_t len) {
    CompactValencyDictHeader h{};
    if (len < sizeof(h)) return false;
    if (IO::ENC) std::memcpy(&h, blob, sizeof(h));
    io.side_u32(h.num_words); io.side_u32(h.num_nonzero); io.side_u32(h.bitmap_words); io.side_u32(h.super_blocks); io.side_u32(h.dict_size); io.side_u32(h.reserved);
    const uint64_t bw = static_cast<uint64_t>(h.bitmap_words) * 8u, sb = (static_cast<uint64_t>(h.super_blocks) * 4u + 7u) & ~7ull;
    if (24u + bw + sb + static_cast<uint64_t>(h.dict_size) * 4u + static_cast<uint64_t>(h.num_nonzero) * 2u != len || h.dict_size > 76u * 256u ||
        h.bitmap_words != (static_cast<uint64_t>(h.num_words) + 63u) >> 6) return false;
    if (IO::ENC) for (uint64_t i = h.num_words; i < bw * 8u; ++i) if (bit_at(blob + 24, static_cast<uint32_t>(i))) return false;
    if (!IO::ENC) std::memcpy(blob, &h, sizeof(h));
    uint8_t* d = blob + 24 + bw + sb; uint8_t* x = d + static_cast<size_t>(h.dict_size) * 4u;
    // class starts: entries are sorted by decreasing use count, so class c occupies [start[c], start[c - 1])
    std::vector<uint32_t> cnt, next(VAL_CLS, h.dict_size), end(VAL_CLS, h.dict_size);
    if (IO::ENC) { cnt.assign(h.dict_size, 0); for (uint32_t i = 0; i < h.num_nonzero; ++i) ++cnt[x[i * 2u] | (x[i * 2u + 1u] << 8)]; }
    uint32_t top = h.dict_size;
    for (uint32_t c = 0; c < VAL_CLS - 1u; ++c) {
        uint32_t n = 0;
        if (IO::ENC) for (uint32_t i = 0; i < h.dict_size; ++i) n += cnt[i] == c + 1u;
        io.side_var(n);
        if (n > top) return false;
        end[c] = top; top -= n; next[c] = top;
    }
#define TASH_G(k) gbase(VAL_G, k)
    const uint32_t nd = h.dict_size, nz = h.num_nonzero;
    Buf<uint8_t> col(nd), hi(nz), lo(nz), lc(nz);
    for (uint32_t k = 0; k < 4u; ++k) {
        if (IO::ENC) for (uint32_t i = 0; i < nd; ++i) col[i] = d[i * 4u + k];
        io.pass(TASH_G(0), col.data(), nd, 0, [=](size_t, uint32_t pv, size_t) TASH_TC_LAMBDA { return k * 256u + pv; });
        if (!IO::ENC) for (uint32_t i = 0; i < nd; ++i) d[i * 4u + k] = col[i];
    }
    uint32_t nl = 0;
    if (IO::ENC) for (uint32_t i = 0; i < nz; ++i) {
        const uint32_t id = x[i * 2u] | (x[i * 2u + 1u] << 8), c = cnt[id];
        if (c < VAL_CLS && next[c - 1u] == id && id < end[c - 1u]) { hi[i] = static_cast<uint8_t>(75u + c); ++next[c - 1u]; }
        else { hi[i] = static_cast<uint8_t>(id >> 8); lo[nl++] = static_cast<uint8_t>(id); }
    }
    io.pass_ans(TASH_G(1), hi.data(), nz, 0, [](size_t, uint32_t pv, size_t) TASH_TC_LAMBDA { return pv; });
    nl = 0;
    for (uint32_t i = 0; i < nz; ++i) { lc[nl] = hi[i]; nl += static_cast<uint32_t>(hi[i] < 76u); }
    const uint8_t* const lp = lc.data();
    io.pass(TASH_G(2), lo.data(), nl, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(lp[i]); });
#undef TASH_G
    if (IO::ENC) return true;
    nl = 0;
    for (uint32_t i = 0; i < nz; ++i) {
        const uint32_t s = hi[i];
        uint32_t id;
        if (s < 76u) id = (s << 8) | lo[nl++];
        else { uint32_t& q = next[s - 76u]; if (q >= end[s - 76u]) return false; id = q++; }
        if (id >= nd) return false;
        x[i * 2u] = static_cast<uint8_t>(id); x[i * 2u + 1u] = static_cast<uint8_t>(id >> 8);
    }
    return true;
}

// ---------------------------------------------------------------------------------------------- neural
static constexpr GroupSpec NEUR_G[] = {
    {32, 256},            // 0 word embedding | column
    {32, 256},            // 1 hash embedding | column
    {16, 256},            // 2 linear weights | tensor
    {4 * 8, 256},         // 3 float bytes | byte index, tensor class
    {1, 256},             // 4 row index high byte
};
constexpr size_t NEUR_NG = 5;
// Same groups with room for more layers.
static constexpr GroupSpec NEUR2_G[] = { {32, 256}, {32, 256}, {64, 256}, {8 * 4, 256} };
constexpr size_t NEUR2_NG = 4;
// Tables of the reading head.
static constexpr GroupSpec READ_G[] = {
    {16, 256},            // 0 readings: two 4-bit values | column pair
    {32, 256},            // 1 vowel patterns | column
    {32, 256},            // 2 verb bits and parts of speech | column
    {1, 256},             // 3 bias of a reading
    {4, 256},             // 4 float bytes | byte index
};
constexpr size_t READ_NG = 5;
constexpr uint32_t READ_DIM = 32, READ_PATS = 4096;

// The reading head follows the layers. first/last: rows of the main table; rest: the small tables too. pos = its start.
template <class IO> bool code_read(IO& io, uint8_t* blob, uint64_t len, uint64_t pos, uint32_t first, uint32_t last, bool rest) {
    uint64_t off = pos;
    auto take = [&](uint64_t n) -> uint8_t* { off = (off + 63u) & ~63ull; if (off > len || n > len - off) return nullptr; uint8_t* p = blob + off; off += n; return p; };
    uint8_t* const nr = take(4);
    if (!nr) return false;
    uint32_t rows = 0;
    if (IO::ENC) std::memcpy(&rows, nr, 4);
    io.side_u32(rows);
    if (rows == 0u || rows > (1u << 20) || (rows & (rows - 1u)) != 0u || first > last || last > rows) return false;
    uint8_t *const sc = take(28), *const w = take(READ_DIM * 96u * 4u), *const b = take(READ_DIM * 4u), *const bias = take(rows);
    uint8_t *const pat = take(READ_PATS * READ_DIM), *const vf = take(256u * READ_DIM), *const cp = take(16u * READ_DIM);
    uint8_t* const e = take(static_cast<uint64_t>(rows) * (READ_DIM / 2u));
    if (!sc || !w || !b || !bias || !pat || !vf || !cp || !e || ((off + 63u) & ~63ull) < len) return false;
    auto col = [&](size_t g, uint8_t* q, size_t n, uint32_t m) { io.pass(GRef{static_cast<uint32_t>(g)}, q, n, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(i) & m; }); };
    if (rest) {
        if (!IO::ENC) std::memcpy(nr, &rows, 4);
        col(4, sc, 28, 3u); col(4, w, READ_DIM * 96u * 4u, 3u); col(4, b, READ_DIM * 4u, 3u);
        col(3, bias, rows, 0u); col(1, pat, READ_PATS * READ_DIM, 31u); col(2, vf, 256u * READ_DIM, 31u); col(2, cp, 16u * READ_DIM, 31u);
    }
    col(0, e + static_cast<size_t>(first) * (READ_DIM / 2u), static_cast<size_t>(last - first) * (READ_DIM / 2u), 15u);
    return true;
}

// V2: any number of layers up to eight, and perhaps a reading head, which SK_READ sections hold.
template <bool V2 = false, class IO> bool code_neural(IO& io, uint8_t* blob, uint64_t len) {
    if (len < sizeof(NeuralIrabHeader)) return false;
    NeuralIrabHeader h{};
    std::memcpy(&h, blob, sizeof(h));   // header is restored earlier by the raw TPF section
    if (h.version != 2 || h.d_model != 96 || h.conv_kernel != 5 || !(h.reserved & NRAB_FLAG_SPARSE_W2R)) return false;
    if (V2 ? (h.n_layers == 0 || h.n_layers > 8 || h.d_ff == 0 || h.d_ff > 1024 || (h.d_ff & 31) != 0) : (h.n_layers != 3 || h.d_ff != 192 || (h.reserved & NRAB_FLAG_CORE))) return false;
    uint64_t off = 64; bool ok = true;
    auto take = [&](uint64_t n) -> uint8_t* { off = (off + 63u) & ~63ull; if (off > len || n > len - off) { ok = false; return nullptr; } uint8_t* p = blob + off; off += n; return p; };
    SparseW2RHeader sh{};
    uint8_t* p = take(16); if (!ok) return false;
    std::memcpy(&sh, p, 16);             // the W2R block is restored earlier as well
    take(static_cast<uint64_t>(sh.bitmap_words) * 8u); take(static_cast<uint64_t>(sh.super_blocks) * 4u); take(static_cast<uint64_t>(sh.num_nonzero) * 2u);
    auto flt = [&](uint64_t cnt, uint32_t cls) { uint8_t* q = take(cnt * 4u); if (!ok) return; io.pass(gbase(NEUR_G, 3), q, static_cast<size_t>(cnt) * 4u, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return cls * 4u + static_cast<uint32_t>(i & 3u); }); };
    auto emb = [&](uint64_t rows, size_t g) { uint8_t* q = take(rows * 32u); if (!ok) return; io.pass(gbase(NEUR_G, g), q, static_cast<size_t>(rows) * 32u, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(i & 31u); }); };
    uint32_t tid = 0;
    auto ql = [&](uint32_t in, uint32_t out) {
        uint8_t* w = take(static_cast<uint64_t>(in) * out); if (!ok) return;
        { const uint32_t ti = tid; io.pass(gbase(NEUR_G, 2), w, static_cast<size_t>(in) * out, 0, [=](size_t, uint32_t, size_t) TASH_TC_LAMBDA { return ti; }); }
        flt(out, 1);
        uint8_t* z = take(static_cast<uint64_t>(out) * 4u); if (!ok) return;
        for (uint32_t r = 0; r < out; ++r) { int32_t s = 0; for (uint32_t c = 0; c < in; ++c) s += static_cast<int8_t>(w[static_cast<size_t>(r) * in + c]); s *= 128;
            if (IO::ENC) { if (std::memcmp(&s, z + r * 4u, 4) != 0) ok = false; } else std::memcpy(z + r * 4u, &s, 4); }
        flt(out, 2); ++tid;
    };
    flt(1, 0); emb(h.word_emb_rows, 0); flt(1, 0); emb(h.hash_buckets, 1);
    flt(32 * 16, 3); flt(16 * 16, 3); flt(32 * 80, 4); flt(32, 4);
    for (uint32_t l = 0; l < h.n_layers && ok; ++l) {
        uint32_t ff = h.d_ff; bool conv = true;
        if (V2 && (h.reserved & NRAB_FLAG_LAYERS) != 0u) { uint16_t v = 0; std::memcpy(&v, blob + NRAB_LAYERS_AT + 2u * l, 2); conv = (v & NRAB_LAYER_NO_CONV) == 0u; ff = v & 0x7FFFu; if (ff > h.d_ff || (ff & 31u) != 0u) return false; }
        tid = 5u * l;
        if (conv) { flt(96, 5); flt(5 * 96, 6); flt(96, 6); ql(96, 96); } else ++tid;
        flt(96, 5); ql(96, 192); ql(96, 96);
        if (ff != 0u) { flt(96, 5); ql(96, ff); ql(ff, 96); }
    }
    flt(96, 5); flt(15 * 96, 7); flt(15, 7); flt(5 * 96, 7); flt(5, 7); flt(2 * 96, 7); flt(2, 7); flt(4 * 96, 7); flt(4, 7); flt(15 * 15, 7);
    return ok && (((off + 63u) & ~63ull) >= len || (V2 && (h.reserved & NRAB_FLAG_CORE)));
}

// ---------------------------------------------------------------------------------------------- core bigrams
// The table is keyed by 48 bits of FNV-1a(tag, word ids). Hashes do not compress, so the word ids themselves are
// stored (grouped by the word being disambiguated) and the keys are recomputed at load time.
static constexpr GroupSpec CBG_G[] = {
    {17, TOK_N},              // 0 vocabulary gap | use class
    {17, 17},                 // 1 use class as left neighbour | previous
    {17 * 2, 17},             // 2 use class as right neighbour | left class, target flag
    {1, 256},                 // 3 target flags
    {3 * 8, TOK_N},           // 4 list sizes | list, size class of the previous list
    {2 * 8 * 8, TOK_N},       // 5 neighbour rank gap | side, entries left, entries done
    {16 * 2, TOK_N},          // 6 centre entry: left index gap | list size, first entry
    {16 * 2, TOK_N},          // 7 centre entry: right index | list size, same left index
    {2, TOK_N},               // 8 centre entry: word outside the lists (rank)
    {3 * 5 * 36, 64, true},   // 9 best core: index in the target's core list | direction, list size, hints
    {1, 16},                  // 10 core list: hash table index, high
    {16, 256},                // 11 core list: hash table index, low | high
    {3 * 36, 256, true},      // 12 bonus >> 7 | direction, hints
    {3 * 256, 128},           // 13 bonus & 127 | direction, high part
    {3, 256},                 // 14 has-alternative flags | direction
    {5, 64},                  // 15 alternative core index | list size
    {16, TOK_N},              // 16 alternative bonus (zigzag) | bit length of the best bonus
    {8, TOK_N},               // 17 core list size | entries
};
constexpr size_t CBG_NG = 18;
constexpr uint32_t CBG_PARTS = 16;                       // the final table is laid out by this many parallel tasks

struct CbgVal { uint16_t h = 0, bonus = 0, ah = 0; int16_t ab = 0; bool alt = false; };
struct CbgRaw { uint64_t key = 0; CbgVal v; };          // entries whose words are not known keep their stored key
struct CbgTarget {
    std::vector<uint32_t> l, r;                          // neighbour ranks, increasing
    std::vector<std::pair<uint32_t, uint32_t>> c;        // rank pairs
    std::vector<CbgVal> vl, vr, vc;
};
struct CbgOut { uint64_t key; uint16_t h, bonus, ah; int16_t ab; };
// Where a stream puts its records: next free record and alternative of every partition, and the rest of the bucket
// number of each record (12 bits that the record itself does not hold).
struct CbgSink { uint8_t *m = nullptr, *a = nullptr; uint16_t* bk = nullptr; uint32_t e[CBG_PARTS] = {}, al[CBG_PARTS] = {};
    TASH_TC_INLINE void put(uint64_t key, uint32_t h, uint32_t bonus, uint32_t ah, uint32_t ab) {
        const uint32_t q = static_cast<uint32_t>(key >> 60), at = e[q]++;
        const uint64_t v = static_cast<uint32_t>(key) | (static_cast<uint64_t>(h) << 32) | (static_cast<uint64_t>(bonus) << 48);
        std::memcpy(m + static_cast<size_t>(at) * 8u, &v, 8);
        bk[at] = static_cast<uint16_t>((key >> 48) & 4095u);
        if (bonus >> 15) { const CompactCoreBgAlt4 x{static_cast<uint16_t>(ah), static_cast<int16_t>(static_cast<uint16_t>(ab))}; std::memcpy(a + static_cast<size_t>(al[q]++) * 4u, &x, 4); }
    }
};
struct CbgData {
    std::vector<uint32_t> words;                         // sorted vocabulary
    std::vector<uint8_t> cl, cr, is_t;                   // log2 use class as left / right neighbour, target flag
    std::vector<uint16_t> hashes;                        // distinct core hashes, most frequent first
    std::vector<CbgTarget> t;                            // encoder input only
    std::vector<CbgRaw> raw;
    uint32_t n_entries = 0, n_alt = 0;
    std::vector<uint32_t> rw[2];                         // rank -> word
    std::vector<CbgOut> out;                             // raw entries
    std::vector<uint32_t> counts;                        // per stream: records, then alternatives, of every partition
};
inline uint64_t cbg_step(uint64_t h, uint32_t w) {
    constexpr uint64_t P = 0x100000001b3ULL;
    h = (h ^ (w & 255u)) * P; h = (h ^ ((w >> 8) & 255u)) * P; h = (h ^ ((w >> 16) & 255u)) * P;
    return (h ^ (w >> 24)) * P;
}
inline uint32_t cbg_cls(uint32_t n) { return n == 0u ? 0u : std::min<uint32_t>(7u, bitlen(n)); }
inline uint32_t cbg_bcls(uint32_t b) { return b <= 60u ? 1u : (b <= 80u ? 2u : (b <= 170u ? 3u : (b <= 400u ? 4u : 5u))); }

// Counts, raw entries, vocabulary and the rank tables.
template <class IO>
bool code_cbg_head(IO& io, CbgData& D, uint32_t vocab, uint64_t blob_len) {
    uint32_t nw = static_cast<uint32_t>(D.words.size()), nh = static_cast<uint32_t>(D.hashes.size()), nraw = static_cast<uint32_t>(D.raw.size());
    io.side_u32(D.n_entries); io.side_u32(D.n_alt); io.side_u32(nw); io.side_u32(nh); io.side_u32(nraw);
    if (nw > vocab || nh > 4096u || nraw > D.n_entries || static_cast<uint64_t>(D.n_entries) * 8u > blob_len || D.n_alt > D.n_entries) return false;
    if (!IO::ENC) { D.words.resize(nw); D.cl.resize(nw); D.cr.resize(nw); D.is_t.resize(nw); D.hashes.resize(nh); D.raw.resize(nraw); D.out.resize(nraw); }
    for (auto& h : D.hashes) { uint32_t a = h & 255u, b = h >> 8; io.side_u8(a); io.side_u8(b); h = static_cast<uint16_t>(a | (b << 8)); }
    uint32_t oi = 0;
    for (auto& r : D.raw) {
        uint32_t a = static_cast<uint32_t>(r.key), b = static_cast<uint32_t>(r.key >> 48), h = r.v.h, bo = r.v.bonus | (r.v.alt ? 0x8000u : 0u), ah = r.v.ah, ab = static_cast<uint16_t>(r.v.ab);
        io.side_u32(a); io.side_var(b); io.side_var(h); io.side_var(bo);
        if (bo & 0x8000u) { io.side_var(ah); io.side_var(ab); }
        if (b > 65535u || h > 65535u || bo > 65535u || ah > 65535u || ab > 65535u) return false;
        if (!IO::ENC) D.out[oi++] = CbgOut{(static_cast<uint64_t>(b) << 48) | a, static_cast<uint16_t>(h), static_cast<uint16_t>(bo), static_cast<uint16_t>(ah), static_cast<int16_t>(static_cast<uint16_t>(ab))};
    }
#define TASH_G(k) gbase(CBG_G, k)
    Buf<uint32_t> gap(nw);
    if (IO::ENC) for (uint32_t i = 0, p = 0; i < nw; ++i) { gap[i] = D.words[i] - p; p = D.words[i] + 1u; }
    const uint8_t *const cl = D.cl.data(), *const tf = D.is_t.data();
    io.pass(TASH_G(1), D.cl.data(), nw, 0, [](size_t, uint32_t pv, size_t) TASH_TC_LAMBDA { return pv; });
    pass_uint(io, TASH_G(0), gap.data(), nw, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(cl[i]); });
    pass_bits(io, TASH_G(3), D.is_t.data(), nw, 0);
    io.pass(TASH_G(2), D.cr.data(), nw, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return cl[i] * 2u + tf[i]; });
    if (!IO::ENC) for (uint32_t i = 0, p = 0; i < nw; ++i) { p += gap[i]; if (p >= vocab) return false; D.words[i] = p++; }
    // rank -> word, ordered by decreasing class then id
    for (uint32_t k = 0; k < 2u; ++k) {
        const auto& c = k ? D.cr : D.cl;
        uint32_t st[18] = {};
        for (uint8_t x : c) ++st[16u - x];
        uint32_t acc = 0; for (auto& x : st) { const uint32_t y = x; x = acc; acc += y; }
        D.rw[k].resize(nw);
        for (uint32_t i = 0; i < nw; ++i) D.rw[k][st[16u - c[i]]++] = D.words[i];
    }
#undef TASH_G
    return true;
}

// Entries of the targets among words [wi0, wi1). Decoder: fills `out` grouped by partition.
template <class IO> bool code_cbg_counts(IO& io, CbgData& D, uint32_t streams) {
    uint32_t n = streams;
    io.side_var(n);
    if (n != streams) return false;
    if (!IO::ENC) D.counts.resize(static_cast<size_t>(n) * 2u * CBG_PARTS);
    for (auto& x : D.counts) { io.side_var(x); if (x > D.n_entries) return false; }
    return true;
}
// num = 2 * CBG_PARTS numbers of records and alternatives: set by the encoder, checked by the decoder.
template <class IO>
bool code_cbg_targets(IO& io, const CbgData& D, uint32_t wi0, uint32_t wi1, uint32_t ti, uint32_t ne, uint32_t* num, CbgSink* sink) {
    const uint32_t nw = static_cast<uint32_t>(D.words.size()), nh = static_cast<uint32_t>(D.hashes.size());
    if (wi0 > wi1 || wi1 > nw || ne > D.n_entries) return false;
#define TASH_G(k) gbase(CBG_G, k)
    std::vector<uint32_t> tw;
    for (uint32_t w = wi0; w < wi1; ++w) if (D.is_t[w]) tw.push_back(D.words[w]);
    const uint32_t T = static_cast<uint32_t>(tw.size());
    const CbgTarget* const X = IO::ENC ? D.t.data() + ti : nullptr;
    // list sizes
    Buf<uint32_t> cnt[3] = {Buf<uint32_t>(T), Buf<uint32_t>(T), Buf<uint32_t>(T)}, ls(T);
    std::vector<std::vector<uint16_t>> lists;           // encoder: distinct cores of every target in order of first use
    if (IO::ENC) for (uint32_t t = 0; t < T; ++t) {
        cnt[0][t] = static_cast<uint32_t>(X[t].l.size()); cnt[1][t] = static_cast<uint32_t>(X[t].r.size()); cnt[2][t] = static_cast<uint32_t>(X[t].c.size());
        std::vector<uint16_t> l;
        auto add = [&](uint16_t h) { if (std::find(l.begin(), l.end(), h) == l.end()) l.push_back(h); };
        for (auto* vv : {&X[t].vl, &X[t].vr, &X[t].vc}) for (auto& v : *vv) { add(v.h); if (v.alt) add(v.ah); }
        if (l.size() > 63u) return false;
        ls[t] = static_cast<uint32_t>(l.size());
        lists.push_back(std::move(l));
    }
    uint64_t tot[3] = {};
    for (uint32_t k = 0; k < 3u; ++k) {
        const uint32_t* const pn = k ? cnt[k - 1u].data() : nullptr;
        pass_uint(io, TASH_G(4), cnt[k].data(), T, 0, [=](size_t i, uint32_t pv, size_t) TASH_TC_LAMBDA { return k * 8u + (k ? cbg_cls(pn[i]) : std::min<uint32_t>(pv, 7u)); });
        for (uint32_t t = 0; t < T; ++t) tot[k] += cnt[k][t];
    }
    if (tot[0] + tot[1] + tot[2] != ne) return false;
    const uint32_t E0 = static_cast<uint32_t>(tot[0]), E1 = E0 + static_cast<uint32_t>(tot[1]), E2 = static_cast<uint32_t>(tot[2]);
    {
        const uint32_t *const a = cnt[0].data(), *const b = cnt[1].data(), *const c = cnt[2].data();
        pass_uint(io, TASH_G(17), ls.data(), T, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return cbg_cls(a[i] + b[i] + c[i]); });
    }
    // core lists
    uint64_t NL = 0;
    for (uint32_t t = 0; t < T; ++t) { if (ls[t] > 63u) return false; NL += ls[t]; }
    Buf<uint8_t> chi(NL), clo(NL);
    if (IO::ENC) { size_t o = 0; for (auto& l : lists) for (uint16_t h : l) { uint32_t q = 0; while (D.hashes[q] != h) ++q; chi[o] = static_cast<uint8_t>(q >> 8); clo[o++] = static_cast<uint8_t>(q); } }
    io.pass(TASH_G(10), chi.data(), NL, 0, [](size_t, uint32_t, size_t) TASH_TC_LAMBDA { return 0u; });
    const uint8_t* const hp = chi.data();
    io.pass(TASH_G(11), clo.data(), NL, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(hp[i]); });
    Buf<uint16_t> core(NL);
    if (!IO::ENC) for (size_t i = 0; i < NL; ++i) { const uint32_t q = (static_cast<uint32_t>(chi[i]) << 8) | clo[i]; if (q >= nh) return false; core[i] = D.hashes[q]; }
    // neighbour ranks: all left lists, then all right lists
    Buf<uint32_t> rk(E1), s0(T), s1(T);
    Buf<uint8_t> gc(E1);
    Buf<uint16_t> xc(ne), bc(ne);                       // contexts of the core index and of the bonus
    uint32_t o = 0;
    uint8_t cls[64];
    for (uint32_t i = 0; i < 64u; ++i) cls[i] = static_cast<uint8_t>(cbg_cls(i));
    for (uint32_t k = 0; k < 2u; ++k) for (uint32_t t = 0; t < T; ++t) {
        const uint32_t n = cnt[k][t], lc = (k * 5u + std::min<uint32_t>(std::max<uint32_t>(ls[t], 1u), 5u) - 1u) * 36u;
        (k ? s1 : s0)[t] = o;
        for (uint32_t i = 0; i < n; ++i, ++o) {
            gc[o] = static_cast<uint8_t>((k * 8u + cls[std::min<uint32_t>(n - i, 63u)]) * 8u + cls[std::min<uint32_t>(i, 63u)]);
            xc[o] = static_cast<uint16_t>(lc | (i ? 0u : 0x8000u)); bc[o] = static_cast<uint16_t>(k * 36u | (i ? 0u : 0x8000u));
            if (IO::ENC) { const auto& v = k ? X[t].r : X[t].l; rk[o] = v[i] - (i ? v[i - 1u] + 1u : 0u); }
        }
    }
    const uint8_t* const gp = gc.data();
    pass_uint(io, TASH_G(5), rk.data(), E1, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(gp[i]); });
    o = 0;
    uint32_t bad = 0;
    for (uint32_t k = 0; k < 2u; ++k) for (uint32_t t = 0; t < T; ++t) {
        uint32_t p = 0;
        for (uint32_t i = 0; i < cnt[k][t]; ++i, ++o) { p += rk[o]; bad |= static_cast<uint32_t>(p >= nw); rk[o] = p++; }
        if (bad) return false;
    }
    // values of the neighbour entries
    Buf<uint8_t> ix(ne), hi(ne), lo(ne), al(ne);
    if (IO::ENC) {
        uint32_t q[3] = {0, E0, E1};
        for (uint32_t t = 0; t < T; ++t) { uint32_t k = 0; for (auto* vv : {&X[t].vl, &X[t].vr, &X[t].vc}) { for (auto& v : *vv) { const uint32_t j = q[k]++;
            ix[j] = static_cast<uint8_t>(std::find(lists[t].begin(), lists[t].end(), v.h) - lists[t].begin()); hi[j] = static_cast<uint8_t>(v.bonus >> 7); lo[j] = v.bonus & 127u; al[j] = v.alt; } ++k; } }
    }
    uint8_t hc[256];
    for (uint32_t i = 0; i < 256u; ++i) hc[i] = static_cast<uint8_t>(i < 2u ? i : (i < 4u ? 2u : (i < 8u ? 3u : 4u)));
    const uint16_t *const xp = xc.data(), *const bp = bc.data();
    const uint8_t *const hcp = hc, *const hip = hi.data();
    io.pass_ans(TASH_G(9), ix.data(), E1, 0, [=](size_t i, uint32_t pv, size_t) TASH_TC_LAMBDA { const uint32_t c = xp[i]; return (c & 0x7FFFu) + ((c >> 15) ? 5u : std::min<uint32_t>(pv, 4u)); });
    io.pass_ans(TASH_G(12), hi.data(), E1, 0, [=](size_t i, uint32_t pv, size_t) TASH_TC_LAMBDA { const uint32_t c = bp[i]; return (c & 0x7FFFu) + ((c >> 15) ? 5u : hcp[pv]); });
    io.pass(TASH_G(13), lo.data(), E1, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return (i >= E0 ? 256u : 0u) + hip[i]; });
    // centre entries: indices into the two lists; the value one past the end means "explicit rank follows"
    Buf<uint32_t> ga(E2), gb(E2), ra(E2), rb(E2);
    Buf<uint8_t> ca(E2), cb(E2);
    o = 0;
    for (uint32_t t = 0; t < T; ++t) {
        const uint32_t n0 = cnt[0][t], n1 = cnt[1][t], c0 = std::min<uint32_t>(bitlen(n0), 15u) * 2u, c1 = std::min<uint32_t>(bitlen(n1), 15u) * 2u;
        uint32_t pi = 0, pj = 0;
        for (uint32_t i = 0; i < cnt[2][t]; ++i, ++o) {
            ca[o] = static_cast<uint8_t>(c0 + (i ? 1u : 0u)); cb[o] = static_cast<uint8_t>(c1);
            if (IO::ENC) {
                const uint32_t *l = X[t].l.data(), *r = X[t].r.data();
                ra[o] = X[t].c[i].first; rb[o] = X[t].c[i].second;
                uint32_t a = static_cast<uint32_t>(std::lower_bound(l, l + n0, ra[o]) - l), b = static_cast<uint32_t>(std::lower_bound(r, r + n1, rb[o]) - r);
                if (a < n0 && l[a] != ra[o]) a = n0;
                if (b < n1 && r[b] != rb[o]) b = n1;
                ga[o] = a - pi;
                if (ga[o] || a == n0) pj = 0;
                gb[o] = b - pj; pi = a; pj = b;
            }
        }
    }
    const uint8_t *const cap = ca.data(), *const cbp = cb.data();
    const uint32_t* const gap = ga.data();
    pass_uint(io, TASH_G(6), ga.data(), E2, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(cap[i]); });
    pass_uint(io, TASH_G(7), gb.data(), E2, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return cbp[i] + (cap[i] & static_cast<uint32_t>(gap[i] == 0u)); });
    std::vector<uint32_t> xa, xb, ia, ib;
    o = 0;
    for (uint32_t t = 0; t < T; ++t) {
        const uint32_t n0 = cnt[0][t], n1 = cnt[1][t], lc = (10u + std::min<uint32_t>(std::max<uint32_t>(ls[t], 1u), 5u) - 1u) * 36u;
        uint32_t pi = 0, pj = 0;
        for (uint32_t i = 0; i < cnt[2][t]; ++i, ++o) {
            if (ga[o] > n0 - pi) return false;
            const uint32_t a = pi + ga[o];
            if (ga[o] || a == n0) pj = 0;
            if (gb[o] > n1 - pj) return false;
            const uint32_t b = pj + gb[o];
            pi = a; pj = b;
            uint32_t h1 = 4, h2 = 4, b1 = 0, b2 = 0;
            if (a < n0) { const uint32_t j = s0[t] + a; ra[o] = rk[j]; h1 = std::min<uint32_t>(ix[j], 3u); b1 = cbg_bcls((static_cast<uint32_t>(hi[j]) << 7) | lo[j]); }
            else { ia.push_back(o); if (IO::ENC) xa.push_back(ra[o]); }
            if (b < n1) { const uint32_t j = s1[t] + b; rb[o] = rk[j]; h2 = std::min<uint32_t>(ix[j], 3u); b2 = cbg_bcls((static_cast<uint32_t>(hi[j]) << 7) | lo[j]); }
            else { ib.push_back(o); if (IO::ENC) xb.push_back(rb[o]); }
            xc[E1 + o] = static_cast<uint16_t>(lc + h1 * 5u + h2); bc[E1 + o] = static_cast<uint16_t>(72u + b1 * 6u + b2);
        }
    }
    xa.resize(ia.size()); xb.resize(ib.size());
    pass_uint(io, TASH_G(8), xa.data(), xa.size(), 0, [](size_t, uint32_t, size_t) TASH_TC_LAMBDA { return 0u; });
    pass_uint(io, TASH_G(8), xb.data(), xb.size(), 0, [](size_t, uint32_t, size_t) TASH_TC_LAMBDA { return 1u; });
    for (size_t i = 0; i < xa.size(); ++i) { if (xa[i] >= nw) return false; ra[ia[i]] = xa[i]; }
    for (size_t i = 0; i < xb.size(); ++i) { if (xb[i] >= nw) return false; rb[ib[i]] = xb[i]; }
    io.pass_ans(TASH_G(9), ix.data() + E1, E2, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(xp[E1 + i]); });
    io.pass_ans(TASH_G(12), hi.data() + E1, E2, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(bp[E1 + i]); });
    io.pass(TASH_G(13), lo.data() + E1, E2, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return 512u + hip[E1 + i]; });
    // alternatives
    pass_bits(io, TASH_G(14), al.data(), E0, 0); pass_bits(io, TASH_G(14), al.data() + E0, E1 - E0, 1); pass_bits(io, TASH_G(14), al.data() + E1, E2, 2);
    uint32_t na = 0;
    for (uint32_t i = 0; i < ne; ++i) na += al[i];
    Buf<uint8_t> aix(na), ac(na), am(na); Buf<uint32_t> ab(na);
    {
        uint32_t q[3] = {0, E0, E1}, a = 0;
        // alternatives are ordered like the entries: left, right, centre
        for (uint32_t k = 0; k < 3u; ++k) for (uint32_t t = 0; t < T; ++t) for (uint32_t i = 0; i < cnt[k][t]; ++i) {
            const uint32_t j = q[k]++;
            if (!al[j]) continue;
            ac[a] = static_cast<uint8_t>(std::min<uint32_t>(std::max<uint32_t>(ls[t], 1u), 5u) - 1u);
            am[a] = static_cast<uint8_t>(bitlen((static_cast<uint32_t>(hi[j]) << 7) | lo[j]));
            if (IO::ENC) { const CbgVal& v = (k == 0u ? X[t].vl : (k == 1u ? X[t].vr : X[t].vc))[i]; aix[a] = static_cast<uint8_t>(std::find(lists[t].begin(), lists[t].end(), v.ah) - lists[t].begin()); ab[a] = zz(v.ab); }
            ++a;
        }
    }
    const uint8_t *const acp = ac.data(), *const amp = am.data();
    io.pass(TASH_G(15), aix.data(), na, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(acp[i]); });
    pass_uint(io, TASH_G(16), ab.data(), na, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(amp[i]); });
#undef TASH_G
    // keys
    constexpr uint64_t B = 0xcbf29ce484222325ULL, P = 0x100000001b3ULL;
    const uint64_t h0 = (B ^ 0x80u) * P, h1 = (B ^ 0x81u) * P, h2 = (B ^ 0x82u) * P;
    const uint32_t *const rwl = D.rw[0].data(), *const rwr = D.rw[1].data();
    Buf<uint64_t> key(ne);
    Buf<uint16_t> eh(ne), ah(na);
    uint32_t j = 0, a = 0;
    for (uint32_t k = 0; k < 3u; ++k) {
        size_t lb = 0;
        for (uint32_t t = 0; t < T; ++t) {
            const uint32_t w = tw[t], n = cnt[k][t], L = ls[t];
            const uint16_t* const cr = core.data() + lb;
            const uint64_t tr = cbg_step(h1, w);
            lb += L;
            if (n && L == 0u) return false;
            for (uint32_t i = 0; i < n; ++i, ++j) {
                if (k == 0u) key[j] = cbg_step(cbg_step(h0, rwl[rk[j]]), w);
                else if (k == 1u) key[j] = cbg_step(tr, rwr[rk[j]]);
                else key[j] = cbg_step(cbg_step(cbg_step(h2, rwl[ra[j - E1]]), w), rwr[rb[j - E1]]);
                if (IO::ENC) continue;
                bad |= static_cast<uint32_t>(ix[j] >= L);
                eh[j] = cr[std::min<uint32_t>(ix[j], L - 1u)];
                if (al[j]) { bad |= static_cast<uint32_t>(aix[a] >= L); ah[a] = cr[std::min<uint32_t>(aix[a], L - 1u)]; ++a; }
            }
        }
    }
    if (bad) return false;
    uint32_t c[2u * CBG_PARTS] = {};
    for (uint32_t i = 0; i < ne; ++i) { const uint32_t q = static_cast<uint32_t>(key[i] >> 60); ++c[q]; c[CBG_PARTS + q] += al[i]; }
    if (IO::ENC) { std::copy(c, c + 2u * CBG_PARTS, num); return true; }
    if (!std::equal(c, c + 2u * CBG_PARTS, num)) return false;
    CbgSink to = *sink;
    a = 0;
    for (uint32_t i = 0; i < ne; ++i) {
        const uint32_t f = al[i];
        to.put(key[i], eh[i], (static_cast<uint32_t>(hi[i]) << 7) | lo[i] | (f << 15), ah[a], unzz(ab[a]));
        a += f;
    }
    return true;
}

// CompactCoreBg8 layout: buckets by the top 16 bits, sorted by the low 32.
struct CbgLayout {
    uint32_t ne = 0, na = 0;
    uint64_t off_s = 0, off_l = 0, off_ab = 0, off_as = 0, off_m = 0, off_a = 0, abw = 0, asb = 0, as_bytes = 0;
    static constexpr uint32_t NB = 65536u;
    bool init(uint32_t n, uint32_t n_alt, uint64_t len) {
        ne = n; na = n_alt;
        abw = (static_cast<uint64_t>(ne) + 63u) >> 6; asb = (static_cast<uint64_t>(ne) + 255u) >> 8; as_bytes = (asb * 4u + 7u) & ~7ull;
        off_s = sizeof(CompactCoreBg8Header); off_l = off_s + (static_cast<uint64_t>(NB >> 6) + 1u) * 4u; off_ab = (off_l + ((static_cast<uint64_t>(NB) + 1u + 3u) & ~3ull) + 7u) & ~7ull;
        off_as = off_ab + abw * 8u; off_m = off_as + as_bytes; off_a = off_m + static_cast<uint64_t>(ne) * 8u;
        return off_a + static_cast<uint64_t>(na) * 4u == len;
    }
    // Sorts partition q in place: records [e0, e0 + n) with alternatives [a0, a0 + na).
    bool part(uint32_t q, uint32_t e0, uint32_t n, uint32_t a0, uint32_t nalt, const uint16_t* bk, uint8_t* blob) const {
        Arena::Scope scope(arena());
        constexpr uint32_t PB = NB / CBG_PARTS;
        static_assert(PB == 4096u, "CbgSink keeps 12 bits of the bucket");
        uint8_t *const m = blob + off_m + static_cast<size_t>(e0) * 8u, *a = blob + off_a + static_cast<size_t>(a0) * 4u;
        Buf<uint64_t> r(n); Buf<uint32_t> al(nalt), from(n), st(PB + 2u), start(PB + 1u);
        std::memcpy(r.data(), m, static_cast<size_t>(n) * 8u); std::memcpy(al.data(), a, static_cast<size_t>(nalt) * 4u);
        std::memset(st.data(), 0, (PB + 2u) * 4u);
        bk += e0;
        for (uint32_t i = 0; i < n; ++i) ++st[bk[i] + 2u];
        for (uint32_t b = 2; b < PB + 2u; ++b) st[b] += st[b - 1u];
        std::memcpy(start.data(), st.data() + 1, (PB + 1u) * 4u);
        auto rec = [&](uint32_t i) { uint64_t v; std::memcpy(&v, m + static_cast<size_t>(i) * 8u, 8); return v; };
        auto set = [&](uint32_t i, uint64_t v) { std::memcpy(m + static_cast<size_t>(i) * 8u, &v, 8); };
        uint32_t na1 = 0;                                        // from[] = alternative of a record that has one
        for (uint32_t i = 0; i < n; ++i) {
            const uint64_t v = r[i];
            const uint32_t b = bk[i], k = static_cast<uint32_t>(v), s = start[b];
            uint32_t at = st[b + 1u]++;
            while (at > s && static_cast<uint32_t>(rec(at - 1u)) > k) { set(at, rec(at - 1u)); from[at] = from[at - 1u]; --at; }
            set(at, v);
            from[at] = na1;
            na1 += static_cast<uint32_t>(v >> 63);
        }
        if (na1 != nalt) return false;
        uint32_t sup = 0;
        for (uint32_t b = 0; b < PB; ++b) {
            const uint32_t gb = q * PB + b;
            if ((b & 63u) == 0u) { sup = start[b]; const uint32_t g = e0 + sup; std::memcpy(blob + off_s + static_cast<size_t>(gb >> 6) * 4u, &g, 4); }
            if (start[b] - sup > 255u) return false;
            blob[off_l + gb] = static_cast<uint8_t>(start[b] - sup);
        }
        for (uint32_t i = 0; i < n; ++i) if (rec(i) >> 63) { std::memcpy(a, &al[from[i]], 4); a += 4; }
        return true;
    }
    bool finish(uint8_t* blob) const {
        CompactCoreBg8Header h{};
        h.num_buckets = NB; h.num_entries = ne; h.num_alt = na;
        std::memcpy(blob, &h, sizeof(h));
        std::memcpy(blob + off_s + static_cast<size_t>(NB >> 6) * 4u, &ne, 4);
        blob[off_l + NB] = 0;
        const uint8_t* m = blob + off_m;
        for (uint32_t i = 0; i < ne; i += 64u) {
            uint64_t w = 0;
            const uint32_t k1 = std::min<uint32_t>(64u, ne - i);
            for (uint32_t k = 0; k < k1; ++k) w |= static_cast<uint64_t>(m[(static_cast<size_t>(i) + k) * 8u + 7u] >> 7) << k;
            std::memcpy(blob + off_ab + static_cast<size_t>(i >> 6) * 8u, &w, 8);
        }
        return detail::pf_build_popcnt_superblocks(blob + off_ab, static_cast<uint32_t>(abw), static_cast<uint32_t>(asb), blob + off_as, static_cast<size_t>(as_bytes));
    }
};

// ---------------------------------------------------------------------------------------------- extra cores
// The nibble pool of this table is written sequentially and repeats a few thousand diacritic patterns, so a
// dictionary of patterns (grouped by length, most frequent first) replaces the pool and the candidate offsets.
static constexpr GroupSpec EX_G[] = {
    {256, 256},           // 0 bitmap byte | previous byte
    {8, 64, true},        // 1 candidates of the word - 1 | previous
    {3, 3, true},         // 2 offset class: 0 new pattern, 1 earlier offset, 2 skipped nibbles first | previous
    {32, 32, true},       // 3 pattern length | previous length
    {32, 16, true},       // 4 pattern index >> 6 | length
    {32 * 16, 64},        // 5 pattern index & 63 | length, high part
    {1, TOK_N},           // 6 distance back
    {256, 256},           // 7 ending/flags | previous candidate's
    {256, 256},           // 8 log-prob >> 4 | ending/flags
    {256, 16},            // 9 log-prob & 15 | high part
    {17, 16},             // 10 dictionary nibble | previous
};
constexpr size_t EX_NG = 11;
struct ExData {                                           // encoder input
    std::vector<std::vector<uint8_t>> dict[32];           // patterns by length
    std::vector<uint8_t> len;                             // pattern length of every candidate
};

template <class IO> bool code_extra(IO& io, uint8_t* blob, uint64_t len, const ExData& X) {
    ExtraCoreHeader h{};
    if (len < sizeof(h)) return false;
    if (IO::ENC) std::memcpy(&h, blob, sizeof(h));
    io.side_u32(h.vocab_count); io.side_u32(h.num_words_extra); io.side_u32(h.num_entries); io.side_u32(h.bitmap_words); io.side_u32(h.super_blocks); io.side_u32(h.core_pool_bytes);
    const uint64_t bw = static_cast<uint64_t>(h.bitmap_words) * 8u, sb = (static_cast<uint64_t>(h.super_blocks) * 4u + 7u) & ~7ull;
    const uint64_t eb = ((static_cast<uint64_t>(h.num_words_extra) + 1u) * 4u + 7u) & ~7ull, cb = (static_cast<uint64_t>(h.num_entries) * 5u + 7u) & ~7ull;
    if (24u + bw + sb + eb + cb + h.core_pool_bytes != len) return false;
    if (!IO::ENC) std::memcpy(blob, &h, sizeof(h));
    uint8_t* bits = blob + 24; uint8_t* eo = bits + bw + sb; uint8_t* cd = eo + eb; uint8_t* pool = cd + cb;
    const uint64_t nn = static_cast<uint64_t>(h.core_pool_bytes) * 2u;
    const uint32_t W = h.num_words_extra, E = h.num_entries;
    uint32_t dn[32] = {}, ds[33] = {};
    for (uint32_t l = 0; l < 32u; ++l) { if (IO::ENC) dn[l] = static_cast<uint32_t>(X.dict[l].size()); io.side_var(dn[l]); if (dn[l] > 1024u) return false; ds[l + 1u] = ds[l] + dn[l] * l; }
#define TASH_G(k) gbase(EX_G, k)
    auto nib = [&](uint64_t i) -> uint32_t { return (pool[i >> 1] >> ((i & 1u) * 4u)) & 15u; };
    Buf<uint8_t> dc(ds[32]), df(ds[32]);
    { size_t o = 0; for (uint32_t l = 0; l < 32u; ++l) for (uint32_t i = 0; i < dn[l]; ++i) for (uint32_t k = 0; k < l; ++k, ++o) { df[o] = k == 0u; if (IO::ENC) dc[o] = X.dict[l][i][k]; } }
    const uint8_t* const dfp = df.data();
    io.pass(TASH_G(10), dc.data(), ds[32], 16, [=](size_t i, uint32_t pv, size_t) TASH_TC_LAMBDA { return dfp[i] ? 16u : pv; });
    io.pass(TASH_G(0), bits, static_cast<size_t>(bw), 0, [](size_t, uint32_t pv, size_t) TASH_TC_LAMBDA { return pv; });
    Buf<uint8_t> nc(W), cls(E), pl(E), phi(E), plo(E), ef(E), lh(E), ll(E);
    std::vector<uint32_t> back, skip; std::vector<uint8_t> gapn;
    uint32_t np = 0;
    if (IO::ENC) {
        uint32_t e = 0; uint64_t nx = 0;
        for (uint32_t w = 0; w < W; ++w) { uint32_t e0, e1; std::memcpy(&e0, eo + static_cast<size_t>(w) * 4u, 4); std::memcpy(&e1, eo + static_cast<size_t>(w) * 4u + 4u, 4); if (e0 != e || e1 <= e0 || e1 - e0 > 64u) return false; nc[w] = static_cast<uint8_t>(e1 - e0 - 1u); e = e1; }
        if (e != E) return false;
        for (e = 0; e < E; ++e) {
            uint64_t v = 0; std::memcpy(&v, cd + static_cast<size_t>(e) * 5u, 5);
            const uint32_t o = v & 0xFFFFFu, l = X.len[e];
            ef[e] = static_cast<uint8_t>(v >> 20); ll[e] = (v >> 28) & 15u; lh[e] = static_cast<uint8_t>(v >> 32);
            cls[e] = o == nx ? 0u : (o < nx ? 1u : 2u);
            if (o < nx) { back.push_back(static_cast<uint32_t>(nx) - o); continue; }
            if (o > nx) { skip.push_back(o - static_cast<uint32_t>(nx)); for (; nx < o; ++nx) gapn.push_back(static_cast<uint8_t>(nib(nx))); }
            uint32_t ix = 0;
            for (;; ++ix) { if (ix >= dn[l]) return false; bool eq = true; for (uint32_t k = 0; eq && k < l; ++k) eq = X.dict[l][ix][k] == nib(nx + k); if (eq) break; }
            pl[np] = static_cast<uint8_t>(l); phi[np] = static_cast<uint8_t>(ix >> 6); plo[np++] = ix & 63u;
            nx += l;
        }
        for (; nx < nn; ++nx) gapn.push_back(static_cast<uint8_t>(nib(nx)));
    }
    io.pass_ans(TASH_G(1), nc.data(), W, 0, [](size_t, uint32_t pv, size_t) TASH_TC_LAMBDA { return std::min<uint32_t>(pv, 7u); });
    io.pass_ans(TASH_G(2), cls.data(), E, 0, [](size_t, uint32_t pv, size_t) TASH_TC_LAMBDA { return pv; });
    uint32_t c1 = 0, c2 = 0, ng = static_cast<uint32_t>(gapn.size());
    for (uint32_t e = 0; e < E; ++e) { c1 += cls[e] == 1u; c2 += cls[e] == 2u; }
    np = E - c1;
    io.side_var(ng);
    if (ng > nn) return false;
    back.resize(c1); skip.resize(c2); gapn.resize(ng);
    pass_uint(io, TASH_G(6), back.data(), c1, 0, [](size_t, uint32_t, size_t) TASH_TC_LAMBDA { return 0u; });
    for (auto& s : skip) io.side_var(s);
    raw4(io, gapn.data(), ng);
    const uint8_t *const lp = pl.data(), *const hp = phi.data(), *const fp = ef.data(), *const qp = lh.data();
    io.pass_ans(TASH_G(3), pl.data(), np, 0, [](size_t, uint32_t pv, size_t) TASH_TC_LAMBDA { return pv; });
    io.pass_ans(TASH_G(4), phi.data(), np, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(lp[i]); });
    io.pass(TASH_G(5), plo.data(), np, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return lp[i] * 16u + hp[i]; });
    io.pass(TASH_G(7), ef.data(), E, 0, [](size_t, uint32_t pv, size_t) TASH_TC_LAMBDA { return pv; });
    io.pass(TASH_G(8), lh.data(), E, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(fp[i]); });
    io.pass(TASH_G(9), ll.data(), E, 0, [=](size_t i, uint32_t, size_t) TASH_TC_LAMBDA { return static_cast<uint32_t>(qp[i]); });
#undef TASH_G
    if (IO::ENC) return true;
    uint32_t e = 0;
    for (uint32_t w = 0; w < W; ++w) { std::memcpy(eo + static_cast<size_t>(w) * 4u, &e, 4); e += nc[w] + 1u; if (e > E) return false; }
    if (e != E) return false;
    std::memcpy(eo + static_cast<size_t>(W) * 4u, &e, 4);
    auto put = [&](uint64_t i, uint32_t v) { pool[i >> 1] = static_cast<uint8_t>(pool[i >> 1] | (v << ((i & 1u) * 4u))); };
    uint64_t nx = 0;
    uint32_t bi = 0, si = 0, gi = 0, pi = 0;
    for (e = 0; e < E; ++e) {
        uint32_t o;
        if (cls[e] == 1u) { const uint32_t d = back[bi++]; if (d > nx) return false; o = static_cast<uint32_t>(nx) - d; }
        else {
            if (cls[e] == 2u) { const uint32_t s = skip[si++]; if (s > ng - gi || nx + s > nn) return false; for (uint32_t k = 0; k < s; ++k) put(nx++, gapn[gi++]); }
            const uint32_t l = pl[pi], ix = (static_cast<uint32_t>(phi[pi]) << 6) | plo[pi];
            ++pi;
            if (ix >= dn[l] || nx + l > nn || nx > 0xFFFFFu) return false;
            o = static_cast<uint32_t>(nx);
            const uint8_t* s = dc.data() + ds[l] + static_cast<size_t>(ix) * l;
            for (uint32_t k = 0; k < l; ++k) put(nx + k, s[k]);
            nx += l;
        }
        const uint32_t v = o | (static_cast<uint32_t>(ef[e]) << 20) | (static_cast<uint32_t>(ll[e]) << 28);
        std::memcpy(cd + static_cast<size_t>(e) * 5u, &v, 4); cd[static_cast<size_t>(e) * 5u + 4u] = lh[e];
    }
    if (nn - nx != ng - gi) return false;
    while (nx < nn) put(nx++, gapn[gi++]);
    return detail::pf_build_popcnt_superblocks(bits, h.bitmap_words, h.super_blocks, bits + bw, static_cast<size_t>(sb));
}

// ------------------------------------------------------------------------------------------- dispatch
struct SecArgs { uint32_t a[5]; };

// The upper nodes of both tries.
template <class IO> bool code_trunks(IO& io, Trunk (&K)[2], uint8_t* img, uint64_t img_len, const CtxMap* cm) {
    if (img_len < sizeof(FileHeaderV9)) return false;
    FileHeaderV9 H{};
    std::memcpy(&H, img, sizeof(H));
    const FileHeaderV5& h5 = H.base.base.base.base;
    auto in = [&](uint64_t off, uint64_t n) { return off <= img_len && n <= img_len - off; };
    const uint64_t nw = h5.word_meta_count, bb = ((((nw + 31u) >> 5) * 4u) + 7u) & ~7ull;
    uint32_t psz = 0;
    if (h5.fst_blob_size < 8u || !in(h5.fst_blob_offset, h5.fst_blob_size) || !in(h5.word_meta_offset, bb + nw * 3u)) return false;
    uint8_t* const b = img + h5.fst_blob_offset;
    if (IO::ENC) std::memcpy(&psz, b, 4);
    io.side_u32(psz);
    const uint64_t ext = (8ull + psz + 7u) & ~7ull;
    if (ext > h5.fst_blob_size) return false;
    uint8_t* const rows = img + h5.word_meta_offset + bb;
    return code_trunk(io, K[0], b + 8, psz, cm, rows, nw) &&
           code_trunk(io, K[1], b + ext, h5.fst_blob_size - ext, cm, rows + static_cast<size_t>(K[0].h.num_words) * 3u, nw - K[0].h.num_words);
}

template <class IO> bool code_section(IO& io, uint32_t kind, const SecArgs& g, uint8_t* img, uint64_t img_len, const WordParams* wp, const ExData& ex, const uint8_t* ctx_rows = nullptr) {
    if (img_len < sizeof(FileHeaderV9)) return false;
    FileHeaderV9 H{};
    std::memcpy(&H, img, sizeof(H));
    const FileHeaderV5& h5 = H.base.base.base.base;
    const FileHeaderV7& h7 = H.base.base;
    auto in = [&](uint64_t off, uint64_t n) { return off <= img_len && n <= img_len - off; };
    switch (kind) {
        case SK_WORDS: {
            const uint64_t bb = ((((static_cast<uint64_t>(h5.word_meta_count) + 31u) >> 5) * 4u) + 7u) & ~7ull;
            if (!in(h5.word_meta_offset, bb + static_cast<uint64_t>(h5.word_meta_count) * 3u) ||
                !in(h5.candidates_offset, static_cast<uint64_t>(h5.candidates_count) * 5u) ||
                !in(h7.valency_offset, 24u + ((static_cast<uint64_t>(h5.word_meta_count) + 63u) >> 6) * 8u)) return false;
            return wp && code_words(io, *wp, img + h5.word_meta_offset, h5.word_meta_count, img + h5.candidates_offset, h5.candidates_count,
                                    g.a[0], g.a[1], g.a[2], g.a[3], g.a[4], IO::ENC ? ctx_rows : img + h5.word_meta_offset + bb, img + h7.valency_offset + 24u);
        }
        case SK_TREES: {
            const uint64_t off = g.a[0] == 0u ? +h5.oov_trees_offset : (g.a[0] == 1u ? +h5.morph_trees_offset : +H.base.core2_trees_offset);
            const uint64_t n = g.a[0] == 0u ? +h5.oov_trees_size : (g.a[0] == 1u ? +h5.morph_trees_size : +H.base.core2_trees_size);
            return in(off, n) && code_trees(io, img + off, n);
        }
        case SK_VAL: return in(h7.valency_offset, h7.valency_count) && code_valency(io, img + h7.valency_offset, h7.valency_count);
        case SK_EXTRA: return in(H.base.extra_core_offset, H.base.extra_core_size) && code_extra(io, img + H.base.extra_core_offset, H.base.extra_core_size, ex);
        case SK_NEURAL: return in(H.neural_irab_offset, H.neural_irab_size) && code_neural(io, img + H.neural_irab_offset, H.neural_irab_size);
        case SK_NEURAL2: return in(H.neural_irab_offset, H.neural_irab_size) && code_neural<true>(io, img + H.neural_irab_offset, H.neural_irab_size);
        case SK_READ: return in(H.neural_irab_offset, H.neural_irab_size) && code_read(io, img + H.neural_irab_offset, H.neural_irab_size, g.a[0], g.a[1], g.a[2], g.a[3] != 0u);
        default: return false;
    }
}

inline bool section_groups(uint32_t kind, const GroupSpec*& g, size_t& n) {
    switch (kind) {
        case SK_WORDS: g = WORD_G; n = WORD_NG; return true;
        case SK_TREES: g = TREE_G; n = TREE_NG; return true;
        case SK_VAL: g = VAL_G; n = VAL_NG; return true;
        case SK_EXTRA: g = EX_G; n = EX_NG; return true;
        case SK_NEURAL: g = NEUR_G; n = NEUR_NG; return true;
        case SK_NEURAL2: g = NEUR2_G; n = NEUR2_NG; return true;
        case SK_READ: g = READ_G; n = READ_NG; return true;
        default: return false;
    }
}

// Tables and parameters shared by all word streams.
struct WordsModel {
    Model m;
    WordParams p;
    bool open(const uint8_t* src, size_t len) {
        const size_t used = m.open(src, len, WORD_G, WORD_NG);
        Dec d;
        return used != 0u && d.open(m, src + used, len - used) && code_word_params(d, p) && d.done();
    }
};


// State shared by the tasks of one load. Tasks are claimed in file order and the models come first in the file,
// so a task that waits always waits for one that is already running or done.
struct SharedModels {
    WordsModel words;
    Model fst;                             // tables shared by the parts of the tries
    // core bigrams
    Model cm;
    CbgData cd;
    CbgLayout lay;
    std::vector<CbgSink> sinks;            // one per stream
    std::unique_ptr<std::atomic<bool>[]> taken;
    uint16_t* pool = nullptr;              // room for the bucket numbers, given by the loader
    size_t pool_n = 0;
    std::unique_ptr<uint16_t[]> own_pool;
    uint32_t e0[CBG_PARTS + 1u] = {}, a0[CBG_PARTS + 1u] = {};
    uint8_t* blob = nullptr;
    uint32_t streams = 0;                  // number of SK_CBG sections in the file, set by the loader
    std::atomic<uint32_t> left{0}, parts_left{CBG_PARTS};
    std::atomic<int> words_state{0}, fst_state{0}, rows_state{0}, cbg_state{0}, merge_state{0};       // 0 = in progress, 1 = ready
    Trunk trunk[2];
    uint32_t fst_parts = 0;                    // number of SK_FST sections in the file, set by the loader
    std::atomic<uint32_t> fst_left{0};         // parts of the tries still to do; the words wait for them
    std::atomic<uint32_t> val_left{1};         // word sections of the file (added by the loader) and the valency section
    std::atomic<bool> failed{false};
    bool val_part(uint8_t* img, size_t img_len) {
        if (val_left.fetch_sub(1u, std::memory_order_acq_rel) != 1u) return true;
        FileHeaderV9 H{};
        std::memcpy(&H, img, sizeof(H));
        const FileHeaderV7& h7 = H.base.base;
        return h7.valency_offset <= img_len && h7.valency_count <= img_len - h7.valency_offset && finish_valency(img + h7.valency_offset, h7.valency_count);
    }

    bool wait(const std::atomic<int>& st) const {
        Backoff pause;
        while (st.load(std::memory_order_acquire) == 0) {
            if (failed.load(std::memory_order_relaxed)) return false;
            pause();
        }
        return true;
    }
    bool open_cbg(const uint8_t* src, size_t len, uint8_t* img, size_t img_len) {
        if (img_len < sizeof(FileHeaderV9)) return false;
        FileHeaderV9 H{};
        std::memcpy(&H, img, sizeof(H));
        const FileHeaderV7& h7 = H.base.base;
        if (h7.core_bg_offset > img_len || h7.core_bg_capacity > img_len - h7.core_bg_offset || streams == 0u) return false;
        blob = img + h7.core_bg_offset;
        const size_t used = cm.open(src, len, CBG_G, CBG_NG);
        Dec io;
        if (used == 0u || !io.open(cm, src + used, len - used) ||
            !code_cbg_head(io, cd, h7.base.base.word_meta_count, h7.core_bg_capacity) || !code_cbg_counts(io, cd, streams) || !io.done()) return false;
        if (!lay.init(cd.n_entries, cd.n_alt, h7.core_bg_capacity)) return false;
        if (cd.n_entries > pool_n) { own_pool.reset(new uint16_t[static_cast<size_t>(cd.n_entries) + 1u]); pool = own_pool.get(); }
        sinks.resize(static_cast<size_t>(streams) + 1u);         // the raw entries come last
        taken.reset(new std::atomic<bool>[streams]);
        for (uint32_t i = 0; i < streams; ++i) taken[i].store(false, std::memory_order_relaxed);
        for (auto& k : sinks) { k.m = blob + lay.off_m; k.a = blob + lay.off_a; k.bk = pool; }
        cd.counts.resize(static_cast<size_t>(streams + 1u) * 2u * CBG_PARTS, 0u);
        for (const auto& x : cd.out) { uint32_t* const c = &cd.counts[static_cast<size_t>(streams) * 2u * CBG_PARTS]; const uint32_t q = static_cast<uint32_t>(x.key >> 60); ++c[q]; c[CBG_PARTS + q] += x.bonus >> 15; }
        uint32_t e = 0, a = 0;
        for (uint32_t q = 0; q < CBG_PARTS; ++q) {
            e0[q] = e; a0[q] = a;
            for (uint32_t i = 0; i <= streams; ++i) {
                const uint32_t *const c = &cd.counts[static_cast<size_t>(i) * 2u * CBG_PARTS];
                if (c[q] > cd.n_entries - e || c[CBG_PARTS + q] > cd.n_alt - a) return false;
                sinks[i].e[q] = e; sinks[i].al[q] = a;
                e += c[q]; a += c[CBG_PARTS + q];
            }
        }
        e0[CBG_PARTS] = e; a0[CBG_PARTS] = a;
        if (e != cd.n_entries || a != cd.n_alt) return false;
        for (const auto& x : cd.out) sinks[streams].put(x.key, x.h, x.bonus, x.ah, static_cast<uint16_t>(x.ab));
        left.store(streams, std::memory_order_relaxed);
        return true;
    }
    bool cbg_stream(const uint8_t* src, size_t len) {
        uint32_t a[4];                     // first word, last word, number of the stream, entries
        if (len < sizeof(a)) return false;
        std::memcpy(a, src, sizeof(a));
        const uint32_t s = a[2];
        if (s >= streams || taken[s].exchange(true, std::memory_order_relaxed)) return false;
        ByteReader none;
        Dec io;
        if (!io.open(cm, src + sizeof(a), len - sizeof(a))) return false;
        io.side = &none;
        if (a[3] > cd.n_entries) return false;
        if (!code_cbg_targets(io, cd, a[0], a[1], 0u, a[3], &cd.counts[static_cast<size_t>(s) * 2u * CBG_PARTS], &sinks[s]) || !io.done()) return false;
        if (left.fetch_sub(1u, std::memory_order_acq_rel) != 1u) return true;
        merge_state.store(1, std::memory_order_release);
        return true;
    }
    // Tasks [0, CBG_PARTS) that follow all sections.
    bool cbg_merge(uint32_t q) {
        if (!wait(merge_state) || !lay.part(q, e0[q], e0[q + 1u] - e0[q], a0[q], a0[q + 1u] - a0[q], pool, blob)) return false;
        return parts_left.fetch_sub(1u, std::memory_order_acq_rel) != 1u || lay.finish(blob);
    }
};

// Decodes one container section into the image.
inline bool decode_section(uint32_t kind, const uint8_t* src, size_t len, uint8_t* img, size_t img_len, SharedModels* sm) {
    Arena::Scope scope(arena());
    if (kind == SK_TPF) {
        uint32_t raw = 0;
        if (len < 4) return false;
        std::memcpy(&raw, src, 4);
        if (raw == 0u || raw > img_len + (1u << 20)) return false;
        Buf<uint8_t> tmp(raw);
        size_t w = 0;
        return tiny_inflate_raw(src + 4, len - 4, tmp.data(), raw, &w) && w == raw && unfilter_tash_chunk(tmp.data(), raw, img, img_len);
    }
    if (!sm) return false;
    if (kind == SK_WMODEL) {
        if (!sm->words.open(src, len)) return false;
        sm->words_state.store(1, std::memory_order_release);
        return true;
    }
    if (kind == SK_FMODEL) {
        if (sm->fst_parts == 0u || sm->fst.open(src, len, FST_G, FST_NG) != len || !sm->wait(sm->words_state)) return false;
        Dec d;
        d.side = &sm->fst.side;
        if (!code_trunks(d, sm->trunk, img, img_len, &sm->words.p.map) || !sm->fst.side.ok) return false;
        sm->fst_left.store(sm->fst_parts, std::memory_order_relaxed);
        sm->fst_state.store(1, std::memory_order_release);
        return true;
    }
    if (kind == SK_CMODEL) {
        if (!sm->open_cbg(src, len, img, img_len)) return false;
        sm->cbg_state.store(1, std::memory_order_release);
        return true;
    }
    if (kind == SK_CBG) return sm->wait(sm->cbg_state) && sm->cbg_stream(src, len);
    SecArgs a{};
    if (len < sizeof(a)) return false;
    std::memcpy(&a, src, sizeof(a));
    src += sizeof(a); len -= sizeof(a);
    static const ExData no_ex;
    Dec d;
    if (kind == SK_WORDS) {
        ByteReader none;                 // the streams carry no side data of their own
        if (!sm->wait(sm->words_state) || !sm->wait(sm->rows_state) || !d.open(sm->words.m, src, len)) return false;
        d.side = &none;
        return code_section(d, kind, a, img, img_len, &sm->words.p, no_ex) && d.done() && sm->val_part(img, img_len);
    }
    if (kind == SK_FST) {
        uint32_t ns = 0;
        if (len < 4u || a.a[0] > 1u) return false;
        std::memcpy(&ns, src, 4);
        if (ns > len - 4u || !sm->wait(sm->fst_state)) return false;
        ByteReader side{src + 4, ns};
        if (!d.open(sm->fst, src + 4 + ns, len - 4u - ns)) return false;
        d.side = &side;
        if (!code_fst(d, sm->trunk[a.a[0]], a.a[1], a.a[2], &sm->words.p.map) || !d.done()) return false;
        if (sm->fst_left.fetch_sub(1u, std::memory_order_acq_rel) != 1u) return true;
        if (!finish_fst(sm->trunk[0]) || !finish_fst(sm->trunk[1])) return false;
        sm->rows_state.store(1, std::memory_order_release);
        return true;
    }
    const GroupSpec* gs = nullptr; size_t ng = 0;
    if (!section_groups(kind, gs, ng)) return false;
    Model m;
    const size_t used = m.open(src, len, gs, ng);
    return used != 0u && d.open(m, src + used, len - used) && code_section(d, kind, a, img, img_len, nullptr, no_ex) && d.done() && (kind != SK_VAL || sm->val_part(img, img_len));
}

} // namespace tc
} // namespace tashkeel
