// A reader of Hebrew letters (renikud-plus, github.com/thewh1teagle/renikud, CC BY 4.0, in the voice files that need it): which
// consonant each letter is, which vowel follows it, and how likely it is to be the stressed one. A small transformer that sees
// the whole sentence: root-mean-square norms, attention with turned positions, gated layers.
#pragma once
#include <memory>
#include <vector>
#include "layers.h"

namespace fneural {

class Letters {
 public:
  Letters(const ModelFile& f, const Kernels& k);                       // the tensors "le.*" and the values "letters.*"
  int width() const { return kinds_[0] + kinds_[1] + kinds_[2]; }      // numbers for each letter: consonants, vowels, stress
  int longest() const { return 4096; }
  // false when it was stopped
  bool run(const int32_t* ids, int count, float* out, Work& w) const;
  int alphabet() const { return alphabet_; }

 private:
  struct Layer { std::vector<float> n1, n2; Linear qkv, o, f1, f2; };
  void norm(const float* x, const std::vector<float>& g, float* y) const;
  const Kernels* k_;
  int alphabet_, c_, heads_, wide_, kinds_[3];
  std::vector<float> table_, last_;
  std::vector<std::unique_ptr<Layer>> layers_;
  Linear head_[3];
};

}  // namespace fneural
