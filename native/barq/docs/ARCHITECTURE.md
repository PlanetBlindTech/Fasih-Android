# BARQ Architecture & Model Format

This document describes the internal execution pipeline, the `TZSH`/`TASH` binary model format, and the `LightningBiIrab` neural model used by BARQ.

---

## 1. Execution Pipeline

The C++ entry points are `Diacritizer::diacritize` and `Diacritizer::diacritize_lines` (`cpp/include/tashkeel/diacritizer.hpp`), backed by a persistent job-queue `WorkerPool` that shares its threads between simultaneous multi-threaded batch calls. Texts above `96 KB` are processed in `48 KB` parts with context on both sides, giving the same output with bounded memory. The C API (`cpp/include/tashkeel/barq.h` / `tashkeel.h`) exposes `barq_diacritize`, `barq_diacritize_into`, and `barq_diacritize_batch`, plus per-call thread-safe variants `barq_diacritize_ex`, `barq_diacritize_into_ex`, and `barq_diacritize_batch_ex` accepting `BarqOptions` (`BARQ_OPT_RESTORE_SPELLING`, `BARQ_OPT_PRESERVE_INPUT_DIAC`, and orthography `style_flags`), `barq_last_error` for the reason of a failed call, alongside `tashkeel_*` aliases and `14` verified Android JNI exports (`cpp/src/jni_bridge.cpp`). On Android, `jstring_to_utf8` uses zero-copy `GetStringCritical` with a pre-reserved UTF-8 output buffer (`len * 3`), and `android/barq.java` runs a fast `hasArabic()` pre-check to return non-Arabic UI strings without locking or crossing JNI. Inference is stateless with respect to the loaded model, using thread-local scratch buffers and process-wide monotonic cache epochs (`next_global_cache_epoch()`) to prevent ABA cache aliasing across recreated engine instances.

```text
UTF-8 Input Text
   |
   v
[1. Lexer & Symbol Mapper]  (arabic_utf8.hpp)
   |  - Strict UTF-8 continuation-byte & <= 0x10FFFF validation
   |  - Composes NFD hamza/madda, maps presentation forms (U+FE70-U+FEFC) to base
   |    letters and repairs common misspellings (spelling_table.inc, 3,113 entries)
   |  - Strips/normalizes transient marks; captures optional input harakat
   |    for preserve_input_diac; tracks punctuation boundaries (BK_HARD,
   |    BK_COMMA, BK_OPEN, BK_CLOSE, BK_OTHER) and digit context
   |  - Maps Arabic base letters (0..36, plus 37 for non-standard) -> uint8_t[]
   v
[2. Surface & Particle Analyzer]  (arabic_grammar.hpp + particles_table.inc)
   |  - 1,024-slot open-addressing FNV-1a table -> 28 particle classes (NUM_PARTICLES = 28)
   |  - Proclitic segmentation and verb-prefix heuristics
   v
[3. Dual-FST & Morphological Lattice Builder]  (bit_fst.hpp + diacritizer.cpp)
   |  - Lookup across Unified Primary FST (372,858 words, 488,798 nodes, 2,570,583 B)
   |    + 96-B overlay slot (+1 word, 372,859 total) using unrolled 256-bit superblock
   |    popcount (rank256_popcnt)
   |  - WordMeta3B (WordMetaV9Compact: 32-word block base + 3 B/word metadata)
   |  - Relaxed Alef/Hamza/Teh-Marbuta fallback with compact 2-way 4,096-set
   |    lazy-grown bulk-copied candidate cache (words <= 20 chars)
   |  - Morphological analyzer: proclitics + 12 attached suffixes (SUFFIXES[12]),
   |    pronoun-vowel completion, and unknown-word derivation from known stems (derive_)
   |  - Lazily initialized Split-BFS compact GBDTs: OOV (1,275 trees) + Morph (384 trees)
   |    with AVX2 / ARM64 NEON / ARMv7 NEON batched traversal
   |  - Syntactic case-ending expansion (plus neural endings beyond the lexicon)
   v
[4. Neural I'rab & Reading Head (LightningBiIrab)]  (neural_irab.hpp)
   |  - Sparse word-to-row bitmap lookup (16,383 nonzero rows over 372,859 vocab
   |    via rank256_popcnt) + 4x hash_emb[32] + proj(dense[48]+part[16]+pos[16])[32]
   |  - 4-layer asymmetric backbone (NRAB_FLAG_LAYERS, 2,226,203 params):
   |    Layer 0: Dilated Conv1D (k=5) + Bi-GLRU + FFN (96->256->96)
   |    Layers 1..3: Bi-GLRU + lean FFN (96->64->96), no convolution
   |  - Scores end[15], fam[5], tan[2], conditional pron[4] log-probabilities,
   |    15x15 CRF transitions, and Neural Reading Head (CORE_DIM = 32, 32,768-row
   |    4-bit core_emb indexed by word letters + core hash)
   v
[5. Syntactic Viterbi, Quranic Lookup & Separated Grammar/Post-Rules]  (diacritizer.cpp)
   |  - Evaluates structural transitions (24-role matrix, pruned CoreBg8B 2-level
   |    bucketed split-alt table with inline bit-15 has_alt flag, expanded ExtraCore,
   |    ValencyDict, Arabic grammar constraints)
   |  - Tracks structural SynState hypotheses (depth, idafa, pp, head/prev NP family)
   |  - Applies neural reading-head scores directly (replacing Pass-2 Core2 GBDT)
   |  - Exact Quranic quotation lookup (quran_table.inc, 4,030 4-word hash keys)
   |  - Network-confidence rule gating (rule_gate_) + separated BARQ_NOINLINE
   |    apply_pass2_grammar and apply_post_rules
   |  - Emission-stage harakat hygiene, default full MSA orthography (lunar-lam sukun,
   |    lower-hamza kasra, and liaison vowels; opt-out via BARQ_STYLE_LUNAR_SUKUN_STRIP
   |    and BARQ_STYLE_ILTIQA_KEEP_SUKUN), preserve_input_diac, style_flags & UTF-8 output
   v
Diacritized UTF-8 Output
```

---

## 2. Binary Model Format (`models/barq.tash`, `2,860,904` bytes / `2.73 MB`)

### 2.1 Outer `TZSH` Compressed Container

To reduce package and APK size and accelerate load time without requiring an external `zlib` dependency, `models/barq.tash` wraps the runtime image in a 16-byte `TZSH` container (`CompressedFileHeader` in `cpp/include/tashkeel/format.hpp`):

| Field | Type | Value in `barq.tash` | Notes |
|---|---|---|---|
| `magic` | `uint32_t` | `0x48535A54` (`"TZSH"` in little-endian) | Lossless compressed container identifier |
| `method` | `uint16_t` | `6` (`TASH_COMP_COLUMNS`) | Structure-derived byte columns decoded in parallel directly into the final buffer; backward-compatible with `4` (`TASH_COMP_DEFLATE_PF_PAR`), `3` (`TASH_COMP_DEFLATE_PF_MT`), `2` (`TASH_COMP_DEFLATE_PF`), and `1` (`TASH_COMP_DEFLATE`) |
| `flags` | `uint16_t` | `77` | Section count (including 4-bit neural reading-table and asymmetric-layer sections); followed by `77` x 8-byte `CompressedChunkEntry` (`comp_size`, section kind in `uncomp_size`) records; the file ends with a CRC-32 of all preceding bytes |
| `uncompressed_size` | `uint32_t` | `11,606,976` bytes | Exact inner `.tash` image size (`11.07 MB`) |
| `crc32` | `uint32_t` | `0xAA6F763A` | IEEE CRC-32 of the inner image; at load time the trailing file CRC-32 is verified section by section in the decoding workers (`PCLMULQDQ` or slice-by-8) |

At load time, section `0` (headers) is restored first, then up to 8 worker threads decode the remaining sections in file order with `cpp/include/tashkeel/tash_columns.hpp`. Derived values (FST child pointers, tree offsets, popcount superblocks, neural zero-point sums, and core-bigram hash keys) are recomputed instead of stored; all other data is split into homogeneous byte columns, each decoded by one loop over 4 interleaved lanes using context-selected prefix codes (`<= 11` bits, up to 31 tables per column) or a table-driven state coder (tANS) for highly skewed columns. The FST decoder also derives a letter context for every word (length, alef positions, leading article, last two letters) that selects its core list and ending tables. Core-bigram records are written straight to their final partition and sorted in place by 16 tasks. Each worker verifies the CRC-32 of a section just before decoding it and releases its file pages right after, and BARQ unmaps the compressed file as soon as the last section is decoded.

`--unpack` (`Diacritizer::save_unpacked`) writes the decoded `11,606,976`-byte image followed by an `8`-byte CRC-32 trailer (`"TCRC"`, `0x43524354`) that is verified on load. It gives identical output and loads directly through a read-only memory mapping; images without the trailer are still accepted.

Legacy DEFLATE-based containers (methods `1`–`4`, via `cpp/include/tashkeel/tiny_inflate.hpp` and `cpp/include/tashkeel/tash_prefilter.hpp`) and uncompressed raw `.tash` images (via direct read-only `mmap` / `CreateFileMapping`) remain supported for backward compatibility. All container headers and section bounds are validated with `uint64_t` arithmetic for 32-bit (`armeabi-v7a`) safety.

### 2.2 Inner `TASH` Section Layout (`356`-Byte `FileHeaderV9`)

Header metadata: `magic = 0x48534154` (`"TASH"`), `version = 9`, base `flags = 0x001F`, `v7_flags = 0x0140` (`V7F_VALENCY_DICT | V7F_COMPACT_CORE_BG_8B`), `v8_flags = 0x0003`, `v9_flags = 0x002F` (`V9F_NEURAL_IRAB | V9F_LATTICE_V9 | V9F_CLEAN_POST | V9F_DUAL_FST | V9F_COMPACT_META_3B`).

| Section | Offset (Bytes) | Size / Count | Encoding & Structural Notes |
|---|---|---|---|
| `fst_blob` | `360` | `2,570,688` B | Dual-FST container: Unified Primary FST (`372,858` words, `488,798` nodes, `2,570,583` B) + `96`-B overlay slot (`+1` word, `372,859` total); 38-symbol bitmask + unrolled `rank256_popcnt` superblocks |
| `word_meta` | `2,571,096` | `1,165,185` B (`372,859` words) | `WordMetaV9Compact` (`WordMeta3B`: 32-word block `cand_start` bases + `local_off`, packed `word_len`/`cand_count`, `role_flags`) |
| `candidates` | `3,736,288` | `804,794` x `5` B (`4,023,970` B) | `WordCandidateV5` (`20`-bit `core_offset`, `4`-bit `ending_id`, `4`-bit `flags`, `12`-bit `log_prob_q`) |
| `core_pool` | `7,760,264` | `131,541` B | 4-bit nibble-packed deduplicated core diacritic sequences (`DIAC_NONE..DIAC_SHADDA_KASRATAN`) |
| `trans_matrix` | `7,891,848` | `129,600` x `int16_t` (`259,200` B) | First-order `(24 prev_role x 15 prev_end) x (24 curr_role x 15 curr_end)` transition matrix |
| `oov_trees` | `8,151,048` | `616,368` B (`1,275` trees) | Split-BFS compact GBDT (`15` classes, `152,813` nodes, lazy fast-tree build on first OOV, AVX2 / ARM64 / ARMv7 NEON batched traversal) |
| `morph_trees` | `8,767,416` | `95,248` B (`384` trees) | Compact 4-byte packed stem morphology GBDT (`12` `MorphClass` classes, `23,424` nodes, lazy fast-tree build on first morphological fallback) |
| `weights` | `8,862,664` | `13` x `int32_t` (`52` B) | Primary Viterbi and lattice scoring weights |
| `valency` | `8,862,720` | `52,470` B | Pruned sparse `ValencyDict` bitmap (`372,859` words, `1` nonzero dict entry) |
| `core_bg` | `8,915,224` | `359,284` B (`31,788` entries, `7,711` alt) | Pruned `CoreBg8B`: 2-level bucket index (`65,536` buckets) + `8`-byte aligned `CompactCoreBgMain8` (`key32` + `best_core_h` + `best_bonus` with inline bit-15 `has_alt`) + sparse `rank256_popcnt` bitmap + `4`-byte `CompactCoreBgAlt4` |
| `v7_weights` | `9,274,560` | `12` x `int32_t` (`48` B) | V7 core-bigram, valency, and extra-core weights |
| `v8_weights` | `9,274,656` | `3` x `int32_t` (`12` B) | V8 weights (`core2_trees` omitted, `0` B; superseded by the neural reading head) |
| `extra_core` | `9,274,688` | `489,296` B (`50,749` entries) | Sparse bitmap + `rank256_popcnt` superblocks + packed alternate core stem forms across `42,698` multi-reading words (`12,280`-B core pool) |
| `neural_irab` | `9,764,032` | `1,842,944` B | `NRAB` v2 binary weights (`2,226,203` params, 64-byte aligned tensors, `flags = 0x000F = NRAB_FLAG_SPARSE_W2R | NRAB_FLAG_CORE | NRAB_FLAG_LAYERS | NRAB_FLAG_LETTERS`) |
| `v9_weights` | *(inline in hdr)* | `8` x `int32_t` (`32` B) | V9 neural I'rab and reading-head weights |

---

## 3. `LightningBiIrab` Neural Architecture

`NeuralIrabModel` (`cpp/include/tashkeel/neural_irab.hpp`) runs in $O(L)$ time over chunks of up to `256` tokens (`CHUNK_STRIDE = 224`) with model width `D = 96`:

1. **Hybrid Token Representation (`D = 96`):**
   - **Word Embedding (`D_WORD = 32`):** Sparse word-to-row lookup (`NRAB_FLAG_SPARSE_W2R`: 64-bit bitmap of `5,826` words + `1,457` superblocks + `rank256_popcnt` + `16,383` x `uint16_t` nonzero row IDs) mapping `372,859` vocab IDs into `16,384` quantized `int8` rows (`* word_emb_scale_`).
   - **4-Hash Subword Embedding (`D_HASH = 32`):** Sum of 4 morphological n-gram hash lookups over `8,192` `int8` rows (`* hash_emb_scale_`), providing fallback coverage on rare and OOV tokens.
   - **Surface & Syntactic Feature Projection (`D_FEAT = 32`):** Concatenates `48` dense features (candidate priors, distances to clause/sentence boundaries, proclitic/suffix/OOV/feminine/diptote/adjectival/particle flags, and `ValencyInfo` statistics) with `part_emb[32][16]` and `pos_emb[16][16]` (`80` dims total), projected via `FP32 Linear(80 -> 32)` + `ReLU6`.
2. **4-Layer Asymmetric Contextual Backbone (`n_layers = 4`, `NRAB_FLAG_LAYERS`, dilations `1, 2, 4, 8`):**
   - Per-layer configuration is encoded as `uint16_t` flags starting at byte `32` of the `NRAB` header (`NRAB_LAYER_NO_CONV = 0x8000` in the top bit, per-layer `d_ff` in the low bits).
   - **Layer 0 (Local + Global + Wide FFN):** `RMSNorm` -> fused `dw_conv_dilated_quantize_u8` (`k = 5, dil = 1` + `ReLU6` + `uint8` quantization) -> Pointwise `QuantLinear(96 -> 96)` + Residual; `Bi-GLRU` (`96 -> 192 -> 96`) + Residual; `FFN` (`96 -> 256 -> 96`) + Residual.
   - **Layers 1..3 (Lean Recurrent + Narrow FFN):** `conv = false` (convolutional sub-block omitted), `Bi-GLRU` (`glru_in 96 -> 192` split into `[u_fwd(48), u_bwd(48), g_fwd(48), g_bwd(48)]` -> fused `bi_glru_sweep_quantize_u8` -> `glru_out 96 -> 96`) + Residual, followed by lean `FFN` (`96 -> 64 -> 96`) + Residual.
   - Recurrence update evaluated directly in registers on AVX2 (`YMM`) and ARM64 (`Q`), and in 16-byte-aligned flat stack buffers on ARMv7 to avoid register spilling:
     - `a_t = 0.96 * (0.5 + 0.5 * g_t / (1 + |g_t|))`
     - `h_t = a_t * h_{t-1} + (1 - a_t) * u_t`
     - `y_t = ReLU6(h_t)` (quantized directly to `uint8`)
3. **Quantization & Packed 32-Output SIMD Kernels:**
   - Linear weights are QAT-clamped to `int8` `[-64, 63]`, with precomputed `zp_sum[r] = 128 * sum_k w[r, k]`. On AVX2 and ARM64 `dotprod`, `init()` packs weights into blocks of `32` outputs (`BLOCK = 32`, four neighbouring inputs per output) so dot-product sums stay in-lane with zero cross-lane horizontal reductions.
   - Runtime dispatch via `dot_kind()` (`cpp/include/tashkeel/cpu_check.hpp`) selects `AVX-VNNI` or `AVX512-VNNI` (`vpdpbusd`) on capable x86-64 CPUs, `AVX2` (`pmaddubsw` + `pmaddwd`) on Haswell+ x86-64, `ARMv8.2 dotprod` (`sdot`) on capable ARM64 CPUs, and full 32-bit `ARMv7 NEON` (`-marm -mfpu=neon`, `vmull.s8` / `vmlal.s8` / `vpadal.s16`, NEON embedding lookup, and 4-row unrolled `fp32_linear_row`) on `armeabi-v7a` Android (with automatic `vfmaq_f32` / `vmlaq_f32` fallback for older ARMv7 CPUs).
   - Activations are dynamically quantized per token to `uint8` using fused `rmsnorm_quantize_u8`, `relu6_quantize_u8`, `dw_conv_dilated_quantize_u8`, and `bi_glru_sweep_quantize_u8`.
4. **Multi-Task Heads, Linear-Chain CRF & Neural Reading Head:**
   - Stack-local final `RMSNorm` projects to `end_logp[15]`, `fam_logp[5]`, `tan_logp[2]`, conditional `pron_logp[4]` (evaluated only when `need_pron` triggers on pronoun-suffix candidates), and a `CORE_DIM = 32` query vector for multi-reading words, paired with a learned `15 x 15` `crf_trans` matrix.
   - **Neural Reading Head (`NRAB_FLAG_CORE | NRAB_FLAG_LETTERS`):** `score_cores` unpacks signed 4-bit embeddings from a `32,768`-row `core_emb` table (indexed by word letters hash + `core_h` rather than vocab ID), combines them with `pat_emb[4096]`, `vf_emb[256]`, and `cpos_emb[16]` via `dot4` (AVX2 / ARM64 / ARMv7 NEON), and adds `core_bias` plus two prior scores using `7` learned scale factors.
