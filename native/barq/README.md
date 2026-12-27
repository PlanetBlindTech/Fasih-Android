# BARQ

BARQ is a fast Arabic diacritization (Tashkeel) library developed by [PlanetBlindTech](https://github.com/PlanetBlindTech) with assistance from [Riad Assoum](https://github.com/riadassoum) for screen readers and Arabic TTS pipelines.

It combines a statistical and morphological decoder with a quantized neural model (`LightningBiIrab`) in a single 5.13 MB model file (`models/barq.tash`).

## Highlights

- **High speed:** Sustains 85K–88K words/s on a single thread and 250K–330K+ words/s multi-threaded, with ~25 ms warm model load time and ~15–18 MB steady RAM.
- **Compact model:** Ships as a single model (`models/barq.tash`) covering 372,732 indexed words plus OOV and morphological analysis.
- **Cross-platform:** Prebuilt binaries and wrappers for Linux, Windows, Android, Python, and C/C++.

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

Verified local test results:

- **C API (`tests/test_c_api.c`):** Passed (`barq_*` and `tashkeel_*` symbols, `barq_diacritize_into` buffer bounds, `barq_diacritize_ex` / `style_flags`, weights, null guards, `vocab=372732`).
- **Model & Python/CLI suite (`tests/test_barq.py`):** All 10 tests passed (`models/barq.tash` `method=4` parallel-streamed container, CRC-32 `0x3658cd07` integrity, Python wrapper, mixed-text preservation, per-call thread-safe options, style flags & diptotes, UTF-16/emoji parity, morphological checks, CLI `--text`/`stdin`/`--file`/`--bench`, and bit-exact SHA-256 determinism across 1, 2, 4, and 8 threads).

## Benchmarks

### Speed

Reference throughput measured on Windows x86_64 AVX2 (varies by hardware, thermal headroom, and thread count):

| Target | Workload | 1 Thread | 4 Threads | 8 Threads |
|---|---|---|---|---|
| CLI (`barq.exe`) | Mixed Arabic benchmark (`arabic_bench.txt`) | 84,790 words/s | 257,894 words/s | 329,326 words/s |
| Python (`barq.dll`) | Mixed Arabic benchmark (`arabic_bench.txt`) | 79,100 words/s | 225,670 words/s | 315,343 words/s |

Model warm load time: ~25 ms (`barq.exe` steady RAM: `18.20 MB` working set / `14.66 MB` private; peak load RAM: `27.46 MB`).

### Accuracy

Default orthography enforces consistent lunar-lam sukun (`الْ`); pass `BARQ_STYLE_LUNAR_SUKUN_STRIP` (`style_flags=2`) to strip it for mixed-style classical benchmarks such as Tigre.

| Dataset | Domain | Words | DER | WER | WER (No-End) | Irab Error |
|---|---|---|---|---|---|---|
| Fadel (Parquet) | Classical Arabic (298 passages) | 43,652 | 2.963% | 7.791% | 4.893% | 4.183% |
| AliOsm Test | Classical Arabic | 107,276 | 2.435% | 7.286% | 4.119% | 4.024% |
| Tigre Val-5k (`STRIP`) | Classical Hadith & Fiqh | 58,389 | 3.439% | 11.452% | 7.652% | 5.051% |
| Tigre Test-5k (`STRIP`) | Classical Hadith & Fiqh | 57,983 | 3.608% | 11.969% | 8.170% | 5.058% |
| WikiNews 2014 | Modern News | 16,206 | 3.141% | 11.669% | 5.109% | 7.695% |
| WikiNews 2014 (Multi-ref) | Modern News | 16,206 | 3.049% | 11.385% | 4.893% | 7.608% |
| WikiNews 2024 (Multi-ref) | Modern News | 9,082 | 7.789% | 34.651% | 31.722% | 4.823% |
| WikiNews 2024 (Conv-Neutral) | Modern News | 9,082 | 2.064% | 8.236% | 3.887% | 4.823% |
| I'rab Gold Test (ALL) | MSA + Tech (2,000 sents) | 18,912 | 2.630% | 10.549% | 8.407% | 3.093% |
| I'rab Gold Test (MSA) | Modern Standard Arabic (1,000 sents) | 9,325 | 2.597% | 10.756% | 8.311% | 3.399% |
| I'rab Gold Test (TECH) | Software & Tech UI (1,000 sents) | 9,587 | 2.664% | 10.347% | 8.501% | 2.795% |
| Grammar Stress Suite | Targeted Arabic Grammar | 757 | 1.829% | 6.341% | 3.435% | 3.831% |
| Unified 5-Set Total (Default) | MSA + Classical (11,142 sents) | 157,866 | 4.516% | 16.194% | 12.138% | 5.574% |
| Unified 6-Set Total (Default) | MSA + Classical + Fadel (11,440 sents) | 201,518 | 4.203% | 14.374% | 10.568% | 5.273% |
| Unified 6-Set (Conv-Neutral) | MSA + Classical + Fadel | 201,518 | 3.852% | 13.084% | 9.204% | 5.217% |

## Documentation

For pipeline internals, the `TZSH`/`TASH` binary format, and the `LightningBiIrab` architecture, see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## License

GNU General Public License v3.0 or later. See [LICENSE](LICENSE).

## Acknowledgements

We thank [Riad Assoum](https://github.com/riadassoum) for his technical contributions, review, continued support throughout the development of BARQ, and for supporting BARQ as an experimental option in [Fasih](https://github.com/riadassoum/Fasih).
