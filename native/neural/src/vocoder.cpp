#include "vocoder.h"
#include <algorithm>
#include <cmath>
namespace fneural {

static int power_of_two(const ModelFile& f, const char* key) {
  const int n = f.integer(key, 64, 8192);
  if (n & (n - 1)) throw file_error(f.path() + ": wrong value " + key);
  return n;
}

Vocoder::Vocoder(const ModelFile& f, const Kernels& k)
    : k_(&k), rate_(f.integer("rate", 8000, 96000)), hop_(f.integer("hop", 16, 4096)), mels_(f.integer("mels", 1, 512)),
      c_(f.integer("channels", 1, 4096)), nfft_(power_of_two(f, "nfft")), bins_(nfft_ / 2 + 1), near_(f.integer("embed_kernel", 1, 255, 7) / 2), fft_(nfft_) {
  if (hop_ > nfft_ / 2) throw file_error(f.path() + ": wrong value hop");
  embed_.load(f, k, "embed", (2 * near_ + 1) * mels_, c_);
  norm0_.load(f, k, "norm0", c_, 1e-6f);
  const int n = f.integer("blocks", 1, 64), h = f.integer("hidden", 1, 16384);
  for (int i = 0; i < n; ++i) {
    std::unique_ptr<Block> b(new Block);
    const std::string p = "b" + std::to_string(i);
    b->dw.load(f, k, p + ".dw", c_);
    b->norm.load(f, k, p + ".n", c_, 1e-6f);
    b->f1.load(f, k, p + ".f1", c_, h);
    b->f2.load(f, k, p + ".f2", h, c_);
    b->gamma = f.floats(p + ".gamma", c_);
    b->in.setup(c_);
    blocks_.push_back(std::move(b));
  }
  norm1_.load(f, k, "norm1", c_, 1e-6f);
  head_.load(f, k, "head", c_, 2 * bins_);
  noise_ = f.floats("noise", bins_);
  in_.setup(mels_);
  end_.setup(c_);
  window_.resize(size_t(nfft_));
  double power = 0;                                               // of the overlapping windows
  for (int i = 0; i < nfft_; ++i) {
    const double v = 0.5 - 0.5 * std::cos(2 * 3.14159265358979323846 * i / nfft_);
    window_[size_t(i)] = float(v);
    power += v * v;
  }
  const float g = float(double(hop_) / power);
  for (float& v : window_) v *= g;
  frame_.resize(size_t(nfft_));
  re_.resize(size_t(bins_)); im_.resize(size_t(bins_)); mag_.resize(size_t(bins_));
}

void Vocoder::start(float denoise) {
  in_.clear(); end_.clear();
  in_.add_zero(near_);
  for (auto& b : blocks_) { b->in.clear(); b->in.add_zero(b->dw.width() / 2); }
  sum_.assign(size_t(nfft_), 0.0f);
  skip_ = nfft_ / 2;                                              // the first frame is centred on the start of the sound
  floor_ = noise_;
  for (float& v : floor_) v *= denoise;
}

void Vocoder::block(Block& b, bool last, Rows& out, Work& w) {
  const int K = b.dw.width();
  if (last) b.in.add_zero(K / 2);
  const int n = b.in.count() - (K - 1);
  if (n <= 0) return;
  const float* x = b.in.row(0);
  float* y = out.add(n);
  w.pool->rows(n, 8, [&](int a, int e, int id) {
    if (w.stopped()) return;
    Scratch& s = (*w.scratch)[size_t(id)];
    const int m = e - a, h = b.f1.out();
    const size_t room = size_t(m) * size_t(std::max(c_, h));
    s.a.at_least(room);
    s.b.at_least(room);
    b.dw.run(x + ptrdiff_t(a) * c_, m, s.b.data());
    b.norm.run(s.b.data(), s.a.data(), m);
    b.f1.run(s.a.data(), c_, m, s.b.data(), s);
    k_->gelu(s.b.data(), m * h);
    b.f2.run(s.b.data(), h, m, s.a.data(), s);
    for (int t = 0; t < m; ++t)
      k_->mul_add(s.a.data() + ptrdiff_t(t) * c_, b.gamma.data(), x + ptrdiff_t(a + t + K / 2) * c_, y + ptrdiff_t(a + t) * c_, c_);
  });
  b.in.drop(n);
}

void Vocoder::head(Rows& x, std::vector<float>& out, Work& w) {
  const int n = x.count();
  if (!n) return;
  const size_t W = size_t(2 * bins_);
  if (spec_.size() < size_t(n) * W) spec_.resize(size_t(n) * W);
  w.pool->rows(n, 8, [&](int a, int e, int id) {
    if (w.stopped()) return;
    Scratch& s = (*w.scratch)[size_t(id)];
    s.a.at_least(size_t(e - a) * size_t(c_));
    norm1_.run(x.row(a), s.a.data(), e - a);
    head_.run(s.a.data(), c_, e - a, spec_.data() + size_t(a) * W, s);
  });
  x.drop(n);
  if (w.stopped()) return;
  for (int t = 0; t < n; ++t) {
    const float* p = spec_.data() + size_t(t) * W;
    std::copy(p, p + bins_, mag_.data());
    k_->exp(mag_.data(), bins_);
    for (size_t i = 0; i < size_t(bins_); ++i) mag_[i] = std::min(100.0f, std::max(0.0f, mag_[i] - floor_[i]));
    k_->polar(mag_.data(), p + bins_, re_.data(), im_.data(), bins_);
    fft_.run(re_.data(), im_.data(), frame_.data());
    const size_t N = size_t(nfft_), H = size_t(hop_);
    for (size_t i = 0; i < N; ++i) sum_[i] += frame_[i] * window_[i];
    // the first hop samples get nothing more
    const size_t cut = std::min(size_t(skip_), H);
    out.insert(out.end(), sum_.begin() + ptrdiff_t(cut), sum_.begin() + ptrdiff_t(H));
    skip_ -= int(cut);
    std::copy(sum_.begin() + ptrdiff_t(H), sum_.end(), sum_.begin());
    std::fill(sum_.end() - ptrdiff_t(H), sum_.end(), 0.0f);
  }
}

void Vocoder::push(const float* mel, int rows, bool last, std::vector<float>& out, Work& w) {
  if (rows > 0) std::copy(mel, mel + ptrdiff_t(rows) * mels_, in_.add(rows));
  if (last) in_.add_zero(near_);
  const int n = in_.count() - 2 * near_;
  if (n > 0) {
    float* y = blocks_[0]->in.add(n);
    w.pool->rows(n, 8, [&](int a, int e, int id) {
      if (w.stopped()) return;
      Scratch& s = (*w.scratch)[size_t(id)];
      s.a.at_least(size_t(e - a) * size_t(c_));
      embed_.run(in_.row(a), mels_, e - a, s.a.data(), s);
      norm0_.run(s.a.data(), y + ptrdiff_t(a) * c_, e - a);
    });
    in_.drop(n);
  }
  for (size_t i = 0; i < blocks_.size(); ++i) {
    if (w.stopped()) return;
    block(*blocks_[i], last, i + 1 < blocks_.size() ? blocks_[i + 1]->in : end_, w);
  }
  if (w.stopped()) return;
  head(end_, out, w);
  if (last && !w.stopped()) {                                     // what is left of the last window
    const size_t cut = std::min(size_t(skip_), sum_.size() - size_t(hop_));
    out.insert(out.end(), sum_.begin() + ptrdiff_t(cut), sum_.end() - ptrdiff_t(hop_));
  }
}

}  // namespace fneural
