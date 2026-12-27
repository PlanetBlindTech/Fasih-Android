// Inverse real Fourier transform of a power-of-two size, scaled by 1/N.
#pragma once
#include <vector>
namespace fneural {
class InverseRealFft {
 public:
  explicit InverseRealFft(int n);
  // re, im: n/2+1 values (changed); out: n values
  void run(float* re, float* im, float* out);
 private:
  int n_, m_;
  std::vector<float> cr_, ci_;       // the twiddles of every stage, one after another
  std::vector<float> wr_, wi_;       // the split between the halves
  std::vector<float> ar_, ai_, br_, bi_;
};
}  // namespace fneural
