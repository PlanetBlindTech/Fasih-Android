// From the vocoder's sound to the sound that is heard: how fast, how high, at which rate, how loud. Works piece by piece.
//   Stretch   speed without a change of pitch (WSOLA), for what is beyond the model's own clear range
//   Resample  any ratio, with a windowed sinc: the output rate, and the part of the pitch the model does not make itself
//   Limiter   looks 10 ms ahead, so that a peak is brought down smoothly and the wave is never cut
#pragma once
#include <cstddef>
#include <cstdint>
#include <utility>
#include <vector>
namespace fneural {

class Stretch {
 public:
  Stretch(double tempo, int rate);                     // tempo 2: twice as fast
  void push(const float* x, size_t n, bool last, std::vector<float>& out);
 private:
  float at(int64_t i) const { i -= base_; return i >= 0 && i < int64_t(in_.size()) ? in_[size_t(i)] : 0.0f; }
  int64_t best_near(int64_t nominal);
  double tempo_;
  int n_, hop_, reach_;
  std::vector<float> window_, sum_, in_, want_, near_;
  int64_t base_{0}, frame_{0}, before_{-1}, total_{0};
};

class Resample {
 public:
  Resample(double step);                               // how far the input moves for each sample of the output
  void push(const float* x, size_t n, bool last, std::vector<float>& out);
 private:
  static const int kPhases = 256;
  double step_;
  int half_;
  std::vector<float> table_, in_;
  int64_t base_{0}, total_{0}, made_{0};
};

class Limiter {
 public:
  Limiter(int rate, float top);
  void push(const float* x, size_t n, bool last, std::vector<float>& out);
 private:
  float top_;
  size_t ahead_;
  double gain_{1.0}, down_, up_;
  std::vector<float> ring_;
  std::vector<std::pair<int64_t, float>> low_;         // the smallest gains still ahead, in order
  size_t first_{0};
  int64_t in_{0}, out_{0};
};

}  // namespace fneural
