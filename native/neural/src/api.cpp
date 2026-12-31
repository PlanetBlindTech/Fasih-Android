// The C interface: checks what comes in, keeps every exception inside, and shapes the sound's two ends.
#include "../include/fasih_neural.h"
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <mutex>
#include <new>
#include "acoustic.h"
#include "frontend.h"
#include "phonon.h"
#include "shape.h"
#include "letters.h"
#include "tiny.h"
#include "vocoder.h"

using namespace fneural;

struct fn_engine {
  std::unique_ptr<ModelFile> voice_file, vocoder_file;
  const Kernels* kernels{nullptr};
  std::unique_ptr<FrontEnd> front;
  std::unique_ptr<Acoustic> voice;
  std::unique_ptr<Vocoder> vocoder;
  std::unique_ptr<Phonon> phonon;                      // instead of the three above
  std::unique_ptr<Tiny> tiny;                          // or this one
  std::unique_ptr<Sounds> sounds;                      // and its reader, when it brings one
  std::unique_ptr<Letters> letters;                    // or the reader of its letters (Hebrew)
  int speakers() const { return tiny ? tiny->speakers() : phonon ? phonon->speakers() : voice->speakers(); }
  int tokens() const { return tiny ? tiny->tokens() : phonon ? phonon->tokens() : voice->tokens(); }
  int rate() const { return tiny ? tiny->rate() : phonon ? phonon->rate() : vocoder->rate(); }
  std::unique_ptr<Pool> pool;
  std::vector<Scratch> scratch;
  std::atomic<uint32_t> cancel{0};
  std::mutex speaking;
  std::string error;
  std::vector<int32_t> token_samples;
  // measured values of each speaker: level in dB, and how much of its own pitch input each change of pitch takes
  struct Speaker { float gain_db; std::vector<std::pair<float, float>> pitch; float pace{1.0f}; float tone[3]{0, 0, 0}; };
  std::vector<Speaker> people;
  float pace_scale{1.0f};
  int32_t held{-1};                                    // see fn_hold_letter
  float longer{1.0f}, least{0.0f};
};

namespace {

void put_error(char* err, size_t n, const char* s) {
  if (err && n) std::snprintf(err, n, "%s", s);
}

// The last steps before the listener: speed, pitch, rate, level, and when to begin.
class Tail {
 public:
  // phonon: makes its sound step by step, each at the same cost
  Tail(fn_sound cb, void* user, const fn_params& p, int from, double seconds, const Phonon* phonon = nullptr)
      : cb_(cb), user_(user), phonon_(phonon), tempo_(p.tempo), hold_(p.hold), all_(seconds / p.tempo), begun_(std::chrono::steady_clock::now()) {
    const int to = p.rate ? p.rate : from;
    rate_ = to;
    const double stretch = double(p.tempo) / p.pitch, step = double(p.pitch) * from / to;
    if (std::fabs(stretch - 1.0) > 0.005) stretch_.reset(new Stretch(stretch, from));
    if (std::fabs(step - 1.0) > 1e-6) resample_.reset(new Resample(step));
    if (p.limit) limiter_.reset(new Limiter(to, 0.97f));
  }
  bool put(std::vector<float>& x, bool last) {
    if (stretch_) { b_.clear(); stretch_->push(x.data(), x.size(), last, b_); x.swap(b_); }
    if (resample_) { b_.clear(); resample_->push(x.data(), x.size(), last, b_); x.swap(b_); }
    if (limiter_) { b_.clear(); limiter_->push(x.data(), x.size(), last, b_); x.swap(b_); }
    if (hold_) {
      held_.insert(held_.end(), x.begin(), x.end());
      if (!last && (hold_ > 1 || !safe())) return true;
      hold_ = 0;
      x.swap(held_);
    }
    return x.empty() || cb_(user_, x.data(), int(x.size())) == 0;
  }
 private:
  // What is ready lasts longer than the time by which the rest, made at the speed seen so far (and a half slower, to be
  // sure), would fall behind the listener.
  bool safe() const {
    const double ready = double(held_.size()) / rate_;
    if (ready <= 0) return false;
    // Phonon: what a step takes is known, also from the texts before, so the time before the first one (reading the text)
    // does not count as if it came again with every step. Enough is what lasts until the next step and makes up for the rest.
    if (phonon_ && phonon_->step() > 0) {
      const double next = 1.5 * phonon_->step(), cost = next * tempo_ * phonon_->rate() / phonon_->frame();
      return ready >= next + std::max(0.0, all_ - ready) * std::max(0.0, cost - 1.0);
    }
    const double cost = 1.5 * std::chrono::duration<double>(std::chrono::steady_clock::now() - begun_).count() / ready;
    return cost <= 1.0 || ready >= (all_ - ready) * (cost - 1.0) + 0.02;
  }
  fn_sound cb_;
  void* user_;
  const Phonon* phonon_;
  double tempo_;
  int hold_, rate_;
  double all_;
  std::chrono::steady_clock::time_point begun_;
  std::unique_ptr<Stretch> stretch_;
  std::unique_ptr<Resample> resample_;
  std::unique_ptr<Limiter> limiter_;
  std::vector<float> b_, held_;
};

// Hands the sound on, without the silence at its two ends.
class Sink {
 public:
  Sink(Tail& tail, float gain, bool trim, int rate, int64_t total)
      : tail_(tail), gain_(gain), trim_(trim), before_(rate / 50), after_(rate / 25), tail_from_(total - rate), lead_(trim) {}
  // false: the callback asked to stop
  bool put(std::vector<float>& x) {
    size_t a = 0;
    if (lead_) {
      while (a < x.size() && quiet(x[a])) ++a;
      if (a == x.size()) {                                       // nothing heard yet: keep its last 20 ms
        at_ += int64_t(x.size());
        keep_.insert(keep_.end(), x.begin(), x.end());
        if (keep_.size() > before_) keep_.erase(keep_.begin(), keep_.end() - ptrdiff_t(before_));
        x.clear();
        return true;
      }
      lead_ = false;
      const size_t want = before_ > a ? before_ - a : 0;
      const size_t have = std::min(want, keep_.size());
      out_.insert(out_.end(), keep_.end() - ptrdiff_t(have), keep_.end());
      a = a > before_ ? a - before_ : 0;
      keep_.clear();
    }
    size_t e = x.size();
    if (trim_ && at_ + int64_t(e) > tail_from_) {                // near the end: quiet sound waits for what follows it
      size_t z = e;
      const size_t lo = at_ >= tail_from_ ? 0 : size_t(tail_from_ - at_);
      while (z > std::max(lo, a) && quiet(x[z - 1])) --z;
      if (z > a || !quiet_so_far_) {
        out_.insert(out_.end(), keep_.begin(), keep_.end());
        keep_.clear();
      }
      out_.insert(out_.end(), x.begin() + ptrdiff_t(a), x.begin() + ptrdiff_t(z));
      keep_.insert(keep_.end(), x.begin() + ptrdiff_t(z), x.end());
      quiet_so_far_ = true;
    } else {
      out_.insert(out_.end(), x.begin() + ptrdiff_t(a), x.end());
    }
    at_ += int64_t(e);
    x.clear();
    return flush(false);
  }
  bool end() {
    if (!lead_) out_.insert(out_.end(), keep_.begin(), keep_.begin() + ptrdiff_t(std::min(keep_.size(), after_)));
    keep_.clear();
    return flush(true);
  }
 private:
  static bool quiet(float v) { return std::fabs(v) < 0.004f; }
  bool flush(bool last) {
    if (out_.empty() && !last) return true;
    for (float& v : out_) v = std::isfinite(v) ? v * gain_ : 0.0f;
    const bool on = tail_.put(out_, last);
    out_.clear();
    return on;
  }
  Tail& tail_;
  float gain_;
  bool trim_;
  size_t before_, after_;
  int64_t tail_from_, at_{0};
  bool lead_, quiet_so_far_{true};
  std::vector<float> keep_, out_;
};

// Three corrections of the tone, in dB: under 250 Hz, around 2500 Hz, over 6000 Hz (the formulas of R. Bristow-Johnson).
class Tone {
 public:
  Tone(const float* db, int rate) {
    static const double at[3] = {250, 2500, 6000};
    for (int i = 0; i < 3; ++i) {
      Filter& f = f_[i];
      f.on = std::fabs(db[i]) > 0.05f && at[i] < rate * 0.45;
      if (!f.on) continue;
      const double A = std::pow(10.0, db[i] / 40.0), w = 2 * 3.14159265358979323846 * at[i] / rate, c = std::cos(w), s = std::sin(w);
      double b0, b1, b2, a0, a1, a2;
      if (i == 1) {
        const double al = s / 1.8;
        b0 = 1 + al * A; b1 = -2 * c; b2 = 1 - al * A; a0 = 1 + al / A; a1 = -2 * c; a2 = 1 - al / A;
      } else {
        const double q = 2 * std::sqrt(A) * s / 2 * std::sqrt(2.0), e = i ? -1 : 1;
        b0 = A * ((A + 1) - e * (A - 1) * c + q); b1 = e * 2 * A * ((A - 1) - e * (A + 1) * c); b2 = A * ((A + 1) - e * (A - 1) * c - q);
        a0 = (A + 1) + e * (A - 1) * c + q; a1 = -e * 2 * ((A - 1) + e * (A + 1) * c); a2 = (A + 1) + e * (A - 1) * c - q;
      }
      f.b0 = b0 / a0; f.b1 = b1 / a0; f.b2 = b2 / a0; f.a1 = a1 / a0; f.a2 = a2 / a0;
    }
  }
  void run(std::vector<float>& x) {
    for (Filter& f : f_)
      if (f.on)
        for (float& v : x) {
          const double y = f.b0 * v + f.z1;
          f.z1 = f.b1 * v - f.a1 * y + f.z2;
          f.z2 = f.b2 * v - f.a2 * y;
          v = float(y);
        }
  }
 private:
  struct Filter { double b0{1}, b1{0}, b2{0}, a1{0}, a2{0}, z1{0}, z2{0}; bool on{false}; };
  Filter f_[3];
};

bool in_range(float v, float lo, float hi) { return v >= lo && v <= hi; }   // false for not-a-number

struct stop_now {};

float number(const char*& s, const std::string& path) {
  char* end = nullptr;
  const float v = std::strtof(s, &end);
  if (end == s || !std::isfinite(v)) throw file_error(path + ": a wrong measured value");
  s = end;
  return v;
}

// "gain_db": a number for each speaker; "pitch_curve": for each speaker, between ";", pairs change:input that rise
void read_measures(fn_engine& e) {
  const ModelFile& f = *e.voice_file;
  e.people.assign(size_t(e.speakers()), {0.0f, {}});
  if (const char* s = f.text("pace_scale")) e.pace_scale = std::min(std::max(number(s, f.path()), 0.25f), 4.0f);
  if (const char* s = f.text("gain_db"))
    for (auto& p : e.people) p.gain_db = std::min(std::max(number(s, f.path()), -40.0f), 40.0f);
  if (const char* s = f.text("pace"))                       // how much faster this speaker must go to keep up with Fasih's others
    for (auto& p : e.people) p.pace = std::min(std::max(number(s, f.path()), 0.25f), 4.0f);
  if (const char* s = f.text("tone"))
    for (auto& p : e.people) for (float& v : p.tone) v = std::min(std::max(number(s, f.path()), -12.0f), 12.0f);
  if (const char* s = f.text("pitch_curve"))
    for (size_t i = 0; i < e.people.size(); ++i) {
      for (;;) {
        while (*s == ' ') ++s;
        if (!*s || *s == ';') break;
        const float at = number(s, f.path());
        if (*s != ':') throw file_error(f.path() + ": a wrong measured value");
        const float v = number(++s, f.path());
        auto& c = e.people[i].pitch;
        if (at <= 0 || (!c.empty() && (at <= c.back().first || v <= c.back().second))) throw file_error(f.path() + ": a wrong measured value");
        c.emplace_back(at, v);
      }
      if (*s == ';') ++s;
    }
}

// Measured on a Galaxy A15 (Helio G99): waking a second thread costs more than it saves before the first sound (a
// sentence: 44 ms with one thread, 58 with two, 74 with four). Processors without the dot product are several times
// slower at the same work, so there a second thread is expected to pay.
int default_threads(const Kernels* k) {
  return k != kernels_dotprod() && k != kernels_fp16() && std::thread::hardware_concurrency() >= 4 ? 2 : 1;
}

// Phonon does far more work for each second of sound, so there more threads always pay.
int phonon_threads(const Kernels* k) {
  const unsigned n = std::thread::hardware_concurrency();
  if (k == kernels_fp16()) return n >= 4 ? 2 : 1;
  return n >= 8 ? 4 : n >= 4 ? 3 : 1;
}

fn_status fail(fn_engine* e, fn_status s, const char* why) {
  try { e->error = why; } catch (...) {}
  return s;
}

}  // namespace

extern "C" {

void fn_options_init(fn_options* o) {
  if (!o) return;
  *o = fn_options();
  o->size = uint32_t(sizeof *o);
}

void fn_params_init(fn_params* p) {
  if (!p) return;
  *p = fn_params();
  p->size = uint32_t(sizeof *p);
  p->pace = p->pitch_mul = p->gain = p->tempo = p->pitch = 1.0f;
  p->denoise = 0.025f;
  p->trim = 1;
  p->temperature = -1.0f;
}

void fn_wish_init(fn_wish* w) {
  if (!w) return;
  *w = fn_wish();
  w->size = uint32_t(sizeof *w);
  w->speed = w->pitch = w->volume = 1.0f;
  w->max_pace = 1.5f;
  w->denoise = 10.0f;
  w->hold = 1;
}

fn_engine* fn_create(const char* voice_path, const char* vocoder_path, const fn_options* o, char* err, size_t err_size) {
  put_error(err, err_size, "");
  if (!voice_path || (o && o->size != sizeof *o) || (o && (o->threads < 0 || o->threads > 4))) {
    put_error(err, err_size, "wrong arguments");
    return nullptr;
  }
  try {
    std::unique_ptr<fn_engine> e(new fn_engine);
    e->kernels = pick_kernels(o ? o->kernels : nullptr);
    if (!e->kernels) { put_error(err, err_size, "this processor cannot run these kernels"); return nullptr; }
    e->voice_file.reset(new ModelFile(voice_path));
    const char* kind = e->voice_file->text("arch");
    if (kind && std::string(kind) == "phonon") {
      e->phonon.reset(new Phonon(*e->voice_file, *e->kernels));
      read_measures(*e);
      e->pool.reset(new Pool(o && o->threads ? o->threads : phonon_threads(e->kernels)));
      e->scratch.resize(size_t(e->pool->threads()));
      return e.release();
    }
    if (kind && std::string(kind) == "tiny") {
      e->tiny.reset(new Tiny(*e->voice_file, *e->kernels));
      if (e->voice_file->text("es.dicts")) e->sounds.reset(new Sounds(*e->voice_file));
      if (e->voice_file->text("letters.count")) e->letters.reset(new Letters(*e->voice_file, *e->kernels));
      read_measures(*e);
      e->pool.reset(new Pool(o && o->threads ? o->threads : phonon_threads(e->kernels)));
      e->scratch.resize(size_t(e->pool->threads()));
      return e.release();
    }
    if (!vocoder_path) { put_error(err, err_size, "this voice needs a vocoder"); return nullptr; }
    e->front.reset(new FrontEnd(*e->voice_file));
    e->voice.reset(new Acoustic(*e->voice_file, *e->kernels));
    e->vocoder_file.reset(new ModelFile(vocoder_path));
    const char* arch = e->vocoder_file->text("arch");
    if (!arch || std::string(arch) != "vocos") throw file_error(std::string(vocoder_path) + ": not a vocoder");
    e->vocoder.reset(new Vocoder(*e->vocoder_file, *e->kernels));
    if (e->voice->mels() != e->vocoder->mels()) throw file_error("this voice and this vocoder do not go together");
    read_measures(*e);
    e->voice_file->release_pages();
    e->vocoder_file->release_pages();
    e->pool.reset(new Pool(o && o->threads ? o->threads : default_threads(e->kernels)));
    e->scratch.resize(size_t(e->pool->threads()));
    return e.release();
  } catch (const std::bad_alloc&) {
    put_error(err, err_size, "not enough memory");
  } catch (const std::exception& x) {
    put_error(err, err_size, x.what());
  } catch (...) {
    put_error(err, err_size, "unknown error");
  }
  return nullptr;
}

void fn_destroy(fn_engine* e) {
  if (!e) return;
  fn_cancel(e);
  { std::lock_guard<std::mutex> l(e->speaking); }
  delete e;
}

int fn_sample_rate(const fn_engine* e) { return e ? e->rate() : 0; }
int fn_speakers(const fn_engine* e) { return e ? e->speakers() : 0; }
int fn_tokens(const fn_engine* e) { return e ? e->tokens() : 0; }
const char* fn_kernels(const fn_engine* e) { return e ? e->kernels->name : ""; }
const char* fn_last_error(const fn_engine* e) { return e ? e->error.c_str() : ""; }
const char* fn_voice_info(const fn_engine* e, const char* key) {
  if (!e || !key) return nullptr;
  try { return e->voice_file->text(key); } catch (...) { return nullptr; }
}

int fn_sounds(const fn_engine* e, const char* language, const char* utf8, int names, char* out, size_t size) {
  if (!e || !language || !utf8 || (size && !out)) return FN_E_ARG;
  if (!e->sounds) return FN_E_FILE;
  try {
    const std::string s = e->sounds->of(language, utf8, names != 0);
    if (s.size() >= size_t(INT32_MAX)) return FN_E_MEMORY;
    if (size) {
      const size_t n = std::min(s.size(), size - 1);
      std::memcpy(out, s.data(), n);
      out[n] = 0;
    }
    return int(s.size());
  } catch (const std::bad_alloc&) {
    return FN_E_MEMORY;
  } catch (const file_error&) {
    return FN_E_FILE;
  } catch (...) {
    return FN_E_INTERNAL;
  }
}

int fn_letters(fn_engine* e, const int32_t* ids, int count, float* out, int max) {
  if (!e || !ids || count < 1 || max < 0 || (max && !out)) return FN_E_ARG;
  if (!e->letters) return FN_E_FILE;
  const uint32_t ticket = e->cancel.load(std::memory_order_relaxed);
  std::lock_guard<std::mutex> only_one(e->speaking);
  const int n = e->letters->width();
  if (count > e->letters->longest()) return fail(e, FN_E_ARG, "the text is too long");
  if (max < count * n) return n;
  for (int i = 0; i < count; ++i)
    if (ids[i] < 0 || ids[i] >= e->letters->alphabet()) return fail(e, FN_E_ARG, "a letter the reader does not have");
  try {
    Work w{e->kernels, e->pool.get(), &e->scratch, &e->cancel, ticket};
    return e->letters->run(ids, count, out, w) ? n : int(FN_STOPPED) - 1;    // 0: stopped
  } catch (const std::bad_alloc&) {
    return fail(e, FN_E_MEMORY, "not enough memory");
  } catch (const std::exception& x) {
    return fail(e, FN_E_INTERNAL, x.what());
  } catch (...) {
    return fail(e, FN_E_INTERNAL, "unknown error");
  }
}

int fn_text_ids(const fn_engine* e, const char* utf8, int32_t* ids, int max) {
  if (!e || !utf8 || max < 0 || (max && !ids)) return FN_E_ARG;
  try {
    std::vector<int32_t> v;
    if (e->tiny) {                                          // the app has read the text already: numbers with spaces between
      for (const char* s = utf8; *s;) {
        char* end = nullptr;
        const long x = std::strtol(s, &end, 10);
        if (end == s || x < 0 || x >= e->tokens()) return FN_E_ARG;
        v.push_back(int32_t(x));
        for (s = end; *s == ' '; ++s) {}
      }
    } else {
      v = e->phonon ? e->phonon->ids(utf8) : e->front->ids(utf8);
    }
    std::copy(v.begin(), v.begin() + ptrdiff_t(std::min(v.size(), size_t(max))), ids);
    return int(std::min(v.size(), size_t(INT32_MAX)));
  } catch (const std::bad_alloc&) {
    return FN_E_MEMORY;
  } catch (...) {
    return FN_E_INTERNAL;
  }
}

fn_status fn_plan(const fn_engine* e, const fn_wish* w, fn_params* p) {
  if (!e || !p || (w && w->size != sizeof *w)) return FN_E_ARG;
  fn_wish q;
  fn_wish_init(&q);
  if (w) q = *w;
  fn_params_init(p);
  if (q.speaker < 0 || size_t(q.speaker) >= e->people.size() || !in_range(q.speed, 0.1f, 10.0f) || !in_range(q.pitch, 0.25f, 4.0f) ||
      !in_range(q.volume, 0.0f, 100.0f) || !in_range(q.max_pace, 1.0f, 2.0f) || !in_range(q.denoise, 0.0f, 100.0f))
    return FN_E_ARG;
  const auto& who = e->people[size_t(q.speaker)];
  p->speaker = q.speaker;
  const float all = q.speed * e->pace_scale * who.pace;
  if (e->tiny) {
    // It speaks best at its own pace, and slower too. Faster, its sound is sped up; only far beyond that does it hurry as well.
    const float hurry = 1.0f + (std::min(q.max_pace, 1.4f) - 1.0f) * std::min(std::max((all - 2.4f) / 0.6f, 0.0f), 1.0f);
    p->pace = all <= 1.0f ? std::max(all, 0.75f) : hurry;
    p->tempo = std::min(std::max(all / p->pace, 0.25f), 8.0f);
    if (e->tiny->own_pitch()) p->pitch_add = std::log(q.pitch); else p->pitch = q.pitch;
    p->pitch_mul = q.denoise / 50.0f;
    p->gain = std::min(q.volume * std::pow(10.0f, who.gain_db / 20.0f), 100.0f);
    p->rate = q.rate;
    p->limit = 1;
    p->hold = q.hold;
    return FN_OK;
  }
  p->pace = e->phonon ? 1.0f : std::min(std::max(all, 0.5f), q.max_pace);          // Phonon has one speed of its own
  p->tempo = std::min(std::max(all / p->pace, 0.25f), 8.0f);
  // the model makes the pitch it can make well; the rest is done to the sound
  p->pitch = q.pitch;
  if (who.pitch.size() > 1) {
    const auto& c = who.pitch;
    const float x = std::min(std::max(q.pitch, c.front().first), c.back().first);
    size_t i = 1;
    while (i + 1 < c.size() && x > c[i].first) ++i;
    const float a = std::log(c[i - 1].first), b = std::log(c[i].first);
    p->pitch_add = c[i - 1].second + (c[i].second - c[i - 1].second) * (std::log(x) - a) / (b - a);
    p->pitch = q.pitch / x;
  }
  // measured by Riad Assoum: from 0 to 100 the vocoder's strength goes to 0.25, and each 1.0 of it takes 14.3 dB away
  p->denoise = 0.25f * q.denoise / 100.0f;
  p->gain = std::min(q.volume * std::pow(10.0f, (who.gain_db + 14.3f * (p->denoise - 0.025f)) / 20.0f), 100.0f);
  p->rate = q.rate;
  p->limit = 1;
  p->hold = q.hold;
  return FN_OK;
}

void fn_cancel(fn_engine* e) { if (e) e->cancel.fetch_add(1, std::memory_order_relaxed); }

fn_status fn_speak(fn_engine* e, const int32_t* ids, int count, const fn_params* p, fn_sound cb, void* user) {
  if (!e) return FN_E_ARG;
  const uint32_t ticket = e->cancel.load(std::memory_order_relaxed);
  std::lock_guard<std::mutex> only_one(e->speaking);
  fn_params q;
  fn_params_init(&q);
  if (p) {
    if (p->size != sizeof q) return fail(e, FN_E_ARG, "wrong parameters");
    q = *p;
  }
  if (!cb || count < 0 || count > 20000 || (count && !ids)) return fail(e, FN_E_ARG, "wrong arguments");
  if (q.speaker < 0 || q.speaker >= e->speakers()) return fail(e, FN_E_ARG, "no such speaker");
  if (!in_range(q.pace, 0.25f, 4.0f) || !in_range(q.pitch_mul, -10.0f, 10.0f) || !in_range(q.pitch_add, -10.0f, 10.0f) ||
      !in_range(q.denoise, 0.0f, 1.0f) || !in_range(q.temperature, -1.0f, 2.0f) || !in_range(q.gain, 0.0f, 100.0f) || !in_range(q.tempo, 0.25f, 8.0f) || !in_range(q.pitch, 0.25f, 4.0f) ||
      (q.rate && (q.rate < 8000 || q.rate > 192000)) || q.hold < 0 || q.hold > 2)
    return fail(e, FN_E_ARG, "a value is out of range");
  bool any = false;
  for (int i = 0; i < count; ++i) {
    if (ids[i] < 0 || ids[i] >= e->tokens()) return fail(e, FN_E_ARG, "a token the voice does not have");
    any |= ids[i] != 0;
  }
  try {
    e->error.clear();
    e->token_samples.assign(size_t(count), 0);
    if (!any) return FN_OK;
    Work w{e->kernels, e->pool.get(), &e->scratch, &e->cancel, ticket};
    if (e->tiny) {
      if (count > e->tiny->longest()) return fail(e, FN_E_ARG, "the text is too long");
      std::vector<float> sound;
      if (!e->tiny->speak({ids, count, q.speaker, q.pace, q.pitch_add, q.pitch_mul, q.seed, q.temperature != 0.0f}, sound, e->token_samples, w)) return FN_STOPPED;
      q.hold = 0;                                             // it is all there already
      Tail tail(cb, user, q, e->rate(), double(sound.size()) / e->rate());
      Sink sink(tail, q.gain, q.trim != 0, e->rate(), int64_t(sound.size()));
      Tone tone(e->people[size_t(q.speaker)].tone, e->rate());
      std::vector<float> x;
      for (size_t at = 0, n; at < sound.size(); at += n) {
        n = std::min(sound.size() - at, size_t(e->rate() / 10));
        x.assign(sound.begin() + ptrdiff_t(at), sound.begin() + ptrdiff_t(at + n));
        tone.run(x);
        if (w.stopped() || !sink.put(x)) return FN_STOPPED;
      }
      return !w.stopped() && sink.end() ? FN_OK : FN_STOPPED;
    }
    if (e->phonon) {
      q.tempo = std::min(std::max(q.tempo * q.pace, 0.25f), 8.0f);
      Tail tail(cb, user, q, e->rate(), double(e->phonon->estimate(ids, count)) / e->rate(), e->phonon.get());
      Sink sink(tail, q.gain, q.trim != 0, e->rate(), e->rate());
      const bool all = e->phonon->speak({ids, count, q.speaker, q.temperature, q.seed}, [&](std::vector<float>& x, bool) { return sink.put(x); }, w);
      return all && !w.stopped() && sink.end() ? FN_OK : FN_STOPPED;
    }
    const Request r{ids, count, q.speaker, q.pace, q.pitch_mul, q.pitch_add, e->held, e->longer, e->least};
    const int frames = e->voice->begin(r, w);
    if (w.stopped()) return FN_STOPPED;
    for (int i = 0; i < count; ++i) e->token_samples[size_t(i)] = e->voice->durations()[size_t(i)] * e->vocoder->hop();
    if (!frames) return FN_OK;
    Tail tail(cb, user, q, e->vocoder->rate(), double(frames) * e->vocoder->hop() / e->vocoder->rate());
    Sink sink(tail, q.gain, q.trim != 0, e->vocoder->rate(), int64_t(frames) * e->vocoder->hop());
    std::vector<float> sound;
    e->vocoder->start(q.denoise);
    e->voice->decode([&](const float* mel, int rows, bool last) {
      const int step = 16;
      for (int a = 0; a < rows; a += step) {
        const int n = std::min(step, rows - a);
        e->vocoder->push(mel + ptrdiff_t(a) * e->vocoder->mels(), n, last && a + n == rows, sound, w);
        if (w.stopped() || !sink.put(sound)) throw stop_now();
      }
    }, w);
    if (w.stopped() || !sink.end()) return FN_STOPPED;
    return FN_OK;
  } catch (const stop_now&) {
    return FN_STOPPED;
  } catch (const std::bad_alloc&) {
    return fail(e, FN_E_MEMORY, "not enough memory");
  } catch (const std::exception& x) {
    return fail(e, FN_E_INTERNAL, x.what());
  } catch (...) {
    return fail(e, FN_E_INTERNAL, "unknown error");
  }
}

int fn_text_words(fn_engine* e, const char* utf8, char* out, size_t size) {
  if (!e || !utf8 || (!out && size)) return FN_E_ARG;
  try {
    const std::string s = e->phonon ? e->phonon->words(utf8) : utf8;
    if (size) { const size_t n = std::min(size - 1, s.size()); std::memcpy(out, s.data(), n); out[n] = 0; }
    return int(std::min<size_t>(s.size(), 0x7FFFFFFF));
  } catch (...) {
    return FN_E_MEMORY;
  }
}

fn_status fn_ready(fn_engine* e, int speaker) {
  if (!e) return FN_E_ARG;
  const uint32_t ticket = e->cancel.load(std::memory_order_relaxed);
  std::lock_guard<std::mutex> only_one(e->speaking);
  if (speaker < 0 || speaker >= e->speakers()) return fail(e, FN_E_ARG, "no such speaker");
  if (!e->phonon && !e->tiny) return FN_OK;
  try {
    Work w{e->kernels, e->pool.get(), &e->scratch, &e->cancel, ticket};
    if (e->tiny) {                                            // a short run that nobody hears: the weights are read, the memory is there
      const int32_t ids[3] = {1, 2, 1};
      std::vector<float> sound;
      std::vector<int32_t> samples;
      return e->tiny->speak({ids, 3, speaker, 1.0f, 0.0f, 1.0f, 0, true}, sound, samples, w) ? FN_OK : FN_STOPPED;
    }
    e->phonon->warm(speaker, w);
    return w.stopped() ? FN_STOPPED : FN_OK;
  } catch (const std::bad_alloc&) {
    return fail(e, FN_E_MEMORY, "not enough memory");
  } catch (const std::exception& x) {
    return fail(e, FN_E_INTERNAL, x.what());
  } catch (...) {
    return fail(e, FN_E_INTERNAL, "unknown error");
  }
}

fn_status fn_hold_letter(fn_engine* e, const char* utf8, float times, float frames) {
  if (!e) return FN_E_ARG;
  std::lock_guard<std::mutex> only_one(e->speaking);
  if (!utf8) { e->held = -1; return FN_OK; }
  if (!in_range(times, 0.5f, 3.0f) || !in_range(frames, 0.0f, 20.0f)) return fail(e, FN_E_ARG, "a value is out of range");
  try {
    const int32_t id = e->front ? e->front->letter(utf8) : -1;
    if (id < 0) return fail(e, FN_E_ARG, "a letter the voice does not have");
    e->held = id; e->longer = times; e->least = frames;
    return FN_OK;
  } catch (...) {
    return fail(e, FN_E_MEMORY, "not enough memory");
  }
}

int fn_guest_width(const fn_engine* e) { return e && e->phonon ? e->phonon->dim() : 0; }

int fn_guest(fn_engine* e, const float* frames, int values, float gain_db) {
  if (!e) return FN_E_ARG;
  std::lock_guard<std::mutex> only_one(e->speaking);
  const int width = fn_guest_width(e);
  if (!width || !frames || values < width || values % width || values / width > 1024 || !in_range(gain_db, -40.0f, 40.0f)) return fail(e, FN_E_ARG, "not a voice for this file");
  // Gradium's voices lie within some 6 of zero (their spread is 0.6 to 0.7); numbers far from that would only make noise
  double power = 0;
  for (int i = 0; i < values; ++i) {
    if (!in_range(frames[i], -100.0f, 100.0f)) return fail(e, FN_E_FILE, "damaged voice");
    power += double(frames[i]) * frames[i];
  }
  if (!(power > 0.001 * values)) return fail(e, FN_E_FILE, "empty voice");
  try {
    const size_t at = size_t(e->phonon->own_speakers());
    fn_engine::Speaker who{gain_db, {}};
    e->people.reserve(at + 1);
    e->phonon->guest(frames, values / width);
    e->people.resize(at);
    e->people.push_back(who);
    return int(at);
  } catch (const std::bad_alloc&) {
    return fail(e, FN_E_MEMORY, "not enough memory");
  } catch (...) {
    return fail(e, FN_E_INTERNAL, "unknown error");
  }
}

int fn_token_samples(const fn_engine* e, int32_t* out, int max) {
  if (!e) return 0;
  const int n = int(e->token_samples.size());
  if (out) for (int i = 0; i < n && i < max; ++i) out[i] = e->token_samples[size_t(i)];
  return n;
}

fn_status fn_verify(const char* path, char* err, size_t err_size) {
  put_error(err, err_size, "");
  if (!path) return FN_E_ARG;
  try {
    ModelFile(path).check_sum();
    return FN_OK;
  } catch (const std::bad_alloc&) {
    put_error(err, err_size, "not enough memory");
    return FN_E_MEMORY;
  } catch (const std::exception& x) {
    put_error(err, err_size, x.what());
  } catch (...) {
    put_error(err, err_size, "unknown error");
  }
  return FN_E_FILE;
}

const char* fn_version(void) { return "1.3.0"; }

}  // extern "C"
