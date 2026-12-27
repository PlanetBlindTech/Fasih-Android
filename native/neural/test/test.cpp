// test <voice.fnv> <vocoder.fnv> <ids file> <folder for spoiled files> : everything that must hold whatever the phone.
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <functional>
#include <random>
#include <sstream>
#include <string>
#include <thread>
#include <vector>
#include "../include/fasih_neural.h"
#include "../src/kernels.h"
using namespace fneural;
static int bad = 0, done = 0;
#define CHECK(c, ...) do { ++done; if (!(c)) { ++bad; std::printf("FAILED line %d: ", __LINE__); std::printf(__VA_ARGS__); std::printf("\n"); } } while (0)
typedef std::vector<float> Vec;
static std::mt19937 rng(7);
static float rnd(float a, float b) { return std::uniform_real_distribution<float>(a, b)(rng); }
static Vec rv(size_t n, float a) { Vec v(n); for (float& x : v) x = rnd(-a, a); return v; }

static void kernels(const Kernels& k) {
  const Kernels& s = *kernels_scalar();
  for (int n : {1, 3, 4, 5, 8, 17, 64, 513}) {
    Vec x = rv(size_t(n), 7), a = x, b = x;
    k.gelu(a.data(), n);
    for (int i = 0; i < n; ++i) { const double e = 0.5 * x[size_t(i)] * (1 + std::erf(x[size_t(i)] / std::sqrt(2.0))); CHECK(std::fabs(a[size_t(i)] - e) < 5e-6, "%s gelu(%g) %g %g", k.name, x[size_t(i)], a[size_t(i)], e); }
    a = rv(size_t(n), 80); b = a; k.exp(a.data(), n);
    for (int i = 0; i < n; ++i) CHECK(std::fabs(a[size_t(i)] / std::exp(double(b[size_t(i)])) - 1) < 1e-6, "%s exp(%g)", k.name, b[size_t(i)]);
    a = rv(size_t(n), 200); Vec m = rv(size_t(n), 3), re(size_t(n), 0.f), im = re;
    k.polar(m.data(), a.data(), re.data(), im.data(), n);
    for (int i = 0; i < n; ++i) CHECK(std::fabs(re[size_t(i)] - m[size_t(i)] * std::cos(double(a[size_t(i)]))) < 3e-5 && std::fabs(im[size_t(i)] - m[size_t(i)] * std::sin(double(a[size_t(i)]))) < 3e-5, "%s polar(%g)", k.name, a[size_t(i)]);
    Vec g = rv(size_t(n), 2), c = rv(size_t(n), 2), y1(size_t(n), 0.f), y2 = y1;
    k.layernorm(x.data(), y1.data(), g.data(), c.data(), n, 1e-5f); s.layernorm(x.data(), y2.data(), g.data(), c.data(), n, 1e-5f);
    for (int i = 0; i < n; ++i) CHECK(std::fabs(y1[size_t(i)] - y2[size_t(i)]) < 1e-3, "%s layernorm n=%d", k.name, n);
    k.mul_add(x.data(), g.data(), c.data(), y1.data(), n); k.mul(x.data(), g.data(), y2.data(), n); k.add(c.data(), y2.data(), n);
    for (int i = 0; i < n; ++i) CHECK(std::fabs(y1[size_t(i)] - y2[size_t(i)]) < 1e-5, "%s mul_add", k.name);
    a = x; k.relu(a.data(), n); for (int i = 0; i < n; ++i) CHECK(a[size_t(i)] == std::max(0.f, x[size_t(i)]), "%s relu", k.name);
    std::vector<int8_t> q(size_t(n + 4), 99); float sa; int32_t zp;
    k.quantize(x.data(), n, q.data(), &sa, &zp);
    for (int i = 0; i < n; ++i) CHECK(std::fabs((q[size_t(i)] - zp) * sa - x[size_t(i)]) <= sa * 0.51f, "%s quantize", k.name);
    CHECK(q[size_t((n + 3) / 4 * 4)] == 99, "%s quantize wrote too far", k.name);
    for (int K : {3, 7, 31}) {
      Vec in = rv(size_t((K + 4) * n), 2), w = rv(size_t(K * n), 1), o1(size_t(5 * n), 0.f), o2 = o1;
      k.dwconv(5, K, n, in.data(), w.data(), c.data(), o1.data()); s.dwconv(5, K, n, in.data(), w.data(), c.data(), o2.data());
      for (size_t i = 0; i < o1.size(); ++i) CHECK(std::fabs(o1[i] - o2[i]) < 1e-4, "%s dwconv", k.name);
    }
  }
  for (float v : {0.0f, 1e30f, -1e30f, 100.0f, -100.0f}) { float a[8]; std::fill(a, a + 8, v); k.gelu(a, 8); CHECK(std::isfinite(a[3]) && (v > 0 ? a[3] >= v * 0.999f : std::fabs(a[3]) <= std::fabs(v) * 1e-5f), "%s gelu(%g)=%g", k.name, v, a[3]); std::fill(a, a + 8, v); k.exp(a, 8); CHECK(std::isfinite(a[3]) && a[3] >= 0, "%s exp(%g)", k.name, v); }
  for (int K : {1, 4, 7, 20, 129}) for (int m = 1; m <= k.mr; ++m) {
    Vec a = rv(size_t(m * (K + 3)), 1), B = rv(size_t(K * k.nr), 1), b = rv(size_t(k.nr), 1), y(size_t(m * k.nr), 0.f);
    for (int half = 0; half < 2; ++half) {                      // in one go, and in two blocks
      const int c = half ? K / 2 : K;
      k.gemm(m, c, a.data(), K + 3, B.data(), b.data(), true, y.data(), k.nr);
      if (half) k.gemm(m, K - c, a.data() + c, K + 3, B.data() + c * k.nr, b.data(), false, y.data(), k.nr);
      for (int i = 0; i < m; ++i) for (int j = 0; j < k.nr; ++j) { double e = b[size_t(j)]; for (int l = 0; l < K; ++l) e += double(a[size_t(i * (K + 3) + l)]) * B[size_t(l * k.nr + j)]; CHECK(std::fabs(y[size_t(i * k.nr + j)] - e) < 1e-4, "%s gemm m=%d k=%d", k.name, m, K); }
    }
  }
  for (int k4 : {1, 2, 3, 4, 5, 9, 384}) for (int m = 1; m <= k.qmr; ++m) for (int ext = 0; ext < 2; ++ext) {
    const int K = k4 * 4;
    std::vector<int8_t> a(size_t(m * K)), B(size_t(K * k.qnr)); std::vector<int32_t> sum(size_t(k.qnr), 0), zp(size_t(m), 0);
    for (auto& v : a) v = ext ? int8_t(rng() % 2 ? -128 : 127) : int8_t(int(rng() % 256) - 128);
    for (auto& v : B) v = ext ? int8_t(rng() % 2 ? -127 : 127) : int8_t(int(rng() % 255) - 127);
    if (ext) { std::fill(a.begin(), a.end(), int8_t(-128)); std::fill(B.begin(), B.end(), int8_t(-127)); }
    for (int g = 0; g < k4; ++g) for (int j = 0; j < k.qnr; ++j) for (int l = 0; l < 4; ++l) sum[size_t(j)] += B[size_t((g * k.qnr + j) * 4 + l)];
    Vec sw = rv(size_t(k.qnr), 1), b = rv(size_t(k.qnr), 1), sa = rv(size_t(m), 1), y(size_t(m * k.qnr), 0.f);
    for (auto& z : zp) z = int32_t(rng() % 255) - 127;
    k.qgemm(m, k4, a.data(), K, B.data(), sum.data(), sw.data(), b.data(), sa.data(), zp.data(), y.data(), k.qnr);
    for (int i = 0; i < m; ++i) for (int j = 0; j < k.qnr; ++j) { int64_t e = 0; for (int g = 0; g < k4; ++g) for (int l = 0; l < 4; ++l) e += (int(a[size_t(i * K + g * 4 + l)]) - zp[size_t(i)]) * int(B[size_t((g * k.qnr + j) * 4 + l)]); const double r = double(e) * sa[size_t(i)] * sw[size_t(j)] + b[size_t(j)]; CHECK(std::fabs(y[size_t(i * k.qnr + j)] - r) <= std::fabs(r) * 1e-5 + 1e-3, "%s qgemm m=%d k4=%d %g %g", k.name, m, k4, y[size_t(i * k.qnr + j)], r); }
  }
}

struct Take { Vec x; int stop_after = -1; int blocks = 0; };
static int take(void* u, const float* s, int n) { Take* t = static_cast<Take*>(u); t->x.insert(t->x.end(), s, s + n); return ++t->blocks == t->stop_after; }

int main(int c, char** v) {
  for (const char* n : {"scalar", "neon", "dotprod", "avx2"}) if (const Kernels* k = pick_kernels(n)) { kernels(*k); std::printf("kernels %s: %d checks, %d failed\n", n, done, bad); }
  CHECK(!pick_kernels("nothing"), "unknown kernels accepted");
  if (c < 5) return bad != 0;
  std::vector<std::vector<int32_t>> ids; { std::ifstream in(v[3]); std::string l; while (std::getline(in, l)) { std::istringstream s(l); ids.emplace_back(); for (int32_t i; s >> i;) ids.back().push_back(i); } }
  char err[512]; fn_options o; fn_options_init(&o); std::vector<Vec> one;
  for (int th : {1, 2, 3, 4}) {
    o.threads = th; fn_engine* e = fn_create(v[1], v[2], &o, err, sizeof err); CHECK(e, "create: %s", err); if (!e) return 1;
    for (size_t i = 0; i < ids.size(); ++i) for (int again = 0; again < 2; ++again) {
      Take t; const fn_status s = fn_speak(e, ids[i].data(), int(ids[i].size()), nullptr, take, &t); CHECK(s == FN_OK && !t.x.empty(), "speak %d", s);
      if (one.size() == i) one.push_back(t.x); CHECK(t.x == one[i], "%d threads: another sound for sentence %zu", th, i);
      Take u; u.stop_after = 1 + int(rng() % 4); fn_speak(e, ids[i].data(), int(ids[i].size()), nullptr, take, &u);   // the next one must not hear of it
      CHECK(u.x.size() <= t.x.size() && std::equal(u.x.begin(), u.x.end(), t.x.begin()), "a stopped sentence began differently");
    }
    std::vector<int32_t> lng; while (lng.size() < 1500) lng.insert(lng.end(), ids.back().begin(), ids.back().end());
    double worst = 0; const int rounds = std::getenv("QUICK") ? 5 : 40;
    for (int r = 0; r < rounds; ++r) {
      std::atomic<bool> over{false}; fn_status s = FN_OK; Take t; std::chrono::steady_clock::time_point at, end;
      std::thread th2([&] { s = fn_speak(e, lng.data(), int(lng.size()), nullptr, take, &t); end = std::chrono::steady_clock::now(); over = true; });
      std::this_thread::sleep_for(std::chrono::milliseconds(20 + rng() % 200)); at = std::chrono::steady_clock::now(); fn_cancel(e); th2.join();
      const double ms = std::chrono::duration<double, std::milli>(end - at).count(); if (s == FN_STOPPED && ms > worst) worst = ms; CHECK(s == FN_STOPPED || s == FN_OK, "cancel gave %d", s);
    }
    std::printf("%d threads: longest stop %.1f ms\n", th, worst);
    Take t; CHECK(fn_speak(e, ids[0].data(), int(ids[0].size()), nullptr, take, &t) == FN_OK && t.x == one[0], "after cancels: another sound");
    fn_destroy(e);
  }
  o.threads = 2; fn_engine* e = fn_create(v[1], v[2], &o, err, sizeof err);
  { fn_params p; fn_params_init(&p); Take t; const int32_t* d = ids[0].data(); const int n = int(ids[0].size());
    auto refused = [&](const char* w) { CHECK(fn_speak(e, d, n, &p, take, &t) == FN_E_ARG && t.x.empty(), "%s accepted", w); CHECK(*fn_last_error(e), "no reason for %s", w); fn_params_init(&p); };
    p.speaker = -1; refused("speaker -1"); p.speaker = 100000; refused("speaker 100000"); p.pace = 0; refused("pace 0"); p.pace = NAN; refused("pace nan"); p.pace = INFINITY; refused("pace inf");
    p.pitch_mul = NAN; refused("pitch nan"); p.pitch_add = 1e9f; refused("pitch 1e9"); p.denoise = 2; refused("denoise 2"); p.gain = -1; refused("gain -1"); p.gain = NAN; refused("gain nan"); p.size = 3; refused("size 3");
    int32_t w[] = {1, -5, 2}; CHECK(fn_speak(e, w, 3, nullptr, take, &t) == FN_E_ARG, "token -5"); w[1] = 1 << 30; CHECK(fn_speak(e, w, 3, nullptr, take, &t) == FN_E_ARG, "token 2^30");
    CHECK(fn_speak(e, nullptr, 3, nullptr, take, &t) == FN_E_ARG, "null ids"); CHECK(fn_speak(e, d, -1, nullptr, take, &t) == FN_E_ARG, "count -1"); CHECK(fn_speak(e, d, n, nullptr, nullptr, &t) == FN_E_ARG, "no callback"); CHECK(fn_speak(nullptr, d, n, nullptr, take, &t) == FN_E_ARG, "no engine");
    CHECK(fn_speak(e, nullptr, 0, nullptr, take, &t) == FN_OK && t.x.empty(), "empty"); int32_t z[4] = {0, 0, 0, 0}; CHECK(fn_speak(e, z, 4, nullptr, take, &t) == FN_OK && t.x.empty(), "padding only");
    for (int r = 0; r < (std::getenv("QUICK") ? 10 : 150); ++r) {                                        // any tokens at any speed
      std::vector<int32_t> x(1 + rng() % (r % 10 ? 12 : 300)); for (auto& i : x) i = int32_t(rng() % unsigned(fn_tokens(e))); p.pace = rnd(0.25f, 4); p.speaker = int(rng() % unsigned(fn_speakers(e))); p.pitch_mul = rnd(-3, 3); p.pitch_add = rnd(-3, 3); p.denoise = rnd(0, 1); p.trim = int(rng() % 2);
      Take u; CHECK(fn_speak(e, x.data(), int(x.size()), &p, take, &u) == FN_OK, "random tokens"); bool fine = true; for (float f : u.x) fine &= std::isfinite(f); CHECK(fine, "a wrong sample");
      std::vector<int32_t> len(x.size()); CHECK(fn_token_samples(e, len.data(), int(len.size())) == int(x.size()), "token times"); int64_t sum = 0; for (int32_t l : len) sum += l; if (!p.trim) CHECK(sum ? int64_t(u.x.size()) == sum + (fn_sample_rate(e) > 30000 ? 512 : 256) : u.x.empty(), "times %lld, sound %zu", (long long)sum, u.x.size());
    }
  }
  fn_destroy(e); fn_destroy(nullptr); fn_cancel(nullptr);
  CHECK(!fn_create("/no/such", v[2], nullptr, err, sizeof err) && *err, "a missing file"); CHECK(!fn_create(v[2], v[1], nullptr, err, sizeof err), "files swapped"); CHECK(!fn_create("/tmp", v[2], nullptr, err, 5), "a folder"); CHECK(fn_verify(v[1], err, sizeof err) == FN_OK && fn_verify(v[2], err, sizeof err) == FN_OK, "sums: %s", err);
  std::ifstream in(v[1], std::ios::binary); std::string good((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>()); uint64_t at; std::memcpy(&at, &good[24], 8);
  const std::string path = std::string(v[4]) + "/spoiled.fnv"; int opened = 0; const int N = std::getenv("QUICK") ? 60 : 3000;
  o.threads = 1; const Vec& ref = one[0]; (void)ref;
  for (int r = 0; r < N; ++r) {
    std::string b = good; bool cut = false;
    if (r % 10 == 0) { b.resize(rng() % b.size()); cut = true; }
    else { const int k = 1 + int(rng() % 3); for (int i = 0; i < k; ++i) { const size_t p = rng() % size_t(at); if (rng() % 3) b[p] = char(rng()); else { const uint32_t w[] = {0, 1, 0xFFFFFFFFu, 0x7FFFFFFFu, 0x80000000u, 64}; std::memcpy(&b[std::min(p, b.size() - 4)], &w[rng() % 6], 4); } } }
    std::ofstream(path, std::ios::binary) << b; CHECK(b == good || fn_verify(path.c_str(), err, sizeof err) != FN_OK, "a spoiled file passed its check");
    fn_engine* x = fn_create(path.c_str(), v[2], &o, err, sizeof err); CHECK(!(cut && x), "a cut file was opened");
    if (x) { ++opened; Take t; int32_t w[3] = {1 % fn_tokens(x), 2 % fn_tokens(x), 1 % fn_tokens(x)}; fn_speak(x, w, 3, nullptr, take, &t); fn_destroy(x); }
  }
  std::remove(path.c_str()); std::printf("%d spoiled files, %d still usable\n", N, opened); std::printf("%d checks, %d failed\n", done, bad); return bad != 0;
}
