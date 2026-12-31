#include "acoustic.h"
#include <algorithm>
#include <cmath>
#include <cstring>
namespace fneural {

static int odd(const ModelFile& f, const char* key, int def) {
  const int n = f.integer(key, 1, 255, def);
  if (n % 2 == 0) throw file_error(f.path() + ": wrong value " + key);
  return n;
}
static int width_of(const ModelFile& f, const char* name) {
  const int n = f.tensor(name).dim[0];
  if (n < 1 || n > 255 || n % 2 == 0) throw file_error(f.path() + ": wrong shape of " + name);
  return n;
}

Acoustic::Acoustic(const ModelFile& f, const Kernels& k) {
  const char* arch = f.text("arch");
  if (!arch || (std::strcmp(arch, "mixer") && std::strcmp(arch, "fastpitch"))) throw file_error(f.path() + ": not a voice model");
  mixer_ = !std::strcmp(arch, "mixer");
  tokens_ = f.integer("tokens", 1, 65536);
  speakers_ = f.integer("speakers", 1, 4096);
  mels_ = f.integer("mels", 1, 512);
  c_ = f.integer("channels", 1, 4096);
  max_frames_ = f.integer("max_frames", 1, 100000, 1000);
  const int ne = f.integer("encoder_blocks", 1, 64), nd = f.integer("decoder_blocks", 1, 64), ph = f.integer("predictor_hidden", 1, 4096);
  emb_ = f.floats("emb", tokens_, c_);
  spk_ = f.floats("spk", speakers_, c_);
  if (mixer_) {
    for (int i = 0; i < ne; ++i) { enc_.emplace_back(new MixerBlock); enc_.back()->load(f, k, "enc" + std::to_string(i), c_); }
    for (int i = 0; i < nd; ++i) { dec_.emplace_back(new MixerBlock); dec_.back()->load(f, k, "dec" + std::to_string(i), c_); }
    enc_norm_.load(f, k, "enc.norm", c_, 1e-5f);
    dec_norm_.load(f, k, "dec.norm", c_, 1e-5f);
    rows_.resize(size_t(nd) + 1);
    for (Rows& r : rows_) r.setup(c_);
  } else {
    if (c_ % 2) throw file_error(f.path() + ": wrong value channels");
    const int h = f.integer("hidden", 1, 16384), head = f.integer("head", 1, 1024), hs = f.integer("heads", 1, 64, 1), wd = odd(f, "ff_kernel", 3);
    for (int i = 0; i < ne; ++i) { aenc_.emplace_back(new AttentionBlock); aenc_.back()->load(f, k, "enc" + std::to_string(i), c_, h, hs, head, wd); }
    for (int i = 0; i < nd; ++i) { adec_.emplace_back(new AttentionBlock); adec_.back()->load(f, k, "dec" + std::to_string(i), c_, h, hs, head, wd); }
    freq_ = f.floats("freq", c_ / 2);
  }
  const int pl = f.integer("predictor_layers", 1, 16, 2), pk = odd(f, "predictor_kernel", 3);
  dur_.load(f, k, "dur", c_, ph, pl, pk);
  pitch_.load(f, k, "pitch", c_, ph, pl, pk);
  has_energy_ = f.has("energy.c1.w");
  pw_ = f.floats("pitch.emb.w", width_of(f, "pitch.emb.w"), c_);
  pb_ = f.floats("pitch.emb.b", c_);
  if (has_energy_) {
    energy_.load(f, k, "energy", c_, ph, pl, pk);
    ew_ = f.floats("energy.emb.w", width_of(f, "energy.emb.w"), c_);
    eb_ = f.floats("energy.emb.b", c_);
  }
  proj_.load(f, k, "proj", c_, mels_);
}

void Acoustic::add_curve(const std::vector<float>& v, const std::vector<float>& w, const std::vector<float>& b) {
  const size_t C = size_t(c_), K = w.size() / C;
  const ptrdiff_t n = ptrdiff_t(v.size()), half = ptrdiff_t(K / 2);
  for (ptrdiff_t t = 0; t < n; ++t) {
    float* x = x_.data() + size_t(t) * C;
    for (size_t k = 0; k < K; ++k) {
      const ptrdiff_t at = t + ptrdiff_t(k) - half;
      if (at < 0 || at >= n) continue;
      const float q = v[size_t(at)];
      for (size_t c = 0; c < C; ++c) x[c] += q * w[k * C + c];
    }
    for (size_t c = 0; c < C; ++c) x[c] += b[c];
  }
}

void Acoustic::positions(float* x, int rows, const std::vector<float>& mask) {
  const size_t h = freq_.size();
  for (int t = 0; t < rows; ++t) {
    if (mask[size_t(t)] == 0.0f) continue;
    float* r = x + ptrdiff_t(t) * c_;
    for (size_t i = 0; i < h; ++i) {
      const float a = float(t) * freq_[i];
      r[i] += std::sin(a);
      r[h + i] += std::cos(a);
    }
  }
}

int Acoustic::begin(const Request& r, Work& w) {
  const size_t n = size_t(r.count), C = size_t(c_);
  x_.resize(n * C);
  mask_.resize(n);
  const float* s = spk_.data() + size_t(r.speaker) * C;
  for (size_t t = 0; t < n; ++t) {
    const float* e = emb_.data() + size_t(r.ids[t]) * C;
    mask_[t] = r.ids[t] ? 1.0f : 0.0f;
    std::copy(e, e + C, x_.data() + t * C);
  }
  if (!mixer_) positions(x_.data(), r.count, mask_);
  for (size_t t = 0; t < n; ++t)
    for (size_t c = 0; c < C; ++c) {
      float& v = x_[t * C + c];
      v += s[c];
      if (mixer_) v *= mask_[t];
    }
  for (auto& b : enc_) { if (w.stopped()) return 0; b->run(x_.data(), r.count, mask_, w); }
  for (auto& b : aenc_) { if (w.stopped()) return 0; b->run(x_.data(), r.count, mask_, w); }
  if (mixer_) enc_norm_.run(x_.data(), x_.data(), r.count);
  std::vector<float> d, p;
  dur_.run(x_.data(), r.count, mask_, d, w);
  pitch_.run(x_.data(), r.count, mask_, p, w);
  for (float& v : p) v = v * r.pitch_mul + r.pitch_add;
  add_curve(p, pw_, pb_);
  if (has_energy_) {
    energy_.run(x_.data(), r.count, mask_, p, w);
    add_curve(p, ew_, eb_);
  }
  frames_.resize(n);
  total_ = 0;
  for (size_t t = 0; t < n; ++t) {
    float v = std::min(std::max(std::exp(std::min(d[t], 20.0f)) - 1.0f, 0.0f), float(max_frames_)) / r.pace;
    if (r.ids[t] == r.held) v = std::max(v * r.longer, r.least / r.pace);
    if (!(v >= 0.0f)) v = 0.0f;                                   // not a number
    frames_[t] = mask_[t] != 0.0f ? int(std::floor(v + 0.5f)) : 0;
    total_ += frames_[t];
  }
  at_token_ = at_frame_ = 0;
  return total_;
}

// the next n frames: each token's row, as many times as it lasts
void Acoustic::expand(int n, float* out) {
  while (n > 0) {
    while (at_frame_ >= frames_[size_t(at_token_)]) { ++at_token_; at_frame_ = 0; }
    const float* x = x_.data() + size_t(at_token_) * size_t(c_);
    std::copy(x, x + c_, out);
    out += c_;
    ++at_frame_;
    --n;
  }
}

void Acoustic::decode(const std::function<void(const float*, int, bool)>& mel, Work& w) {
  const int T = total_;
  if (!mixer_) {
    // attention looks at the whole sentence, so all the frames are made first
    y_.resize(size_t(T) * size_t(c_));
    expand(T, y_.data());
    const std::vector<float> ones(size_t(T), 1.0f);
    positions(y_.data(), T, ones);
    for (auto& b : adec_) { if (w.stopped()) return; b->run(y_.data(), T, ones, w); }
    const int step = 32;
    mel_.resize(size_t(step) * size_t(mels_));
    for (int t = 0; t < T; t += step) {
      const int n = std::min(step, T - t);
      if (w.stopped()) return;
      proj_.run(y_.data() + size_t(t) * size_t(c_), c_, n, mel_.data(), (*w.scratch)[0]);
      mel(mel_.data(), n, t + n == T);
    }
    return;
  }
  for (Rows& r : rows_) r.clear();
  for (auto& b : dec_) b->start();
  const size_t D = dec_.size();
  const int step = 32;
  int sent = 0;
  for (int t = 0; t < T;) {
    const int n = std::min(step, T - t);
    expand(n, rows_[0].add(n));
    t += n;
    for (size_t i = 0; i < D; ++i) {
      if (w.stopped()) return;
      dec_[i]->push(rows_[i].row(0), rows_[i].count(), t == T, rows_[i + 1], w);
      rows_[i].drop(rows_[i].count());
    }
    Rows& e = rows_[D];
    while (e.count() > 0) {
      const int m = std::min(step, e.count());
      if (w.stopped()) return;
      y_.resize(size_t(step) * size_t(c_));
      mel_.resize(size_t(step) * size_t(mels_));
      dec_norm_.run(e.row(0), y_.data(), m);
      proj_.run(y_.data(), c_, m, mel_.data(), (*w.scratch)[0]);
      e.drop(m);
      sent += m;
      mel(mel_.data(), m, sent == T);
    }
  }
}

}  // namespace fneural
