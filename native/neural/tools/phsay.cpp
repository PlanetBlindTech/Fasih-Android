// phsay <voice.fnv> <speaker> <temperature> <seed> <out.f32 or -> <kernels or -> <threads> <text or @file or #ids>...: a Phonon voice by itself, with times
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <sstream>
#include "phonon.h"
using namespace fneural;
alignas(64) thread_local char bionic_wants_it[64];              // a static Android program needs its thread memory aligned
static double now() { return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count(); }
static void memory(const char* s) {
  std::ifstream f("/proc/self/status"); std::string l;
  std::printf("%s:", s);
  while (std::getline(f, l)) if (l.compare(0, 5, "VmHWM") == 0 || l.compare(0, 7, "RssAnon") == 0 || l.compare(0, 7, "RssFile") == 0) std::printf(" %s", l.c_str());
  std::printf("\n");
}
int main(int n, char** a) {
  bionic_wants_it[0] = 1;
  if (n < 9) return 2;
  try {
    double t = now();
    ModelFile f(a[1]);
    const Kernels* k = pick_kernels(a[6][0] == '-' ? nullptr : a[6]);
    if (!k) { std::puts("no such kernels"); return 1; }
    Phonon v(f, *k);
    Pool pool(std::atoi(a[7]));
    std::vector<Scratch> scratch(size_t(pool.threads()));
    std::atomic<uint32_t> stop{0};
    Work w{k, &pool, &scratch, &stop, 0};
    const double t1 = now();
    v.prepare(std::atoi(a[2]), w);
    std::printf("%s load %.0f ms, voice %.0f ms\n", k->name, (t1 - t) * 1e3, (now() - t1) * 1e3);
    FILE* o = a[5][0] == '-' ? nullptr : std::fopen(a[5], "wb");
    for (int i = 8; i < n; ++i) {
      std::vector<int32_t> ids;
      if (a[i][0] == '#') { std::istringstream s(a[i] + 1); int x; while (s >> x) ids.push_back(x); } else ids = v.ids(a[i]);
      t = now();
      double first = 0;
      size_t all = 0;
      v.speak({ids.data(), int(ids.size()), std::atoi(a[2]), float(std::atof(a[3])), uint32_t(std::atoi(a[4]))}, [&](std::vector<float>& x, bool) {
        if (!all) first = now() - t;
        all += x.size();
        if (o) std::fwrite(x.data(), 4, x.size(), o);
        return true;
      }, w);
      const double d = now() - t, s = double(all) / v.rate();
      std::printf("%zu pieces, %.2f s, first %.0f ms, %.1fx\n", ids.size(), s, first * 1e3, s / d);
    }
    if (o) std::fclose(o);
    memory("memory");
  } catch (const std::exception& e) { std::printf("%s\n", e.what()); return 1; }
}
