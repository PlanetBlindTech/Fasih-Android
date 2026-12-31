// Phonon models (Gradium): a language model over sound. Given a voice's recorded frames and the text's pieces, a small
// transformer makes one frame of 80 ms after another, each from the ones before it, until it says the text is over; a
// decoder turns each frame into sound at once. The layers are the engine's own; the weights are read from the mapped file.
#pragma once
#include <functional>
#include <memory>
#include <string>
#include <unordered_map>
#include <vector>
#include "layers.h"

namespace fneural {

// A stack of transformer layers that remembers what it has seen.
class Stack {
 public:
  void load(const ModelFile& f, const Kernels& k, const std::string& name, int layers, int c, int heads, int hidden, int context);
  // The next rows, in place. `need`: how many of the last ones are asked for; the others are only remembered, and what is
  // left in their place means nothing (the last layer's work on them would serve nobody).
  void run(float* x, int rows, Work& w, int need = 1 << 30);
  int seen() const { return pos_; }
  void back_to(int pos);                              // forget everything after `pos` (only without a context)
 private:
  struct Layer { LayerNorm n1, n2; Linear qkv, o, f1, f2; Aligned<float> k, v; };
  void room(int rows);
  const Kernels* k_{nullptr};
  int c_{0}, heads_{0}, h_{0}, context_{0}, pos_{0}, first_{0}, have_{0}, cap_{0};   // rows first_ .. first_+have_-1 are kept
  std::vector<std::unique_ptr<Layer>> layers_;
  std::vector<float> freq_, buf_, att_, turn_;
};

class Phonon {
 public:
  Phonon(const ModelFile& f, const Kernels& k);
  int rate() const { return rate_; }
  int speakers() const { return speakers_ + (guest_rows_ > 0 ? 1 : 0); }
  int own_speakers() const { return speakers_; }      // those of the file; the guest, when there is one, comes after them
  // a voice from outside the file: rows of dim() numbers each, as the file's own voices are; the one before it is let go
  void guest(const float* frames, int rows);
  int dim() const { return dim_; }
  int tokens() const { return tokens_; }
  int frame() const { return frame_; }                // samples in one step
  std::vector<int32_t> ids(const std::string& utf8) const;
  std::string words(const std::string& utf8) const;   // numbers, dates, prices, signs... written out, when the rules are built in

  struct Request { const int32_t* ids; int count; int speaker; float temperature; uint32_t seed; };
  // the voice's frames are read once and remembered until another voice is asked for
  void prepare(int speaker, Work& w);
  // says a little that nobody hears, once: the weights are read in, and how long a step takes here is known
  void warm(int speaker, Work& w);
  double step() const { return step_; }               // seconds of work for one frame of sound as seen lately; 0: not known yet
  int estimate(const int32_t* ids, int count) const;  // about how many samples the text will take
  // false from `out`: stop
  bool speak(const Request& r, const std::function<bool(std::vector<float>&, bool last)>& out, Work& w);

 private:
  struct Part { int from, count, words; };
  std::vector<Part> parts(const int32_t* ids, int count) const;
  bool one_s(const int32_t* ids, const Part& p) const; // its last word ends in one s, with no other hiss near it
  void flow(const float* z, const float* noise, float* latent, Work& w);
  void decode(const float* latent, std::vector<float>& out, Work& w);
  void start_sound();
  void embed(int32_t id, float* y) const;

  const ModelFile& f_;
  const Kernels* k_;
  int rate_, speakers_, tokens_, dim_, latent_, flow_, up_, d_dim_, frame_{0}, first_kernel_, last_kernel_, res_kernel_;
  float end_at_, own_temperature_;
  Stack lm_, dec_;
  Linear in_, eos_, fc_, fi_, fa_, fo_, dq_, c0_, c1_;
  LayerNorm on_, plain_;
  struct FlowBlock { LayerNorm n; Linear a, f1, f2; };
  std::vector<std::unique_ptr<FlowBlock>> flow_blocks_;
  struct Stage { Linear up, a, b; int ratio, in, out; Rows before, inner; };
  std::vector<std::unique_ptr<Stage>> stages_;
  std::vector<float> bos_, up_w_, hold_, d_x_, d_row_, x_, z_, y_, ada_, h_, g_, piece_score_;
  Rows in0_, last_;
  std::unique_ptr<Pool> one_, crew_;
  std::vector<Scratch> d_scratch_;
  int voice_{-1}, voice_rows_{0}, coming_{-1};         // coming_: the voice whose frames are being read
  double step_{0};
  int64_t steps_{0};
  std::vector<float> guest_;
  int guest_rows_{0};
  std::vector<std::string> pieces_;
  std::unordered_map<std::string, int32_t> piece_of_;
  size_t longest_{0};
  float unknown_{0};
  bool apart_{false};
  std::string lang_;
  int32_t bytes_[256];
  std::vector<uint8_t> kind_;                          // of each piece: 1 starts a word, 2 ends a sentence, 4 is a comma
  std::vector<std::pair<std::string, std::string>> instead_;
  std::unordered_map<std::string, std::string> alone_;
};

}  // namespace fneural
