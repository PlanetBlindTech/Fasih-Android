#include "tiny.h"
#include <algorithm>
#ifdef FN_PROFILE
#include <chrono>
#endif
#include <cmath>
#include <cstdio>
#include <limits>
#include <map>

namespace fneural {
namespace {

const int kMaxDims = 5;
const int64_t kMaxCount = int64_t(1) << 26;              // numbers in one array: far more than the longest text needs

[[noreturn]] void wrong(const char* what) { throw std::runtime_error(std::string("this voice's program: ") + what); }

using Store = std::shared_ptr<Aligned<float>>;

// An array of 32-bit floats or of whole numbers (truth values are 0 and 1).
struct Array {
  int nd{0};
  int64_t d[kMaxDims]{1, 1, 1, 1, 1};
  bool real{true};
  Store f;
  std::shared_ptr<std::vector<int64_t>> q;
  int64_t count() const { int64_t n = 1; for (int i = 0; i < nd; ++i) n *= d[i]; return n; }
  float* fl() const { return f->data(); }
  int64_t* in() const { return q->data(); }
};

// Arrays that are not needed any more give their memory to the next ones.
class Memory {
 public:
  Store get(size_t n) {
    Store* best = nullptr;
    for (Store& s : all_)
      if (s.use_count() == 1 && s->size() >= n && (!best || s->size() < (*best)->size())) best = &s;
    if (best && (*best)->size() <= 4 * n + 4096) return *best;
    all_.push_back(std::make_shared<Aligned<float>>(n + n / 8 + 16));
    return all_.back();
  }
  void tidy(size_t most) {                               // between texts: not more than `most` numbers are kept
    size_t sum = 0;
    for (size_t i = 0; i < all_.size();) {
      sum += all_[i]->size();
      if (sum > most) { sum -= all_[i]->size(); all_.erase(all_.begin() + ptrdiff_t(i)); } else ++i;
    }
  }
 private:
  std::vector<Store> all_;
};

// Fourier transforms of real sound, eight at a time side by side, so that every step works on whole registers.
class Fft8 {
 public:
  static const int L = 8;
  Fft8(int n, bool forward) : n_(n), m_(n / 2) {
    const double pi = 3.14159265358979323846, way = forward ? -1 : 1;
    for (int l = m_ / 2; l >= 1; l /= 2)
      for (int j = 0; j < l; ++j) { cr_.push_back(float(std::cos(pi * j / l))); ci_.push_back(float(way * std::sin(pi * j / l))); }
    for (int k = 0; k <= m_; ++k) { wr_.push_back(float(std::cos(2 * pi * k / n))); wi_.push_back(float(way * std::sin(2 * pi * k / n))); }
  }
  struct Room { Aligned<float> ar, ai, br, bi; };          // of one thread
  // `rows` sounds of n numbers, `lx` apart -> n/2+1 numbers each, `ly` apart
  void forward(const float* x, ptrdiff_t lx, int rows, float* re, float* im, ptrdiff_t ly, Room& o) const {
    room(o);
    float *pr = o.ar.data(), *pi = o.ai.data();
    for (int l = 0; l < L; ++l) {
      const float* z = x + ptrdiff_t(std::min(l, rows - 1)) * lx;
      for (int k = 0; k < m_; ++k) { pr[k * L + l] = z[2 * k]; pi[k * L + l] = z[2 * k + 1]; }
    }
    float *xr, *xi;
    turn(xr, xi, o);
    float tr[L], ti[L];
    for (int k = 0; k <= m_; ++k) {                       // the two real halves apart
      const float *ar = xr + (k % m_) * L, *ai = xi + (k % m_) * L, *br = xr + ((m_ - k) % m_) * L, *bi = xi + ((m_ - k) % m_) * L;
      const float c = wr_[size_t(k)], d = wi_[size_t(k)];
      for (int l = 0; l < L; ++l) {
        const float er = 0.5f * (ar[l] + br[l]), ei = 0.5f * (ai[l] - bi[l]), qr = 0.5f * (ai[l] + bi[l]), qi = -0.5f * (ar[l] - br[l]);
        tr[l] = er + qr * c - qi * d;
        ti[l] = ei + qr * d + qi * c;
      }
      for (int l = 0; l < rows; ++l) { re[l * ly + k] = tr[l]; im[l * ly + k] = ti[l]; }
    }
  }
  // the way back, divided by n; the first and last numbers of `im` do not count
  void back(const float* re, const float* im, ptrdiff_t lx, int rows, float* y, ptrdiff_t ly, Room& o) const {
    const float g = 1.0f / float(n_);
    room(o);
    float *ar = o.ar.data(), *ai = o.ai.data(), *br = o.br.data(), *bi = o.bi.data();
    for (int l = 0; l < L; ++l) {
      const float *r = re + ptrdiff_t(std::min(l, rows - 1)) * lx, *i = im + ptrdiff_t(std::min(l, rows - 1)) * lx;
      for (int k = 0; k <= m_; ++k) { br[k * L + l] = r[k]; bi[k * L + l] = k && k < m_ ? i[k] : 0.0f; }
    }
    for (int k = 0; k < m_; ++k) {
      const float *xr = br + k * L, *xi = bi + k * L, *yr = br + (m_ - k) * L, *yi = bi + (m_ - k) * L;
      const float c = wr_[size_t(k)], d = wi_[size_t(k)];
      for (int l = 0; l < L; ++l) {
        const float dr = xr[l] - yr[l], di = xi[l] + yi[l], tr = dr * c - di * d, ti = dr * d + di * c;
        ar[k * L + l] = (xr[l] + yr[l] - ti) * g;
        ai[k * L + l] = (xi[l] - yi[l] + tr) * g;
      }
    }
    float *xr, *xi;
    turn(xr, xi, o);
    for (int l = 0; l < rows; ++l) {
      float* z = y + l * ly;
      for (int k = 0; k < m_; ++k) { z[2 * k] = xr[k * L + l]; z[2 * k + 1] = xi[k * L + l]; }
    }
  }
 private:
  void room(Room& o) const { for (auto* v : {&o.ar, &o.ai, &o.br, &o.bi}) v->at_least(size_t(m_ + 1) * L); }
  void turn(float*& xr, float*& xi, Room& o) const {       // Stockham: the result is in order
    xr = o.ar.data(); xi = o.ai.data();
    float *yr = o.br.data(), *yi = o.bi.data();
    const float *cr = cr_.data(), *ci = ci_.data();
    for (int l = m_ / 2, s = L; l >= 1; l /= 2, s *= 2) {
      for (int j = 0; j < l; ++j) {
        const float c = cr[j], d = ci[j];
        const float *__restrict ur = xr + j * s, *__restrict ui = xi + j * s, *__restrict vr = ur + l * s, *__restrict vi = ui + l * s;
        float *__restrict pr = yr + 2 * j * s, *__restrict pi = yi + 2 * j * s, *__restrict qr = pr + s, *__restrict qi = pi + s;
        for (int k = 0; k < s; ++k) {
          const float er = ur[k] - vr[k], ei = ui[k] - vi[k];
          pr[k] = ur[k] + vr[k];
          pi[k] = ui[k] + vi[k];
          qr[k] = er * c - ei * d;
          qi[k] = er * d + ei * c;
        }
      }
      cr += l; ci += l;
      std::swap(xr, yr);
      std::swap(xi, yi);
    }
  }
  int n_, m_;
  std::vector<float> cr_, ci_, wr_, wi_;
};

int share(const Work& w, int rows) {                     // as few pieces as threads, cut the same way for any number of them
  const int t = w.pool->threads();
  if (t == 1 || rows <= 16) return std::max(1, rows);
  return std::max(16, (rows / t + 15) / 16 * 16);
}

// 8 numbers of each of `n` rows side by side, for the kernels: [n][8]
struct Panels {
  Aligned<float> f;
  Aligned<uint16_t> h;
  const void* data(bool halves) const { return halves ? static_cast<const void*>(h.data()) : f.data(); }
};

struct Block {                                           // attention over the whole text, then convolution and a pair of layers
  int c{0}, heads{0}, h{0}, wide{0}, K{0};
  bool attention{true}, halves{false};                   // halves: a pair is a number of the first half and its fellow of the second
  int step{1};                                           // of the convolution
  LayerNorm n1, n2;
  Linear qkv, o, f1, f2;
  DwConv dw;
  std::vector<float> gamma, freq;
};

enum class Op {
  Add, Sub, Mul, Div, Min, Max, Pow, Mod, Equal, Less, LessOrEqual, Greater, GreaterOrEqual, And, Or, Xor, Not, Where, Exp, Log, Sqrt,
  Sin, Cos, Tanh, Sigmoid, Abs, Neg, Floor, Round, Reciprocal, Clip, Cast, Shape, Full, Range, Reshape, Unsqueeze, Squeeze, Flatten,
  Transpose, Slice, Split, Concat, Gather, GatherElements, ScatterAdd, Expand, CumSum, ReduceSum, ReduceMean, Softmax, MatMul, Pad, AveragePool,
  Resize, Conv, ConvTranspose, Noise, LayerNorm, lin, gelu, dw, conv, block, cnx, take, polar, stft, istft, pulses, attend, Sort, count_
};
const char* const kNames[] = {
  "Add", "Sub", "Mul", "Div", "Min", "Max", "Pow", "Mod", "Equal", "Less", "LessOrEqual", "Greater", "GreaterOrEqual", "And", "Or", "Xor", "Not", "Where", "Exp", "Log", "Sqrt",
  "Sin", "Cos", "Tanh", "Sigmoid", "Abs", "Neg", "Floor", "Round", "Reciprocal", "Clip", "Cast", "Shape", "Full", "Range", "Reshape", "Unsqueeze", "Squeeze", "Flatten",
  "Transpose", "Slice", "Split", "Concat", "Gather", "GatherElements", "ScatterAdd", "Expand", "CumSum", "ReduceSum", "ReduceMean", "Softmax", "MatMul", "Pad", "AveragePool",
  "Resize", "Conv", "ConvTranspose", "Noise", "LayerNorm", "lin", "gelu", "dw", "conv", "block", "cnx", "take", "polar", "stft", "istft", "pulses", "attend", "Sort"};
static_assert(sizeof kNames / sizeof *kNames == size_t(Op::count_), "one name for each");

struct Step {
  Op op;
  std::vector<int> in, out, done;                        // values; -1: not given; `done`: nobody reads them afterwards
  std::map<std::string, double> num;
  std::vector<int64_t> list;                             // "p": an order of dimensions
  std::unique_ptr<Linear> lin;
  std::unique_ptr<LayerNorm> norm;
  std::unique_ptr<DwConv> dw;
  std::unique_ptr<Block> block;
  std::unique_ptr<Fft8> fft;
  std::vector<float> window;
  double value(const char* k, double def) const { const auto i = num.find(k); return i == num.end() ? def : i->second; }
  int whole(const char* k, int def) const { return int(value(k, def)); }
};

std::vector<std::string> cut(const std::string& s, char by) {
  std::vector<std::string> v;
  size_t a = 0;
  for (;;) {
    const size_t e = s.find(by, a);
    v.push_back(s.substr(a, e == std::string::npos ? e : e - a));
    if (e == std::string::npos) return v;
    a = e + 1;
  }
}
double number(const std::string& s) {
  char* e = nullptr;
  const double v = std::strtod(s.c_str(), &e);
  if (s.empty() || *e) wrong("a wrong number");
  return v;
}

}  // namespace

struct Tiny::Program {
  const Kernels* k;
  std::vector<Step> steps;
  std::vector<Array> fixed, v;                           // the values that never change, and all of them during a text
  std::vector<int> inputs;                               // tokens, stress, voice, speed, pitch_shift, pitch_range; -1: not used
  int sound{-1}, durations{-1};
  Memory memory;
  Work* w{nullptr};
  uint32_t rng[4];
  bool noisy{true};
  std::vector<float> t1, t2, t3;
  std::vector<Panels> kp, vp;
  std::vector<Fft8::Room> rooms;                         // one for each thread
  std::vector<float> cosines, sines;                     // [row][pair]: every block turns its rows by the same angles
  std::vector<float> angles;                             // the ones they were made for

  Program(const ModelFile& f, const Kernels& kernels);
  void run(Step& s);

  Array real(int nd, const int64_t* d) { Array a; shape(a, nd, d); a.f = memory.get(size_t(a.count())); return a; }
  Array whole(int nd, const int64_t* d) { Array a; shape(a, nd, d); a.real = false; a.q = std::make_shared<std::vector<int64_t>>(size_t(a.count())); return a; }
  Array like(const Array& x, bool r) { return r ? real(x.nd, x.d) : whole(x.nd, x.d); }
  static void shape(Array& a, int nd, const int64_t* d) {
    if (nd < 0 || nd > kMaxDims) wrong("too many dimensions");
    a.nd = nd;
    int64_t n = 1;
    for (int i = 0; i < nd; ++i) {
      if (d[i] < 0 || d[i] > kMaxCount) wrong("a wrong size");
      a.d[i] = d[i];
      n *= d[i];
      if (n > kMaxCount) wrong("an array is too large");
    }
  }
  const Array& in(const Step& s, size_t i) const {
    if (i >= s.in.size() || s.in[i] < 0) wrong("a value is missing");
    const Array& a = v[size_t(s.in[i])];
    if (a.real ? !a.f : !a.q) wrong("a value is used before it is made");
    return a;
  }
  bool has(const Step& s, size_t i) const { return i < s.in.size() && s.in[i] >= 0; }
  const Array& fin(const Step& s, size_t i) const { const Array& a = in(s, i); if (!a.real) wrong("fractions were expected"); return a; }
  const Array& iin(const Step& s, size_t i) const { const Array& a = in(s, i); if (a.real) wrong("whole numbers were expected"); return a; }
  double one(const Array& a) const { if (a.count() != 1) wrong("one number was expected"); return a.real ? double(a.fl()[0]) : double(a.in()[0]); }
  void put(const Step& s, size_t i, Array a) { if (i < s.out.size() && s.out[i] >= 0) v[size_t(s.out[i])] = std::move(a); }
  static int axis(int64_t a, int nd) { if (a < 0) a += nd; if (a < 0 || a >= nd) wrong("a wrong axis"); return int(a); }

  template <class T, class R, class F> void pairs(const Array& a, const Array& b, const T* x, const T* y, R* z, const Array& o, F f);
  template <class F> void arithmetic(const Step& s, F f);
  template <class F> void compare(const Step& s, F f);
  template <class F> void each(const Step& s, F f);
  void linear(const Linear& l, const float* x, int rows, float* y);
  void block(const Block& b, const float* x, int rows, float* y);
  void attend(const Block& b, int rows);
  void turned(const Block& b, int from, int to);
  void angle(const Block& b, int rows);
  void noise(float* x, size_t n);
};

namespace {
// the dimensions two arrays have together
Array together(const Array& a, const Array& b) {
  Array o;
  o.nd = std::max(a.nd, b.nd);
  for (int i = 0; i < o.nd; ++i) {
    const int ia = i - (o.nd - a.nd), ib = i - (o.nd - b.nd);
    const int64_t x = ia < 0 ? 1 : a.d[ia], y = ib < 0 ? 1 : b.d[ib];
    if (x != y && x != 1 && y != 1) wrong("two sizes do not fit");
    o.d[i] = x == 1 ? y : x;
  }
  return o;
}
void steps_of(const Array& a, const Array& o, int64_t* st) {     // how far each dimension of `o` moves in `a`
  int64_t n = 1;
  for (int i = o.nd - 1; i >= 0; --i) {
    const int j = i - (o.nd - a.nd);
    const int64_t d = j < 0 ? 1 : a.d[j];
    st[i] = d == 1 ? 0 : n;
    n *= d;
  }
}
}  // namespace

template <class T, class R, class F>
void Tiny::Program::pairs(const Array& a, const Array& b, const T* x, const T* y, R* z, const Array& o, F f) {
  const int64_t n = o.count();
  if (!n) return;
  if (a.count() == n && b.count() == n) { for (int64_t i = 0; i < n; ++i) z[i] = f(x[i], y[i]); return; }
  if (b.count() == 1) { const T c = y[0]; for (int64_t i = 0; i < n; ++i) z[i] = f(x[i], c); return; }
  if (a.count() == 1) { const T c = x[0]; for (int64_t i = 0; i < n; ++i) z[i] = f(c, y[i]); return; }
  int64_t sa[kMaxDims], sb[kMaxDims], at[kMaxDims] = {0};
  steps_of(a, o, sa);
  steps_of(b, o, sb);
  const int l = o.nd - 1;
  const int64_t m = o.d[l];
  int64_t ia = 0, ib = 0;
  for (int64_t i = 0; i < n; i += m) {
    const T *p = x + ia, *q = y + ib;
    R* r = z + i;
    if (sa[l] && sb[l]) for (int64_t j = 0; j < m; ++j) r[j] = f(p[j], q[j]);
    else if (sa[l]) { const T c = *q; for (int64_t j = 0; j < m; ++j) r[j] = f(p[j], c); }
    else if (sb[l]) { const T c = *p; for (int64_t j = 0; j < m; ++j) r[j] = f(c, q[j]); }
    else { const R c = f(*p, *q); for (int64_t j = 0; j < m; ++j) r[j] = c; }
    for (int k = l - 1; k >= 0; --k) {
      ia += sa[k]; ib += sb[k];
      if (++at[k] < o.d[k]) break;
      ia -= sa[k] * o.d[k]; ib -= sb[k] * o.d[k];
      at[k] = 0;
    }
  }
}
template <class F> void Tiny::Program::arithmetic(const Step& s, F f) {
  const Array &a = in(s, 0), &b = in(s, 1);
  if (a.real != b.real) wrong("two kinds of numbers");
  const Array t = together(a, b);
  Array o = like(t, a.real);
  if (a.real) pairs(a, b, a.fl(), b.fl(), o.fl(), o, [&](float x, float y) { return f(x, y); });
  else pairs(a, b, a.in(), b.in(), o.in(), o, [&](int64_t x, int64_t y) { return f(x, y); });
  put(s, 0, std::move(o));
}
template <class F> void Tiny::Program::compare(const Step& s, F f) {
  const Array &a = in(s, 0), &b = in(s, 1);
  if (a.real != b.real) wrong("two kinds of numbers");
  Array o = like(together(a, b), false);
  if (a.real) pairs(a, b, a.fl(), b.fl(), o.in(), o, [&](float x, float y) { return int64_t(f(x, y)); });
  else pairs(a, b, a.in(), b.in(), o.in(), o, [&](int64_t x, int64_t y) { return int64_t(f(x, y)); });
  put(s, 0, std::move(o));
}
template <class F> void Tiny::Program::each(const Step& s, F f) {
  const Array& a = fin(s, 0);
  Array o = like(a, true);
  f(a.fl(), o.fl(), int(a.count()));
  put(s, 0, std::move(o));
}

// ---------------------------------------------------------------- the large steps

void Tiny::Program::linear(const Linear& l, const float* x, int rows, float* y) {
  const int in = l.in(), out = l.out();
  if (int64_t(rows) * in * out < 200000) { l.run(x, in, rows, y, (*w->scratch)[0]); return; }
  w->pool->rows(rows, share(*w, rows), [&](int a, int e, int id) {
    if (w->stopped()) return;
    l.run(x + ptrdiff_t(a) * in, in, e - a, y + ptrdiff_t(a) * out, (*w->scratch)[size_t(id)]);
  });
}

// t1 holds queries, keys and values [rows][3][c]; t2 gets what each row takes from the others
void Tiny::Program::attend(const Block& b, int rows) {
  const size_t C = size_t(b.c), H = size_t(b.h), G = size_t(b.heads), R = size_t(rows);
  const size_t P = (R + 7) / 8, Q = (H + 7) / 8;
  const bool halves = k->hgemm && k->halves;
  const int mr = k->hgemm ? k->hmr : k->pmr;
  static const float none[8] = {0};
  if (kp.size() < G) { kp.resize(G); vp.resize(G); }
  // keys and values, turned so that the kernels multiply eight rows, or eight numbers of a row, at once
  w->pool->rows(int(G), 1, [&](int from, int to, int id) {
    Scratch& s = (*w->scratch)[size_t(id)];
    for (size_t g = size_t(from); g < size_t(to); ++g) {
      if (w->stopped()) return;
      const size_t nk = P * H * 8, nv = Q * R * 8;
      float *K, *V;
      if (halves) { s.a.at_least(nk + nv); K = s.a.data(); V = K + nk; kp[g].h.at_least(nk); vp[g].h.at_least(nv); }
      else { kp[g].f.at_least(nk); vp[g].f.at_least(nv); K = kp[g].f.data(); V = vp[g].f.data(); }
      const float* q = t1.data() + g * H;
      for (size_t p = 0; p < P; ++p)
        for (size_t j = 0; j < 8; ++j) {
          const size_t r = p * 8 + j;
          float* z = K + p * H * 8 + j;
          if (r < R) { const float* x = q + r * 3 * C + C; for (size_t i = 0; i < H; ++i) z[i * 8] = x[i]; }
          else for (size_t i = 0; i < H; ++i) z[i * 8] = 0.0f;
        }
      for (size_t r = 0; r < R; ++r) {
        const float* x = q + r * 3 * C + 2 * C;
        for (size_t p = 0; p < Q; ++p)
          for (size_t j = 0; j < 8; ++j) V[(p * R + r) * 8 + j] = p * 8 + j < H ? x[p * 8 + j] : 0.0f;
      }
      if (halves) {
        k->hpack(1, int(nk), K, 0, kp[g].h.data());
        k->hpack(1, int(nv), V, 0, vp[g].h.data());
      }
    }
  });
  if (w->stopped()) return;
  const float scale = 1.0f / std::sqrt(float(b.h));
  w->pool->rows(rows, std::max(mr, 16), [&](int from, int to, int id) {
    Scratch& s = (*w->scratch)[size_t(id)];
    const size_t line = P * 8;
    s.a.at_least(line * size_t(mr) + 8 * size_t(mr));
    if (k->hgemm) s.h.at_least(std::max(line, H + 8) * size_t(mr) + 64);
    float *p = s.a.data(), *t = p + line * size_t(mr);
    for (int r = from; r < to; r += mr) {
      if (w->stopped()) return;
      const int m = std::min(mr, to - r);
      for (size_t g = 0; g < G; ++g) {
        const float* q = t1.data() + size_t(r) * 3 * C + g * H;
        const size_t one = halves ? 2 : 4;
        const uint8_t* K = static_cast<const uint8_t*>(kp[g].data(halves));
        if (k->hgemm) k->hpack(m, int(H), q, ptrdiff_t(3 * C), s.h.data());
        for (size_t j = 0; j < P; ++j) {
          if (k->hgemm) k->hgemm(m, int(H), s.h.data(), K + j * H * 8 * one, halves, none, true, p + j * 8, ptrdiff_t(line));
          else k->pgemm(m, int(H), q, ptrdiff_t(3 * C), K + j * H * 8 * one, false, none, true, p + j * 8, ptrdiff_t(line));
        }
        for (int i = 0; i < m; ++i) {
          float* x = p + size_t(i) * line;
          for (size_t j = R; j < line; ++j) x[j] = -std::numeric_limits<float>::max();
          float top[8];
          for (int l = 0; l < 8; ++l) top[l] = x[l];
          for (size_t j = 8; j < line; j += 8) for (size_t l = 0; l < 8; ++l) top[l] = x[j + l] > top[l] ? x[j + l] : top[l];
          float hi = top[0];
          for (int l = 1; l < 8; ++l) hi = std::max(hi, top[l]);
          for (size_t j = 0; j < R; ++j) x[j] = (x[j] - hi) * scale;
          k->exp(x, rows);
          for (size_t j = R; j < line; ++j) x[j] = 0.0f;
          float sum[8] = {0};
          for (size_t j = 0; j < line; j += 8) for (size_t l = 0; l < 8; ++l) sum[l] += x[j + l];
          const float inv = 1.0f / (((sum[0] + sum[4]) + (sum[1] + sum[5])) + ((sum[2] + sum[6]) + (sum[3] + sum[7])));
          for (size_t j = 0; j < R; ++j) x[j] *= inv;
        }
        const uint8_t* V = static_cast<const uint8_t*>(vp[g].data(halves));
        if (k->hgemm) k->hpack(m, rows, p, ptrdiff_t(line), s.h.data());
        for (size_t j = 0; j < Q; ++j) {
          const bool full = j * 8 + 8 <= H;
          float* y = full ? t2.data() + size_t(r) * C + g * H + j * 8 : t;
          const ptrdiff_t ldy = full ? ptrdiff_t(C) : 8;
          if (k->hgemm) k->hgemm(m, rows, s.h.data(), V + j * R * 8 * one, halves, none, true, y, ldy);
          else k->pgemm(m, rows, p, ptrdiff_t(line), V + j * R * 8 * one, false, none, true, y, ldy);
          if (!full) for (int i = 0; i < m; ++i) std::copy(t + i * 8, t + size_t(i) * 8 + (H - j * 8), t2.data() + size_t(r + i) * C + g * H + j * 8);
        }
      }
    }
  });
}

// n pairs of numbers, each turned by its angle; `halves`: the second ones lie together after the first ones
static void turn(float* __restrict v, const float* __restrict c, const float* __restrict s, size_t n, bool halves) {
  if (halves) {
    float* __restrict u = v + n;
    for (size_t i = 0; i < n; ++i) {
      const float p = v[i], q = u[i];
      v[i] = p * c[i] - q * s[i];
      u[i] = p * s[i] + q * c[i];
    }
    return;
  }
  for (size_t i = 0; i < n; ++i) {
    const float p = v[2 * i], q = v[2 * i + 1];
    v[2 * i] = p * c[i] - q * s[i];
    v[2 * i + 1] = p * s[i] + q * c[i];
  }
}

void Tiny::Program::angle(const Block& b, int rows) {
  const size_t R = size_t(rows), H = size_t(b.h);
  if (angles != b.freq) { angles = b.freq; cosines.clear(); sines.clear(); }
  for (size_t t = cosines.size() / std::max<size_t>(1, H / 2); t < R; ++t)      // where a row is, as an angle for each pair of numbers
    for (size_t i = 0; i < H / 2; ++i) {
      const float g = float(t) * b.freq[i];
      cosines.push_back(std::cos(g));
      sines.push_back(std::sin(g));
    }
}

// the queries and keys of rows from .. to turned to where they are
void Tiny::Program::turned(const Block& b, int from, int to) {
  const size_t C = size_t(b.c), H = size_t(b.h);
  for (size_t t = size_t(from); t < size_t(to); ++t)
    for (size_t h = 0; h < size_t(b.heads); ++h)
      for (float* v : {t1.data() + t * 3 * C + h * H, t1.data() + t * 3 * C + C + h * H})
        turn(v, cosines.data() + t * (H / 2), sines.data() + t * (H / 2), H / 2, b.halves);
}

void Tiny::Program::block(const Block& b, const float* x, int rows, float* y) {
  const size_t C = size_t(b.c), R = size_t(rows);
  const int grain = share(*w, rows);
  const float* from = x;
  const int half = b.K / 2 * b.step;
  if (b.attention) {
    t1.resize(R * 3 * C);
    t2.resize(R * C);
    angle(b, rows);
    w->pool->rows(rows, grain, [&](int a, int e, int id) {
      if (w->stopped()) return;
      Scratch& s = (*w->scratch)[size_t(id)];
      s.a.at_least(size_t(e - a) * C);
      b.n1.run(x + size_t(a) * C, s.a.data(), e - a);
      b.qkv.run(s.a.data(), b.c, e - a, t1.data() + size_t(a) * 3 * C, s);
      turned(b, a, e);
    });
    if (w->stopped()) return;
    attend(b, rows);
    if (w->stopped()) return;
    t3.resize((R + 2 * size_t(half)) * C);
    std::fill(t3.begin(), t3.begin() + ptrdiff_t(size_t(half) * C), 0.0f);
    std::fill(t3.end() - ptrdiff_t(size_t(half) * C), t3.end(), 0.0f);
    w->pool->rows(rows, grain, [&](int a, int e, int id) {
      if (w->stopped()) return;
      float* z = y + size_t(a) * C;
      b.o.run(t2.data() + size_t(a) * C, b.c, e - a, z, (*w->scratch)[size_t(id)]);
      k->add(x + size_t(a) * C, z, (e - a) * b.c);
      b.n2.run(z, t3.data() + (size_t(half) + size_t(a)) * C, e - a);
    });
    from = y;
  } else {
    t3.resize((R + 2 * size_t(half)) * C);
    std::fill(t3.begin(), t3.begin() + ptrdiff_t(size_t(half) * C), 0.0f);
    std::fill(t3.end() - ptrdiff_t(size_t(half) * C), t3.end(), 0.0f);
    std::copy(x, x + R * C, t3.begin() + ptrdiff_t(size_t(half) * C));
  }
  if (w->stopped()) return;
  w->pool->rows(rows, grain, [&](int a, int e, int id) {
    Scratch& s = (*w->scratch)[size_t(id)];
    const size_t F = size_t(b.f1.out()), most = std::max(C, F);
    const int piece = 32;                                 // small enough for the fast cache
    s.a.at_least(size_t(piece) * most);
    s.b.at_least(size_t(piece) * most);
    for (int r = a; r < e; r += piece) {
      if (w->stopped()) return;
      const int n = std::min(piece, e - r);
      const float* z = t3.data() + size_t(r) * C;
      float* in = s.b.data();
      if (b.step == 1) b.dw.run(z, n, in);
      else b.dw.spread(z, n, b.step, in);
      if (!b.attention) { b.n1.run(s.b.data(), s.a.data(), n); in = s.a.data(); }
      float* mid = in == s.b.data() ? s.a.data() : s.b.data();
      b.f1.run(in, b.c, n, mid, s);
      k->gelu(mid, n * int(F));
      b.f2.run(mid, ptrdiff_t(F), n, in, s);
      float* out = y + size_t(r) * C;
      const float* old = from + size_t(r) * C;
      if (!b.gamma.empty()) for (int t = 0; t < n; ++t) k->mul_add(in + size_t(t) * C, b.gamma.data(), old + size_t(t) * C, out + size_t(t) * C, b.c);
      else { if (old != out) std::copy(old, old + size_t(n) * C, out); k->add(in, out, n * b.c); }
    }
  });
}

// evenly spread around zero with a spread of 1 (Box and Muller)
void Tiny::Program::noise(float* x, size_t n) {
  if (!noisy) { std::fill(x, x + n, 0.0f); return; }
  const size_t N = 256;
  float m[N], a[N], c[N], s[N];
  const auto next = [&] {                                 // xoshiro128+
    const uint32_t r = rng[0] + rng[3], t = rng[1] << 9;
    rng[2] ^= rng[0]; rng[3] ^= rng[1]; rng[1] ^= rng[2]; rng[0] ^= rng[3];
    rng[2] ^= t;
    rng[3] = (rng[3] << 11) | (rng[3] >> 21);
    return r >> 8;
  };
  for (size_t i = 0; i < n; i += 2 * N) {
    for (size_t j = 0; j < N; ++j) {
      m[j] = std::sqrt(-2.0f * std::log((float(next()) + 0.5f) * 5.9604644775390625e-8f));
      a[j] = float(next()) * 3.7450703e-7f;                // 2 pi / 2^24
    }
    k->polar(m, a, c, s, int(N));
    const size_t e = std::min(n - i, 2 * N), h = std::min(e, N);
    std::copy(c, c + h, x + i);
    if (e > N) std::copy(s, s + (e - N), x + i + N);
  }
}

// ---------------------------------------------------------------- every step

void Tiny::Program::run(Step& s) {
  switch (s.op) {
    case Op::Add: return arithmetic(s, [](auto x, auto y) { return x + y; });
    case Op::Sub: return arithmetic(s, [](auto x, auto y) { return x - y; });
    case Op::Mul: return arithmetic(s, [](auto x, auto y) { return x * y; });
    case Op::Min: return arithmetic(s, [](auto x, auto y) { return x < y ? x : y; });
    case Op::Max: return arithmetic(s, [](auto x, auto y) { return x > y ? x : y; });
    case Op::Div: {
      const Array& b = in(s, 1);
      if (!b.real) for (int64_t i = 0; i < b.count(); ++i) if (b.in()[i] <= 0) wrong("a division by nothing");
      return arithmetic(s, [](auto x, auto y) { return x / y; });
    }
    case Op::Mod: {
      const Array& b = iin(s, 1);
      for (int64_t i = 0; i < b.count(); ++i) if (b.in()[i] <= 0) wrong("a division by nothing");
      return arithmetic(s, [](auto x, auto y) { const int64_t m = int64_t(x) % int64_t(y); return decltype(x)(m < 0 ? m + int64_t(y) : m); });
    }
    case Op::Pow: return arithmetic(s, [](auto x, auto y) { return y == 2 ? x * x : decltype(x)(std::pow(double(x), double(y))); });
    case Op::Equal: return compare(s, [](auto x, auto y) { return x == y; });
    case Op::Less: return compare(s, [](auto x, auto y) { return x < y; });
    case Op::LessOrEqual: return compare(s, [](auto x, auto y) { return x <= y; });
    case Op::Greater: return compare(s, [](auto x, auto y) { return x > y; });
    case Op::GreaterOrEqual: return compare(s, [](auto x, auto y) { return x >= y; });
    case Op::And: return compare(s, [](auto x, auto y) { return x != 0 && y != 0; });
    case Op::Or: return compare(s, [](auto x, auto y) { return x != 0 || y != 0; });
    case Op::Xor: return compare(s, [](auto x, auto y) { return (x != 0) != (y != 0); });
    case Op::Not: {
      const Array& a = iin(s, 0);
      Array o = like(a, false);
      for (int64_t i = 0; i < a.count(); ++i) o.in()[i] = !a.in()[i];
      return put(s, 0, std::move(o));
    }
    case Op::Where: {
      const Array &c = iin(s, 0), &a = in(s, 1), &b = in(s, 2);
      if (a.real != b.real) wrong("two kinds of numbers");
      const Array t = together(c, together(a, b));
      Array o = like(t, a.real);
      int64_t sc[kMaxDims], sa[kMaxDims], sb[kMaxDims], at[kMaxDims] = {0}, ic = 0, ia = 0, ib = 0;
      steps_of(c, o, sc); steps_of(a, o, sa); steps_of(b, o, sb);
      for (int64_t i = 0, n = o.count(); i < n; ++i) {
        const int64_t j = c.in()[ic] ? ia : ib;
        if (a.real) o.fl()[i] = (c.in()[ic] ? a : b).fl()[j]; else o.in()[i] = (c.in()[ic] ? a : b).in()[j];
        for (int k = o.nd - 1; k >= 0; --k) {
          ic += sc[k]; ia += sa[k]; ib += sb[k];
          if (++at[k] < o.d[k]) break;
          ic -= sc[k] * o.d[k]; ia -= sa[k] * o.d[k]; ib -= sb[k] * o.d[k];
          at[k] = 0;
        }
      }
      return put(s, 0, std::move(o));
    }
    case Op::Exp: return each(s, [&](const float* x, float* y, int n) { std::copy(x, x + n, y); k->exp(y, n); });
    case Op::Log: return each(s, [](const float* x, float* y, int n) { for (int i = 0; i < n; ++i) y[i] = std::log(x[i]); });
    case Op::Sqrt: return each(s, [](const float* x, float* y, int n) { for (int i = 0; i < n; ++i) y[i] = std::sqrt(x[i]); });
    case Op::Tanh: return each(s, [](const float* x, float* y, int n) { for (int i = 0; i < n; ++i) y[i] = std::tanh(x[i]); });
    case Op::Sigmoid: return each(s, [](const float* x, float* y, int n) { for (int i = 0; i < n; ++i) y[i] = 1.0f / (1.0f + std::exp(-x[i])); });
    case Op::Abs: return each(s, [](const float* x, float* y, int n) { for (int i = 0; i < n; ++i) y[i] = std::fabs(x[i]); });
    case Op::Floor: return each(s, [](const float* x, float* y, int n) { for (int i = 0; i < n; ++i) y[i] = std::floor(x[i]); });
    case Op::Round: return each(s, [](const float* x, float* y, int n) { for (int i = 0; i < n; ++i) y[i] = std::nearbyint(x[i]); });
    case Op::Reciprocal: return each(s, [](const float* x, float* y, int n) { for (int i = 0; i < n; ++i) y[i] = 1.0f / x[i]; });
    case Op::gelu: return each(s, [&](const float* x, float* y, int n) { std::copy(x, x + n, y); k->gelu(y, n); });
    case Op::Neg: {
      const Array& a = in(s, 0);
      Array o = like(a, a.real);
      for (int64_t i = 0; i < a.count(); ++i) if (a.real) o.fl()[i] = -a.fl()[i]; else o.in()[i] = -a.in()[i];
      return put(s, 0, std::move(o));
    }
    case Op::Sin:
    case Op::Cos: return each(s, [&](const float* x, float* y, int n) {
      float ones[256], other[256];
      std::fill(ones, ones + 256, 1.0f);
      for (int i = 0; i < n; i += 256) {
        const int m = std::min(256, n - i);
        k->polar(ones, x + i, s.op == Op::Cos ? y + i : other, s.op == Op::Cos ? other : y + i, m);
      }
    });
    case Op::polar: {
      const Array &e = fin(s, 0), &a = fin(s, 1);
      if (e.count() != a.count()) wrong("two sizes do not fit");
      Array re = like(e, true), im = like(e, true);
      k->polar(e.fl(), a.fl(), re.fl(), im.fl(), int(e.count()));
      put(s, 0, std::move(re));
      return put(s, 1, std::move(im));
    }
    case Op::Clip: {
      const Array& a = in(s, 0);
      Array o = like(a, a.real);
      if (a.real) {
        const float lo = has(s, 1) ? float(one(in(s, 1))) : -std::numeric_limits<float>::infinity(), hi = has(s, 2) ? float(one(in(s, 2))) : std::numeric_limits<float>::infinity();
        const float* x = a.fl();
        float* y = o.fl();
        for (int64_t i = 0, n = a.count(); i < n; ++i) { const float v = x[i] > lo ? x[i] : lo; y[i] = v < hi ? v : hi; }
      } else {
        const int64_t lo = has(s, 1) ? int64_t(one(in(s, 1))) : INT64_MIN, hi = has(s, 2) ? int64_t(one(in(s, 2))) : INT64_MAX;
        for (int64_t i = 0, n = a.count(); i < n; ++i) o.in()[i] = std::min(hi, std::max(lo, a.in()[i]));
      }
      return put(s, 0, std::move(o));
    }
    case Op::Cast: {
      const Array& a = in(s, 0);
      const int to = s.whole("to", 0);                    // 0 fractions, 1 whole numbers, 2 truth values
      if (a.real == (to == 0) && to != 2) return put(s, 0, a);
      Array o = like(a, to == 0);
      for (int64_t i = 0, n = a.count(); i < n; ++i) {
        if (to == 0) o.fl()[i] = float(a.in()[i]);
        else if (to == 2) o.in()[i] = a.real ? a.fl()[i] != 0.0f : a.in()[i] != 0;
        else { const float x = a.fl()[i]; if (!(std::fabs(x) < 9e15f)) wrong("a number is out of range"); o.in()[i] = int64_t(x); }
      }
      return put(s, 0, std::move(o));
    }
    case Op::Shape: {
      const Array& a = in(s, 0);
      const int64_t n = a.nd;
      Array o = whole(1, &n);
      std::copy(a.d, a.d + a.nd, o.in());
      return put(s, 0, std::move(o));
    }
    case Op::Full: {
      const Array& a = iin(s, 0);
      if (a.nd > 1 || a.count() > kMaxDims) wrong("too many dimensions");
      Array o;
      if (s.whole("real", 0)) { o = real(int(a.count()), a.in()); std::fill(o.fl(), o.fl() + o.count(), float(s.value("v", 0))); }
      else { o = whole(int(a.count()), a.in()); std::fill(o.in(), o.in() + o.count(), int64_t(s.value("v", 0))); }
      return put(s, 0, std::move(o));
    }
    case Op::Range: {
      const Array& a = in(s, 0);
      const double from = one(a), to = one(in(s, 1)), by = one(in(s, 2));
      if (!(by > 0) || to - from > double(kMaxCount) * by) wrong("a wrong range");
      const int64_t n = std::max<int64_t>(0, int64_t(std::ceil((to - from) / by)));
      Array o = a.real ? real(1, &n) : whole(1, &n);
      for (int64_t i = 0; i < n; ++i) if (a.real) o.fl()[i] = float(from + double(i) * by); else o.in()[i] = int64_t(from) + i * int64_t(by);
      return put(s, 0, std::move(o));
    }
    case Op::Reshape: {
      Array o = in(s, 0);
      const Array& to = iin(s, 1);
      const int64_t all = o.count();
      int64_t d[kMaxDims], rest = 1;
      int open = -1;
      if (to.count() > kMaxDims) wrong("too many dimensions");
      const int n = int(to.count());
      for (int i = 0; i < n; ++i) {
        d[i] = to.in()[i];
        if (d[i] == 0) { if (i >= o.nd) wrong("a wrong size"); d[i] = o.d[i]; }
        if (d[i] == -1) { if (open >= 0) wrong("a wrong size"); open = i; d[i] = 1; continue; }
        if (d[i] < 0 || d[i] > kMaxCount || (rest *= d[i]) > kMaxCount) wrong("a wrong size");
      }
      if (open >= 0) { if (!rest || all % rest) wrong("a wrong size"); d[open] = all / rest; }
      shape(o, n, d);
      if (o.count() != all) wrong("a wrong size");
      return put(s, 0, std::move(o));
    }
    case Op::Unsqueeze: {
      Array o = in(s, 0);
      const Array& ax = iin(s, 1);
      const int n = o.nd + int(ax.count());
      if (n > kMaxDims) wrong("too many dimensions");
      bool add[kMaxDims] = {false};
      for (int64_t i = 0; i < ax.count(); ++i) add[axis(ax.in()[i], n)] = true;
      int64_t d[kMaxDims];
      for (int i = 0, j = 0; i < n; ++i) { if (!add[i] && j >= o.nd) wrong("a wrong axis"); d[i] = add[i] ? 1 : o.d[j++]; }
      shape(o, n, d);
      return put(s, 0, std::move(o));
    }
    case Op::Squeeze: {
      Array o = in(s, 0);
      bool cutit[kMaxDims];
      for (int i = 0; i < kMaxDims; ++i) cutit[i] = !has(s, 1) && i < o.nd && o.d[i] == 1;
      if (has(s, 1)) { const Array& ax = iin(s, 1); for (int64_t i = 0; i < ax.count(); ++i) { const int a = axis(ax.in()[i], o.nd); if (o.d[a] != 1) wrong("a wrong axis"); cutit[a] = true; } }
      int64_t d[kMaxDims];
      int n = 0;
      for (int i = 0; i < o.nd; ++i) if (!cutit[i]) d[n++] = o.d[i];
      shape(o, n, d);
      return put(s, 0, std::move(o));
    }
    case Op::Flatten: {
      Array o = in(s, 0);
      const int a = s.whole("axis", 1);
      if (a < 0 || a > o.nd) wrong("a wrong axis");
      int64_t d[2] = {1, 1};
      for (int i = 0; i < o.nd; ++i) d[i < a ? 0 : 1] *= o.d[i];
      shape(o, 2, d);
      return put(s, 0, std::move(o));
    }
    case Op::Transpose: {
      const Array& a = in(s, 0);
      if (int(s.list.size()) != a.nd) wrong("a wrong order");
      int64_t d[kMaxDims], st[kMaxDims], full[kMaxDims], n = 1;
      for (int i = a.nd - 1; i >= 0; --i) { full[i] = n; n *= a.d[i]; }
      bool seen[kMaxDims] = {false};
      for (int i = 0; i < a.nd; ++i) {
        const int p = axis(s.list[size_t(i)], a.nd);
        if (seen[p]) wrong("a wrong order");
        seen[p] = true;
        d[i] = a.d[p]; st[i] = full[p];
      }
      Array o = a.real ? real(a.nd, d) : whole(a.nd, d);
      if (a.real && a.nd == 3 && s.list[0] == 0 && s.list[1] == 2) {       // the common one, in squares
        const int64_t M = a.d[1], N = a.d[2];
        for (int64_t b = 0; b < a.d[0]; ++b) {
          const float* x = a.fl() + b * M * N;
          float* y = o.fl() + b * M * N;
          for (int64_t p = 0; p < M; p += 16)
            for (int64_t q = 0; q < N; q += 16)
              for (int64_t i = p; i < std::min(M, p + 16); ++i) for (int64_t j = q; j < std::min(N, q + 16); ++j) y[j * M + i] = x[i * N + j];
        }
        return put(s, 0, std::move(o));
      }
      int64_t at[kMaxDims] = {0}, j = 0;
      for (int64_t i = 0; i < n; ++i) {
        if (a.real) o.fl()[i] = a.fl()[j]; else o.in()[i] = a.in()[j];
        for (int k = a.nd - 1; k >= 0; --k) {
          j += st[k];
          if (++at[k] < d[k]) break;
          j -= st[k] * d[k];
          at[k] = 0;
        }
      }
      return put(s, 0, std::move(o));
    }
    case Op::Slice: {                                     // from, to, axes, steps
      Array a = in(s, 0);
      const Array &b = iin(s, 1), &e = iin(s, 2);
      for (int64_t i = 0; i < b.count(); ++i) {
        const int ax = axis(has(s, 3) ? iin(s, 3).in()[i] : i, a.nd);
        const int64_t by = has(s, 4) ? iin(s, 4).in()[i] : 1, n = a.d[ax];
        if (by != 1 && by != -1 && by != 2) wrong("a wrong step");
        int64_t x = b.in()[i], y = e.in()[i];
        if (x < 0) x = x < -n ? (by > 0 ? 0 : -1) : x + n;
        if (y < 0) y = y < -n ? -1 : y + n;
        if (by > 0) { x = std::min(x, n); y = std::min(std::max<int64_t>(y, 0), n); } else { x = std::min(x, n - 1); y = std::max<int64_t>(y, -1); }
        const int64_t m = by > 0 ? std::max<int64_t>(0, (y - x + by - 1) / by) : std::max<int64_t>(0, x - y);
        Array o;
        int64_t d[kMaxDims], before = 1, after = 1;
        for (int j = 0; j < a.nd; ++j) { d[j] = j == ax ? m : a.d[j]; if (j < ax) before *= a.d[j]; else if (j > ax) after *= a.d[j]; }
        if (m == n && by == 1) continue;
        o = a.real ? real(a.nd, d) : whole(a.nd, d);
        for (int64_t p = 0; p < before; ++p)
          for (int64_t q = 0; q < (by == 1 ? 1 : m); ++q) {
            const int64_t src = (p * n + x + q * by) * after, dst = (p * m + q) * after, len = by == 1 ? m * after : after;
            if (a.real) std::copy(a.fl() + src, a.fl() + src + len, o.fl() + dst);
            else std::copy(a.in() + src, a.in() + src + len, o.in() + dst);
          }
        a = std::move(o);
      }
      return put(s, 0, std::move(a));
    }
    case Op::Split: {
      const Array& a = in(s, 0);
      const Array& z = iin(s, 1);
      const int ax = axis(s.whole("axis", 0), a.nd);
      int64_t before = 1, after = 1, at = 0;
      for (int j = 0; j < a.nd; ++j) { if (j < ax) before *= a.d[j]; else if (j > ax) after *= a.d[j]; }
      std::vector<Array> made;
      for (int64_t i = 0; i < z.count(); ++i) {
        const int64_t m = z.in()[i];
        if (m < 0 || at + m > a.d[ax]) wrong("a wrong size");
        int64_t d[kMaxDims];
        for (int j = 0; j < a.nd; ++j) d[j] = j == ax ? m : a.d[j];
        Array o = a.real ? real(a.nd, d) : whole(a.nd, d);
        for (int64_t p = 0; p < before; ++p) {
          const int64_t src = (p * a.d[ax] + at) * after, len = m * after;
          if (a.real) std::copy(a.fl() + src, a.fl() + src + len, o.fl() + p * len);
          else std::copy(a.in() + src, a.in() + src + len, o.in() + p * len);
        }
        at += m;
        made.push_back(std::move(o));
      }
      for (size_t i = 0; i < made.size(); ++i) put(s, i, std::move(made[i]));
      return;
    }
    case Op::Concat: {
      const Array& a = in(s, 0);
      const int ax = axis(s.whole("axis", 0), a.nd);
      int64_t d[kMaxDims], before = 1, after = 1;
      for (int j = 0; j < a.nd; ++j) { d[j] = a.d[j]; if (j < ax) before *= a.d[j]; else if (j > ax) after *= a.d[j]; }
      d[ax] = 0;
      for (size_t i = 0; i < s.in.size(); ++i) {
        const Array& b = in(s, i);
        if (b.nd != a.nd || b.real != a.real) wrong("two sizes do not fit");
        for (int j = 0; j < a.nd; ++j) if (j != ax && b.d[j] != a.d[j]) wrong("two sizes do not fit");
        d[ax] += b.d[ax];
      }
      Array o = a.real ? real(a.nd, d) : whole(a.nd, d);
      int64_t at = 0;
      for (size_t i = 0; i < s.in.size(); ++i) {
        const Array& b = in(s, i);
        const int64_t len = b.d[ax] * after;
        for (int64_t p = 0; p < before; ++p) {
          if (a.real) std::copy(b.fl() + p * len, b.fl() + (p + 1) * len, o.fl() + (p * d[ax]) * after + at);
          else std::copy(b.in() + p * len, b.in() + (p + 1) * len, o.in() + (p * d[ax]) * after + at);
        }
        at += len;
      }
      return put(s, 0, std::move(o));
    }
    case Op::Gather: {
      const Array &a = in(s, 0), &i = iin(s, 1);
      const int ax = axis(s.whole("axis", 0), a.nd);
      int64_t d[2 * kMaxDims], before = 1, after = 1;
      int n = 0;
      for (int j = 0; j < ax; ++j) { d[n++] = a.d[j]; before *= a.d[j]; }
      for (int j = 0; j < i.nd; ++j) d[n++] = i.d[j];
      for (int j = ax + 1; j < a.nd; ++j) { d[n++] = a.d[j]; after *= a.d[j]; }
      Array o = a.real ? real(n, d) : whole(n, d);
      const int64_t m = i.count();
      for (int64_t p = 0; p < before; ++p)
        for (int64_t q = 0; q < m; ++q) {
          int64_t x = i.in()[q];
          if (x < 0) x += a.d[ax];
          if (x < 0 || x >= a.d[ax]) wrong("a place that does not exist");
          const int64_t src = (p * a.d[ax] + x) * after, dst = (p * m + q) * after;
          if (a.real) std::copy(a.fl() + src, a.fl() + src + after, o.fl() + dst);
          else std::copy(a.in() + src, a.in() + src + after, o.in() + dst);
        }
      return put(s, 0, std::move(o));
    }
    case Op::GatherElements:                              // of [1, n], and whole rows of [1, n, c]
    case Op::take: {
      const Array &a = in(s, 0), &i = iin(s, 1);
      if (a.nd < 2 || a.d[0] != 1 || i.nd != 2 || i.d[0] != 1 || (s.op == Op::GatherElements ? a.nd != 2 || s.whole("axis", 0) != 1 : a.nd != 3)) wrong("a wrong size");
      const int64_t c = a.nd == 3 ? a.d[2] : 1, n = i.d[1], d[3] = {1, n, c};
      Array o = a.real ? real(a.nd, d) : whole(a.nd, d);
      for (int64_t q = 0; q < n; ++q) {
        const int64_t x = i.in()[q];
        if (x < 0 || x >= a.d[1]) wrong("a place that does not exist");
        if (a.real) std::copy(a.fl() + x * c, a.fl() + (x + 1) * c, o.fl() + q * c);
        else std::copy(a.in() + x * c, a.in() + (x + 1) * c, o.in() + q * c);
      }
      return put(s, 0, std::move(o));
    }
    case Op::ScatterAdd: {
      const Array &a = iin(s, 0), &i = iin(s, 1), &u = iin(s, 2);
      if (a.nd != 2 || a.d[0] != 1 || i.count() != u.count()) wrong("a wrong size");
      Array o = like(a, false);
      std::copy(a.in(), a.in() + a.count(), o.in());
      for (int64_t q = 0; q < i.count(); ++q) {
        const int64_t x = i.in()[q];
        if (x < 0 || x >= a.d[1]) wrong("a place that does not exist");
        o.in()[x] += u.in()[q];
      }
      return put(s, 0, std::move(o));
    }
    case Op::Expand: {
      const Array &a = in(s, 0), &to = iin(s, 1);
      if (to.count() > kMaxDims) wrong("too many dimensions");
      Array t;
      shape(t, int(to.count()), to.in());
      const Array z = together(a, t);
      Array o = like(z, a.real);
      int64_t st[kMaxDims], at[kMaxDims] = {0}, j = 0;
      steps_of(a, o, st);
      for (int64_t i = 0, n = o.count(); i < n; ++i) {
        if (a.real) o.fl()[i] = a.fl()[j]; else o.in()[i] = a.in()[j];
        for (int k = o.nd - 1; k >= 0; --k) {
          j += st[k];
          if (++at[k] < o.d[k]) break;
          j -= st[k] * o.d[k];
          at[k] = 0;
        }
      }
      return put(s, 0, std::move(o));
    }
    case Op::CumSum: {
      const Array& a = in(s, 0);
      const int ax = axis(int64_t(one(in(s, 1))), a.nd);
      if (ax != a.nd - 1) wrong("a wrong axis");
      Array o = like(a, a.real);
      const int64_t m = a.d[ax];
      for (int64_t i = 0, n = a.count(); i < n; i += m) {
        if (s.num.count("turn")) {                              // of turns: only the part of a turn matters, so a long sentence loses no exactness
          double t = 0;
          for (int64_t j = i; j < i + m; ++j) { t += a.fl()[j]; t -= std::floor(t); o.fl()[j] = float(t); }
        } else if (a.real) { float t = 0; for (int64_t j = i; j < i + m; ++j) o.fl()[j] = t += a.fl()[j]; }
        else { int64_t t = 0; for (int64_t j = i; j < i + m; ++j) o.in()[j] = t += a.in()[j]; }
      }
      return put(s, 0, std::move(o));
    }
    case Op::ReduceSum:
    case Op::ReduceMean: {                                // over one dimension, or all
      const Array& a = in(s, 0);
      const bool keep = s.whole("keep", 1) != 0;
      const bool all = !has(s, 1);
      if (!all && in(s, 1).count() != 1) wrong("a wrong axis");
      const int ax = all ? 0 : axis(int64_t(one(in(s, 1))), a.nd);
      int64_t before = 1, after = 1, m = all ? a.count() : a.d[ax], d[kMaxDims];
      int n = 0;
      for (int j = 0; j < a.nd; ++j) {
        if (!all && j < ax) before *= a.d[j];
        if (!all && j > ax) after *= a.d[j];
        if (all || j == ax) { if (keep) d[n++] = 1; } else d[n++] = a.d[j];
      }
      Array o = a.real ? real(n, d) : whole(n, d);
      for (int64_t p = 0; p < before; ++p)
        for (int64_t q = 0; q < after; ++q) {
          if (a.real) { double t = 0; for (int64_t j = 0; j < m; ++j) t += a.fl()[(p * m + j) * after + q]; o.fl()[p * after + q] = float(s.op == Op::ReduceMean ? t / double(m) : t); }
          else { int64_t t = 0; for (int64_t j = 0; j < m; ++j) t += a.in()[(p * m + j) * after + q]; o.in()[p * after + q] = t; }
        }
      return put(s, 0, std::move(o));
    }
    case Op::Softmax: {
      const Array& a = fin(s, 0);
      if (!a.nd || axis(s.whole("axis", -1), a.nd) != a.nd - 1) wrong("a wrong axis");
      Array o = like(a, true);
      const int64_t m = a.d[a.nd - 1];
      for (int64_t i = 0, n = a.count(); i < n; i += m) {
        const float *x = a.fl() + i, top = *std::max_element(x, x + m);
        float *y = o.fl() + i, sum = 0;
        for (int64_t j = 0; j < m; ++j) sum += y[j] = std::exp(x[j] - top);
        for (int64_t j = 0; j < m; ++j) y[j] /= sum;
      }
      return put(s, 0, std::move(o));
    }
    case Op::MatMul: {
      const Array &a = fin(s, 0), &b = fin(s, 1);
      if (a.nd < 2 || b.nd < 2) wrong("a wrong size");
      Array la = a, lb = b;
      la.nd -= 2; lb.nd -= 2;
      Array t = together(la, lb);
      const int64_t M = a.d[a.nd - 2], K = a.d[a.nd - 1], N = b.d[b.nd - 1];
      if (b.d[b.nd - 2] != K || t.nd + 2 > kMaxDims) wrong("two sizes do not fit");
      const int64_t n = t.count();
      int64_t sa[kMaxDims], sb[kMaxDims];
      steps_of(la, t, sa); steps_of(lb, t, sb);
      int64_t d[kMaxDims];
      std::copy(t.d, t.d + t.nd, d);
      d[t.nd] = M; d[t.nd + 1] = N;
      Array o = real(t.nd + 2, d);
      std::fill(o.fl(), o.fl() + o.count(), 0.0f);
      for (int64_t i = 0; i < n; ++i) {
        int64_t ia = 0, ib = 0, r = i;
        for (int k = t.nd - 1; k >= 0; --k) { const int64_t c = r % t.d[k]; r /= t.d[k]; ia += c * sa[k]; ib += c * sb[k]; }
        const float *x = a.fl() + ia * M * K, *y = b.fl() + ib * K * N;
        float* z = o.fl() + i * M * N;
        for (int64_t p = 0; p < M; ++p)
          for (int64_t q = 0; q < K; ++q) {
            const float c = x[p * K + q];
            for (int64_t j = 0; j < N; ++j) z[p * N + j] += c * y[q * N + j];
          }
      }
      return put(s, 0, std::move(o));
    }
    case Op::Pad: {                                       // the last dimension only; m: 0 silence, 1 its edge, 2 a mirror
      const Array& a = fin(s, 0);
      const Array& p = iin(s, 1);
      if (!a.nd || p.count() != 2 * a.nd) wrong("a wrong size");
      for (int i = 0; i < 2 * a.nd; ++i) if (p.in()[i] < 0 || p.in()[i] > 1 << 20 || (i % a.nd != a.nd - 1 && p.in()[i])) wrong("a wrong size");
      const int64_t x = p.in()[a.nd - 1], y = p.in()[2 * a.nd - 1], n = a.d[a.nd - 1], m = n + x + y;
      const int mode = s.whole("m", 0);
      if (n < 1 || (mode == 2 && n <= std::max(x, y))) wrong("a wrong size");
      int64_t d[kMaxDims];
      std::copy(a.d, a.d + a.nd, d);
      d[a.nd - 1] = m;
      Array o = real(a.nd, d);
      for (int64_t i = 0; i * n < a.count(); ++i) {
        const float* f = a.fl() + i * n;
        float* t = o.fl() + i * m;
        for (int64_t j = 0; j < x; ++j) t[j] = mode == 0 ? 0.0f : mode == 1 ? f[0] : f[x - j];
        std::copy(f, f + n, t + x);
        for (int64_t j = 0; j < y; ++j) t[x + n + j] = mode == 0 ? 0.0f : mode == 1 ? f[n - 1] : f[n - 2 - j];
      }
      return put(s, 0, std::move(o));
    }
    case Op::AveragePool: {
      const Array& a = fin(s, 0);
      const int64_t K = s.whole("k", 1);
      if (!a.nd || K < 1 || a.d[a.nd - 1] < K) wrong("a wrong size");
      const int64_t n = a.d[a.nd - 1], m = n - K + 1;
      int64_t d[kMaxDims];
      std::copy(a.d, a.d + a.nd, d);
      d[a.nd - 1] = m;
      Array o = real(a.nd, d);
      for (int64_t i = 0; i * n < a.count(); ++i) {
        const float* x = a.fl() + i * n;
        double t = 0;
        for (int64_t j = 0; j < K; ++j) t += x[j];
        for (int64_t j = 0;; ++j) {
          o.fl()[i * m + j] = float(t / double(K));
          if (j + 1 >= m) break;
          t += double(x[j + K]) - double(x[j]);
        }
      }
      return put(s, 0, std::move(o));
    }
    case Op::Resize: {                                    // the last dimension, straight lines between the middles
      const Array& a = fin(s, 0);
      Array to;                                           // the size asked for, or so many times as long
      if (has(s, 1)) to = iin(s, 1);
      else {
        const int64_t nd = a.nd;
        to = whole(1, &nd);
        std::copy(a.d, a.d + a.nd, to.in());
        if (a.nd) to.in()[a.nd - 1] *= s.whole("by", 1);
      }
      if (!a.nd || to.count() != a.nd) wrong("a wrong size");
      for (int i = 0; i + 1 < a.nd; ++i) if (to.in()[i] != a.d[i]) wrong("a wrong size");
      const int64_t n = a.d[a.nd - 1], m = to.in()[a.nd - 1];
      if (n < 1) wrong("a wrong size");
      Array o = real(a.nd, to.in());
      for (int64_t i = 0; i * n < a.count(); ++i)
        for (int64_t j = 0; j < m; ++j) {
          const double p = std::min(double(n - 1), std::max(0.0, (double(j) + 0.5) * double(n) / double(m) - 0.5));
          const int64_t l = int64_t(p), h = std::min(l + 1, n - 1);
          const float t = float(p - double(l)), *x = a.fl() + i * n;
          o.fl()[i * m + j] = x[l] * (1.0f - t) + x[h] * t;
        }
      return put(s, 0, std::move(o));
    }
    case Op::Sort: {                                      // the numbers of each row, the smallest first
      const Array& a = fin(s, 0);
      const int64_t n = a.nd ? a.d[a.nd - 1] : 0;
      if (n < 1) wrong("a wrong size");
      Array o = like(a, true);
      std::copy(a.fl(), a.fl() + a.count(), o.fl());
      for (int64_t i = 0; i < a.count(); i += n) std::sort(o.fl() + i, o.fl() + i + n);
      return put(s, 0, std::move(o));
    }
    case Op::attend: {                                    // a block's attention by itself, from its queries, keys and values
      const Array& a = fin(s, 0);
      const Block& b = *s.block;
      if (a.nd != 3 || a.d[0] != 1 || a.d[2] != 3 * b.c || a.d[1] < 1) wrong("a wrong size");
      const int rows = int(a.d[1]);
      const int64_t d[3] = {1, rows, b.c};
      Array o = real(3, d);
      t1.assign(a.fl(), a.fl() + a.count());
      t2.resize(size_t(rows) * size_t(b.c));
      angle(b, rows);
      w->pool->rows(rows, share(*w, rows), [&](int from, int to, int) { turned(b, from, to); });
      attend(b, rows);
      if (w->stopped()) return;
      std::copy(t2.begin(), t2.begin() + ptrdiff_t(o.count()), o.fl());
      return put(s, 0, std::move(o));
    }
    case Op::Conv:                                        // one channel, a short row of weights
    case Op::ConvTranspose: {
      const Array &a = fin(s, 0), &c = fin(s, 1);
      const int64_t K = c.count(), h = s.whole("h", 1), pad = s.whole("pad", 0);
      if (a.nd != 3 || a.d[1] != 1 || c.nd != 3 || c.d[2] != K || h < 1 || pad < 0) wrong("a wrong size");
      const int64_t n = a.d[2], m = s.op == Op::Conv ? (n + 2 * pad - K) / h + 1 : (n - 1) * h + K - 2 * pad;
      if (n < 1 || m < 1 || (s.op == Op::Conv && n + 2 * pad < K)) wrong("a wrong size");
      const int64_t d[3] = {a.d[0], 1, m};
      Array o = real(3, d);
      std::fill(o.fl(), o.fl() + o.count(), 0.0f);
      const float* y = c.fl();
      for (int64_t r = 0; r < a.d[0]; ++r) {
        const float* x = a.fl() + r * n;
        float* z = o.fl() + r * m;
        for (int64_t i = 0; i < (s.op == Op::Conv ? m : n); ++i)
          for (int64_t j = 0; j < K; ++j) {
            const int64_t at = i * h + j - pad;
            if (s.op == Op::Conv) { if (at >= 0 && at < n) z[i] += x[at] * y[j]; }
            else if (at >= 0 && at < m) z[at] += x[i] * y[j];
          }
      }
      return put(s, 0, std::move(o));
    }
    case Op::Noise: {
      const Array& a = in(s, 0);
      Array o = like(a, true);
      noise(o.fl(), size_t(o.count()));
      return put(s, 0, std::move(o));
    }
    case Op::LayerNorm:
    case Op::lin:
    case Op::dw:
    case Op::conv:
    case Op::block:
    case Op::cnx: {
      const Array& a = fin(s, 0);
      const int c = s.whole("in", 0);
      if (!a.nd || a.d[a.nd - 1] != c) wrong("a wrong size");
      const int rows = int(a.count() / c);
      int64_t d[kMaxDims];
      std::copy(a.d, a.d + a.nd, d);
      d[a.nd - 1] = s.whole("out", c);
      if (s.op != Op::LayerNorm && s.op != Op::lin && (a.nd != 3 || a.d[0] != 1)) wrong("a wrong size");
      Array o = real(a.nd, d);
      if (!rows) return put(s, 0, std::move(o));
      if (s.op == Op::LayerNorm) s.norm->run(a.fl(), o.fl(), rows);
      else if (s.op == Op::lin) linear(*s.lin, a.fl(), rows, o.fl());
      else if (s.op == Op::block || s.op == Op::cnx) block(*s.block, a.fl(), rows, o.fl());
      else {
        const int K = s.op == Op::dw ? s.dw->width() : s.whole("k", 1), by = s.whole("d", 1);
        const size_t side = size_t(K / 2 * by) * size_t(c);
        t3.resize(2 * side + size_t(rows) * size_t(c));
        std::fill(t3.begin(), t3.begin() + ptrdiff_t(side), 0.0f);
        std::copy(a.fl(), a.fl() + a.count(), t3.begin() + ptrdiff_t(side));
        std::fill(t3.end() - ptrdiff_t(side), t3.end(), 0.0f);
        if (s.op == Op::dw) { if (by == 1) s.dw->run(t3.data(), rows, o.fl()); else s.dw->spread(t3.data(), rows, by, o.fl()); }
        else w->pool->rows(rows, share(*w, rows), [&](int x, int e, int id) {
          s.lin->run(t3.data() + ptrdiff_t(x) * c, c, e - x, o.fl() + ptrdiff_t(x) * s.lin->out(), (*w->scratch)[size_t(id)]);
        });
      }
      return put(s, 0, std::move(o));
    }
    case Op::stft: {
      const Array& a = fin(s, 0);
      const int N = s.whole("n", 0), h = s.whole("h", 1), off = s.whole("off", 0), L = int(s.window.size()), B = N / 2 + 1;
      if (a.nd != 3 || a.d[1] != 1 || a.d[2] < L) wrong("a wrong size");
      const int64_t n = a.d[2], S = a.d[0], F = (n - L) / h + 1, d[3] = {S, F, B};
      Array re = real(3, d), im = real(3, d);
      const int all = int(S * F), groups = (all + Fft8::L - 1) / Fft8::L;
      const size_t one = size_t(N) * Fft8::L;
      t1.resize(one * size_t(w->pool->threads()));
      rooms.resize(size_t(w->pool->threads()));
      w->pool->rows(groups, groups < 8 ? groups : 4, [&](int a0, int e0, int id) {
       float* const mine = t1.data() + one * size_t(id);
       for (int g = a0; g < e0; ++g) {
        const int64_t f = int64_t(g) * Fft8::L;
        const int rows = int(std::min<int64_t>(Fft8::L, S * F - f));
        if (L < N) std::fill(mine, mine + one, 0.0f);
        for (int r = 0; r < rows; ++r) {
          const float* x = a.fl() + (f + r) / F * n + (f + r) % F * h;
          float* t = mine + ptrdiff_t(r) * N;
          const int first = std::min(L, N - off);          // the window may start in the middle and go round
          k->mul(x, s.window.data(), t + off, first);
          if (first < L) k->mul(x + first, s.window.data() + first, t, L - first);
        }
        s.fft->forward(mine, N, rows, re.fl() + f * B, im.fl() + f * B, B, rooms[size_t(id)]);
       }
      });
      put(s, 0, std::move(re));
      return put(s, 1, std::move(im));
    }
    case Op::istft: {
      const Array& a = fin(s, 0);
      const int N = s.whole("n", 0), h = s.whole("h", 1), pad = s.whole("pad", 0), L = int(s.window.size()), B = N / 2 + 1;
      if (a.nd != 3 || a.d[2] != 2 * B || a.d[1] < 1) wrong("a wrong size");
      const int64_t S = a.d[0], F = a.d[1], m = (F - 1) * h + L, d[3] = {S, 1, m - 2 * pad};
      if (m <= 2 * pad) wrong("a wrong size");
      Array o = real(3, d);
      std::fill(o.fl(), o.fl() + S * d[2], 0.0f);
      // each thread turns a few groups of frames into sound; they are then added up in order by one
      const int threads = w->pool->threads(), some = threads > 1 ? 4 * threads : 1;
      const size_t one = size_t(N) * Fft8::L;
      t1.resize(one * size_t(some));
      rooms.resize(size_t(threads));
      for (int64_t f = 0; f < S * F; f += int64_t(some) * Fft8::L) {
        const int now = int(std::min<int64_t>(int64_t(some) * Fft8::L, S * F - f)), groups = (now + Fft8::L - 1) / Fft8::L;
        w->pool->rows(groups, groups < 8 ? groups : 2, [&](int a0, int e0, int id) {
          for (int g = a0; g < e0; ++g) {
            const float* x = a.fl() + (f + int64_t(g) * Fft8::L) * 2 * B;
            s.fft->back(x, x + B, 2 * B, std::min(int(Fft8::L), now - g * Fft8::L), t1.data() + one * size_t(g), N, rooms[size_t(id)]);
          }
        });
        for (int r = 0; r < now; ++r) {
          const int64_t at = (f + r) % F * h - pad;
          const int from = int(std::max<int64_t>(0, -at)), to = int(std::min<int64_t>(L, d[2] - at));
          float* y = o.fl() + (f + r) / F * d[2] + at;
          if (to > from) k->mul_add(t1.data() + ptrdiff_t(r) * N + from, s.window.data() + from, y + from, y + from, to - from);
        }
      }
      return put(s, 0, std::move(o));
    }
    case Op::pulses: {                                    // as many harmonics as fit under `lim`, all in step, with a power of 1
      const Array& a = fin(s, 0);
      const int hop = s.whole("hop", 0);
      const int64_t T = a.count(), d[2] = {1, T * hop};
      const float rate = float(s.value("rate", 0)), lim = float(s.value("lim", 0)), two_pi = 6.283185307179586f;
      Array o = real(2, d), ph = real(2, d);
      std::vector<float> buf(size_t(hop) * 7);
      float *fr = buf.data(), *th = fr + hop, *na = th + hop, *wh = na + hop, *s1 = wh + hop, *s2 = s1 + hop, *c2 = s2 + hop;
      double at = 0;
      std::vector<float> ones(size_t(hop), 1.0f), rest(size_t(hop) * 2);
      for (int64_t t = 0; t < T; ++t) {
        // from one frame's pitch to the next one's, by equal ratios; a small error here would add up over the whole text
        double f = std::max(1.0, double(a.fl()[t])), to = std::max(1.0, double(a.fl()[std::min(t + 1, T - 1)]));
        const double by = std::exp(std::log(to / f) / hop);
        for (int i = 0; i < hop; ++i, f *= by) {
          fr[i] = float(f);
          at += f / double(rate);
          at -= std::floor(at);
          th[i] = float(at) * two_pi;
        }
        std::copy(th, th + hop, ph.fl() + t * hop);
        for (int i = 0; i < hop; ++i) { const float n = lim / fr[i]; na[i] = n > 1.0f ? n : 1.0f; wh[i] = std::floor(na[i]); }
        float *half = rest.data(), *x = half + hop;
        for (int i = 0; i < hop; ++i) half[i] = th[i] * 0.5f;
        k->polar(ones.data(), half, c2, s1, hop);         // s1: half the angle
        for (int i = 0; i < hop; ++i) x[i] = (wh[i] + 0.5f) * th[i];
        k->polar(ones.data(), x, c2, s2, hop);
        for (int i = 0; i < hop; ++i) x[i] = (wh[i] + 1.0f) * th[i];
        k->polar(ones.data(), x, c2, half, hop);
        float* y = o.fl() + t * hop;
        for (int i = 0; i < hop; ++i) {
          const float q = 2.0f * s1[i];
          const float core = std::fabs(q) < 1e-6f ? wh[i] : s2[i] / q - 0.5f;
          y[i] = (core + (na[i] - wh[i]) * c2[i]) * std::sqrt(2.0f / na[i]);
        }
      }
      put(s, 0, std::move(o));
      return put(s, 1, std::move(ph));
    }
    case Op::count_: break;
  }
  wrong("an unknown step");
}

// ---------------------------------------------------------------- reading the program

// "inputs": six values; "sound", "durations". Then a line for each step:
//   name <tab> made values <tab> read values <tab> key=number, key=number...
// A value is a number (made by a step or an input), "-" (not given), "t12" (a tensor of the file), or written out:
// "i2x3:1,2,..." whole numbers, "f:0.5" fractions, with their dimensions.
Tiny::Program::Program(const ModelFile& f, const Kernels& kernels) : k(&kernels) {
  const char* text = f.text("program");
  if (!text) throw file_error(f.path() + ": no value program");
  std::map<std::string, int> known;
  const auto value = [&](const std::string& s) -> int {
    if (s == "-") return -1;
    const auto it = known.find(s);
    if (it != known.end()) return it->second;
    Array a;
    if (s[0] == 't') {
      const Tensor& t = f.tensor(s);
      if (t.type == DType::i8) wrong("a wrong tensor");
      int64_t d[3];
      for (int i = 0; i < t.nd; ++i) d[i] = t.dim[i];
      shape(a, t.nd, d);
      a.f = std::make_shared<Aligned<float>>(t.count);
      const std::vector<float> x = f.floats(s, t.dim[0], t.nd > 1 ? t.dim[1] : 0, t.nd > 2 ? t.dim[2] : 0);
      std::copy(x.begin(), x.end(), a.fl());
    } else if (s[0] == 'i' || s[0] == 'f') {
      const size_t c = s.find(':');
      if (c == std::string::npos) wrong("a wrong value");
      int64_t d[kMaxDims];
      int n = 0;
      if (c > 1) for (const std::string& x : cut(s.substr(1, c - 1), 'x')) { if (n == kMaxDims) wrong("too many dimensions"); d[n++] = int64_t(number(x)); }
      shape(a, n, d);
      std::vector<std::string> z;
      if (a.count()) z = cut(s.substr(c + 1), ',');
      if (int64_t(z.size()) != a.count()) wrong("a wrong value");
      a.real = s[0] == 'f';
      if (a.real) { a.f = std::make_shared<Aligned<float>>(z.size() + 1); for (size_t i = 0; i < z.size(); ++i) a.fl()[i] = float(number(z[i])); }
      else {
        a.q = std::make_shared<std::vector<int64_t>>(z.size() + 1);
        for (size_t i = 0; i < z.size(); ++i) { char* e = nullptr; a.in()[i] = std::strtoll(z[i].c_str(), &e, 10); if (z[i].empty() || *e) wrong("a wrong number"); }
      }
    } else {
      number(s);
    }
    if (fixed.size() > 20000) wrong("too many values");
    fixed.push_back(std::move(a));
    return known[s] = int(fixed.size()) - 1;
  };
  const auto values = [&](const char* key, size_t n) {
    const char* t = f.text(key);
    if (!t) throw file_error(f.path() + ": no value " + key);
    std::vector<int> v;
    for (const std::string& s : cut(t, ' ')) v.push_back(value(s));
    if (v.size() != n) throw file_error(f.path() + ": wrong value " + key);
    return v;
  };
  inputs = values("inputs", 6);
  for (const std::string& line : cut(text, '\n')) {
    const std::vector<std::string> c = cut(line, '\t');
    if (c.size() != 4) wrong("a wrong line");
    Step s;
    size_t o = 0;
    while (o < size_t(Op::count_) && c[0] != kNames[o]) ++o;
    if (o == size_t(Op::count_)) wrong("a step this version of the engine does not know");
    s.op = Op(o);
    for (const std::string& x : cut(c[2], ' ')) s.in.push_back(value(x));
    for (const std::string& x : cut(c[1], ' ')) { const int i = value(x); if (i >= 0 && (fixed[size_t(i)].f || fixed[size_t(i)].q)) wrong("a value that cannot change"); s.out.push_back(i); }
    std::string name;
    if (!c[3].empty())
      for (const std::string& x : cut(c[3], ',')) {
        const size_t e = x.find('=');
        if (e == std::string::npos) wrong("a wrong line");
        const std::string key = x.substr(0, e), val = x.substr(e + 1);
        if (key == "w") name = val;
        else if (key == "p") for (const char ch : val) s.list.push_back(ch - '0');
        else s.num[key] = number(val);
      }
    const auto size = [&](const char* key, int lo, int hi) { const int v = s.whole(key, -1); if (v < lo || v > hi) wrong("a wrong size"); return v; };
    const float eps = float(s.value("eps", 1e-5));
    switch (s.op) {
      case Op::LayerNorm: s.norm.reset(new fneural::LayerNorm); s.norm->load(f, kernels, name, size("in", 1, 4096), eps); break;
      case Op::lin:
      case Op::conv: {
        const int K = s.op == Op::conv ? size("k", 1, 63) : 1;
        if (K % 2 == 0) wrong("a wrong size");
        s.lin.reset(new Linear);
        if (s.whole("fine", 0)) s.lin->fine();
        s.lin->load(f, kernels, name, K * size("in", 1, 4096), size("out", 1, 4096));
        break;
      }
      case Op::dw: s.dw.reset(new DwConv); s.dw->load(f, kernels, name, size("in", 1, 4096)); if (s.num.count("d")) size("d", 1, 64); break;
      case Op::attend: {
        s.block.reset(new Block);
        Block& b = *s.block;
        b.c = size("in", 8, 4096);
        b.heads = size("heads", 1, 64);
        b.h = b.c / b.heads;
        b.halves = s.whole("halves", 0) != 0;
        if (b.h * b.heads != b.c || b.h % 2) wrong("a wrong size");
        for (int i = 0; i < b.h; i += 2) b.freq.push_back(float(1.0 / std::pow(s.value("base", 10000.0), double(i) / b.h)));
        break;
      }
      case Op::block:
      case Op::cnx: {
        s.block.reset(new Block);
        Block& b = *s.block;
        b.c = size("in", 8, 4096);
        b.wide = size("wide", 1, 16384);
        b.attention = s.op == Op::block;
        b.step = b.attention ? 1 : size("d", 1, 64);
        b.n1.load(f, kernels, name + ".n1", b.c, eps);
        if (b.attention) {
          b.heads = size("heads", 1, 64);
          b.h = b.c / b.heads;
          b.halves = s.whole("halves", 0) != 0;
          if (b.h * b.heads != b.c || b.h % 2) wrong("a wrong size");
          b.n2.load(f, kernels, name + ".n2", b.c, eps);
          b.qkv.load(f, kernels, name + ".qkv", b.c, 3 * b.c);
          b.o.load(f, kernels, name + ".o", b.c, b.c);
          for (int i = 0; i < b.h; i += 2) b.freq.push_back(float(1.0 / std::pow(10000.0, double(i) / b.h)));
        }
        b.dw.load(f, kernels, name + ".dw", b.c);
        b.K = b.dw.width();
        b.f1.load(f, kernels, name + ".f1", b.c, b.wide);
        b.f2.load(f, kernels, name + ".f2", b.wide, b.c);
        if (s.whole("gamma", 0)) b.gamma = f.floats(name + ".g", b.c);
        break;
      }
      case Op::stft:
      case Op::istft: {
        const int N = size("n", 16, 8192);
        if (N & (N - 1)) wrong("a wrong size");
        size("h", 1, N);
        const Tensor& t = f.tensor(name);
        if (t.nd != 1 || t.dim[0] < 1 || t.dim[0] > N) wrong("a wrong size");
        s.window = f.floats(name, t.dim[0]);
        if (s.num.count("off")) size("off", 0, N - 1);
        s.fft.reset(new Fft8(N, s.op == Op::stft));
        break;
      }
      case Op::pulses: size("hop", 1, 4096); if (!(s.value("rate", 0) >= 8000) || !(s.value("lim", 0) > 0)) wrong("a wrong size"); break;
      default: break;
    }
    steps.push_back(std::move(s));
  }
  sound = values("sound", 1)[0];
  durations = values("durations", 1)[0];
  std::vector<int> last(fixed.size(), -1);                // after which step each value is needed no more
  for (size_t i = 0; i < steps.size(); ++i) {
    for (int x : steps[i].in) if (x >= 0) last[size_t(x)] = int(i);
    for (int x : steps[i].out) if (x >= 0) last[size_t(x)] = std::max(last[size_t(x)], int(i));
  }
  for (size_t x = 0; x < last.size(); ++x)
    if (last[x] >= 0 && int(x) != sound && int(x) != durations && !fixed[x].f && !fixed[x].q) steps[size_t(last[x])].done.push_back(int(x));
}

Tiny::Tiny(const ModelFile& f, const Kernels& k)
    : rate_(f.integer("rate", 8000, 96000)), speakers_(f.integer("speakers", 1, 256)), tokens_(f.integer("tokens", 2, 4096)), levels_(f.integer("levels", 3, 256, 3)),
      hop_(f.integer("hop", 16, 4096)), longest_(f.integer("longest", 16, 4096)), own_pitch_(f.integer("own_pitch", 0, 1) != 0) {
  try {
    p_.reset(new Program(f, k));
  } catch (const file_error&) {
    throw;
  } catch (const std::bad_alloc&) {
    throw;
  } catch (const std::exception& e) {
    throw file_error(f.path() + ": " + e.what());
  }
}
Tiny::~Tiny() {}

bool Tiny::speak(const Request& r, std::vector<float>& sound, std::vector<int32_t>& samples, Work& w) {
  Program& p = *p_;
  if (r.count < 1 || r.count > longest_) wrong("the text is too long");
  p.w = &w;
  p.noisy = r.noise;
  uint64_t z = r.seed;
  for (uint32_t& x : p.rng) {                             // splitmix64: any seed gives a good start
    z += 0x9E3779B97F4A7C15u;
    uint64_t y = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9u;
    y = (y ^ (y >> 27)) * 0x94D049BB133111EBu;
    x = uint32_t((y ^ (y >> 31)) >> 16) | 1u;
  }
  struct Leave {                                          // whatever happens, nothing of this text is kept
    Program& p;
    ~Leave() { p.v.clear(); p.memory.tidy(size_t(1) << 22); p.w = nullptr; }
  } leave{p};
  p.v = p.fixed;
  const auto give = [&](int i, Array a) { if (p.inputs[size_t(i)] >= 0) p.v[size_t(p.inputs[size_t(i)])] = std::move(a); };
  const int64_t two[2] = {1, r.count}, one = 1;
  Array t = p.whole(2, two), st = p.whole(2, two), who = p.whole(1, &one);
  for (int i = 0; i < r.count; ++i) {
    if (r.ids[i] < 0 || r.ids[i] >= levels_ * tokens_) wrong("a token the voice does not have");
    t.in()[i] = r.ids[i] % tokens_;
    st.in()[i] = r.ids[i] / tokens_;
  }
  who.in()[0] = r.speaker;
  give(0, std::move(t));
  give(1, std::move(st));
  give(2, std::move(who));
  const float par[3] = {r.speed, r.shift, r.range};
  for (int i = 0; i < 3; ++i) { Array a = p.real(1, &one); a.fl()[0] = par[i]; give(3 + i, std::move(a)); }
#ifdef FN_PROFILE
  double spent[size_t(Op::count_)] = {0};
#endif
  for (Step& s : p.steps) {
    if (w.stopped()) return false;
    try {
#ifdef FN_PROFILE
      const auto t0 = std::chrono::steady_clock::now();
      p.run(s);
      spent[size_t(s.op)] += std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
#else
      p.run(s);
#endif
    } catch (const std::bad_alloc&) {
      throw;
    } catch (const std::exception& e) {
      wrong((std::string(kNames[size_t(s.op)]) + ", step " + std::to_string(&s - p.steps.data() + 1) + ": " + e.what()).c_str());
    }
    if (w.stopped()) return false;
    for (int x : s.done) p.v[size_t(x)] = Array();
  }
#ifdef FN_PROFILE
  for (size_t i = 0; i < size_t(Op::count_); ++i) if (spent[i] > 2e-4) std::printf("%s %.2f  ", kNames[i], spent[i] * 1e3);
  std::printf("\n");
#endif
  const Array &o = p.v[size_t(p.sound)], &d = p.v[size_t(p.durations)];
  if (!o.real || !o.f || d.real || !d.q || d.count() != r.count) wrong("no sound");
  sound.assign(o.fl(), o.fl() + o.count());
  samples.resize(size_t(r.count));
  for (int i = 0; i < r.count; ++i) samples[size_t(i)] = int32_t(d.in()[i] * hop_);
  return true;
}

}  // namespace fneural
