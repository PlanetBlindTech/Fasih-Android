// Vocos: mel frames in, sound out, in pieces, with exactly the sound the whole sentence would give at once.
#pragma once
#include "fft.h"
#include "layers.h"
namespace fneural {
class Vocoder {
 public:
  Vocoder(const ModelFile& f, const Kernels& k);
  int rate() const { return rate_; }
  int hop() const { return hop_; }
  int mels() const { return mels_; }
  void start(float denoise);
  // appends the samples that are final to `out`; `last`: these are the last frames
  void push(const float* mel, int rows, bool last, std::vector<float>& out, Work& w);
 private:
  struct Block { DwConv dw; LayerNorm norm; Linear f1, f2; std::vector<float> gamma; Rows in; };
  void block(Block& b, bool last, Rows& out, Work& w);
  void head(Rows& x, std::vector<float>& out, Work& w);
  const Kernels* k_;
  int rate_, hop_, mels_, c_, nfft_, bins_, near_;   // near_: frames on each side that the first layer reads
  Linear embed_, head_;
  LayerNorm norm0_, norm1_;
  std::vector<std::unique_ptr<Block>> blocks_;
  Rows in_, end_;
  std::vector<float> noise_, floor_, window_, spec_, sum_, frame_, re_, im_, mag_;
  InverseRealFft fft_;
  int skip_{0};
};
}  // namespace fneural
