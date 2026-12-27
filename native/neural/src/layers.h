// The layers the models are made of. Sound frames are rows: [time][channels].
#pragma once
#include <cstdlib>
#include <cstring>
#include <memory>
#include <new>
#include <string>
#include <vector>
#include "kernels.h"
#include "model_file.h"
#include "pool.h"

namespace fneural {

// memory on a 64-byte boundary
template <class T>
class Aligned {
 public:
  Aligned() = default;
  explicit Aligned(size_t n) { reset(n); }
  void reset(size_t n) {
    p_.reset();
    n_ = 0;
    if (!n) return;
    void* q = nullptr;
    if (n > SIZE_MAX / sizeof(T) || ::posix_memalign(&q, 64, n * sizeof(T)) != 0) throw std::bad_alloc();
    std::memset(q, 0, n * sizeof(T));
    p_.reset(static_cast<T*>(q));
    n_ = n;
  }
  void at_least(size_t n) { if (n > n_) reset(n + n / 4); }           // what it held is lost
  T* data() const { return p_.get(); }
  size_t size() const { return n_; }
 private:
  struct Free { void operator()(T* p) const { ::free(p); } };
  std::unique_ptr<T, Free> p_;
  size_t n_{0};
};

// Rows waiting for a layer that looks at its neighbours in time.
class Rows {
 public:
  void setup(int cols) { cols_ = cols; clear(); }
  void clear() { n_ = 0; from_ = 0; }
  int count() const { return n_; }
  float* row(int i) { return d_.data() + size_t(from_ + i) * size_t(cols_); }
  float* add(int n);                                                   // n new rows at the end, not filled in
  void add_zero(int n) { if (n > 0) std::memset(add(n), 0, sizeof(float) * size_t(n) * size_t(cols_)); }
  void drop(int n) { from_ += n; n_ -= n; }
 private:
  std::vector<float> d_;
  int cols_{0}, n_{0}, from_{0};
};

// Per-thread working memory.
struct Scratch {
  Aligned<float> a, b, c;
  Aligned<int8_t> q;
  Aligned<float> h;
};

// y = x * W + b for each row; the weights in float or 8 bits, packed for the processor's kernel.
class Linear {
 public:
  void load(const ModelFile& f, const Kernels& k, const std::string& name, int in, int out);
  int in() const { return in_; }
  void fine() { fine_ = true; }           // always worked out in 32-bit floats
  int out() const { return out_; }
  // rows of x are `lda` floats apart (closer than `in` when neighbouring frames are read as one row); y is packed
  void run(const float* x, ptrdiff_t lda, int rows, float* y, Scratch& s) const;
  void run(const float* x, float* y, struct Work& w) const;      // one row, by all threads when it is long
 private:
  void packed(const float* x, ptrdiff_t lda, int rows, float* y, Scratch& s, int from, int to) const;
  const Kernels* k_{nullptr};
  int in_{0}, out_{0};
  bool q_{false};
  Aligned<float> w_, bias_, scale_, pre_;       // pre_: evens out the inputs before they are rounded to 8 bits
  Aligned<int8_t> wq_;
  Aligned<uint16_t> own_;
  const uint8_t* panels_{nullptr};               // weights used where they lie in the file, 32 or 16 bits
  bool half_{false}, fine_{false};
  Aligned<int32_t> sum_;
};

class LayerNorm {
 public:
  void load(const ModelFile& f, const Kernels& k, const std::string& name, int c, float eps);
  void run(const float* x, float* y, int rows) const;
 private:
  const Kernels* k_{nullptr};
  std::vector<float> g_, b_;
  int c_{0};
  float eps_{0};
};

// depthwise convolution; reads rows t .. t+K-1 for output t
class DwConv {
 public:
  void load(const ModelFile& f, const Kernels& k, const std::string& name, int c);
  int width() const { return K_; }
  void run(const float* x, int rows, float* y) const { k_->dwconv(rows, K_, c_, x, w_.data(), b_.data(), y); }
  void spread(const float* x, int rows, int step, float* y) const;    // the same over every step-th row
 private:
  const Kernels* k_{nullptr};
  std::vector<float> w_, b_;
  int K_{0}, c_{0};
};

struct Work {                    // what a layer needs to run
  const Kernels* k;
  Pool* pool;
  std::vector<Scratch>* scratch;  // one per thread
  const std::atomic<uint32_t>* cancel;
  uint32_t ticket;
  bool stopped() const { return cancel->load(std::memory_order_relaxed) != ticket; }
};

// One MixerTTS block: x += dw2(gelu(dw1(norm x))); x += fc2(gelu(fc1(norm x))).
class MixerBlock {
 public:
  void load(const ModelFile& f, const Kernels& k, const std::string& name, int c);
  // the whole sequence at once, in place; rows of padding tokens are kept silent (mask 0)
  void run(float* x, int rows, const std::vector<float>& mask, Work& w);
  // in pieces: gives the rows that are final to `out`, in order
  void start();
  void push(const float* x, int rows, bool last, Rows& out, Work& w);
 private:
  void channel(float* x, int rows, const float* mask, Work& w) const;
  int c_{0};
  LayerNorm n1_, n2_;
  DwConv d1_, d2_;
  Linear f1_, f2_;
  Rows res_, b1_, b2_;
};

// One FastPitch block: attention, then a pair of convolutions over neighbouring frames, each added and normalized.
class AttentionBlock {
 public:
  void load(const ModelFile& f, const Kernels& k, const std::string& name, int c, int hidden, int heads, int head, int width);
  void run(float* x, int rows, const std::vector<float>& mask, Work& w);
 private:
  int c_{0}, heads_{1}, h_{0}, K_{3};
  Linear qkv_, o_, f1_, f2_;
  LayerNorm n1_, n2_;
  std::vector<float> buf_, att_, pad_;
};

// Duration, pitch or energy: convolutions over neighbouring tokens, then one value per token.
class Predictor {
 public:
  void load(const ModelFile& f, const Kernels& k, const std::string& name, int c, int hidden, int layers, int width);
  void run(const float* x, int rows, const std::vector<float>& mask, std::vector<float>& out, Work& w);
 private:
  struct Layer { Linear conv; LayerNorm norm; };
  int c_{0}, h_{0}, K_{3};
  std::vector<std::unique_ptr<Layer>> layers_;
  Linear fc_;
  std::vector<float> a_, y_;
};

}  // namespace fneural
