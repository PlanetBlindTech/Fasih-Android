# Changelog

All notable improvements and fixes to **BARQ** are documented in this file.

## [2026-12-29] — Neural Reading Head, Columnar Container, Packed SIMD Kernels, ARMv7 NEON & 2.73 MB Model

### Added
- **Neural Reading Head (`NRAB_FLAG_CORE | NRAB_FLAG_LETTERS`):** Extended `LightningBiIrab` (`cpp/include/tashkeel/neural_irab.hpp` and `format.hpp`) with a `CORE_DIM = 32` reading scorer (`score_cores`) backed by a `32,768`-row 4-bit quantized `core_emb` table indexed by word letters + core hash — replacing the separate Pass-2 `Core2` GBDT (`0` B in `models/barq.tash`).
- **Asymmetric Per-Layer Network Support (`NRAB_FLAG_LAYERS`):** Added `uint16_t` per-layer flags (`NRAB_LAYER_NO_CONV = 0x8000` + per-layer `d_ff`). The shipped model uses a 4-layer asymmetric backbone (`2,226,203` params: Layer 0 = Dilated `Conv1D k=5` + `Bi-GLRU` + `FFN 256`; Layers 1..3 = `Bi-GLRU` + `FFN 64`, no convolution).
- **Columnar Model Container (`TASH_COMP_COLUMNS = 6`):** Added `cpp/include/tashkeel/tash_columns.hpp`, a lossless codec designed for the structure of `TASH` images: derived values (FST child pointers, tree offsets, popcount superblocks, neural zero-point sums, core-bigram hash keys) are recomputed instead of stored, and the remaining data is split into homogeneous byte columns coded with context-selected prefix codes (`<= 11` bits, 4 interleaved lanes) or a table-driven state coder (tANS) for highly skewed columns, with word letters predicting core diacritics and endings. The decoded image is byte-identical; full backward compatibility is preserved for previous `.tash` containers (methods `1`-`4` and raw images).
- **Unpacked Model Export:** Added CLI `--unpack <out.tash>` and `Diacritizer::save_unpacked`, writing the decoded image for direct read-only memory mapping (`2.6 ms` median load, identical output).
- **Exact Quranic Quotation Table:** Added `cpp/include/tashkeel/quran_table.inc` (`4,030` 4-word hash keys across `256` buckets) to emit standard Tanzil diacritization for quoted Quranic verses, including very short verses and intra-word assimilation.
- **Full ARMv7 NEON & Screen-Reader Fast-Path:** Enabled NEON SIMD across neural and GBDT kernels (`neural_irab.hpp`, `tree_eval.hpp`) on 32-bit Android (`armeabi-v7a`, with automatic `vfmaq_f32` / `vmlaq_f32` fallback), switched `cpp/src/jni_bridge.cpp` to zero-copy `GetStringCritical` with a pre-reserved UTF-8 output buffer, and added a zero-allocation `hasArabic()` fast-path in `android/barq.java`.
- **Common Spelling Repair:** Added `cpp/include/tashkeel/spelling_table.inc` (`3,113` entries, `~13 KB`), which reads frequent misspellings that are no other word as their standard form before analysis: dropped hamza (`الاول`, `ايضا`, `الى`), final `ه` for `ة` (`الحياه`), and final `ى` for `ي` (`فى`, `التى`, `المصرى`). Words that exist on their own (`وفى`, `وهى`, `يقتضى`, `المشترى`, `واحده`) are left alone, and `restore_spelling = false` keeps the input letters.
- **Unicode Input Forms:** Decomposed letters (NFD hamza and madda) and Arabic presentation forms (`U+FE70`-`U+FEFC`, including lam-alef ligatures) are now recognized, giving the same accuracy on NFD input as composed input.
- **Error Reporting:** Added `barq_last_error` / `tashkeel_last_error` to the C API; Python and Java now raise exceptions with the reason instead of returning empty text.
- **Morphological Derivation & Neural Ending Expansion:** Added unknown-word derivation from known stems, network-confidence grammar rule gating, neural ending expansion beyond lexicon entries, and pronoun-vowel completion.

### Improved
- **Model Footprint, Memory & Load Latency:**
  - Pruned `CoreBg8B` (`130,589` -> **`31,788`** entries, `35,623` -> **`7,711`** alternates) and replaced `core2_trees` with the 4-bit neural reading head while expanding `ExtraCore` to **`50,749`** entries across `42,698` multi-reading words and unifying the primary FST (`372,858` words).
  - Shrank `models/barq.tash` by **`-46.8%`** vs `2026-12-20` (`5,374,727` -> **`2,860,904`** bytes / **`2.73 MB`**).
  - Reduced peak load RAM from `27.46 MB` to **`23.4 MB`** (`19.6 MB` steady working set / `15.5 MB` private) and warm load time from `25.10 ms` to **`~16–19 ms`** via up to 8 decoding workers, per-section CRC-32 verification with `PCLMULQDQ`, and in-place core-bigram sorting.
- **Long Texts, Thread Memory & Concurrent Batches:**
  - Texts above `96 KB` are processed in parts of `48 KB` with identical output, cutting peak RAM for one `4 MB` line from `603 MB` to **`46 MB`**.
  - Reduced memory of an 8-thread pool from `35.5 MB` to **`21.1 MB`**, and memory still held after `close()` following a long text from `77.3 MB` to **`1.4 MB`**.
  - The new job-queue `WorkerPool` shares its threads evenly between simultaneous batch calls instead of leaving later callers single-threaded.
- **CPU Throughput (Packed 32-Output SIMD Kernels):**
  - Replaced cross-lane horizontal reductions with packed 32-output blocks (`BLOCK = 32`) and runtime `dot_kind()` dispatch (`cpp/include/tashkeel/cpu_check.hpp`) for `AVX-VNNI` / `AVX512-VNNI` (`vpdpbusd`), `ARMv8.2 dotprod` (`sdot`), and `ARMv7 NEON`.
  - Interleaved Windows AVX2 throughput reached **`170,183` words/s** (`1T` CLI, **`~2.0×`** vs `85K–88K`), **`523,534` words/s** (`4T` CLI, **`2.03×`** vs `257,894`), and **`633,151` words/s** (`8T` CLI, **`1.92×`** vs `329,326`); Python DLL reached **`162,000`** (`1T`), **`558,339`** (`4T`), and **`620,257`** (`8T`) words/s.
- **Accuracy (vs `2026-12-20`):**
  - **`TigreGotico/text2tashkeel` (T2T, 5 non-Quran sets, `2,168` sents / `38,205` scored words, liaison-neutral):** **`92.10%`** Word Acc (`2.80%` DER, `4.43%` inside err, `4.47%` ending err) — `MODERN`: **`91.64%`** (`catt-gt` `90.97%`, `wikinews-2024-any-reference` `93.71%`, `wikinews-2014-clean` `90.49%`); `CLASSICAL`: **`93.85%`** (`clartts-test` `89.97%`, `ours-test-sample` `94.81%`).
  - **I'rab Gold Test (`18,912` words, MSA + Tech):** DER `2.630%` -> **`1.917%`**, WER `10.549%` -> **`8.016%`**, WER (No-End) `8.407%` -> **`6.816%`**, I'rab error `3.093%` -> **`1.755%`** (MSA WER `10.756%` -> **`8.204%`**, Tech WER `10.347%` -> **`7.834%`**).
  - **WikiNews 2014 (`16,206` words):** Default DER `3.141%` -> **`2.794%`**, WER `11.669%` -> **`10.476%`** (`KEEP_SUKUN`: DER **`2.530%`**, WER **`9.193%`**).
  - **WikiNews 2024 (Conv-Neutral, `9,082` words):** DER `2.064%` -> **`1.676%`**, WER `8.236%` -> **`6.571%`**, I'rab error **`3.203%`**.
  - **Tigre Test-5k (`STRIP | KEEP_SUKUN`):** WER `11.969%` -> **`11.455%`**, I'rab `5.058%` -> **`4.063%`**, DER **`3.303%`**.
  - **Grammar Stress Suite (`KEEP_SUKUN`, `757` words):** DER `1.829%` -> **`1.682%`**, WER `6.341%` -> **`5.945%`**.

### Fixed
- Enabled full standard MSA orthography by default (lower-hamza kasra `إِ` and liaison vowels before `ا`), keeping `BARQ_STYLE_ILTIQA_KEEP_SUKUN` (`16`) to retain sukun when desired, and added `أَيِ` liaison handling plus passive-shape recognition at sentence start and for unlabeled verbs.
- Fixed pronoun-suffix liaison damma guards and `مِنْ` disambiguation by the following noun with genitive enforcement after prepositions.
- Extended clause-start prohibitative `لَا` active-jussive resolution to handle passive jussive (`DIAC_SUKUN`) forms before non-feminine bare nouns, and restricted `مَنْ` -> `مِنْ` flipping before `بَعْد/قَبْل` + pronoun to coordinated adverbial sequences (`وَمِنْ`/`فَمِنْ` after another `بَعْد/قَبْل` + pronoun) so relative clauses remain intact.
- Fixed a use-after-free of cached candidates, data races between `diacritize`, `set_weight`, `load`, and `close`, a score overflow on very long unpunctuated texts, and a hang after `fork()` on Linux.
- Exceptions and failed allocations no longer cross the C, JNI, or worker-thread boundaries; CPUs without AVX2 get a clear message instead of a crash.
- Unpacked images written by `--unpack` now end with a CRC-32 (`8` bytes) that is verified on load; images without it are still accepted.
- Diacritics that belong to no letter are kept in the output instead of being dropped.
- **CLI:** Invalid arguments and write errors (full disk or closed output) now return exit code `1`; fixed Arabic paths on Windows, `0x1A` bytes ending the input early, and using the same file for input and output.
- **Python:** `close()` waits for running calls; fixed line order with embedded `\r`, lone surrogates, and `pathlib` paths.

## [2026-12-20] — Streaming Loader, Compact Cache & Classical Orthography

### Added
- **Parallel Streaming Model Container (`TASH_COMP_DEFLATE_PF_PAR = 4`):** Extended `cpp/include/tashkeel/tash_prefilter.hpp` and `cpp/include/tashkeel/format.hpp` with a 9-chunk section-aligned parallel streaming container (sliced candidates and `TPF_CORE_BG_8B`). Chunk `0` (header and `word_meta`) decodes first, while worker threads inflate and unfilter remaining chunks directly into the final buffer before releasing the file mapping prior to concurrent IEEE CRC-32 verification; full backward compatibility is preserved for previous `.tash` containers.
- **Lossless Split-Alt Core Bigrams (`CoreBg8B`):** Added `V7F_COMPACT_CORE_BG_8B` (`8 B` aligned main entries carrying an inline bit-15 `has_alt` flag plus `4 B` sparse alternate entries indexed via `rank256_popcnt`), reducing raw image size by **`361 KB`** (`1,636,716` -> `1,275,236` bytes across `130,589` entries and `35,623` alternates) while keeping lookups bit-exact and skipping the alternate bitmap fetch on `72.7%` of hits.

### Improved
- **Memory Footprint & Load Latency:** Replaced upfront per-thread candidate pool allocation with a compact `4,096 × 2` lazy-grown bulk-copied candidate cache (`std::memcpy`), cutting standalone `barq.exe` steady working-set RAM by **`-35.2%`** (`28.07 MB` -> **`18.20 MB`**; private RAM **`-40.4%`**, `24.58 MB` -> **`14.66 MB`**), peak load RAM by **`-18.9%`** (`33.85 MB` -> **`27.46 MB`**), and warm load time by **`-18.9%`** (`30.96 ms` -> **`25.10 ms`** median).
- **CPU Throughput:** Improved multi-threaded throughput via compact L2/L3-friendly candidate caching, inline `CoreBg8B` alt-flag short-circuiting, and fast-path emission style checks — reaching **`257,894` words/s** (`4T` CLI, **`+2.99%`**) and **`329,326` words/s** (`8T` CLI, **`+2.74%`**, `85K–88K` words/s `1T`).
- **Accuracy & Orthography Consistency:**
  - **Fadel (Parquet, `43,652` words):** DER `4.683%` -> **`2.963%`**, WER `14.231%` -> **`7.791%`**, WER (No-End) `11.688%` -> **`4.893%`**, I'rab error `4.185%` -> **`4.183%`**.
  - **AliOsm Test (`107,276` words):** DER `4.016%` -> **`2.435%`**, WER `13.094%` -> **`7.286%`**, WER (No-End) `10.300%` -> **`4.119%`**, I'rab error `4.025%` -> **`4.024%`**.
  - **WikiNews 2014 (`16,206` words):** DER `3.175%` -> **`3.141%`**, WER `11.749%` -> **`11.669%`** (Multi-ref DER `3.084%` -> **`3.049%`**, WER `11.465%` -> **`11.385%`**).
  - **WikiNews 2024 (Conv-Neutral, `9,082` words):** DER `2.091%` -> **`2.064%`**, WER `8.346%` -> **`8.236%`**.
  - **I'rab Gold Test (`18,912` words, MSA + Tech):** DER `2.695%` -> **`2.630%`**, WER `10.866%` -> **`10.549%`** (MSA WER `11.110%` -> **`10.756%`**, Tech WER `10.629%` -> **`10.347%`**).
  - **Grammar Stress Suite (`757` words):** DER `2.036%` -> **`1.829%`**, WER `7.001%` -> **`6.341%`**.
  - **Tigre Test-5k (`BARQ_STYLE_LUNAR_SUKUN_STRIP`):** WER `11.969%` (I'rab `5.060%` -> **`5.058%`**).

### Fixed
- Unified default lunar-lam sukun (`الْ`) consistency across classical and modern registers at emission while preserving `BARQ_STYLE_LUNAR_SUKUN_STRIP` opt-out.
- Added high-precision `مِنْ` -> `مَنْ` disambiguation after `أَوَّل / وَأَوَّل / فَأَوَّل` and before `لَا / لَيْسَ / لَيْسَتْ / قَدْ / لَنْ` without altering broader verb heuristics.

## [2026-12-02]

### Added
- **Parallel Multi-Chunk Model Container (`TASH_COMP_DEFLATE_PF_MT = 3`):** Extended `cpp/include/tashkeel/tash_prefilter.hpp` with 4-chunk Zopfli-compressed payloads decoded in parallel across CPU cores, alongside lossless compact representations (`WordMeta3B`, dictionary-coded valency, 2-level bucketed 32-bit core bigrams, sparse neural word-to-row bitmap, and candidate repeat/delta-logprob coding) with concurrent IEEE CRC-32 verification and full backward compatibility with previous `.tash` containers.
- **Per-Call Thread-Safe Options API:** Added `BarqOptions` (`barq_diacritize_ex`, `barq_diacritize_into_ex`, `barq_diacritize_batch_ex`) supporting `preserve_input_diac`, `restore_spelling`, and orthography `style_flags` per call across C, Python (`python/tashkeel_py.py`), and Android JNI (`android/barq.java`, expanding verified JNI exports from `9` to `14` symbols).
- **Expanded Lexicon:** Expanded total indexed vocabulary by **`+17,645` entries** (`355,087` -> **`372,732`** words).

### Improved
- **Model Footprint, Memory & Load Latency:**
  - Shrank `models/barq.tash` to **`5.12 MB`** (`5,373,121` bytes, **`-2.55%`** vs `5.26 MB` despite `+17,645` new vocabulary entries) with lossless bit-exact inference.
  - Cut warm model load time by **`2.20×`** (`61.5 ms` -> **`27.95 ms`** median; `28.53 ms` first load) via parallel 4-chunk decompression and lazy OOV/morphology tree initialization.
  - Reduced steady working-set RAM by **`-38.7%`** (`30.77 MB` -> **`18.87 MB`**) and peak load RAM by **`-39.6%`** (`58.62 MB` -> **`35.41 MB`**).
- **CPU Throughput:** Added a persistent worker thread pool for multi-threaded batch calls, fused neural activation/quantization kernels, unrolled 256-bit superblock popcount rank (`rank256_popcnt`), and separated cold post-pass routines (`BARQ_NOINLINE`) with early surface pre-gates — reaching **`201,292` words/s** (`8T` CLI, 534K corpus), **`229,067` words/s** (`8T` CLI, mixed Arabic), and **`304,253` words/s** (`8T` Python DLL, mixed Arabic; **`78,626` words/s** `1T`).
- **Accuracy:**
  - **Unified 5-Set (`157,866` words):** DER `3.881%` -> **`3.740%`**, WER `13.539%` -> **`13.053%`**, I'rab error `6.034%` -> **`5.575%`**.
  - **Unified 6-Set (`201,518` words):** DER `4.062%` -> **`3.930%`**, WER `13.756%` -> **`13.308%`**, I'rab error `5.696%` -> **`5.274%`**.
  - **MSA 3-Set:** DER `4.483%` -> **`4.176%`**, WER `17.856%` -> **`16.653%`** (`-1.203`), I'rab error `8.078%` -> **`7.032%`** (`-1.046`).
  - **WikiNews 2014 (`16,206` words):** DER `3.496%` -> **`3.175%`**, WER `13.045%` -> **`11.749%`**, I'rab error `8.830%` -> **`7.695%`**.
  - **I'rab Gold Test (`18,912` words, MSA + Tech):** DER `2.798%` -> **`2.695%`**, WER `11.210%` -> **`10.866%`**, I'rab error `3.395%` -> **`3.093%`**.
  - **Grammar Stress Suite:** DER `2.626%` -> **`2.036%`**, WER `8.322%` -> **`7.001%`**, I'rab error `5.020%` -> **`3.831%`**.

### Fixed
- Hardened 32-bit (`armeabi-v7a`) container/offset bounds checks using `uint64_t` arithmetic, fixed `tiny_inflate.hpp` bit-buffer refill (`cnt < 56`), strict UTF-8 continuation-byte and `<= 0x10FFFF` validation, process-wide monotonic cache epochs (`thread_local` ABA fix), and synchronized Android asset extraction (`ASSET_EXTRACT_LOCK`).
- Fixed Arabic morphological and syntactic invariants without perturbing trained model features: vocative `اللَّهُمَّ`, hamza-plus-pronoun vowel harmony (`ـائ/ـاؤ/ـاء` + attached pronouns), `مِنْ` vs `مَنْ` disambiguation (guarded against intervening digits, comparative `إِلَيَّ مِنْ`, and suffixed stems), sound feminine plural (`ـات`) accusative/genitive kasra including 4-letter stems (`قُوَّاتِ` / `قُوَّاتٍ`), decade (`20..90`) final fatha with foreign-word sukun guard, 31 zero-homograph proper diptotes, Form V passive `تُوُفِّيَ`, and emission-stage harakat hygiene.

## [2026-12-02]

### Added
- **Lossless Pre-Filtered Container (`TPF2`):** Added `cpp/include/tashkeel/tash_prefilter.hpp` (`TASH_COMP_DEFLATE_PF = 2`) featuring columnar Structure-of-Arrays (SoA) layout, delta-encoded Dual-FST and core-bigram keys, sparse word-ID mapping, and on-load reconstruction of derived offsets and popcount superblocks with full IEEE CRC-32 verification and zero external runtime dependencies.
- **Native Batch C API:** Added `barq_diacritize_batch` / `tashkeel_diacritize_batch` and integrated them into `python/tashkeel_py.py::diacritize_lines`.
- **Overlay Lexicon Coverage:** Added `+4,361` entries to the overlay FST (bringing total indexed vocabulary from `350,726` to `355,087` words across Classical Arabic, MSA, and technical terms).

### Improved
- **Model Footprint:** Shrank `models/barq.tash` by **`21.8%`** (`6.72 MB` -> **`5.26 MB`**, `5,513,928` bytes) bit-identically with zero accuracy change.
- **Accuracy:**
  - **Unified 5-Set (`156,857` words):** DER `3.973%` -> **`3.882%`**, WER `13.837%` -> **`13.517%`**, I'rab error `6.287%` -> **`6.011%`**.
  - **Unified 6-Set (`200,509` words):** DER `4.150%` -> **`4.064%`**, WER `14.032%` -> **`13.739%`**, I'rab error `5.932%` -> **`5.677%`**.
  - **I'rab Gold Test (`18,912` words, MSA + Tech):** DER `3.208%` -> **`2.798%`**, WER `12.442%` -> **`11.210%`**, I'rab error `3.823%` -> **`3.395%`** (Tech subset DER `3.313%` -> **`2.765%`**).
- **CPU Throughput:** Replaced the AVX2 INT8 GEMM kernel with a zero-spill `2 × 4` tile and vectorized 4-row horizontal reduction (`hsum4_epi32`), added 4-row tiling on ARM64 NEON, and switched `Diacritizer::diacritize_lines` to dynamic atomic work-stealing — reaching **`167,816` words/s** (`8T` CLI, 534K corpus), **`157,764` words/s** (`8T` CLI, mixed Arabic), and **`158,050` words/s** (`8T` Python) with `65–80 ms` load time.

### Fixed
- Disallowed tanween on definite `الـ`-prefixed nouns and hardened grammatical invariants.
- Refined VSO clause tracking for Form I and geminate past verbs, direct-object protection, diptote (*mamnu' min al-sarf*) handling (`آخَرَ`, classical proper diptotes, `الآنَ`), construct-state (*idafa*) and vocative (*nida'*) case endings, `إنّ` pronoun/tanween behavior, kunya and `-wayh` guards, and Form II/IV imperfect and passive verb disambiguation.
- Corrected high-frequency technical and modern lexical priors (`وِينْدُوز`, `أَنْدْرُويْد`, `مَلَفَّات`/`الْمَلَفَّات`, `الْإِلِكْتِرُونِيّ`).

## [2026-11-28] — Initial Release
- Initial public release of BARQ (`350,726` indexed words, `LightningBiIrab` quantized neural model, `6.72 MB` `models/barq.tash`, prebuilt Linux/Windows/Android binaries, Python/Java/C/C++17 APIs, architecture documentation, and C/Python test suites).
