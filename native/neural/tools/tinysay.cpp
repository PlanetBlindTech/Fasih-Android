// tinysay <voice.fnv> <kernels or -> <threads> <noise 0|1> <out prefix or -> <speaker> <speed> <shift> <range> <repeat> <file of ids>...: a Tiny Voca voice by itself, with times
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include "tiny.h"
using namespace fneural;
alignas(64) thread_local volatile char bionic_wants_it[64];
static double now() { return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count(); }
int main(int n, char** a) {
  bionic_wants_it[0] = 1;
  if (n < 12) return 2;
  try {
    double t = now();
    ModelFile f(a[1]);
    const Kernels* k = pick_kernels(a[2][0] == '-' ? nullptr : a[2]);
    if (!k) { std::puts("no such kernels"); return 1; }
    Tiny v(f, *k);
    Pool pool(std::atoi(a[3]));
    std::vector<Scratch> scratch(size_t(pool.threads()));
    std::atomic<uint32_t> stop{0};
    Work w{k, &pool, &scratch, &stop, 0};
    std::printf("%s load %.0f ms\n", k->name, (now() - t) * 1e3);
    for (int i = 11; i < n; ++i) {
      std::ifstream in(a[i]);
      std::vector<int32_t> ids, len;
      for (int x; in >> x;) ids.push_back(x);
      std::vector<float> y;
      double best = 1e9;
      for (int r = 0; r < std::atoi(a[10]); ++r) {
        t = now();
        v.speak({ids.data(), int(ids.size()), std::atoi(a[6]), float(std::atof(a[7])), float(std::atof(a[8])), float(std::atof(a[9])), 1, a[4][0] == '1'}, y, len, w);
        best = std::min(best, now() - t);
      }
      std::printf("%zu tokens, %.2f s, %.1f ms, %.0fx\n", ids.size(), double(y.size()) / v.rate(), best * 1e3, double(y.size()) / v.rate() / best);
      if (a[5][0] != '-') {
        const std::string p = std::string(a[5]) + std::to_string(i - 11);
        if (FILE* o = std::fopen((p + ".f32").c_str(), "wb")) { std::fwrite(y.data(), 4, y.size(), o); std::fclose(o); }
        if (FILE* o = std::fopen((p + ".len").c_str(), "wb")) { std::fwrite(len.data(), 4, len.size(), o); std::fclose(o); }
      }
    }
  } catch (const std::exception& e) { std::printf("%s\n", e.what()); return 1; }
}
