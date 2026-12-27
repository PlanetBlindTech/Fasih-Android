// phonon_cmp <reference.fnv> <other.fnv> <kernels> <text>...: the same frames and noise through both. Prints how close the
// other one's frames, end mark and sound are to the reference (dB: signal over difference).
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <functional>
#include <memory>
#include <string>
#include <unordered_map>
#include <vector>
#include "layers.h"
#define private public
#include "phonon.h"
#undef private
#if defined(__x86_64__) && defined(__F16C__)
#include "fp16_emulation.h"
#define EMULATED kernels_emulated()
#else
#define EMULATED nullptr
#endif
using namespace fneural;
alignas(64) thread_local char bionic_wants_it[64];              // a static Android program needs its thread memory aligned
struct Sum { double s{0}, d{0}; void add(const float* a, const float* b, size_t n) { for (size_t i = 0; i < n; ++i) { s += double(a[i]) * a[i]; d += double(a[i] - b[i]) * (a[i] - b[i]); } } double db() const { return 10 * std::log10(s / std::max(d, 1e-30)); } };
int main(int n, char** a) {
  bionic_wants_it[0] = 1;
  ModelFile fr(a[1]), fo(a[2]);
  const Kernels *kr = pick_kernels(std::getenv("REFK")), *ko = std::string(a[3]) == "emu" ? EMULATED : pick_kernels(a[3][0] == '-' ? nullptr : a[3]);
  if (!ko) return 1;
  Phonon m[2] = {Phonon(fr, *kr), Phonon(fo, *ko)};
  Pool pool(1);
  std::vector<Scratch> sc(1);
  std::atomic<uint32_t> stop{0};
  Work w[2] = {{kr, &pool, &sc, &stop, 0}, {ko, &pool, &sc, &stop, 0}};
  Sum lat, snd, eo;
  for (int q = 4; q < n; ++q)
    for (int who = 0; who < std::min(2, m[0].speakers()); ++who) {
      const std::vector<int32_t> ids = m[0].ids(a[q]);
      const int P = int(ids.size());
      std::vector<float> row[2], noise(32), l[2], h(512);
      uint64_t rs = 12345;
      auto rnd = [&] { double s = 0; for (int i = 0; i < 12; ++i) { rs = rs * 6364136223846793005ull + 1442695040888963407ull; s += double(rs >> 11) / 9007199254740992.0; } return float((s - 6) * std::sqrt(0.5)); };
      for (int i = 0; i < 2; ++i) {
        m[i].voice_ = -1;
        if (const char* r = std::getenv("ROWS")) {                       // a short test (emulators): the first rows only
          const int R = std::atoi(r);
          std::vector<float> v = m[i].f_.floats("v" + std::to_string(who), m[i].f_.tensor("v" + std::to_string(who)).dim[0], 512);
          m[i].lm_.back_to(0); m[i].lm_.run(v.data(), R, w[i]); m[i].voice_rows_ = R;
        } else m[i].prepare(who, w[i]); m[i].z_.resize(512); m[i].start_sound();
        std::vector<float> x(size_t(P + 1) * 512);
        for (int j = 0; j < P; ++j) m[i].embed(ids[size_t(j)], x.data() + j * 512);
        m[i].in_.run(m[i].bos_.data(), 32, 1, x.data() + P * 512, sc[0]);
        m[i].lm_.run(x.data(), P + 1, w[i]);
        row[i].assign(x.end() - 512, x.end());
        l[i].resize(32);
      }
      int left = -1;
      for (int t = 0; t < (std::getenv("FRAMES") ? std::atoi(std::getenv("FRAMES")) : P * 12); ++t) {
        for (float& v : noise) v = rnd();
        float e[2];
        for (int i = 0; i < 2; ++i) {
          m[i].on_.run(row[i].data(), h.data(), 1);
          m[i].eos_.run(h.data(), 512, 1, e + i, sc[0]);
          m[i].flow(h.data(), noise.data(), l[i].data(), w[i]);
        }
        lat.add(l[0].data(), l[1].data(), 32); eo.add(e, e + 1, 1);
        std::vector<float> s[2];
        for (int i = 0; i < 2; ++i) m[i].decode(l[0].data(), s[i], w[i]);
        snd.add(s[0].data(), s[1].data(), s[0].size());
        if (e[0] > 4 && left < 0) left = 2;
        if (left == 0) break;
        if (left > 0) --left;
        for (int i = 0; i < 2; ++i) { m[i].in_.run(l[0].data(), 32, 1, row[i].data(), sc[0]); m[i].lm_.run(row[i].data(), 1, w[i]); }
      }
    }
  std::printf("frames %.1f dB, end %.1f dB, sound %.1f dB\n", lat.db(), eo.db(), snd.db());
}
