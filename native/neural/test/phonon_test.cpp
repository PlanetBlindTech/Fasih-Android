// phonon_test <voice.fnv> [scratch copy for spoiling]: kernels, reader, threads, cancelling, wrong input, spoiled files
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <fstream>
#include <random>
#include <string>
#include <sys/mman.h>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>
#include <vector>
#include "../include/fasih_neural.h"
#include "../src/kernels.h"
#include "../src/model_file.h"
#if defined(__x86_64__) && defined(__F16C__)
#include "fp16_emulation.h"
#endif
using namespace fneural;
alignas(64) thread_local char bionic_wants_it[64];
static int bad = 0, done = 0;
#define CHECK(c, ...) do { ++done; if (!(c)) { ++bad; std::printf("FAILED line %d: ", __LINE__); std::printf(__VA_ARGS__); std::printf("\n"); } } while (0)
static std::mt19937 rng(5);
static float rnd(float a) { return std::uniform_real_distribution<float>(-a, a)(rng); }
static uint16_t to_half(float f) {                                    // exact for the values used here
  uint32_t u; std::memcpy(&u, &f, 4);
  const uint32_t e = u >> 23 & 255;
  return e < 113 ? uint16_t(u >> 16 & 0x8000) : uint16_t((u >> 16 & 0x8000) | (e - 112) << 10 | (u >> 13 & 1023));
}
static void kernels(const Kernels& k) {
  for (int n : {1, 7, 8, 33, 512}) {
    std::vector<float> x(size_t(n) + 1), y; for (float& v : x) v = rnd(8); y = x;
    k.elu(y.data(), n);
    for (int i = 0; i < n; ++i) { const double e = x[size_t(i)] < 0 ? std::expm1(double(x[size_t(i)])) : x[size_t(i)]; CHECK(std::fabs(y[size_t(i)] - e) < 1e-6, "%s elu", k.name); }
    CHECK(y[size_t(n)] == x[size_t(n)], "%s elu wrote too far", k.name);
  }
  for (int H : {8, 64, 40}) for (int n : {1, 5, 250}) {
    std::vector<float> q(static_cast<size_t>(H)), K(size_t(H * n)), p(static_cast<size_t>(n)), y(q); for (auto* v : {&q, &K}) for (float& f : *v) f = rnd(1);
    k.look(q.data(), K.data(), n, H, p.data());
    for (int j = 0; j < n; ++j) { double e = 0; for (int i = 0; i < H; ++i) e += double(q[size_t(i)]) * K[size_t(j * H + i)]; CHECK(std::fabs(e - p[size_t(j)]) < 1e-5, "%s look", k.name); p[size_t(j)] = std::fabs(p[size_t(j)]); }
    k.blend(p.data(), K.data(), n, H, true, y.data());
    for (int i = 0; i < H; ++i) { double e = 0; for (int j = 0; j < n; ++j) e += double(p[size_t(j)]) * K[size_t(j * H + i)]; CHECK(std::fabs(e - y[size_t(i)]) < 2e-4, "%s blend %g %g", k.name, e, y[size_t(i)]); }
  }
  for (int form = 0; form < 2; ++form) {
    if (form && !k.hgemm) break;
    const int most = form ? k.hmr : k.pmr;
    for (int m = 1; m <= most; ++m) for (int n : {1, 3, 4, 31, 32, 66, 384}) for (int half = 0; half < 2; ++half) for (int first = 0; first < 2; ++first) {
      const int L = n + 3, S = 11;
      std::vector<float> a(size_t(m * L)), B(size_t(n) * 8), b(8), y(size_t(m * S)), y0, pk(size_t(n) * 16 + 16);
      for (float& f : a) f = rnd(1);
      for (float& f : B) f = std::round(rnd(1) * 256) / 256;
      for (float& f : b) f = rnd(1);
      for (float& f : y) f = rnd(1);
      y0 = y;
      std::vector<uint16_t> h(B.size()); for (size_t i = 0; i < B.size(); ++i) h[i] = to_half(B[i]);
      const void* W = half ? static_cast<const void*>(h.data()) : B.data();
      if (form) { k.hpack(m, n, a.data(), L, pk.data()); k.hgemm(m, n, pk.data(), W, half, b.data(), first, y.data(), S); }
      else k.pgemm(m, n, a.data(), L, W, half, b.data(), first, y.data(), S);
      const double near = std::strstr(k.name, "fp16") && form ? 0.04 : 1e-4;
      for (int r = 0; r < m; ++r) for (int j = 0; j < S; ++j) {
        double e = j < 8 ? (first ? b[size_t(j)] : y0[size_t(r * S + j)]) : y0[size_t(r * S + j)];
        if (j < 8) for (int i = 0; i < n; ++i) e += double(a[size_t(r * L + i)]) * B[size_t(i * 8 + j)];
        CHECK(std::fabs(e - y[size_t(r * S + j)]) <= (j < 8 ? near : 0), "%s product %d m=%d k=%d half=%d %g %g", k.name, form, m, n, half, e, y[size_t(r * S + j)]);
      }
    }
  }
}
struct Take { std::vector<float> x; int stop{0}, n{0}; };
static int take(void* u, const float* s, int n) { Take* t = static_cast<Take*>(u); t->x.insert(t->x.end(), s, s + n); return t->stop && ++t->n >= t->stop; }
static std::vector<int32_t> ids(fn_engine* e, const std::string& s) { std::vector<int32_t> v(s.size() * 4 + 16); const int n = fn_text_ids(e, s.c_str(), v.data(), int(v.size())); v.resize(size_t(std::max(0, n))); return v; }

int main(int c, char** v) {
  bionic_wants_it[0] = 1;
  for (const Kernels* k : {kernels_scalar(), kernels_neon(), kernels_dotprod(), kernels_fp16(), kernels_avx2()}) if (k && pick_kernels(k->name)) { kernels(*k); std::printf("%s kernels: %d checks\n", k->name, done); }
#if defined(__x86_64__) && defined(__F16C__)
  kernels(*kernels_emulated());
#endif
  if (c < 2) { std::printf("%d checks, %d failed\n", done, bad); return bad != 0; }
  char err[512];
  fn_options o; fn_options_init(&o);
  const std::string text[] = {c > 3 ? v[3] : "مَرْحَبًا بِكُمْ.", "نعم", "وَصَلَتْكَ رِسَالَةٌ جَدِيدَةٌ. هَلْ تُرِيدُ قِرَاءَتَهَا؟"};
  std::vector<std::vector<float>> one;
  for (int th : {1, 2, 3}) {
    o.threads = th; fn_engine* e = fn_create(v[1], nullptr, &o, err, sizeof err); CHECK(e, "create: %s", err); if (!e) return 1;
    for (int i = 0; i < 6; ++i) {                                      // interrupted while the voice is read: it goes on, or another one starts anew
      std::thread run([&] { fn_ready(e, i == 2 && fn_speakers(e) > 1 ? 1 : 0); });
      std::this_thread::sleep_for(std::chrono::milliseconds(12)); fn_cancel(e); run.join();
    }
    CHECK(fn_ready(e, 0) == FN_OK, "ready"); CHECK(fn_ready(e, 9999) == FN_E_ARG, "ready 9999");
    for (size_t i = 0; i < 3; ++i) {
      const auto d = ids(e, text[i]); Take t; CHECK(fn_speak(e, d.data(), int(d.size()), nullptr, take, &t) == FN_OK && !t.x.empty(), "speak");
      if (one.size() == i) one.push_back(t.x);
      CHECK(t.x == one[i], "%d threads: another sound for text %zu", th, i);
      Take u; u.stop = 2; const fn_status s = fn_speak(e, d.data(), int(d.size()), nullptr, take, &u); CHECK(s == FN_STOPPED || u.n < 2, "not stopped");
      CHECK(u.x.size() <= t.x.size() && std::equal(u.x.begin(), u.x.end(), t.x.begin()), "a stopped text began differently");
    }
    double worst = 0;
    const auto d = ids(e, text[2]);
    for (int i = 0; i < 12; ++i) {
      Take t; fn_status s = FN_OK; std::chrono::steady_clock::time_point at, end;
      std::thread run([&] { s = fn_speak(e, d.data(), int(d.size()), nullptr, take, &t); end = std::chrono::steady_clock::now(); });
      std::this_thread::sleep_for(std::chrono::milliseconds(5 + 37 * i)); at = std::chrono::steady_clock::now(); fn_cancel(e); run.join();
      if (s == FN_STOPPED) worst = std::max(worst, std::chrono::duration<double, std::milli>(end - at).count());
    }
    std::printf("%d threads: cancelled within %.0f ms\n", th, worst);
    Take t; CHECK(fn_speak(e, d.data(), int(d.size()), nullptr, take, &t) == FN_OK && t.x == one[2], "after cancels: another sound");
    if (th == 1) {
      fn_params p; fn_params_init(&p); Take z;
      const auto refused = [&](const char* w) { CHECK(fn_speak(e, d.data(), int(d.size()), &p, take, &z) == FN_E_ARG && z.x.empty(), "%s accepted", w); fn_params_init(&p); };
      p.speaker = 500; refused("speaker"); p.temperature = 9; refused("temperature"); p.temperature = NAN; refused("nan temperature"); p.tempo = 0; refused("tempo"); p.size = 3; refused("size");
      int32_t w[] = {1, 1 << 29}; CHECK(fn_speak(e, w, 2, nullptr, take, &z) == FN_E_ARG, "a token too high"); CHECK(ids(e, "").empty() && ids(e, " \n\t ").empty(), "blank text gives tokens");
      CHECK(fn_speak(e, nullptr, 0, nullptr, take, &z) == FN_OK && z.x.empty(), "empty text");
      for (int i = 0; i < 3000; ++i) { std::string s; for (int j = int(rng() % 60); j >= 0; --j) { const unsigned r = rng(); s += char(r % 3 ? 0xD8 + r % 2 : r >> 8 & 255); if (!s.back()) s.back() = ' '; } for (int32_t x : ids(e, s)) CHECK(x >= 0 && x < fn_tokens(e), "token out of range"); }
      for (int i = 0; i < 4; ++i) { std::vector<int32_t> x(size_t(1 + rng() % 90)); for (int32_t& q : x) q = int32_t(rng() % unsigned(fn_tokens(e))); p.speaker = int(rng() % unsigned(fn_speakers(e))); p.temperature = float(i) * 0.6f; p.tempo = 0.5f + float(i); p.pitch = 0.6f + 0.4f * float(i); p.hold = i % 3; p.rate = i == 2 ? 48000 : 0; Take u; CHECK(fn_speak(e, x.data(), int(x.size()), &p, take, &u) == FN_OK, "random tokens"); bool fine = true; for (float f : u.x) fine &= std::isfinite(f) && std::fabs(f) <= (p.limit ? 1.0f : 100.f); CHECK(fine, "a wrong sample"); }
      std::string big; for (int i = 0; i < 40; ++i) big += "كِتَابٌ جَدِيدٌ وَ"; Take u; u.stop = 3; CHECK(fn_speak(e, ids(e, big).data(), int(ids(e, big).size()), nullptr, take, &u) == FN_STOPPED, "a long text");
    }
    {                                                                          // a guest: a voice of the file given from outside must sound the same
      const ModelFile f(v[1]);
      const Tensor& t0 = f.tensor("v0"); const int n = t0.dim[0] * t0.dim[1], own = fn_speakers(e);
      std::vector<float> x = f.floats("v0", t0.dim[0], t0.dim[1]);
      CHECK(fn_guest_width(e) == t0.dim[1], "guest width");
      fn_params p; fn_params_init(&p); p.speaker = 0; Take a; CHECK(fn_speak(e, d.data(), int(d.size()), &p, take, &a) == FN_OK, "speaker 0");
      p.speaker = own; Take z; CHECK(fn_speak(e, d.data(), int(d.size()), &p, take, &z) == FN_E_ARG, "a guest before there is one");
      CHECK(fn_guest(e, x.data(), n, 0) == own && fn_speakers(e) == own + 1, "guest refused");
      Take b; CHECK(fn_speak(e, d.data(), int(d.size()), &p, take, &b) == FN_OK && b.x == a.x, "the guest is not the voice it was given");
      fn_wish w; fn_wish_init(&w); w.speaker = own; fn_params q; CHECK(fn_plan(e, &w, &q) == FN_OK && std::fabs(q.gain - 1) < 1e-6f, "plan");
      std::vector<float> y = f.floats("v" + std::to_string(own - 1), t0.dim[0], t0.dim[1]);
      CHECK(fn_guest(e, y.data(), n, -6.0206f) == own && fn_speakers(e) == own + 1, "second guest");
      CHECK(fn_plan(e, &w, &q) == FN_OK && std::fabs(q.gain - 0.5f) < 1e-4f, "guest gain %g", q.gain);
      Take c1, c2; CHECK(fn_speak(e, d.data(), int(d.size()), &p, take, &c1) == FN_OK, "second guest speaks");
      p.speaker = own - 1; CHECK(fn_speak(e, d.data(), int(d.size()), &p, take, &c2) == FN_OK && c1.x == c2.x && (own == 1 || c1.x != a.x), "the second guest sounds like the first");
      for (float wrong : {NAN, INFINITY, 1e9f}) { std::vector<float> s = x; s[size_t(rng() % unsigned(n))] = wrong; CHECK(fn_guest(e, s.data(), n, 0) == FN_E_FILE, "a wrong number in a guest"); }
      CHECK(fn_guest(e, std::vector<float>(size_t(n), 0.0f).data(), n, 0) == FN_E_FILE, "an empty guest");
      CHECK(fn_guest(e, x.data(), n - 1, 0) == FN_E_ARG && fn_guest(e, x.data(), 0, 0) == FN_E_ARG && fn_guest(e, nullptr, n, 0) == FN_E_ARG && fn_guest(e, x.data(), n, NAN) == FN_E_ARG, "wrong guest arguments");
      p.speaker = own; Take c3; CHECK(fn_speak(e, d.data(), int(d.size()), &p, take, &c3) == FN_OK && c3.x == c1.x, "a refused guest changed the one that was there");
      for (int i = 0; i < 6; ++i) {                                              // any numbers within reason: sound of some kind, never a crash
        std::vector<float> r(size_t((1 + int(rng() % 200)) * t0.dim[1])); for (float& g : r) g = rnd(i < 3 ? 2.0f : 99.0f);
        CHECK(fn_guest(e, r.data(), int(r.size()), 0) == own, "random guest"); Take u; u.stop = 12; const fn_status s = fn_speak(e, d.data(), int(d.size()), &p, take, &u); CHECK(s == FN_OK || s == FN_STOPPED, "random guest speaks: %d", s);
        bool fine = true; for (float g : u.x) fine &= std::isfinite(g); CHECK(fine, "a wrong sample from a random guest"); }
      p.speaker = 0; Take h; CHECK(fn_speak(e, d.data(), int(d.size()), &p, take, &h) == FN_OK && h.x == a.x, "speaker 0 changed after guests");
    }
    fn_destroy(e);
  }
  CHECK(fn_verify(v[1], err, sizeof err) == FN_OK, "%s", err);
  if (c > 2 && *v[2]) {                                                        // spoiled copies: refused or harmless, never a crash
    { std::ifstream i(v[1], std::ios::binary); std::ofstream(v[2], std::ios::binary) << i.rdbuf(); }
    struct stat st; ::stat(v[2], &st);
    const int fd = ::open(v[2], O_RDWR);
    uint8_t* m = static_cast<uint8_t*>(::mmap(nullptr, size_t(st.st_size), PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0));
    uint64_t head; std::memcpy(&head, m + 24, 8);
    int opened = 0; o.threads = 1;
    for (int i = 0; i < 400; ++i) {
      const size_t at = i % 4 ? size_t(rng() % head) : size_t((uint64_t(rng()) << 20 ^ rng()) % uint64_t(st.st_size));
      const uint8_t was = m[at]; m[at] = uint8_t(rng());
      if (i % 40 == 0) CHECK(m[at] == was || fn_verify(v[2], err, sizeof err) != FN_OK, "a spoiled file passed its check");
      fn_engine* e = fn_create(v[2], nullptr, &o, err, sizeof err);
      if (e) { ++opened; ids(e, "مرحبا 12 abc"); if (i % 25 == 0) { const auto d = ids(e, "نعم"); Take t; t.stop = 3; fn_speak(e, d.data(), int(d.size()), nullptr, take, &t); } fn_destroy(e); }
      m[at] = was;
    }
    ::munmap(m, size_t(st.st_size));
    for (int i = 0; i < 20; ++i) { CHECK(::ftruncate(fd, off_t(rng() % unsigned(st.st_size))) == 0, "cut"); fn_engine* e = fn_create(v[2], nullptr, &o, err, sizeof err); CHECK(!e, "a cut file was opened"); fn_destroy(e); }
    ::close(fd);
    std::printf("spoiled files: %d of 400 opened\n", opened);
  }
  std::printf("%d checks, %d failed\n", done, bad);
  return bad != 0;
}
