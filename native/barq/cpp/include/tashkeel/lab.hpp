#pragma once
// Laboratory record of one word (only with -DBARQ_LAB): inputs of the small network, readings, reference and result.
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <vector>
namespace tashkeel {
#pragma pack(push, 1)
struct LabGrp { uint16_t core_h; int16_t prior; int16_t lex; uint16_t pat; uint8_t pos; uint8_t vf; uint8_t ends_lo; uint8_t ends_hi; };
struct LabTok {
    uint32_t wid; uint16_t hashes[4]; uint8_t part, pos, hb, need_pron; uint8_t dense[48];
    uint16_t cand_mask; uint8_t gold_end, gold_pron, n, flags, case_pos, ngrp, gold_grp, sel_grp;
    uint8_t in_cands, p1_ok;                 // exact reference form among the readings
    LabGrp g[8];
    uint8_t syms[24], gold[24], fin[24];
};
#pragma pack(pop)
extern thread_local std::vector<LabTok>* g_lab;
// Answers of another model in place of the network's: per word 15 log-probabilities of the endings and 8 of the readings.
constexpr size_t LAB_FEED = 23;
extern thread_local const float* g_feed;
extern thread_local size_t g_feed_left;      // words
// A dictionary with other word numbers: the file named by BARQ_IDS holds the number each word had when the network was trained.
inline uint32_t lab_word_number(uint32_t w) {
    static const std::vector<uint32_t> t = [] {
        std::vector<uint32_t> v; const char* p = std::getenv("BARQ_IDS");
        if (std::FILE* f = p ? std::fopen(p, "rb") : nullptr) { uint32_t x; while (std::fread(&x, 4, 1, f) == 1) v.push_back(x); std::fclose(f); }
        return v;
    }();
    return w < t.size() ? t[w] : w;
}
}
