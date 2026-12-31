#include "letters.h"
#include <algorithm>
#include <cmath>

namespace fneural {

Letters::Letters(const ModelFile& f, const Kernels& k) : k_(&k) {
  alphabet_ = f.integer("letters.count", 2, 4096);
  c_ = f.integer("letters.width", 16, 4096);
  heads_ = f.integer("letters.heads", 1, 64);
  wide_ = f.integer("letters.wide", 8, 16384);
  const int layers = f.integer("letters.layers", 1, 64);
  kinds_[0] = f.integer("letters.consonants", 1, 256);
  kinds_[1] = f.integer("letters.vowels", 1, 64);
  kinds_[2] = 2;
  if (c_ % heads_ || (c_ / heads_) % 8) throw file_error(f.path() + ": wrong sizes of its letter reader");
  table_ = f.floats("le.table", alphabet_, c_);
  last_ = f.floats("le.n", c_);
  for (int i = 0; i < layers; ++i) {
    const std::string p = "le." + std::to_string(i);
    std::unique_ptr<Layer> l(new Layer);
    l->n1 = f.floats(p + ".n1", c_);
    l->n2 = f.floats(p + ".n2", c_);
    l->qkv.load(f, k, p + ".qkv", c_, 3 * c_);
    l->o.load(f, k, p + ".o", c_, c_);
    l->f1.load(f, k, p + ".f1", c_, 2 * wide_);
    l->f2.load(f, k, p + ".f2", wide_, c_);
    layers_.push_back(std::move(l));
  }
  for (int i = 0, in = c_; i < 3; in += kinds_[i++]) head_[i].load(f, k, "le.h" + std::to_string(i), in, kinds_[i]);
}

void Letters::norm(const float* x, const std::vector<float>& g, float* y) const {
  double sum = 0;
  for (int i = 0; i < c_; ++i) sum += double(x[i]) * x[i];
  const float r = float(1.0 / std::sqrt(sum / c_ + 1e-6));
  for (int i = 0; i < c_; ++i) y[i] = x[i] * r * g[size_t(i)];
}

bool Letters::run(const int32_t* ids, int count, float* out, Work& w) const {
  const size_t C = size_t(c_), R = size_t(count), H = C / size_t(heads_), W = size_t(wide_);
  std::vector<float> x(R * C), q(R * 3 * C), keys(R * C), values(R * C), sum(R * C), cosines(R * H / 2), sines(R * H / 2);
  for (size_t t = 0; t < R; ++t) {
    if (ids[t] < 0 || ids[t] >= alphabet_) throw std::runtime_error("a letter out of range");
    std::copy_n(table_.begin() + ptrdiff_t(size_t(ids[t]) * C), C, x.begin() + ptrdiff_t(t * C));
    for (size_t i = 0; i < H / 2; ++i) {
      const double g = double(t) / std::pow(10000.0, double(2 * i) / double(H));
      cosines[t * H / 2 + i] = float(std::cos(g));
      sines[t * H / 2 + i] = float(std::sin(g));
    }
  }
  const int grain = std::max(1, (count + w.pool->threads() * 2 - 1) / (w.pool->threads() * 2));
  const float scale = 1.0f / std::sqrt(float(H));
  for (const auto& l : layers_) {
    w.pool->rows(count, grain, [&](int a, int e, int id) {
      if (w.stopped()) return;
      Scratch& s = (*w.scratch)[size_t(id)];
      const size_t n = size_t(e - a);
      s.a.at_least(n * C);
      for (size_t t = 0; t < n; ++t) norm(x.data() + (size_t(a) + t) * C, l->n1, s.a.data() + t * C);
      l->qkv.run(s.a.data(), c_, e - a, q.data() + size_t(a) * 3 * C, s);
      for (size_t t = size_t(a); t < size_t(e); ++t) {
        float* v = q.data() + t * 3 * C;
        const float *co = cosines.data() + t * H / 2, *si = sines.data() + t * H / 2;
        for (size_t h = 0; h < 3 * size_t(heads_); ++h)                 // each head's query, key and value in turn
          for (size_t i = 0; h % 3 < 2 && i < H / 2; ++i) {
            const float re = v[h * H + 2 * i], im = v[h * H + 2 * i + 1];
            v[h * H + 2 * i] = re * co[i] - im * si[i];
            v[h * H + 2 * i + 1] = re * si[i] + im * co[i];
          }
        for (size_t h = 0; h < size_t(heads_); ++h) {                   // a head's rows together
          std::copy_n(v + (3 * h + 1) * H, H, keys.data() + (h * R + t) * H);
          std::copy_n(v + (3 * h + 2) * H, H, values.data() + (h * R + t) * H);
        }
      }
    });
    if (w.stopped()) return false;
    w.pool->rows(count, grain, [&](int a, int e, int id) {
      if (w.stopped()) return;
      Scratch& s = (*w.scratch)[size_t(id)];
      s.b.at_least(R);
      float* p = s.b.data();
      for (size_t t = size_t(a); t < size_t(e); ++t)
        for (size_t h = 0; h < size_t(heads_); ++h) {
          k_->look(q.data() + t * 3 * C + 3 * h * H, keys.data() + h * R * H, count, int(H), p);
          float most = p[0], all = 0;
          for (size_t j = 1; j < R; ++j) most = std::max(most, p[j]);
          for (size_t j = 0; j < R; ++j) p[j] = (p[j] - most) * scale;
          k_->exp(p, count);
          for (size_t j = 0; j < R; ++j) all += p[j];
          for (size_t j = 0; j < R; ++j) p[j] /= all;
          k_->blend(p, values.data() + h * R * H, count, int(H), true, sum.data() + t * C + h * H);
        }
      const size_t n = size_t(e - a);
      s.a.at_least(n * std::max(2 * W, C));
      s.c.at_least(n * std::max(W, C));
      float* z = x.data() + size_t(a) * C;
      l->o.run(sum.data() + size_t(a) * C, c_, e - a, s.a.data(), s);
      k_->add(s.a.data(), z, (e - a) * c_);
      for (size_t t = 0; t < n; ++t) norm(z + t * C, l->n2, s.c.data() + t * C);
      l->f1.run(s.c.data(), c_, e - a, s.a.data(), s);
      for (size_t t = 0; t < n; ++t) {
        const float* g = s.a.data() + t * 2 * W;
        float* e = s.c.data() + t * W;
        for (size_t i = 0; i < W; ++i) e[i] = -g[i];
        k_->exp(e, wide_);
        for (size_t i = 0; i < W; ++i) e[i] = g[i] / (1.0f + e[i]) * g[W + i];
      }
      l->f2.run(s.c.data(), wide_, e - a, s.a.data(), s);
      k_->add(s.a.data(), z, (e - a) * c_);
    });
    if (w.stopped()) return false;
  }
  Scratch& s = (*w.scratch)[0];
  std::vector<float> row(C + size_t(width()));
  for (size_t t = 0; t < R; ++t) {                                       // each kind sees what the one before it said
    norm(x.data() + t * C, last_, row.data());
    size_t at = C;
    for (int i = 0; i < 3; at += size_t(kinds_[i++])) head_[i].run(row.data(), ptrdiff_t(at), 1, row.data() + at, s);
    std::copy_n(row.begin() + ptrdiff_t(C), size_t(width()), out + t * size_t(width()));
  }
  return !w.stopped();
}

}  // namespace fneural
