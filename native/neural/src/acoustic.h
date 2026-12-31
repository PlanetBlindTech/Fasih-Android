// The voice models: token ids in, mel frames out, in pieces when the model allows it.
#pragma once
#include <functional>
#include "layers.h"
namespace fneural {
struct Request {
  const int32_t* ids;
  int count;
  int speaker;
  float pace, pitch_mul, pitch_add;
  int32_t held{-1};                          // this token lasts `longer` times as long, and at least `least` frames
  float longer{1.0f}, least{0.0f};
};
class Acoustic {
 public:
  Acoustic(const ModelFile& f, const Kernels& k);
  int tokens() const { return tokens_; }
  int speakers() const { return speakers_; }
  int mels() const { return mels_; }
  // reads the text and decides how long each token lasts; returns the number of frames
  int begin(const Request& r, Work& w);
  const std::vector<int>& durations() const { return frames_; }
  // gives all the frames to `mel(rows, count, last)` piece by piece
  void decode(const std::function<void(const float*, int, bool)>& mel, Work& w);
 private:
  void expand(int n, float* out);
  bool mixer_;
  int tokens_, speakers_, mels_, c_, max_frames_;
  std::vector<float> emb_, spk_, freq_;
  std::vector<std::unique_ptr<MixerBlock>> enc_, dec_;
  std::vector<std::unique_ptr<AttentionBlock>> aenc_, adec_;
  LayerNorm enc_norm_, dec_norm_;
  Predictor dur_, pitch_, energy_;
  bool has_energy_;
  std::vector<float> pw_, pb_, ew_, eb_;     // the pitch and energy of the tokens around -> added to the token
  Linear proj_;
  std::vector<float> x_, mask_, y_, mel_;
  std::vector<int> frames_;
  std::vector<Rows> rows_;
  int total_{0}, at_token_{0}, at_frame_{0};
  void add_curve(const std::vector<float>& v, const std::vector<float>& w, const std::vector<float>& b);
  void positions(float* x, int rows, const std::vector<float>& mask);
};
}  // namespace fneural
