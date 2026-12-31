# BARQ

BARQ is a fast Arabic diacritization (Tashkeel) library developed by [PlanetBlindTech](https://github.com/PlanetBlindTech) with assistance from [Riad Assoum](https://github.com/riadassoum) for screen readers and Arabic TTS pipelines.

It combines a statistical and morphological decoder with a quantized neural model (`LightningBiIrab`) in a single 2.73 MB model file (`models/barq.tash`).

## Highlights

- **High speed:** Sustains 162K–170K words/s on a single thread and 520K–630K+ words/s multi-threaded, with ~16–19 ms warm model load time and ~19.6 MB steady RAM (15.5 MB private).
- **Compact model:** Ships as a single 2.73 MB model (`models/barq.tash`) covering 372,859 indexed words plus OOV, morphological derivation, and a neural reading head.
- **Cross-platform:** Prebuilt binaries and wrappers for Linux, Windows, Android (`arm64-v8a`, `armeabi-v7a`, `x86_64`), Python, and C/C++.

## Usage

Run commands from the repository root.

### CLI

Linux:

```bash
./linux/barq ./models/barq.tash --text "تعمل مكتبة برق على تشكيل النصوص العربية بدقة عالية."
./linux/barq ./models/barq.tash --file input.txt --out output.txt --threads 4
echo "مرحبا بكم في مكتبة برق" | ./linux/barq ./models/barq.tash
./linux/barq ./models/barq.tash --bench input.txt --iters 10 --threads 4
```

Windows:

```powershell
.\windows\barq.exe .\models\barq.tash --text "تعمل مكتبة برق على تشكيل النصوص العربية بدقة عالية."
.\windows\barq.exe .\models\barq.tash --file input.txt --out output.txt --threads 4
.\windows\barq.exe .\models\barq.tash --bench input.txt --iters 10 --threads 8
```

Pass `--threads 0` to use all available CPU cores.

### Python

```python
import sys
sys.path.insert(0, "python")
from tashkeel_py import TashkeelEngine

engine = TashkeelEngine("models/barq.tash")
print(engine.diacritize("أعلنت الشركة عن إطلاق تحديثات نظام التشغيل الجديدة."))
results = engine.diacritize_lines(["الجملة الأولى", "الجملة الثانية"], threads=4)
```

### Android

Copy `android/jniLibs/{arm64-v8a,armeabi-v7a,x86_64}/libbarq.so` to `app/src/main/jniLibs/`, `android/barq.java` to `app/src/main/java/com/planetblindtech/barq/barq.java`, and `models/barq.tash` to `app/src/main/assets/barq.tash`.

```java
import com.planetblindtech.barq.barq;

try (barq engine = barq.fromAssets(context)) {
    String text = engine.diacritize("مرحبا بكم في مكتبة برق");
    String[] batch = engine.diacritizeBatch(new String[]{
        "فتح إعدادات الشبكة اللاسلكية",
        "تحديث تطبيقات النظام على الهاتف"
    });
}
```

### C / C++

C API (`cpp/include/tashkeel/barq.h`):

```c
#include <stdio.h>
#include <string.h>
#include "tashkeel/barq.h"

int main(void) {
    void* eng = barq_create("models/barq.tash");
    if (!eng) return 1;

    const char* text = "تعمل مكتبة برق على تشكيل النصوص العربية";
    char out_buf[4096];
    size_t out_len = 0;

    if (barq_diacritize_into(eng, text, strlen(text), out_buf, sizeof(out_buf), &out_len)) {
        printf("%.*s\n", (int)out_len, out_buf);
    }

    barq_destroy(eng);
    return 0;
}
```

C++17 API (`cpp/include/tashkeel/diacritizer.hpp`):

```cpp
#include <iostream>
#include "tashkeel/diacritizer.hpp"

int main() {
    tashkeel::Diacritizer engine;
    if (!engine.load("models/barq.tash")) return 1;
    std::cout << engine.diacritize("أعلنت الشركة عن إطلاق تحديثات النظام.") << "\n";
    return 0;
}
```

## Building from Source

```bash
# Linux (CMake)
./scripts/build_linux.sh

# Linux (GNU Make)
make -j"$(nproc)"

# Windows (MSVC)
scripts\build_windows.bat

# Windows (cross-compile with Zig)
./scripts/build_windows_zig.sh

# Android (NDK)
ANDROID_NDK_HOME=/path/to/android-ndk ./scripts/build_android.sh
```

## Testing

Run the C API test suite (`tests/test_c_api.c`) and Python/CLI test suite (`tests/test_barq.py`):

```bash
mkdir -p build
gcc -O2 -Wall -Wextra -Icpp/include tests/test_c_api.c linux/libbarq.so -Wl,-rpath,'$ORIGIN/../linux' -o build/test_c_api
./build/test_c_api models/barq.tash
pytest -v tests/test_barq.py
```

## Benchmarks

### Speed

Reference throughput measured on Windows x86_64 AVX2 (varies by hardware, thermal headroom, and thread count):

| Target | Workload | 1 Thread | 4 Threads | 8 Threads |
|---|---|---|---|---|
| CLI (`barq.exe`) | Mixed Arabic benchmark (`arabic_bench.txt`) | 170,183 words/s | 523,534 words/s | 633,151 words/s |
| Python (`barq.dll`) | Mixed Arabic benchmark (`arabic_bench.txt`) | 162,000 words/s | 558,339 words/s | 620,257 words/s |

Model warm load time: ~16–19 ms (`barq.exe` steady RAM: `19.6 MB` working set / `15.5 MB` private; peak load RAM: `23.4 MB`).

### Accuracy

#### `text2tashkeel` (T2T) Benchmark Suite

Evaluated using the [TigreGotico/text2tashkeel](https://github.com/TigreGotico/text2tashkeel) benchmark suite (5 non-Quran datasets, overlap-filtered, capped at 600 evenly sampled sentences for sets above 2,000 sentences, 7-word Quranic quotations excluded, and liaison-neutral scoring where a sukun or liaison vowel before `الـ` counts equally):

| Subset | Domain | Sentences | Scored Words | Word Acc | Inside Err | Ending Err | DER |
|---|---|---:|---:|---:|---:|---:|---:|
| `catt-gt` | Modern MSA | 742 | 11,053 | 90.97% | 5.13% | 5.00% | 3.16% |
| `wikinews-2024-any-reference` | Modern News (Multi-ref) | 356 | 9,081 | 93.71% | 3.52% | 3.12% | 1.99% |
| `wikinews-2014-clean` | Modern News | 274 | 10,017 | 90.49% | 5.31% | 5.81% | 3.35% |
| `clartts-test` | Classical Speech | 197 | 1,596 | 89.97% | 5.14% | 6.64% | 4.25% |
| `ours-test-sample` | Classical Arabic | 599 | 6,458 | 94.81% | 2.99% | 2.82% | 2.14% |
| **MODERN (3 sets)** | Modern Standard Arabic | **1,372** | **30,151** | **91.64%** | **4.71%** | **4.70%** | **2.86%** |
| **CLASSICAL (2 sets)** | Classical Arabic | **796** | **8,054** | **93.85%** | **3.41%** | **3.58%** | **2.56%** |
| **ALL (5 sets)** | Combined MSA + Classical | **2,168** | **38,205** | **92.10%** | **4.43%** | **4.47%** | **2.80%** |

#### Detailed Dataset Benchmarks

Default orthography enforces full MSA conventions: lunar-lam sukun (`الْ`), lower-hamza kasra (`إِ`), and liaison vowels; pass `BARQ_STYLE_LUNAR_SUKUN_STRIP` (`style_flags=2`) and/or `BARQ_STYLE_ILTIQA_KEEP_SUKUN` (`style_flags=16`) for benchmarks omitting them.

| Dataset | Domain | Words | DER | WER | WER (No-End) | Irab Error |
|---|---|---|---|---|---|---|
| Fadel (Parquet) (`KEEP_SUKUN`) | Classical Arabic (298 passages) | 43,652 | 3.263% | 9.217% | 6.382% | 4.128% |
| AliOsm Test (`KEEP_SUKUN`) | Classical Arabic | 107,276 | 2.673% | 8.569% | 5.498% | 3.874% |
| Tigre Test-5k (`STRIP \| KEEP_SUKUN`) | Classical Hadith & Fiqh | 57,983 | 3.303% | 11.455% | 8.326% | 4.063% |
| WikiNews 2014 (Default) | Modern News | 16,206 | 2.794% | 10.476% | 4.461% | 7.317% |
| WikiNews 2014 (`KEEP_SUKUN`) | Modern News | 16,206 | 2.530% | 9.193% | 4.461% | 6.034% |
| WikiNews 2024 (Conv-Neutral) | Modern News | 9,082 | 1.676% | 6.571% | 3.643% | 3.203% |
| I'rab Gold Test (ALL) | MSA + Tech (2,000 sents) | 18,912 | 1.917% | 8.016% | 6.816% | 1.755% |
| Grammar Stress Suite (`KEEP_SUKUN`) | Targeted Arabic Grammar | 757 | 1.682% | 5.945% | 2.114% | 4.624% |
| Unified 6-Set (Conv-Neutral) | MSA + Classical + Fadel | 201,518 | 3.770% | 13.386% | 9.497% | 4.981% |

## Documentation

For pipeline internals, the `TZSH`/`TASH` binary format, and the `LightningBiIrab` architecture, see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## License

GNU General Public License v3.0 or later. See [LICENSE](LICENSE).

## Acknowledgements

We thank [Riad Assoum](https://github.com/riadassoum) for his technical contributions, review, continued support throughout the development of BARQ, and for supporting BARQ as an experimental option in [Fasih](https://github.com/riadassoum/Fasih).
