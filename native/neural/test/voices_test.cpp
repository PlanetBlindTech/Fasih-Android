// voices_test <vocoder.fnv> <voice.fnv>... : the last steps of the sound, what a listener may choose, and any text at all.
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <random>
#include <string>
#include <thread>
#include <vector>
#include "../include/fasih_neural.h"
#include "../src/frontend.h"
#include "../src/shape.h"
using namespace fneural;
static int bad = 0, done = 0;
#define CHECK(c, ...) do { ++done; if (!(c)) { ++bad; std::printf("FAILED line %d: ", __LINE__); std::printf(__VA_ARGS__); std::printf("\n"); } } while (0)
typedef std::vector<float> Vec;
static std::mt19937 rng(11);
static float rnd(float a, float b) { return std::uniform_real_distribution<float>(a, b)(rng); }
template <class T> static Vec whole(T t, const Vec& x) { Vec o; t.push(x.data(), x.size(), true, o); return o; }
template <class T> static Vec pieces(T t, const Vec& x) {
  Vec o;
  for (size_t i = 0; i < x.size();) { const size_t n = std::min(x.size() - i, size_t(rng() % 700)); t.push(x.data() + i, n, false, o); i += n; }
  t.push(nullptr, 0, true, o);
  return o;
}
// the share of the sound that is the tone f, over stretches of 60 ms
static double power_at(const Vec& x, double f, int rate) {
  double all = 0, tone = 0; const size_t n = size_t(rate * 0.06);
  for (size_t a = n; a + 2 * n < x.size(); a += n) {
    double cc = 0, ss = 0, cs = 0, xc = 0, xs = 0;
    for (size_t i = a; i < a + n; ++i) { const double w = 2 * M_PI * f * double(i) / rate, c = std::cos(w), s = std::sin(w); cc += c * c; ss += s * s; cs += c * s; xc += x[i] * c; xs += x[i] * s; all += double(x[i]) * x[i]; }
    const double d = cc * ss - cs * cs; tone += (ss * xc * xc - 2 * cs * xc * xs + cc * xs * xs) / d;
  }
  return tone / all;
}
struct Take { Vec x; int blocks = 0; double first = -1; std::chrono::steady_clock::time_point t0 = std::chrono::steady_clock::now(); };
static int take(void* u, const float* s, int n) { Take* t = static_cast<Take*>(u); if (!t->blocks++) t->first = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t->t0).count(); t->x.insert(t->x.end(), s, s + n); return 0; }

int main(int c, char** v) {
  const int R = 22050;
  Vec tone(R * 2, 0.0f), noise(R, 0.0f);
  for (size_t i = 0; i < tone.size(); ++i) tone[i] = 0.5f * float(std::sin(2 * M_PI * 200 * double(i) / R));
  for (float& f : noise) f = rnd(-1, 1);
  for (double t : {0.25, 0.5, 0.8, 1.1, 1.5, 2.0, 3.0, 5.0, 8.0}) {
    const Vec y = whole(Stretch(t, R), tone);
    CHECK(std::fabs(double(y.size()) * t / double(tone.size()) - 1) < 0.02 * t + 0.02, "stretch %g: %zu", t, y.size());
    CHECK(power_at(y, 200, R) > 0.97, "stretch %g: the tone is only %.3f of the sound", t, power_at(y, 200, R));
    CHECK(pieces(Stretch(t, R), tone) == y && pieces(Stretch(t, R), noise) == whole(Stretch(t, R), noise), "stretch %g in pieces", t);
  }
  for (double s : {0.25, 0.5, 22050.0 / 24000, 1.0, 1.3, 2.0, 4.0}) {
    const Vec y = whole(Resample(s), tone);
    CHECK(std::fabs(double(y.size()) * s - double(tone.size())) <= s + 1, "resample %g: %zu", s, y.size());
    CHECK(power_at(y, 200 * s, R) > 0.998, "resample %g: %.4f", s, power_at(y, 200 * s, R));
    CHECK(pieces(Resample(s), noise) == whole(Resample(s), noise), "resample %g in pieces", s);
  }
  { Vec high(R, 0.0f); for (size_t i = 0; i < high.size(); ++i) high[i] = float(std::sin(2 * M_PI * 8000 * double(i) / R)); const Vec y = whole(Resample(2), high); double p = 0; for (size_t i = 100; i + 100 < y.size(); ++i) p = std::max(p, std::fabs(double(y[i]))); CHECK(p < 1e-3, "what is too high folds back: %g", p); }
  { Vec loud = noise; for (size_t i = 0; i < loud.size(); ++i) loud[i] *= (i / 3000) % 2 ? 4.0f : 0.5f; const Vec y = whole(Limiter(R, 0.97f), loud); float top = 0; for (float f : y) top = std::max(top, std::fabs(f));
    CHECK(y.size() == loud.size() && top <= 0.97f, "limiter: %zu, %g", y.size(), top); CHECK(pieces(Limiter(R, 0.97f), loud) == y, "limiter in pieces"); Vec quiet = noise; for (float& f : quiet) f *= 0.9f; CHECK(whole(Limiter(R, 0.97f), quiet) == quiet, "the limiter touched a quiet sound"); }
  for (const char* r : {"", "letter", "rule a", "word x : /", "edit a b c d", "letter ب b\nrule b . . . . 0 b same\nbetween _\n", "zzz 1"}) { bool refused = false; try { SoundRules x(r); } catch (const std::runtime_error&) { refused = true; } CHECK(refused, "rules accepted: %s", r); }

  const bool quick = std::getenv("QUICK") != nullptr;
  for (int k = 2; k < c; ++k) {
    char err[512];
    fn_engine* e = fn_create(v[k], v[1], nullptr, err, sizeof err);
    CHECK(e, "create: %s", err);
    if (!e) continue;
    const bool en = std::string(fn_voice_info(e, "lang")) == "en";
    std::vector<int32_t> ids(20000);
    const char* text = en ? "Hello, this is a short sentence. Is it clear?" : "ذَهَبَ أَحْمَدُ إِلَى ٱلسُّوقِ، وَٱشْتَرَى خُبْزًا.";
    ids.resize(size_t(fn_text_ids(e, text, ids.data(), int(ids.size()))));
    auto say = [&](const fn_params& p, Take& t) { return fn_speak(e, ids.data(), int(ids.size()), &p, take, &t); };
    for (int s = 0; s < fn_speakers(e); ++s) {
      fn_wish w; fn_wish_init(&w); w.speaker = s; w.rate = 24000; fn_params p; Take base;
      CHECK(fn_plan(e, &w, &p) == FN_OK && p.limit == 1 && p.pitch == 1.0f && std::fabs(p.pitch_add) < 1e-6f, "plan");
      p.hold = 0; CHECK(say(p, base) == FN_OK, "say");
      for (int h : {1, 2}) { Take t; p.hold = h; CHECK(say(p, t) == FN_OK && t.x == base.x && (h == 1 || t.blocks == 1), "hold %d changed the sound", h); }
      for (float sp : {0.5f, 0.8f, 1.5f, 2.0f, 3.0f, 6.0f}) { w.speed = sp; fn_plan(e, &w, &p); Take t; CHECK(say(p, t) == FN_OK, "speed"); const double got = double(base.x.size()) / double(t.x.size()); CHECK(got > sp * 0.85 && got < sp * 1.15, "%s %d: speed %g came out %g", v[k], s, sp, got); }
      w.speed = 1; float top = 0; w.volume = 20; fn_plan(e, &w, &p); Take t; say(p, t); for (float f : t.x) top = std::max(top, std::fabs(f)); CHECK(top <= 0.97f && t.x.size() == base.x.size(), "loud: %g", top);
      std::printf("%s %d: pace %.2f gain %.2f, %.2f s\n", v[k], s, p.pace, p.gain / 20, double(base.x.size()) / 24000);
    }
    for (int r = 0; r < (quick ? 20 : 300); ++r) {
      fn_wish w; fn_wish_init(&w); w.speaker = int(rng() % unsigned(fn_speakers(e))); w.speed = std::exp(rnd(-2.3f, 2.3f)); w.pitch = std::exp(rnd(-1.38f, 1.38f)); w.volume = rnd(0, 3); w.max_pace = rnd(1, 2); w.denoise = rnd(0, 100); w.rate = int(rng() % 2) * 24000; w.hold = int(rng() % 3);
      fn_params p; CHECK(fn_plan(e, &w, &p) == FN_OK, "plan %g %g", w.speed, w.pitch); Take t; std::vector<int32_t> x(ids.begin(), ids.begin() + 1 + ptrdiff_t(rng() % ids.size()));
      CHECK(fn_speak(e, x.data(), int(x.size()), &p, take, &t) == FN_OK, "speak: %s", fn_last_error(e)); bool fine = true; for (float f : t.x) fine &= std::fabs(f) <= 0.97f; CHECK(fine, "a wrong sample");
    }
    { fn_wish w; fn_params p; fn_wish_init(&w); w.speed = NAN; CHECK(fn_plan(e, &w, &p) == FN_E_ARG, "speed nan"); fn_wish_init(&w); w.pitch = 0; CHECK(fn_plan(e, &w, &p) == FN_E_ARG, "pitch 0"); fn_wish_init(&w); w.speaker = 99; CHECK(fn_plan(e, &w, &p) == FN_E_ARG, "speaker 99"); fn_params_init(&p); p.tempo = 0; Take t; CHECK(say(p, t) == FN_E_ARG, "tempo 0"); fn_params_init(&p); p.rate = 10; CHECK(say(p, t) == FN_E_ARG, "rate 10"); }
    const char* bits[] = {"a", "The", " ", " ", "'", "...", ",", "1234567", "3.14", "$", "%", "@", "http://a.b", "é", "ß", "’", "—", "№", "™", "«", "س", "الْكِتَابُ", "ٱللَّهِ", "ًّ", "؟", "،", "\n", "\t", "\xff", "\xe2\x82", "😀", "<b>", "[[x]]", "&amp;", "IV", "NASA", "x²", "ing", "'s", "-", "_", "日本", "ْ", "ة", "هَذَا"};
    std::vector<int32_t> out(200000);
    for (int r = 0; r < (quick ? 2000 : 60000); ++r) {
      std::string s; const int n = r % 500 ? int(rng() % 14) : 3000; for (int i = 0; i < n; ++i) { if (rng() % 9) s += bits[rng() % (sizeof bits / sizeof *bits)]; else s += char(1 + rng() % 255); }
      const int got = fn_text_ids(e, s.c_str(), out.data(), int(out.size())); CHECK(got >= 0, "text gave %d", got); for (int i = 0; i < got && i < int(out.size()); ++i) if (out[size_t(i)] < 0 || out[size_t(i)] >= fn_tokens(e)) { CHECK(false, "token %d", out[size_t(i)]); break; }
    }
    if (en) {                                                          // two English voices and several threads share one reader
      fn_engine* e2 = fn_create(v[k], v[1], nullptr, err, sizeof err); std::vector<std::thread> th; std::atomic<int> wrong{0};
      for (int q = 0; q < 4; ++q) th.emplace_back([&, q] { std::vector<int32_t> a(20000); for (int i = 0; i < 200; ++i) { const int n = fn_text_ids(q % 2 ? e : e2, text, a.data(), 20000); if (n != int(ids.size()) || !std::equal(ids.begin(), ids.end(), a.begin())) ++wrong; } });
      for (auto& t : th) t.join();
      CHECK(!wrong, "%d wrong readings", int(wrong)); fn_destroy(e2);
      CHECK(fn_text_ids(e, text, out.data(), 20000) == int(ids.size()), "after the other voice was closed");
      for (int i = 0; i < 12; ++i) {                                     // closed and opened again, with memory used in between
        fn_engine* e3 = fn_create(v[k], v[1], nullptr, err, sizeof err); std::vector<std::string> junk; for (int j = 0; j < 200; ++j) junk.emplace_back(size_t(rng() % 9000), '#');
        const int n = fn_text_ids(e3, text, out.data(), 20000); CHECK(n == int(ids.size()) && std::equal(ids.begin(), ids.end(), out.begin()), "opened again: another reading"); fn_destroy(e3);
      }
    }
    fn_destroy(e);
  }
  std::printf("%d checks, %d failed\n", done, bad);
  return bad != 0;
}
