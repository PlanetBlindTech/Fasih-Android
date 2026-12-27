#include "shape.h"
#include <algorithm>
#include <cmath>
namespace fneural {
static const double kPi = 3.14159265358979323846;

// 30 ms frames, half over each other; each is taken within 8 ms of its place, where it best goes on from the one before
Stretch::Stretch(double tempo, int rate) : tempo_(tempo), n_(int(rate * 0.030) & ~1), hop_(n_ / 2), reach_(int(rate * 0.008) & ~1) {
  window_.resize(size_t(n_));
  sum_.assign(size_t(n_), 0.0f);
  for (int i = 0; i < n_; ++i) window_[size_t(i)] = float(0.5 - 0.5 * std::cos(2 * kPi * i / n_));
}

int64_t Stretch::best_near(int64_t nominal) {
  const size_t half = size_t(n_ / 2), span = size_t(reach_) + half + 1;
  const int64_t next = before_ + hop_;                 // what would follow the frame before, had nothing changed
  // every other sample is enough to compare by
  want_.resize(half);
  near_.resize(span);
  for (size_t i = 0; i < half; ++i) want_[i] = at(next + 2 * int64_t(i));
  for (size_t i = 0; i < span; ++i) near_[i] = at(nominal - reach_ + 2 * int64_t(i));
  size_t best = size_t(reach_) / 2;
  float top = -1e30f;
  for (size_t d = 0; d <= size_t(reach_); ++d) {
    if (nominal - reach_ + 2 * int64_t(d) < base_) continue;
    float dot[4] = {0, 0, 0, 0}, power[4] = {1e-6f, 0, 0, 0};
    const float *w = want_.data(), *v = near_.data() + d;
    for (size_t i = 0; i + 4 <= half; i += 4)
      for (size_t k = 0; k < 4; ++k) { dot[k] += w[i + k] * v[i + k]; power[k] += v[i + k] * v[i + k]; }
    const float score = (dot[0] + dot[1] + dot[2] + dot[3]) / std::sqrt(power[0] + power[1] + power[2] + power[3]);
    if (score > top) { top = score; best = d; }
  }
  // then to the sample
  const int64_t c = nominal - reach_ + 2 * int64_t(best);
  int64_t found = c;
  top = -1e30f;
  for (int64_t d = c - 1; d <= c + 1; ++d) {
    if (d < base_) continue;
    float dot = 0, power = 1e-6f;
    for (int i = 0; i < n_; ++i) { const float v = at(d + i); dot += at(next + i) * v; power += v * v; }
    if (dot / std::sqrt(power) > top) { top = dot / std::sqrt(power); found = d; }
  }
  return found;
}

void Stretch::push(const float* x, size_t n, bool last, std::vector<float>& out) {
  if (n) in_.insert(in_.end(), x, x + n);
  total_ += int64_t(n);
  for (;;) {
    const int64_t nominal = int64_t(double(frame_) * hop_ * tempo_);
    if (last ? nominal >= total_ : std::max(nominal + reach_ + 2, before_ + hop_) + n_ > total_) break;
    const int64_t from = before_ < 0 ? 0 : best_near(nominal);
    for (int i = 0; i < n_; ++i) sum_[size_t(i)] += (before_ < 0 && i < hop_ ? 1.0f : window_[size_t(i)]) * at(from + i);
    out.insert(out.end(), sum_.begin(), sum_.begin() + hop_);
    std::copy(sum_.begin() + hop_, sum_.end(), sum_.begin());
    std::fill(sum_.begin() + hop_, sum_.end(), 0.0f);
    before_ = from;
    ++frame_;
    const int64_t keep = std::min(before_ + hop_, int64_t(double(frame_) * hop_ * tempo_) - reach_ - 2);
    if (keep > base_) {
      const int64_t gone = std::min(keep - base_, int64_t(in_.size()));
      in_.erase(in_.begin(), in_.begin() + ptrdiff_t(gone));
      base_ += gone;
    }
  }
  if (last) out.insert(out.end(), sum_.begin(), sum_.begin() + hop_);
}

Resample::Resample(double step) : step_(step) {
  const double cut = 0.97 * std::min(1.0, 1.0 / step);           // of the input's half rate: nothing folds back
  half_ = int(std::ceil(24.0 / cut));
  table_.resize(size_t(kPhases + 1) * size_t(2 * half_));
  for (int p = 0; p <= kPhases; ++p) {
    float* t = table_.data() + size_t(p) * size_t(2 * half_);
    double sum = 0;
    for (int k = 0; k < 2 * half_; ++k) {
      const double d = double(k - half_ + 1) - double(p) / kPhases, a = kPi * d * cut, w = d / half_;
      const double v = std::fabs(w) >= 1 ? 0 : (std::fabs(a) < 1e-9 ? 1 : std::sin(a) / a) * (0.42 + 0.5 * std::cos(kPi * w) + 0.08 * std::cos(2 * kPi * w));
      t[k] = float(v);
      sum += v;
    }
    for (int k = 0; k < 2 * half_; ++k) t[k] = float(t[k] / sum);
  }
}

void Resample::push(const float* x, size_t n, bool last, std::vector<float>& out) {
  if (!base_ && !total_) { in_.assign(size_t(half_), 0.0f); base_ = -half_; }
  if (n) in_.insert(in_.end(), x, x + n);
  total_ += int64_t(n);
  if (last) in_.insert(in_.end(), size_t(half_ + 1), 0.0f);
  const int64_t have = base_ + int64_t(in_.size());
  for (;; ++made_) {
    const double at = double(made_) * step_;
    const int64_t i = int64_t(at);
    if (last ? i >= total_ : i + half_ >= have) break;
    const double f = (at - double(i)) * kPhases;
    const int p = int(f);
    const float m = float(f - p);
    const float *a = table_.data() + size_t(p) * size_t(2 * half_), *b = a + 2 * half_, *s = in_.data() + (i - half_ + 1 - base_);
    float u = 0, v = 0;
    for (int k = 0; k < 2 * half_; ++k) { u += a[k] * s[k]; v += b[k] * s[k]; }
    out.push_back(u + (v - u) * m);
  }
  const int64_t keep = int64_t(double(made_) * step_) - half_ + 1;
  if (keep > base_) {
    const int64_t gone = std::min(keep - base_, int64_t(in_.size()));
    in_.erase(in_.begin(), in_.begin() + ptrdiff_t(gone));
    base_ += gone;
  }
}

Limiter::Limiter(int rate, float top) : top_(top), ahead_(size_t(rate / 100)) {
  down_ = 1.0 - std::exp(-4.0 / double(ahead_));       // about 2.5 ms: down before the peak, without a step
  up_ = 1.0 - std::exp(-1.0 / (rate * 0.08));
}

void Limiter::push(const float* x, size_t n, bool last, std::vector<float>& out) {
  auto give = [&]() {
    while (first_ < low_.size() && low_[first_].first < out_) ++first_;
    const double want = first_ < low_.size() ? low_[first_].second : 1.0;
    gain_ += (want - gain_) * (want < gain_ ? down_ : up_);
    const float v = ring_[size_t(out_ % int64_t(ahead_))] * float(gain_);
    out.push_back(std::min(std::max(v, -top_), top_));
    ++out_;
  };
  if (ring_.empty()) ring_.assign(ahead_, 0.0f);
  for (size_t i = 0; i < n; ++i) {
    if (in_ - out_ == int64_t(ahead_)) give();
    const float a = std::fabs(x[i]), g = a > top_ ? top_ / a : 1.0f;
    if (g < 1.0f) {
      while (low_.size() > first_ && low_.back().second >= g) low_.pop_back();
      if (first_ > 1024) { low_.erase(low_.begin(), low_.begin() + ptrdiff_t(first_)); first_ = 0; }
      low_.emplace_back(in_, g);
    }
    ring_[size_t(in_ % int64_t(ahead_))] = x[i];
    ++in_;
  }
  if (last) while (out_ < in_) give();
}

}  // namespace fneural
