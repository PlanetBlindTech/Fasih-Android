// Tiny Voca models (github.com/n4ze3m/tiny-voca and the voices people made with it): a list of sounds in, a sentence's sound
// out. Each voice file brings, beside its weights, a short program written on the computer from the published model: some
// large steps (a transformer block, a pulse train, a short-time Fourier transform...) and small ones on arrays. So every
// model of the family runs, whatever its author changed in it, and nothing in this file knows any model by name.
#pragma once
#include <functional>
#include <memory>
#include <string>
#include <vector>
#include "layers.h"

namespace fneural {

class Tiny {
 public:
  Tiny(const ModelFile& f, const Kernels& k);
  ~Tiny();
  int rate() const { return rate_; }
  int speakers() const { return speakers_; }
  int tokens() const { return levels_ * tokens_; }     // a token's stress, 0 to 2 (more in a voice of many languages), is part of its number: token + stress * tokens
  int hop() const { return hop_; }
  bool own_pitch() const { return own_pitch_; }        // the model makes other pitches itself
  int longest() const { return longest_; }             // tokens in one go
  struct Request { const int32_t* ids; int count; int speaker; float speed, shift, range; uint32_t seed; bool noise; };
  // The sound of the whole text, and how many samples each token lasts; false when it was stopped.
  bool speak(const Request& r, std::vector<float>& sound, std::vector<int32_t>& samples, Work& w);

 private:
  struct Program;
  std::unique_ptr<Program> p_;
  int rate_, speakers_, tokens_, levels_, hop_, longest_;
  bool own_pitch_;
};

}  // namespace fneural
