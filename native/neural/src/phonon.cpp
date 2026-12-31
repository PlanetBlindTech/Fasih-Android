#include "phonon.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <limits>

#ifdef FN_TEXT_RULES                                                  // text_rules/: Phonon's own rules, from its library
extern "C" char* text_rules_apply(const char* text, const char* lang);
extern "C" void text_rules_free(char* text);
#endif

namespace fneural {

// How many rows one thread takes. Each piece fetches all the weights again, so there are as few pieces as threads; and
// they are cut so that a row's result does not depend on how many threads there are.
static int share(const Work& w, int rows) {
  const int t = w.pool->threads();
  if (t == 1 || rows <= 8) return rows;
  if (rows % 8 == 0) return std::max(8, (rows / t + 7) / 8 * 8);
  return std::max(16, (rows / t + 15) / 16 * 16);
}

// ---------------------------------------------------------------- Stack

void Stack::load(const ModelFile& f, const Kernels& k, const std::string& name, int layers, int c, int heads, int hidden, int context) {
  k_ = &k; c_ = c; heads_ = heads; h_ = c / heads; context_ = context;
  if (h_ * heads != c || h_ % 8 || h_ > 1024) throw file_error(f.path() + ": wrong value heads");
  for (int i = 0; i < layers; ++i) {
    std::unique_ptr<Layer> l(new Layer);
    const std::string p = name + std::to_string(i);
    l->n1.load(f, k, p + ".n1", c, 1e-5f);
    l->n2.load(f, k, p + ".n2", c, 1e-5f);
    l->qkv.load(f, k, p + ".qkv", c, 3 * c);
    l->o.load(f, k, p + ".o", c, c);
    l->f1.load(f, k, p + ".f1", c, hidden);
    l->f2.load(f, k, p + ".f2", hidden, c);
    layers_.push_back(std::move(l));
  }
  for (int i = 0; i < h_ / 2; ++i) freq_.push_back(float(std::exp(-std::log(10000.0) * 2 * i / h_)));
}

// every head keeps its rows together: [head][row][h]
void Stack::room(int rows) {
  const size_t H = size_t(h_);
  if (have_ + rows > cap_) {
    const int cap = context_ ? context_ + 64 : (have_ + rows + 63) / 64 * 64;
    for (auto& l : layers_) {
      Aligned<float> k(size_t(cap) * size_t(c_)), v(size_t(cap) * size_t(c_));
      for (size_t g = 0; have_ && g < size_t(heads_); ++g) {
        const size_t from = g * size_t(cap_) + size_t(first_), to = g * size_t(cap), n = size_t(have_);
        std::memcpy(k.data() + to * H, l->k.data() + from * H, n * H * sizeof(float));
        std::memcpy(v.data() + to * H, l->v.data() + from * H, n * H * sizeof(float));
      }
      l->k = std::move(k); l->v = std::move(v);
    }
    cap_ = cap; first_ = 0;
  } else if (first_ + have_ + rows > cap_) {
    for (auto& l : layers_)
      for (size_t g = 0; g < size_t(heads_); ++g) {
        const size_t to = g * size_t(cap_), from = to + size_t(first_), n = size_t(have_);
        std::memmove(l->k.data() + to * H, l->k.data() + from * H, n * H * sizeof(float));
        std::memmove(l->v.data() + to * H, l->v.data() + from * H, n * H * sizeof(float));
      }
    first_ = 0;
  }
}

void Stack::back_to(int pos) {
  if (context_) { pos_ = 0; have_ = 0; first_ = 0; return; }
  pos_ = have_ = std::min(pos, pos_);
}

void Stack::run(float* x, int rows, Work& w, int need) {
  const size_t C = size_t(c_), H = size_t(h_), G = size_t(heads_), half = H / 2;
  room(rows);
  const size_t at = size_t(first_ + have_), cap = size_t(cap_);
  buf_.resize(size_t(rows) * 3 * C);
  att_.resize(size_t(rows) * C);
  std::vector<float>& rot = turn_;
  rot.resize(size_t(rows) * H);
  for (int t = 0; t < rows; ++t)
    for (size_t i = 0; i < half; ++i) {
      const float a = float(pos_ + t) * freq_[i];
      rot[size_t(t) * H + 2 * i] = std::cos(a);
      rot[size_t(t) * H + 2 * i + 1] = std::sin(a);
    }
  const float scale = 1.0f / std::sqrt(float(h_));
  for (auto& l : layers_) {
    if (w.stopped()) return;
    w.pool->rows(rows, share(w, rows), [&](int a, int e, int id) {
      Scratch& s = (*w.scratch)[size_t(id)];
      s.a.at_least(size_t(e - a) * C);
      l->n1.run(x + ptrdiff_t(a) * c_, s.a.data(), e - a);
      if (rows == 1) l->qkv.run(s.a.data(), buf_.data(), w);
      else l->qkv.run(s.a.data(), c_, e - a, buf_.data() + size_t(a) * 3 * C, s);
      for (size_t t = size_t(a); t < size_t(e); ++t) {
        float* q = buf_.data() + t * 3 * C;
        const float* r = rot.data() + t * H;
        for (size_t g = 0; g < G; ++g) {
          for (float* v : {q + g * H, q + C + g * H})
            for (size_t i = 0; i < H; i += 2) {
              const float m = v[i], n = v[i + 1];
              v[i] = m * r[i] - n * r[i + 1];
              v[i + 1] = m * r[i + 1] + n * r[i];
            }
          const size_t j = g * cap + at + t;
          std::memcpy(l->k.data() + j * H, q + C + g * H, H * sizeof(float));
          std::memcpy(l->v.data() + j * H, q + 2 * C + g * H, H * sizeof(float));
        }
      }
    });
    // whole groups only: a row is rounded a little differently when it is taken with fewer others
    const int skip = l != layers_.back() || need >= rows ? 0 : need < 1 ? rows : (rows - need) / 16 * 16;
    w.pool->rows(rows - skip, share(w, rows - skip), [&](int a, int e, int id) {
      a += skip; e += skip;
      Scratch& s = (*w.scratch)[size_t(id)];
      // A head's rows are taken a few at a time, for all who ask, while they are in the fast cache. Row t asks those from
      // since(t) to have_ + t.
      const auto since = [&](int t) { return context_ ? std::max(0, have_ + t + 1 - context_) : 0; };
      const int low = since(a), most = have_ + e, few = e - a > 1 ? 32 : std::max(1, most);
      const size_t line = size_t(most - low);
      s.a.at_least(line * size_t(e - a));
      const auto shared = [&](size_t g, const auto& f) {
        for (int j = low; j < most; j += few)
          for (int t = a; t < e; ++t) {
            const int from = std::max(j, since(t)), to = std::min(j + few, have_ + t + 1);
            if (from < to) f(t, from, to - from, (g * cap + size_t(first_ + from)) * H, s.a.data() + size_t(t - a) * line + (from - since(t)));
          }
      };
      for (size_t g = 0; g < G; ++g) {
        shared(g, [&](int t, int, int n, size_t j, float* p) { k_->look(buf_.data() + size_t(t) * 3 * C + g * H, l->k.data() + j, n, h_, p); });
        for (int t = a; t < e; ++t) {
          const int n = have_ + t + 1 - since(t);
          float* p = s.a.data() + size_t(t - a) * line;
          float top = p[0];
          for (int i = 1; i < n; ++i) top = std::max(top, p[i]);
          for (int i = 0; i < n; ++i) p[i] = (p[i] - top) * scale;
          k_->exp(p, n);
          float sum = 0;
          for (int i = 0; i < n; ++i) sum += p[i];
          const float inv = 1.0f / sum;
          for (int i = 0; i < n; ++i) p[i] *= inv;
        }
        shared(g, [&](int t, int from, int n, size_t j, float* p) { k_->blend(p, l->v.data() + j, n, h_, from == since(t), att_.data() + size_t(t) * C + g * H); });
      }
      const int n = e - a, F = l->f1.out();
      float* xa = x + ptrdiff_t(a) * c_;
      s.a.at_least(size_t(n) * size_t(std::max(c_, F)));
      s.b.at_least(size_t(n) * size_t(std::max(c_, F)));
      l->o.run(att_.data() + size_t(a) * C, c_, n, s.a.data(), s);
      k_->add(s.a.data(), xa, n * c_);
      l->n2.run(xa, s.a.data(), n);
      if (rows == 1) l->f1.run(s.a.data(), s.b.data(), w);
      else l->f1.run(s.a.data(), c_, n, s.b.data(), s);
      k_->gelu(s.b.data(), n * F);
      if (rows == 1) l->f2.run(s.b.data(), s.a.data(), w);
      else l->f2.run(s.b.data(), F, n, s.a.data(), s);
      k_->add(s.a.data(), xa, n * c_);
    });
  }
  pos_ += rows;
  have_ += rows;
  if (context_ && have_ > context_ - 1) { first_ += have_ - (context_ - 1); have_ = context_ - 1; }
}

// ---------------------------------------------------------------- Phonon

static std::vector<std::string> lines(const char* s) {
  std::vector<std::string> v;
  for (;;) {
    const char* e = std::strchr(s, '\n');
    v.emplace_back(s, e ? size_t(e - s) : std::strlen(s));
    if (!e) return v;
    s = e + 1;
  }
}

Phonon::Phonon(const ModelFile& f, const Kernels& k)
    : f_(f), k_(&k), rate_(f.integer("rate", 8000, 96000)), speakers_(f.integer("speakers", 1, 256)), dim_(f.integer("dim", 8, 4096)),
      latent_(f.integer("latent", 1, 512)), flow_(f.integer("flow", 8, 4096)), up_(f.integer("up", 1, 64)), d_dim_(f.integer("d_dim", 8, 4096)),
      first_kernel_(f.integer("kernel", 1, 31)), last_kernel_(f.integer("last_kernel", 1, 31)), res_kernel_(f.integer("res_kernel", 1, 31)) {
  const char* e = f.text("eos");
  end_at_ = e ? std::strtof(e, nullptr) : 4.0f;
  if (!(end_at_ > -100 && end_at_ < 100)) throw file_error(f.path() + ": wrong value eos");
  const char* h = f.text("temperature");
  own_temperature_ = h ? std::strtof(h, nullptr) : 0.8f;
  if (!(own_temperature_ >= 0 && own_temperature_ <= 2)) throw file_error(f.path() + ": wrong value temperature");
  for (Linear* l : {&in_, &eos_, &fi_, &fo_, &dq_, &c1_}) l->fine();       // small ones, through which everything passes
  lm_.load(f, k, "t", f.integer("layers", 1, 64), dim_, f.integer("heads", 1, 64), f.integer("hidden", 1, 16384), 0);
  in_.load(f, k, "in", latent_, dim_);
  on_.load(f, k, "on", dim_, 1e-5f);
  eos_.load(f, k, "eos", dim_, 1);
  bos_ = f.floats("bos", latent_);
  fc_.load(f, k, "fc", dim_, flow_);
  fi_.load(f, k, "fi", latent_, flow_);
  for (int i = 0, n = f.integer("flow_blocks", 1, 64); i < n; ++i) {
    std::unique_ptr<FlowBlock> b(new FlowBlock);
    const std::string p = "f" + std::to_string(i);
    b->n.load(f, k, p + ".n", flow_, 1e-6f);
    b->a.load(f, k, p + ".a", flow_, 3 * flow_);
    b->f1.load(f, k, p + ".f1", flow_, flow_);
    b->f2.load(f, k, p + ".f2", flow_, flow_);
    flow_blocks_.push_back(std::move(b));
  }
  fa_.load(f, k, "fa", flow_, 2 * flow_);
  fo_.load(f, k, "fo", flow_, latent_);
  dq_.load(f, k, "dq", latent_, d_dim_);
  up_w_ = f.floats("up", 2 * up_, d_dim_);
  dec_.load(f, k, "d", f.integer("d_layers", 1, 64), d_dim_, f.integer("d_heads", 1, 64), f.integer("d_hidden", 1, 16384), f.integer("d_context", 1, 4096));
  const char* r = f.text("ratios");
  std::vector<int> ratios;
  int64_t all = up_;
  while (r && *r) {
    char* end = nullptr;
    const long v = std::strtol(r, &end, 10);
    if (end == r || v < 1 || v > 64 || ratios.size() >= 8) throw file_error(f.path() + ": wrong value ratios");
    ratios.push_back(int(v));
    all *= v;
    r = end;
    while (*r == ' ') ++r;
  }
  if (ratios.empty() || all > 96000) throw file_error(f.path() + ": wrong value ratios");
  frame_ = int(all);
  int c = f.integer("filters", 1, 1024) << ratios.size();
  c0_.load(f, k, "c0", first_kernel_ * d_dim_, c);
  in0_.setup(d_dim_);
  for (size_t i = 0; i < ratios.size(); ++i) {
    std::unique_ptr<Stage> s(new Stage);
    const std::string n = std::to_string(i);
    s->ratio = ratios[i]; s->in = c; s->out = c / 2;
    s->up.load(f, k, "u" + n, 2 * c, ratios[i] * (c / 2));
    s->a.load(f, k, "r" + n + ".a", res_kernel_ * (c / 2), c / 4);
    s->b.load(f, k, "r" + n + ".b", c / 4, c / 2);
    s->before.setup(c); s->inner.setup(c / 2);
    c /= 2;
    stages_.push_back(std::move(s));
  }
  c1_.load(f, k, "c1", last_kernel_ * c, 1);
  last_.setup(c);

  const char* p = f.text("pieces");
  if (!p) throw file_error(f.path() + ": no value pieces");
  pieces_ = lines(p);
  tokens_ = int(pieces_.size());
  if (tokens_ < 2 || tokens_ > 1 << 20) throw file_error(f.path() + ": wrong value pieces");
  piece_score_ = f.floats("piece_score", tokens_);
  const Tensor& t = f.tensor("emb");
  if (t.type == DType::i8 || t.nd != 2 || t.dim[0] != tokens_ || t.dim[1] != dim_) throw file_error(f.path() + ": wrong shape of emb");
  for (int i = 0; i < speakers_; ++i) {
    const Tensor& t = f.tensor("v" + std::to_string(i));
    if (t.type == DType::i8 || t.nd != 2 || t.dim[0] < 1 || t.dim[0] > 1024 || t.dim[1] != dim_) throw file_error(f.path() + ": wrong shape of a voice");
  }
  std::fill(bytes_, bytes_ + 256, -1);
  kind_.assign(size_t(tokens_), 0);
  float low = 0;
  for (int i = 0; i < tokens_; ++i) {
    std::string s = pieces_[size_t(i)];
    if (s.empty()) continue;
    low = std::min(low, piece_score_[size_t(i)]);
    unsigned b = 0;
    char z = 0;
    if (s.size() == 6 && std::sscanf(s.c_str(), "<0x%2X%c", &b, &z) == 2 && z == '>') { bytes_[b & 255] = i; continue; }
    longest_ = std::max(longest_, s.size());
    piece_of_.emplace(s, i);
    uint8_t& kd = kind_[size_t(i)];
    if (s.compare(0, 3, "\u2581") == 0) { kd |= 1; s.erase(0, 3); }
    for (const char* m : {".", "!", "...", "?", "\u3002", "\uFF01", "\uFF1F", "\u0964", "\u061F", "\u2026"}) if (s == m) kd |= 2;
    for (char ch : s) if (ch >= '0' && ch <= '9') kd |= 8;                   // a digit is a word or more
    for (const char* m : {",", ";", ":", "\u060C", "\u061B", "\u3001", "\uFF0C", "\uFF1B", "\uFF1A"}) if (s == m) kd |= 4;
  }
  unknown_ = low - 10.0f;
  if (const char* l = f.text("lang")) lang_ = l;                      // several languages: nothing can be written out
  if (lang_.find(' ') != std::string::npos) lang_.clear();
  apart_ = f.integer("signs_apart", 0, 1, 0) != 0;
  if (const char* s = f.text("instead"))                              // "from=to" for each line: signs the model never saw
    for (const std::string& l : lines(s)) {
      const size_t q = l.find('=');
      if (q == std::string::npos || !q) throw file_error(f.path() + ": wrong value instead");
      if (l[0] == '^') alone_[l.substr(1, q - 1)] = l.substr(q + 1);     // "^from=to": only when it is the whole text
      else instead_.emplace_back(l.substr(0, q), l.substr(q + 1));
    }
}

// ---------------------------------------------------------------- text

static size_t next_char(const std::string& s, size_t i, uint32_t& c) {     // a wrong byte counts as one character, U+FFFD
  const uint8_t b = uint8_t(s[i]);
  const int n = b < 0x80 ? 1 : b >= 0xC2 && b < 0xE0 ? 2 : b >= 0xE0 && b < 0xF0 ? 3 : b >= 0xF0 && b < 0xF5 ? 4 : 0;
  c = 0xFFFD;
  if (!n || i + size_t(n) > s.size()) return i + 1;
  uint32_t v = n == 1 ? b : b & (0xFFu >> (n + 1));
  for (int k = 1; k < n; ++k) {
    const uint8_t t = uint8_t(s[i + size_t(k)]);
    if ((t & 0xC0) != 0x80) return i + 1;
    v = v << 6 | (t & 0x3F);
  }
  if ((n == 3 && v < 0x800) || (n == 4 && (v < 0x10000 || v > 0x10FFFF)) || (v >= 0xD800 && v < 0xE000)) return i + 1;
  c = v;
  return i + size_t(n);
}
static void put_char(std::string& s, uint32_t c) {
  if (c < 0x80) s += char(c);
  else if (c < 0x800) { s += char(0xC0 | c >> 6); s += char(0x80 | (c & 63)); }
  else if (c < 0x10000) { s += char(0xE0 | c >> 12); s += char(0x80 | (c >> 6 & 63)); s += char(0x80 | (c & 63)); }
  else { s += char(0xF0 | c >> 18); s += char(0x80 | (c >> 12 & 63)); s += char(0x80 | (c >> 6 & 63)); s += char(0x80 | (c & 63)); }
}
static uint32_t capital(uint32_t c) {
  if ((c >= 'a' && c <= 'z') || (c >= 0xE0 && c <= 0xFE && c != 0xF7)) return c - 32;
  if (c == 0xFF) return 0x178;
  if (c >= 0x100 && c < 0x178 && c != 0x131 && c != 0x138 && c != 0x149) return ((c >= 0x139 && c <= 0x148) ? !(c & 1) : (c & 1)) ? c - 1 : c;
  if (c == 0x17A || c == 0x17C || c == 0x17E) return c - 1;
  return c;
}
static bool blank(uint32_t c) {
  return c <= 32 || c == 0x7F || c == 0x85 || c == 0xA0 || c == 0x1680 || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F || c == 0x3000;
}
// a letter or a digit, for the scripts these models read; 0 when it is neither, else the kind of full stop it takes
static uint32_t letter_stop(uint32_t c) {
  if (c >= 0x0900 && c <= 0x097F) return c == 0x0964 || c == 0x0965 || c == 0x0970 || c == 0x094D || c == 0x093C ? 0 : 0x0964;
  if ((c >= 0x3041 && c <= 0x3096) || (c >= 0x30A1 && c <= 0x30FA) || c == 0x30FC || c == 0x3005 || (c >= 0x3400 && c <= 0x9FFF) || (c >= 0xF900 && c <= 0xFAFF) || (c >= 0xFF66 && c <= 0xFF9F) || (c >= 0x20000 && c <= 0x2FA1F)) return 0x3002;
  if ((c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= 0xC0 && c <= 0x2AF && c != 0xD7 && c != 0xF7)) return '.';
  if ((c >= 0x620 && c <= 0x64A) || (c >= 0x660 && c <= 0x669) || (c >= 0x66E && c <= 0x6D3) || (c >= 0x6EE && c <= 0x6FC) || (c >= 0xFB50 && c <= 0xFDFB) || (c >= 0xFE70 && c <= 0xFEFC)) return '.';
  if ((c >= 0x370 && c <= 0x481) || (c >= 0x48A && c <= 0x52F) || (c >= 0xAC00 && c <= 0xD7A3) || (c >= 0x1100 && c <= 0x11FF) || (c >= 0x3131 && c <= 0x318E)) return '.';
  return 0;
}

std::string Phonon::words(const std::string& utf8) const {
#ifdef FN_TEXT_RULES
  if (!lang_.empty())
    if (char* t = text_rules_apply(utf8.c_str(), lang_.c_str())) {
      std::string s(t);
      text_rules_free(t);
      return s;
    }
#endif
  return utf8;
}

std::vector<int32_t> Phonon::ids(const std::string& utf8) const {
  std::string s = words(utf8);
  if (!alone_.empty()) {                                              // a text that is only one sign with a name of its own
    size_t a = 0, e = s.size();
    while (a < e && (uint8_t(s[a]) <= 32 || std::strchr(".,!?", s[a]))) ++a;
    while (e > a && (uint8_t(s[e - 1]) <= 32 || std::strchr(".,!?", s[e - 1]))) --e;
    const auto it = alone_.find(s.substr(a, e - a));
    if (it != alone_.end()) s = it->second;
  }
  for (const auto& r : instead_)
    for (size_t i = 0; (i = s.find(r.first, i)) != std::string::npos; i += r.second.size()) s.replace(i, r.first.size(), r.second);
  if (lang_ == "ar")                                                  // a vowel sign, then the shadda: the pieces are written so
    for (size_t i = 0; (i = s.find("\u0651", i)) != std::string::npos; i += 2)
      if (i + 3 < s.size() && uint8_t(s[i + 2]) == 0xD9 && uint8_t(s[i + 3]) >= 0x8B && uint8_t(s[i + 3]) <= 0x90) {
        std::swap(s[i + 1], s[i + 3]);
        i += 2;
      }
  // one space between words, a capital first, and a mark at the end: how the model was taught
  std::string t = "\u2581";
  bool gap = false, any = false;
  uint32_t c = 0, last = 0, before = 0;
  const auto latin = [](uint32_t v) { return (v >= '0' && v <= '9') || (v >= 'A' && v <= 'Z') || (v >= 'a' && v <= 'z'); };
  for (size_t i = 0; i < s.size();) {
    i = next_char(s, i, c);
    if (blank(c)) { gap = any; continue; }
    if (apart_ && any && !gap) {                                      // Japanese: every sign stands alone, "2.5" and "ABC" whole
      uint32_t after = 0;
      if (i < s.size()) next_char(s, i, after);
      const bool digits = (c == '.' || c == ',') && last >= '0' && last <= '9' && after >= '0' && after <= '9';
      const bool run = latin(last) || ((last == '.' || last == ',') && before >= '0' && before <= '9' && latin(c));
      gap = !(run && (latin(c) || digits));
    }
    if (gap) { t += "\u2581"; before = last; last = ' '; gap = false; }
    if (!any) c = capital(c);
    put_char(t, c);
    before = last; last = c; any = true;
  }
  if (!any) return {};
  if (const uint32_t stop = letter_stop(last)) {
    if (stop == 0x3002 && (before == ' ' || apart_)) t += "\u2581";
    put_char(t, stop);
  } else if (last >= 0x64B && last <= 0x65F) {                        // a vowel sign closes a word too
    t += '.';
  }
  // the cheapest way to cut it into pieces
  const size_t n = t.size();
  std::vector<double> best(n + 1, -std::numeric_limits<double>::infinity());
  std::vector<int32_t> piece(n + 1, -1);
  std::vector<size_t> from(n + 1, 0);
  best[0] = 0;
  for (size_t i = 0; i < n;) {
    const size_t e = next_char(t, i, c);
    if (best[i] > -1e300) {
      bool one = false;
      for (size_t j = e; j <= n && j - i <= longest_; ) {
        const auto it = piece_of_.find(t.substr(i, j - i));
        if (it != piece_of_.end()) {
          one |= j == e;
          const double v = best[i] + double(piece_score_[size_t(it->second)]);
          if (v > best[j]) { best[j] = v; piece[j] = it->second; from[j] = i; }
        }
        if (j == n) break;
        j = next_char(t, j, c);
      }
      if (!one && best[i] + double(unknown_) > best[e]) { best[e] = best[i] + double(unknown_); piece[e] = -1; from[e] = i; }
    }
    i = e;
  }
  std::vector<int32_t> out;
  for (size_t j = n; j > 0; j = from[j]) {
    if (piece[j] >= 0) { out.push_back(piece[j]); continue; }
    for (size_t b = j; b > from[j]; --b) out.push_back(std::max(0, bytes_[uint8_t(t[b - 1])]));
  }
  std::reverse(out.begin(), out.end());
  return out;
}

// The model was taught on short stretches: whole sentences are joined up to 50 pieces, and a longer one is cut at a
// comma, else between two words, near its middle.
std::vector<Phonon::Part> Phonon::parts(const int32_t* ids, int count) const {
  // Every part is said as a sentence of its own, so a cut in the middle of one is heard as a stop. The Arabic model stays
  // exact up to some 150 pieces (3.0 % wrong letters whole, 3.8 % cut at 50) and loses its way from 190 on.
  const int most = lang_ == "ar" ? 130 : 50;
  std::vector<Part> v;
  const auto kind = [&](int i) { return kind_[size_t(ids[i])]; };
  const std::function<void(int, int)> add = [&](int a, int e) {
    if (e - a > most + 10) {
      int cut = -1, off = 0;
      for (int pass = 0; pass < 2 && cut < 0; ++pass)
        for (int i = a + 1; i < e; ++i) {
          if (pass ? !(kind(i) & 1) : !(kind(i - 1) & 6)) continue;
          const int d = std::abs((i - a) - (e - i));
          if ((pass || (i - a >= most / 4 && e - i >= most / 4)) && (cut < 0 || d < off)) { cut = i; off = d; }
        }
      if (cut < 0) cut = (a + e) / 2;
      add(a, cut);
      add(cut, e);
      return;
    }
    int words = 0;
    for (int i = a; i < e; ++i) words += kind(i) & 1;
    v.push_back({a, e - a, words});
  };
  int a = 0, joined = 0;
  for (int i = 0; i < count;) {
    int e = i;
    while (e < count && !(kind(e) & 2)) ++e;
    while (e < count && (kind(e) & 2)) ++e;
    if (joined && e - a > most) { add(a, i); a = i; }
    joined = 1;
    i = e;
  }
  if (a < count) add(a, count);
  return v;
}

int Phonon::estimate(const int32_t* ids, int count) const {             // 1.5 to 2.9 steps for a piece, more for one with digits
  int64_t n = 6;
  for (int i = 0; i < count; ++i) n += kind_[size_t(ids[i])] & 8 ? 6 : 3;
  return int(std::min<int64_t>(n, 100000)) * frame_;
}

void Phonon::embed(int32_t id, float* y) const {
  const Tensor& t = f_.tensor("emb");
  const uint8_t* p = t.data + size_t(id) * (t.bytes / size_t(tokens_));
  if (t.type == DType::f32) std::memcpy(y, p, size_t(dim_) * 4);
  else half_to_float(p, y, size_t(dim_));
}

// ---------------------------------------------------------------- frames

void Phonon::guest(const float* frames, int rows) {
  std::vector<float> x(frames, frames + ptrdiff_t(rows) * dim_);
  if (voice_ == speakers_) voice_ = -1;
  if (coming_ == speakers_) coming_ = -1;
  guest_.swap(x);
  guest_rows_ = rows;
}

void Phonon::prepare(int speaker, Work& w) {
  if (voice_ == speaker) return;
  voice_ = -1;
  if (coming_ != speaker) { lm_.back_to(0); coming_ = speaker; }      // one that was interrupted goes on from where it was
  const bool guest = speaker == speakers_;
  const int n = guest ? guest_rows_ : f_.tensor("v" + std::to_string(speaker)).dim[0];
  std::vector<float> x = guest ? guest_ : f_.floats("v" + std::to_string(speaker), n, dim_);
  for (int a = lm_.seen(); a < n; a += 32) {
    lm_.run(x.data() + ptrdiff_t(a) * dim_, std::min(32, n - a), w, 0);
    if (w.stopped()) return;
  }
  coming_ = -1;
  voice_ = speaker;
  voice_rows_ = n;
}

void Phonon::warm(int speaker, Work& w) {
  prepare(speaker, w);
  if (w.stopped() || step_ > 0) return;
  int32_t ids[4];
  for (int i = 0; i < 4; ++i) ids[i] = int32_t(1 + i) % tokens_;
  int steps = 0;
  speak({ids, 4, speaker, 0.0f, 0}, [&](std::vector<float>&, bool) { return ++steps < 3; }, w);
}

static void silu(const Kernels& k, const float* x, float* y, int n, float* t) {   // x / (1 + e^-x)
  for (int i = 0; i < n; ++i) t[i] = -x[i];
  k.exp(t, n);
  for (int i = 0; i < n; ++i) y[i] = x[i] / (1.0f + t[i]);
}

static void modulated(const float* x, const float* g, const float* b, const float* shift, const float* scale, float* y, int n) {
  float m = 0, v = 0;
  for (int i = 0; i < n; ++i) m += x[i];
  m /= float(n);
  for (int i = 0; i < n; ++i) v += (x[i] - m) * (x[i] - m);
  const float r = 1.0f / std::sqrt(v / float(n) + 1e-6f);
  for (int i = 0; i < n; ++i) {
    const float z = (x[i] - m) * r;
    y[i] = (g ? z * g[i] + b[i] : z) * (1.0f + scale[i]) + shift[i];
  }
}

void Phonon::flow(const float* z, const float* noise, float* latent, Work& w) {
  Scratch& s = (*w.scratch)[0];
  const int F = flow_;
  const size_t N = size_t(F);
  x_.resize(N); y_.resize(N); h_.resize(N); g_.resize(N); ada_.resize(3 * N);
  fi_.run(noise, latent_, 1, x_.data(), s);
  fc_.run(z, dim_, 1, h_.data(), s);
  silu(*k_, h_.data(), y_.data(), F, g_.data());
  for (const auto& b : flow_blocks_) {
    b->a.run(y_.data(), ada_.data(), w);
    b->n.run(x_.data(), h_.data(), 1);
    for (size_t i = 0; i < N; ++i) h_[i] = h_[i] * (1.0f + ada_[N + i]) + ada_[i];
    b->f1.run(h_.data(), F, 1, g_.data(), s);
    silu(*k_, g_.data(), h_.data(), F, z_.data());
    b->f2.run(h_.data(), F, 1, g_.data(), s);
    k_->mul_add(g_.data(), ada_.data() + 2 * N, x_.data(), x_.data(), F);
  }
  fa_.run(y_.data(), F, 1, ada_.data(), s);
  modulated(x_.data(), nullptr, nullptr, ada_.data(), ada_.data() + N, h_.data(), F);
  fo_.run(h_.data(), F, 1, latent, s);
  for (int i = 0; i < latent_; ++i) latent[i] += noise[i];
}

void Phonon::start_sound() {
  dec_.back_to(0);
  hold_.assign(size_t(d_dim_), 0.0f);
  in0_.clear(); in0_.add_zero(first_kernel_ - 1);
  for (auto& s : stages_) { s->before.clear(); s->before.add_zero(1); s->inner.clear(); s->inner.add_zero(res_kernel_ - 1); }
  last_.clear(); last_.add_zero(last_kernel_ - 1);
}

// one frame -> its sound. Every layer keeps the few rows it will need again, so nothing is computed twice.
void Phonon::decode(const float* latent, std::vector<float>& out, Work& w) {
  Scratch& s0 = (*w.scratch)[0];
  const size_t C = size_t(d_dim_), U = size_t(up_);
  std::vector<float>& a = d_row_;
  a.resize(C);
  dq_.run(latent, latent_, 1, a.data(), s0);
  d_x_.resize(U * C);
  float* x = d_x_.data();
  for (size_t j = 0; j < U; ++j) {
    k_->mul(hold_.data(), up_w_.data() + (U + j) * C, x + j * C, d_dim_);
    k_->mul_add(a.data(), up_w_.data() + j * C, x + j * C, x + j * C, d_dim_);
  }
  std::copy(a.begin(), a.end(), hold_.begin());
  dec_.run(x, up_, w);
  if (w.stopped()) return;
  std::copy(x, x + U * C, in0_.add(up_));
  float* y = stages_[0]->before.add(up_);
  w.pool->rows(up_, share(w, up_), [&](int b, int e, int id) {
    c0_.run(in0_.row(b), d_dim_, e - b, y + ptrdiff_t(b) * stages_[0]->in, (*w.scratch)[size_t(id)]);
  });
  in0_.drop(up_);
  int n = up_;
  for (size_t i = 0; i < stages_.size(); ++i) {
    Stage& g = *stages_[i];
    if (w.stopped()) return;
    const int m = n * g.ratio, o = g.out;
    k_->elu(g.before.row(1), n * g.in);
    Rows& to = i + 1 < stages_.size() ? stages_[i + 1]->before : last_;
    float* r = to.add(m);
    float* v = g.inner.add(m);
    // Rows are taken in groups: as many as possible while the weights are big, fewer once it is the sound itself that
    // would no longer fit in the fast cache.
    w.pool->rows(n, g.in * g.out >= 32768 ? share(w, n) : 48, [&](int b, int e, int id) {
      g.up.run(g.before.row(b), g.in, e - b, r + ptrdiff_t(b) * g.ratio * o, (*w.scratch)[size_t(id)]);
      std::copy(r + ptrdiff_t(b) * g.ratio * o, r + ptrdiff_t(e) * g.ratio * o, v + ptrdiff_t(b) * g.ratio * o);
      k_->elu(v + ptrdiff_t(b) * g.ratio * o, (e - b) * g.ratio * o);
    });
    g.before.drop(n);
    w.pool->rows(m, 96, [&](int b, int e, int id) {
      Scratch& s = (*w.scratch)[size_t(id)];
      const int c = e - b;
      s.a.at_least(size_t(c) * size_t(o));
      s.b.at_least(size_t(c) * size_t(o));
      g.a.run(g.inner.row(b), o, c, s.a.data(), s);
      k_->elu(s.a.data(), c * g.a.out());
      g.b.run(s.a.data(), g.a.out(), c, s.b.data(), s);
      k_->add(s.b.data(), r + ptrdiff_t(b) * o, c * o);
    });
    g.inner.drop(m);
    n = m;
  }
  k_->elu(last_.row(last_kernel_ - 1), n * stages_.back()->out);
  const size_t at = out.size();
  out.resize(at + size_t(n));
  c1_.run(last_.row(0), stages_.back()->out, n, out.data() + at, s0);
  last_.drop(n);
}

namespace {
class Noise {                                          // the same numbers on every phone
 public:
  explicit Noise(uint32_t seed) : s_(uint64_t(seed) * 0x9E3779B97F4A7C15ull + 0x632BE59BD9B4E019ull) {}
  float next() {
    if (kept_) { kept_ = false; return keep_; }
    double u, v, r;
    do { u = uniform(); v = uniform(); r = u * u + v * v; } while (r >= 1 || r < 1e-12);
    const double m = std::sqrt(-2 * std::log(r) / r);
    keep_ = float(v * m);
    kept_ = true;
    return float(u * m);
  }
 private:
  double uniform() {
    uint64_t z = (s_ += 0x9E3779B97F4A7C15ull);
    z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ull;
    z = (z ^ (z >> 27)) * 0x94D049BB133111EBull;
    return double((z ^ (z >> 31)) >> 11) * (2.0 / 9007199254740992.0) - 1.0;
  }
  uint64_t s_;
  bool kept_{false};
  float keep_{0};
};
}  // namespace

// The decoder starts from nothing with a click of 10 ms, the same for every text, and 100 ms of silence may follow it (not
// in Arabic): with the click left out, that silence is one more that nobody waits for.
static void settle(std::vector<float>& x) {
  if (x.size() < 720) return;
  for (size_t i = 240; i < 720; ++i) if (std::fabs(x[i]) > 0.003f) return;
  std::fill(x.begin(), x.begin() + 240, 0.0f);
}

// English: is the s at the end of these words the only hiss there (minutes, bus), so that a second one is a slip of the
// model? Not so in tests, faces, basis, his size: those are left alone.
bool Phonon::one_s(const int32_t* ids, const Part& p) const {
  if (lang_ != "en") return false;
  std::string t;
  for (int i = p.from; i < p.from + p.count; ++i) t += pieces_[size_t(ids[i])];
  std::string w[2];                                                    // the last word, and the one before it
  int n = 0;
  bool any = false;
  for (size_t i = t.size(); i > 0 && n < 2;) {
    const uint8_t c = uint8_t(t[--i]);
    const char l = char(c | 32);
    if (l >= 'a' && l <= 'z') { w[n].insert(w[n].begin(), l); any = true; }
    else if (c == '\'') continue;
    else if (c >= '0' && c <= '9') return false;
    else if (c == 0x81 && any) { ++n; any = false; }                   // the sign for a space ends so
    else if (c >= 0x80 && c != 0x81 && c != 0x96 && c != 0xE2) return false;
  }
  std::string& a = w[0];
  if (a.size() < 2 || a.back() != 's') return false;
  while (!a.empty() && a.back() == 's') a.pop_back();
  const auto hiss = [](const std::string& x) {
    for (size_t i = 0; i < x.size(); ++i) {
      const char c = x[i], next = i + 1 < x.size() ? x[i + 1] : 0;
      const bool soft = next == 'e' || next == 'i' || next == 'y';
      if (std::strchr("szxj", c) || ((c == 'c' || c == 'g') && soft) || (c == 'c' && next == 'h') || (c == 't' && next == 'i')) return true;
    }
    return false;
  };
  if (a.find_first_of("aeiouy") == std::string::npos || hiss(a)) return false;
  const std::string& b = w[1];
  return !hiss(b.size() > 3 ? b.substr(b.size() - 3) : b);
}

// The model sometimes says the s at the end of a text again (minutes-s, minutes-es), or lets a t follow it (bust for
// bus), after a moment of silence or of a faint murmur. So what comes after such an s waits until a full vowel shows
// that the text goes on; when the text ends first, it is left out. Everything else passes as it is.
namespace {
class Echo {
 public:
  explicit Echo(bool on) : on_(on) {}
  void run(std::vector<float>& x, bool near_end, bool last) {
    if (!on_) return;
    const size_t had = held_.size();
    held_.insert(held_.end(), x.begin(), x.end());
    for (size_t i = had; i < held_.size(); ++i) {
      const float v = held_[i], d = v - before_;
      before_ = v;
      all_ += double(v) * v;
      steep_ += double(d) * d;
      if (++n_ < kBlock) continue;
      block(i + 1, all_ / n_, steep_ / (all_ + 1e-12), near_end);
      n_ = 0;
      all_ = steep_ = 0;
    }
    if (last && low_ >= 3 && more_) {                                  // a second one: the sound ends with the first
      const size_t e = std::min(from_ + size_t(kBlock), held_.size());
      for (size_t i = from_; i < e; ++i) held_[i] *= float(e - i) / float(e - from_);
      held_.resize(e);
      low_ = 0;
    }
    const size_t out = last || !low_ ? held_.size() : from_;
    x.assign(held_.begin(), held_.begin() + ptrdiff_t(out));
    held_.erase(held_.begin(), held_.begin() + ptrdiff_t(out));
    from_ -= std::min(from_, out);
  }

 private:
  static constexpr int kBlock = 240;                                   // 10 ms
  void block(size_t end, double e, double steep, bool near_end) {      // steep: under 0.5 a voice, over 1.9 a hiss
    if (low_) {
      if (steep < 0.5 && e > loud_ * 0.03) { low_ = hiss_ = 0; top_ = 0; more_ = false; return; }
      if (low_ >= 3) { more_ |= e > 1e-5 && e > floor_ * 8; floor_ = std::min(floor_, e); return; }
      if (e < top_ * 0.04 || (steep < 1.2 && e < loud_ * 0.02)) { ++low_; floor_ = std::min(floor_, e); return; }
      low_ = 0;
    }
    if (steep < 0.5) loud_ = std::max(loud_, e);
    if (steep > 1.9 && e > loud_ * 0.0005 && e > top_ * 0.04) {
      ++hiss_;
      top_ = std::max(top_, e);
    } else if (hiss_ >= 5 && e < top_ * 0.04) {                        // 14 dB below it: it is over
      if (near_end) { low_ = 1; floor_ = e; from_ = end - size_t(kBlock); }
    } else {
      hiss_ = 0;
      top_ = 0;
    }
  }
  const bool on_;
  bool more_{false};                                                   // something new was heard after it
  int n_{0}, hiss_{0}, low_{0};
  float before_{0};
  double all_{0}, steep_{0}, loud_{0}, top_{0}, floor_{0};
  size_t from_{0};
  std::vector<float> held_;                                            // it waits from from_ on
};
}  // namespace

bool Phonon::speak(const Request& r, const std::function<bool(std::vector<float>&, bool)>& out, Work& w) {
  prepare(r.speaker, w);
  if (w.stopped()) return false;
  z_.resize(size_t(std::max(dim_, flow_)));
  // While one frame becomes sound, the model already works on the next one; what each of the two reads from memory is
  // read by one thread only. Whoever has no more to do helps with the sound. With one thread they take turns, and the
  // result is the same.
  const int threads = w.pool->threads();
  if (!one_) { one_.reset(new Pool(1)); crew_.reset(new Pool(1)); }
  d_scratch_.resize(size_t(threads));
  Work wm = w, wd = w;                                                // the model's and the decoder's own means
  wm.pool = one_.get();
  wd.pool = crew_.get();
  wd.scratch = &d_scratch_;
  Scratch& s0 = (*w.scratch)[0];
  const float dev = std::sqrt(r.temperature < 0 ? own_temperature_ : r.temperature);
  std::vector<float> noise(size_t(latent_), 0.0f), now(size_t(latent_), 0.0f), next(size_t(latent_), 0.0f), sound;
  const std::vector<Part> all = parts(r.ids, r.count);
  for (size_t p = 0; p < all.size(); ++p) {
    const Part& part = all[p];
    Noise dice(r.seed);
    lm_.back_to(voice_rows_);
    start_sound();
    // the text and the first step together
    std::vector<float> x(size_t(part.count + 1) * size_t(dim_));
    for (int i = 0; i < part.count; ++i) embed(r.ids[part.from + i], x.data() + ptrdiff_t(i) * dim_);
    in_.run(bos_.data(), latent_, 1, x.data() + ptrdiff_t(part.count) * dim_, s0);
    lm_.run(x.data(), part.count + 1, w, 1);
    if (w.stopped()) return false;
    std::vector<float> row(x.end() - dim_, x.end()), h(size_t(dim_), 0.0f);
    const auto frame = [&](float* latent) {                           // from where the model stands: its end mark
      on_.run(row.data(), h.data(), 1);
      float end = 0;
      eos_.run(h.data(), dim_, 1, &end, s0);
      for (float& v : noise) v = dev > 0 ? dice.next() * dev : 0.0f;
      flow(h.data(), noise.data(), latent, wm);
      return end;
    };
    wm.pool = w.pool;                                                 // nobody else has work yet
    float end = frame(now.data()), after = 0;
    // Real speech takes about one step for a piece, two and a half at most; beyond that the model has lost its way.
    int most = 4 * (part.count + 3) + 6;
    for (int i = 0; i < part.count; ++i) most += kind_[size_t(r.ids[part.from + i])] & 8 ? 8 : 0;
    int left = -1, quiet = 0;
    bool heard = false;
    Echo echo(one_s(r.ids, part));
    for (int t = 0;; ++t) {
      if (end > end_at_ && left < 0) left = part.words <= 4 ? 3 : 1;
      bool last = left == 0 || t + 1 >= most;
      const auto step = [&](int job) {
        if (job == 0) { decode(now.data(), sound, wd); return; }
        in_.run(now.data(), latent_, 1, row.data(), s0);
        lm_.run(row.data(), 1, wm);
        if (!w.stopped()) after = frame(next.data());
      };
      // The listener waits for the first frame of the text: everyone works on its sound, and then on the next step.
      const bool opening = threads > 1 && p == 0 && t == 0;
      const bool together = threads > 1 && !last && !opening;
      wm.pool = opening ? w.pool : one_.get();
      wd.pool = opening ? w.pool : crew_.get();
      double work = 0;
      auto began = std::chrono::steady_clock::now();
      const auto lap = [&] {
        const auto t1 = std::chrono::steady_clock::now();
        work += std::chrono::duration<double>(t1 - began).count();
        began = t1;
      };
      if (together) {
        crew_->welcome();
        w.pool->rows(threads, 1, [&](int a, int, int) {
          struct Leave { Pool* p; ~Leave() { if (p) p->dismiss(); } };
          if (a == 0) { Leave done{crew_.get()}; step(0); return; }
          if (a == 1) step(1);
          crew_->help(a);
        });
      } else step(0);
      lap();
      if (w.stopped()) return false;
      // The model often goes on for a second in silence before it says that the text is over, but its end mark, far below
      // zero while there is something left to say, has already risen by then: silence with a risen mark is the end.
      if (t == 0) settle(sound);
      float top = 0;
      for (float v : sound) top = std::max(top, std::fabs(v));
      heard |= top > 0.03f;
      if (top > 0.01f || end < -4.0f) quiet = 0;
      else ++quiet;
      last |= heard && quiet > (p + 1 == all.size() ? 0 : 1);
      echo.run(sound, t >= part.count, last);
      if (!out(sound, last && p + 1 == all.size())) return false;
      sound.clear();
      if (last) break;
      if (left > 0) --left;
      began = std::chrono::steady_clock::now();                       // the listener's time is not counted
      if (!together) { step(1); if (w.stopped()) return false; lap(); }
      // believed at once when it takes longer than thought, slowly when it takes less; the first one also read the weights in,
      // and is no measure for the others.
      if (!opening || !steps_) step_ = steps_ < 2 ? work : step_ + (work - step_) * (work > step_ ? 0.3 : 0.1);
      ++steps_;
      now.swap(next);
      end = after;
    }
  }
  return true;
}

}  // namespace fneural
