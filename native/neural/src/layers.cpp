#include "layers.h"
#include <algorithm>
#include <cmath>
#include <limits>

namespace fneural {

float* Rows::add(int n) {
  const size_t c = size_t(cols_);
  if ((size_t(from_) + size_t(n_) + size_t(n)) * c > d_.size()) {
    if (from_) {                                                      // first use the room at the front
      std::memmove(d_.data(), d_.data() + size_t(from_) * c, sizeof(float) * size_t(n_) * c);
      from_ = 0;
    }
    const size_t need = (size_t(n_) + size_t(n)) * c;
    if (need > d_.size()) d_.resize(need + need / 2);
  }
  float* p = d_.data() + (size_t(from_) + size_t(n_)) * c;
  n_ += n;
  return p;
}

// ---------------------------------------------------------------- Linear

void Linear::load(const ModelFile& f, const Kernels& k, const std::string& name, int in, int out) {
  k_ = &k; in_ = in; out_ = out;
  if (f.has(name + ".m")) {                                           // already in the kernels' order: read where it lies
    const Tensor& p = f.tensor(name + ".m");
    if (p.type == DType::i8 || p.nd != 3 || p.dim[0] != (out + 7) / 8 || p.dim[1] != in || p.dim[2] != 8)
      throw file_error(f.path() + ": wrong shape of " + name);
    panels_ = p.data;
    half_ = p.type == DType::f16;
    if (!half_ && !fine_ && k.hgemm && k.halves) {                    // the product rounds them to 16 bits each time: once is enough
      own_.reset(p.count);
      for (size_t i = 0; i < p.count; i += size_t(in) * 8)
        k.hpack(1, int(std::min(size_t(in) * 8, p.count - i)), reinterpret_cast<const float*>(p.data) + i, 0, own_.data() + i);
      panels_ = reinterpret_cast<const uint8_t*>(own_.data());
      half_ = true;
      f.release(p);
    }
    bias_.reset(size_t(p.dim[0]) * 8);
    if (f.has(name + ".b")) { const std::vector<float> b = f.floats(name + ".b", out); std::copy(b.begin(), b.end(), bias_.data()); }
    return;
  }
  const Tensor& t = f.tensor(name + ".w");
  if (t.nd != 2 || t.dim[0] != in || t.dim[1] != out) throw file_error(f.path() + ": wrong shape of " + name);
  q_ = t.type == DType::i8;
  const int nr = q_ ? k.qnr : k.nr;
  const size_t full = size_t((out + nr - 1) / nr) * size_t(nr);
  bias_.reset(full);
  if (!f.has(name + ".b") && f.integer("no_bias", 0, 1, 0) == 0) throw file_error(f.path() + ": no tensor " + name + ".b");
  if (f.has(name + ".b")) { const std::vector<float> b = f.floats(name + ".b", out); std::copy(b.begin(), b.end(), bias_.data()); }
  if (!q_) {
    const std::vector<float> w = f.floats(name + ".w", in, out);
    w_.reset(full * size_t(in));
    float* p = w_.data();
    for (int o = 0; o < out; o += nr)
      for (int i = 0; i < in; ++i, p += nr)
        for (int j = 0; j < nr && o + j < out; ++j) p[j] = w[size_t(i) * size_t(out) + size_t(o + j)];
    return;
  }
  const std::vector<float> s = f.floats(name + ".s", out);
  scale_.reset(full);
  std::copy(s.begin(), s.end(), scale_.data());
  sum_.reset(full);
  if (f.has(name + ".p")) {
    const std::vector<float> e = f.floats(name + ".p", in);
    pre_.reset(size_t(in));
    std::copy(e.begin(), e.end(), pre_.data());
  }
  const int k4 = (in + 3) / 4;
  wq_.reset(full * size_t(k4) * 4);
  const int8_t* w = reinterpret_cast<const int8_t*>(t.data);
  int8_t* p = wq_.data();
  for (int o = 0; o < out; o += nr)
    for (int g = 0; g < k4; ++g)
      for (int j = 0; j < nr; ++j)
        for (int l = 0; l < 4; ++l, ++p) {
          const int i = g * 4 + l;
          if (i >= in || o + j >= out) continue;
          const int8_t v = w[size_t(i) * size_t(out) + size_t(o + j)];
          if (v == -128) throw file_error(f.path() + ": a wrong number in " + name);   // the kernels count on -127..127
          *p = v;
          sum_.data()[o + j] += v;
        }
}

// The outputs from .. to (a multiple of 8, or the end). The weights are far bigger than the caches, and on a phone it is
// fetching them that takes the time: every panel is fetched once and used for all rows before the next one.
void Linear::packed(const float* x, ptrdiff_t lda, int rows, float* y, Scratch& s, int from, int to) const {
  const int KH = 512, mr = k_->hmr, G = (rows + mr - 1) / mr;
  const size_t one = half_ ? 16 : 32, room = size_t(KH) * size_t(mr);
  s.h.at_least(room * size_t(G));
  float t[16 * 8];
  for (int k0 = 0; k0 < in_; k0 += KH) {
    const int kn = std::min(KH, in_ - k0);
    for (int g = 0; g < G; ++g) k_->hpack(std::min(mr, rows - g * mr), kn, x + ptrdiff_t(g * mr) * lda + k0, lda, s.h.data() + size_t(g) * room);
    for (int o = from; o < to; o += 8) {
      const uint8_t* w = panels_ + (size_t(o / 8) * size_t(in_) + size_t(k0)) * one;
      for (int g = 0; g < G; ++g) {
        const int m = std::min(mr, rows - g * mr);
        const float* a = s.h.data() + size_t(g) * room;
        float* yo = y + ptrdiff_t(g * mr) * out_ + o;
        if (o + 8 <= out_) { k_->hgemm(m, kn, a, w, half_, bias_.data() + o, k0 == 0, yo, out_); continue; }
        const size_t c = size_t(out_ - o);
        if (k0) for (int i = 0; i < m; ++i) { std::fill(t + i * 8, t + i * 8 + 8, 0.0f); std::copy(yo + ptrdiff_t(i) * out_, yo + ptrdiff_t(i) * out_ + c, t + i * 8); }
        k_->hgemm(m, kn, a, w, half_, bias_.data() + o, k0 == 0, t, 8);
        for (int i = 0; i < m; ++i) std::copy(t + i * 8, t + i * 8 + c, yo + ptrdiff_t(i) * out_);
      }
    }
  }
}

void Linear::run(const float* x, float* y, Work& w) const {
  const int t = w.pool->threads();
  if (t == 1 || !panels_ || !k_->hgemm || size_t(in_) * size_t(out_) < 400000) { run(x, in_, 1, y, (*w.scratch)[0]); return; }
  const int P = (out_ + 7) / 8;
  w.pool->rows(P, (P + 2 * t - 1) / (2 * t), [&](int a, int e, int id) { packed(x, in_, 1, y, (*w.scratch)[size_t(id)], a * 8, std::min(out_, e * 8)); });
}

void Linear::run(const float* x, ptrdiff_t lda, int rows, float* y, Scratch& s) const {
  if (q_) {
    const int k4 = (in_ + 3) / 4, nr = k_->qnr, mr = k_->qmr;
    const size_t stride = size_t(k4) * 4;
    s.q.at_least(stride * size_t(mr));
    if (pre_.size()) s.c.at_least(size_t(in_));
    float sa[16], tmp[16 * 16];
    int32_t zp[16];
    for (int r = 0; r < rows; r += mr) {
      const int m = std::min(mr, rows - r);
      for (int i = 0; i < m; ++i) {
        const float* xi = x + (r + i) * lda;
        if (pre_.size()) {
          k_->mul(xi, pre_.data(), s.c.data(), in_);
          xi = s.c.data();
        }
        k_->quantize(xi, in_, s.q.data() + size_t(i) * stride, sa + i, zp + i);
      }
      const int8_t* w = wq_.data();
      for (int o = 0; o < out_; o += nr, w += size_t(nr) * stride) {
        float* yo = y + ptrdiff_t(r) * out_ + o;
        if (o + nr <= out_) {
          k_->qgemm(m, k4, s.q.data(), ptrdiff_t(stride), w, sum_.data() + o, scale_.data() + o, bias_.data() + o, sa, zp, yo, out_);
        } else {
          k_->qgemm(m, k4, s.q.data(), ptrdiff_t(stride), w, sum_.data() + o, scale_.data() + o, bias_.data() + o, sa, zp, tmp, 16);
          for (int i = 0; i < m; ++i) std::copy(tmp + i * 16, tmp + i * 16 + (out_ - o), yo + ptrdiff_t(i) * out_);
        }
      }
    }
    return;
  }
  if (panels_ && k_->hgemm && !fine_) { packed(x, lda, rows, y, s, 0, out_); return; }
  const bool p = panels_ != nullptr;
  const int nr = p ? 8 : k_->nr, mr = p ? k_->pmr : k_->mr, KC = 384;
  const size_t size = p && half_ ? 2 : 4;
  const uint8_t* all = p ? panels_ : reinterpret_cast<const uint8_t*>(w_.data());
  const auto kernel = [&](int m, int n, const float* a, const uint8_t* w, const float* b, bool first, float* yo, ptrdiff_t ldy) {
    if (p) k_->pgemm(m, n, a, lda, w, half_, b, first, yo, ldy);
    else k_->gemm(m, n, a, lda, reinterpret_cast<const float*>(w), b, first, yo, ldy);
  };
  float tmp[16 * 16];
  for (int k0 = 0; k0 < in_; k0 += KC) {
    const int kn = std::min(KC, in_ - k0);
    const uint8_t* w = all + size_t(k0) * size_t(nr) * size;
    for (int o = 0; o < out_; o += nr, w += size_t(nr) * size_t(in_) * size) {
      const bool whole = o + nr <= out_;
      for (int r = 0; r < rows; r += mr) {
        const int m = std::min(mr, rows - r);
        float* yo = y + ptrdiff_t(r) * out_ + o;
        const float* xr = x + r * lda + k0;
        if (whole) {
          kernel(m, kn, xr, w, bias_.data() + o, k0 == 0, yo, out_);
        } else {
          if (k0) for (int i = 0; i < m; ++i) std::copy(yo + ptrdiff_t(i) * out_, yo + ptrdiff_t(i) * out_ + (out_ - o), tmp + i * 16);
          if (k0) for (int i = 0; i < m; ++i) std::fill(tmp + i * 16 + (out_ - o), tmp + i * 16 + nr, 0.0f);
          kernel(m, kn, xr, w, bias_.data() + o, k0 == 0, tmp, 16);
          for (int i = 0; i < m; ++i) std::copy(tmp + i * 16, tmp + i * 16 + (out_ - o), yo + ptrdiff_t(i) * out_);
        }
      }
    }
  }
}

// ---------------------------------------------------------------- LayerNorm, DwConv

void LayerNorm::load(const ModelFile& f, const Kernels& k, const std::string& name, int c, float eps) {
  k_ = &k; c_ = c; eps_ = eps;
  g_ = f.floats(name + ".g", c);
  b_ = f.floats(name + ".b", c);
}
void LayerNorm::run(const float* x, float* y, int rows) const {
  for (int t = 0; t < rows; ++t) k_->layernorm(x + ptrdiff_t(t) * c_, y + ptrdiff_t(t) * c_, g_.data(), b_.data(), c_, eps_);
}
void DwConv::load(const ModelFile& f, const Kernels& k, const std::string& name, int c) {
  k_ = &k; c_ = c;
  K_ = f.tensor(name + ".w").dim[0];
  if (K_ < 1 || K_ > 255 || K_ % 2 == 0) throw file_error(f.path() + ": wrong shape of " + name);
  w_ = f.floats(name + ".w", K_, c);
  b_ = f.floats(name + ".b", c);
}

void DwConv::spread(const float* x, int rows, int step, float* y) const {
  const size_t C = size_t(c_);
  for (int t = 0; t < rows; ++t) {
    float* z = y + size_t(t) * C;
    std::copy(b_.begin(), b_.end(), z);
    for (int k = 0; k < K_; ++k) {
      const float *p = x + (size_t(t) + size_t(k) * size_t(step)) * C, *w = w_.data() + size_t(k) * C;
      for (size_t c = 0; c < C; ++c) z[c] += p[c] * w[c];
    }
  }
}

// ---------------------------------------------------------------- MixerBlock

void MixerBlock::load(const ModelFile& f, const Kernels& k, const std::string& name, int c) {
  c_ = c;
  n1_.load(f, k, name + ".tn", c, 1e-5f);
  d1_.load(f, k, name + ".c1", c);
  d2_.load(f, k, name + ".c2", c);
  n2_.load(f, k, name + ".cn", c, 1e-5f);
  const int h = f.tensor(name + ".f1.w").dim[1];
  f1_.load(f, k, name + ".f1", c, h);
  f2_.load(f, k, name + ".f2", h, c);
  res_.setup(c); b1_.setup(c); b2_.setup(c);
}

static void apply_mask(float* x, int rows, int c, const float* mask) {
  if (!mask) return;
  for (int t = 0; t < rows; ++t)
    if (mask[t] == 0.0f) std::fill(x + ptrdiff_t(t) * c, x + ptrdiff_t(t + 1) * c, 0.0f);
}

void MixerBlock::channel(float* x, int rows, const float* mask, Work& w) const {
  w.pool->rows(rows, 16, [&](int a, int e, int id) {
    if (w.stopped()) return;
    Scratch& s = (*w.scratch)[size_t(id)];
    const int n = e - a, h = f1_.out();
    s.a.at_least(size_t(n) * size_t(std::max(c_, h)));
    s.b.at_least(size_t(n) * size_t(std::max(c_, h)));
    float* xa = x + ptrdiff_t(a) * c_;
    n2_.run(xa, s.a.data(), n);
    f1_.run(s.a.data(), c_, n, s.b.data(), s);
    w.k->gelu(s.b.data(), n * h);
    f2_.run(s.b.data(), h, n, s.a.data(), s);
    if (mask) apply_mask(s.a.data(), n, c_, mask + a);
    w.k->add(s.a.data(), xa, n * c_);
  });
}

void MixerBlock::run(float* x, int rows, const std::vector<float>& mask, Work& w) {
  const int h1 = d1_.width() / 2, h2 = d2_.width() / 2;
  b1_.clear();
  b1_.add_zero(h1);
  n1_.run(x, b1_.add(rows), rows);
  b1_.add_zero(h1);
  b2_.clear();
  b2_.add_zero(h2);
  float* m = b2_.add(rows);
  d1_.run(b1_.row(0), rows, m);
  apply_mask(m, rows, c_, mask.data());
  w.k->gelu(m, rows * c_);
  b2_.add_zero(h2);
  res_.clear();
  float* r = res_.add(rows);
  d2_.run(b2_.row(0), rows, r);
  apply_mask(r, rows, c_, mask.data());
  w.k->add(r, x, rows * c_);
  channel(x, rows, mask.data(), w);
}

void MixerBlock::start() {
  res_.clear(); b1_.clear(); b2_.clear();
  b1_.add_zero(d1_.width() / 2);
  b2_.add_zero(d2_.width() / 2);
}

void MixerBlock::push(const float* x, int rows, bool last, Rows& out, Work& w) {
  if (rows > 0) {
    std::copy(x, x + ptrdiff_t(rows) * c_, res_.add(rows));
    n1_.run(x, b1_.add(rows), rows);
  }
  if (last) b1_.add_zero(d1_.width() / 2);
  int n = b1_.count() - (d1_.width() - 1);
  if (n > 0) {
    float* m = b2_.add(n);
    d1_.run(b1_.row(0), n, m);
    w.k->gelu(m, n * c_);
    b1_.drop(n);
  }
  if (last) b2_.add_zero(d2_.width() / 2);
  n = b2_.count() - (d2_.width() - 1);
  if (n > 0) {
    float* y = out.add(n);
    d2_.run(b2_.row(0), n, y);
    w.k->add(res_.row(0), y, n * c_);
    b2_.drop(n);
    res_.drop(n);
    channel(y, n, nullptr, w);
  }
}

// ---------------------------------------------------------------- AttentionBlock

void AttentionBlock::load(const ModelFile& f, const Kernels& k, const std::string& name, int c, int hidden, int heads, int head, int width) {
  c_ = c; heads_ = heads; h_ = head; K_ = width;
  qkv_.load(f, k, name + ".qkv", c, 3 * heads * head);
  o_.load(f, k, name + ".o", heads * head, c);
  n1_.load(f, k, name + ".an", c, 1e-5f);
  f1_.load(f, k, name + ".f1", width * c, hidden);
  f2_.load(f, k, name + ".f2", width * hidden, c);
  n2_.load(f, k, name + ".fn", c, 1e-5f);
}

void AttentionBlock::run(float* x, int rows, const std::vector<float>& mask, Work& w) {
  const size_t R = size_t(rows), C = size_t(c_), H = size_t(h_), A = H * size_t(heads_), P = size_t(K_ / 2);
  buf_.resize(R * 3 * A);
  w.pool->rows(rows, 16, [&](int a, int e, int id) {
    qkv_.run(x + ptrdiff_t(a) * c_, c_, e - a, buf_.data() + size_t(a) * 3 * A, (*w.scratch)[size_t(id)]);
  });
  att_.resize(R * A);
  const float scale = 1.0f / std::sqrt(float(h_));
  w.pool->rows(rows, 8, [&](int a, int e, int id) {
    Scratch& s = (*w.scratch)[size_t(id)];
    s.a.at_least(R);
    float* p = s.a.data();
    for (int t = a; t < e; ++t)
      for (size_t g = 0; g < size_t(heads_); ++g) {
        if (w.stopped()) return;
        const float* q = buf_.data() + size_t(t) * 3 * A + g * H;
        float top = -std::numeric_limits<float>::infinity();
        for (size_t j = 0; j < R; ++j) {
          const float* key = buf_.data() + j * 3 * A + A + g * H;
          float d[8] = {0};
          size_t i = 0;
          for (; i + 8 <= H; i += 8) for (size_t l = 0; l < 8; ++l) d[l] += q[i + l] * key[i + l];
          float sum = ((d[0] + d[4]) + (d[1] + d[5])) + ((d[2] + d[6]) + (d[3] + d[7]));
          for (; i < H; ++i) sum += q[i] * key[i];
          p[j] = sum * scale;
          if (mask[j] != 0.0f) top = std::max(top, p[j]);
        }
        for (size_t j = 0; j < R; ++j) p[j] = mask[j] != 0.0f ? p[j] - top : -87.0f;
        w.k->exp(p, rows);
        float sum = 0;
        for (size_t j = 0; j < R; ++j) { if (mask[j] == 0.0f) p[j] = 0.0f; sum += p[j]; }
        float* y = att_.data() + size_t(t) * A + g * H;
        std::fill(y, y + H, 0.0f);
        const float inv = 1.0f / sum;
        for (size_t j = 0; j < R; ++j) {
          const float u = p[j] * inv;
          if (u < 1e-12f) continue;
          const float* v = buf_.data() + j * 3 * A + 2 * A + g * H;
          for (size_t i = 0; i < H; ++i) y[i] += u * v[i];
        }
      }
  });
  if (w.stopped()) return;
  pad_.assign((R + 2 * P) * C, 0.0f);                                 // silent rows on each side for the convolution
  float* z = pad_.data() + P * C;
  w.pool->rows(rows, 16, [&](int a, int e, int id) {
    Scratch& s = (*w.scratch)[size_t(id)];
    const int n = e - a;
    s.a.at_least(size_t(n) * C);
    float* xa = x + ptrdiff_t(a) * c_;
    o_.run(att_.data() + size_t(a) * A, ptrdiff_t(A), n, s.a.data(), s);
    w.k->add(xa, s.a.data(), n * c_);
    n1_.run(s.a.data(), z + ptrdiff_t(a) * c_, n);
    apply_mask(z + ptrdiff_t(a) * c_, n, c_, mask.data() + a);
  });
  const size_t F = size_t(f1_.out());
  buf_.resize((R + 2 * P) * F);
  std::fill(buf_.begin(), buf_.begin() + ptrdiff_t(P * F), 0.0f);
  std::fill(buf_.end() - ptrdiff_t(P * F), buf_.end(), 0.0f);
  w.pool->rows(rows, 16, [&](int a, int e, int id) {
    if (w.stopped()) return;
    float* y = buf_.data() + (size_t(a) + P) * F;
    f1_.run(pad_.data() + size_t(a) * C, c_, e - a, y, (*w.scratch)[size_t(id)]);
    w.k->relu(y, (e - a) * int(F));
  });
  w.pool->rows(rows, 16, [&](int a, int e, int id) {
    if (w.stopped()) return;
    Scratch& s = (*w.scratch)[size_t(id)];
    const int n = e - a;
    s.a.at_least(size_t(n) * C);
    f2_.run(buf_.data() + size_t(a) * F, ptrdiff_t(F), n, s.a.data(), s);
    w.k->add(z + ptrdiff_t(a) * c_, s.a.data(), n * c_);
    n2_.run(s.a.data(), x + ptrdiff_t(a) * c_, n);
    apply_mask(x + ptrdiff_t(a) * c_, n, c_, mask.data() + a);
  });
}

// ---------------------------------------------------------------- Predictor

void Predictor::load(const ModelFile& f, const Kernels& k, const std::string& name, int c, int hidden, int layers, int width) {
  c_ = c; h_ = hidden; K_ = width;
  layers_.clear();
  for (int i = 1; i <= layers; ++i) {
    layers_.emplace_back(new Layer);
    layers_.back()->conv.load(f, k, name + ".c" + std::to_string(i), width * (i == 1 ? c : hidden), hidden);
    layers_.back()->norm.load(f, k, name + ".n" + std::to_string(i), hidden, 1e-5f);
  }
  fc_.load(f, k, name + ".fc", hidden, 1);
}

void Predictor::run(const float* x, int rows, const std::vector<float>& mask, std::vector<float>& out, Work& w) {
  const size_t R = size_t(rows), H = size_t(h_), P = size_t(K_ / 2);
  Scratch& s = (*w.scratch)[0];
  size_t in = size_t(c_);
  a_.assign((R + 2 * P) * in, 0.0f);
  std::copy(x, x + R * in, a_.data() + P * in);
  apply_mask(a_.data() + P * in, rows, c_, mask.data());
  y_.resize(R * H);
  for (const auto& l : layers_) {
    l->conv.run(a_.data(), ptrdiff_t(in), rows, y_.data(), s);
    w.k->relu(y_.data(), rows * h_);
    in = H;
    a_.assign((R + 2 * P) * H, 0.0f);
    l->norm.run(y_.data(), a_.data() + P * H, rows);
  }
  out.resize(R);
  fc_.run(a_.data() + P * H, h_, rows, out.data(), s);
  for (size_t i = 0; i < R; ++i) if (mask[i] == 0.0f) out[i] = 0.0f;
}

}  // namespace fneural
