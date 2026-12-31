#pragma once

// The x86-64 builds use AVX2, BMI, FMA and their companions (x86-64-v3, Intel Haswell 2013 / AMD Excavator 2015 and
// newer). Older processors get a message instead of an illegal instruction. The entry points call this before anything
// else, so neither it nor they may contain such instructions themselves.

#if defined(__AVX2__) && (defined(__x86_64__) || defined(_M_X64))
#define BARQ_NEEDS_CPU_CHECK 1
#endif

#if defined(_MSC_VER)
#define BARQ_KEEP_OUT_OF_LINE __declspec(noinline)
#else
#define BARQ_KEEP_OUT_OF_LINE __attribute__((noinline))
#endif

#if defined(BARQ_NEEDS_CPU_CHECK)
#if defined(__GNUC__) || defined(__clang__)
#define BARQ_BASELINE __attribute__((noinline, target("no-avx,no-avx2,no-bmi,no-bmi2,no-lzcnt,no-movbe,no-fma,no-f16c")))
#else
#include <intrin.h>
#include <immintrin.h>
#define BARQ_BASELINE __declspec(noinline)
#endif
#endif

// Processors that add four products of bytes in one instruction multiply the network's matrices with it (same numbers,
// fewer steps). BARQ_NO_DOT leaves this out.
#if !defined(BARQ_NO_DOT) && ((defined(__clang__) && __clang_major__ >= 12) || (!defined(__clang__) && defined(__GNUC__) && __GNUC__ >= 11))
#if defined(__AVX2__) && defined(__x86_64__)
#define BARQ_DOT 1
#elif defined(__ARM_NEON) && defined(__aarch64__) && (defined(__linux__) || defined(__ARM_FEATURE_DOTPROD))
#define BARQ_DOT 1
#if defined(__linux__)
#include <sys/auxv.h>
#endif
#endif
#endif
#ifndef BARQ_DOT
#define BARQ_DOT 0
#endif
#if defined(__AVX2__) || BARQ_DOT
#define BARQ_PACKED 1
#else
#define BARQ_PACKED 0
#endif

namespace tashkeel {

inline const char* cpu_message() {
    return "This build of BARQ needs a processor with AVX2 (Intel Haswell 2013, AMD Excavator 2015 or newer)";
}

#if defined(BARQ_NEEDS_CPU_CHECK)
BARQ_BASELINE static bool cpu_supported() {
    unsigned r1c, r7b, x1c, xcr;
#if defined(__GNUC__) || defined(__clang__)
    unsigned a, b, c, d;
#define BARQ_CPUID(leaf) __asm__ __volatile__("cpuid" : "=a"(a), "=b"(b), "=c"(c), "=d"(d) : "a"(leaf), "c"(0))
    BARQ_CPUID(0u);
    if (a < 7u) return false;
    BARQ_CPUID(0x80000000u);
    if (a < 0x80000001u) return false;
    BARQ_CPUID(1u);
    r1c = c;
    BARQ_CPUID(7u);
    r7b = b;
    BARQ_CPUID(0x80000001u);
    x1c = c;
#undef BARQ_CPUID
    if ((r1c & (1u << 27)) == 0u) return false;                      // xgetbv itself (OSXSAVE)
    __asm__ __volatile__("xgetbv" : "=a"(xcr), "=d"(d) : "c"(0));
#else
    int v[4];
    __cpuid(v, 0);
    if (v[0] < 7) return false;
    __cpuid(v, static_cast<int>(0x80000000u));
    if (static_cast<unsigned>(v[0]) < 0x80000001u) return false;
    __cpuidex(v, 1, 0);
    r1c = static_cast<unsigned>(v[2]);
    __cpuidex(v, 7, 0);
    r7b = static_cast<unsigned>(v[1]);
    __cpuidex(v, static_cast<int>(0x80000001u), 0);
    x1c = static_cast<unsigned>(v[2]);
    if ((r1c & (1u << 27)) == 0u) return false;
    xcr = static_cast<unsigned>(_xgetbv(0));
#endif
    const unsigned need1 = (1u << 12) | (1u << 22) | (1u << 28) | (1u << 29);     // FMA, MOVBE, AVX, F16C
    const unsigned need7 = (1u << 3) | (1u << 5) | (1u << 8);                     // BMI1, AVX2, BMI2
    if ((r1c & need1) != need1) return false;
    if ((r7b & need7) != need7) return false;
    if ((x1c & (1u << 5)) == 0u) return false;                                    // LZCNT
    return (xcr & 6u) == 6u;                                                      // the system saves the wide registers
}
#else
inline bool cpu_supported() { return true; }
#endif

#if BARQ_DOT
// 0: no such instruction; x86-64: 1 AVX-VNNI, 2 AVX512-VNNI on 32-byte registers; ARM64: 1 dotprod
#if defined(__x86_64__)
BARQ_BASELINE static int dot_kind() {
    unsigned a, b, c, d, xcr;
    __asm__ __volatile__("cpuid" : "=a"(a), "=b"(b), "=c"(c), "=d"(d) : "a"(1u), "c"(0u));
    if ((c & (1u << 27)) == 0u) return 0;
    __asm__ __volatile__("xgetbv" : "=a"(xcr), "=d"(d) : "c"(0u));
    __asm__ __volatile__("cpuid" : "=a"(a), "=b"(b), "=c"(c), "=d"(d) : "a"(7u), "c"(0u));
    const unsigned leaves = a;
    const bool wide = (b & (1u << 16)) != 0u && (b & (1u << 31)) != 0u && (c & (1u << 11)) != 0u;     // AVX512 F, VL, VNNI
    if (leaves >= 1u) {
        __asm__ __volatile__("cpuid" : "=a"(a), "=b"(b), "=c"(c), "=d"(d) : "a"(7u), "c"(1u));
        if ((a & (1u << 4)) != 0u && (xcr & 6u) == 6u) return 1;
    }
    return wide && (xcr & 0xE6u) == 0xE6u ? 2 : 0;
}
#elif defined(__ARM_FEATURE_DOTPROD)
inline int dot_kind() { return 1; }
#else
inline int dot_kind() { return (getauxval(16 /* AT_HWCAP */) & (1ul << 20)) != 0ul ? 1 : 0; }
#endif
#endif

} // namespace tashkeel
