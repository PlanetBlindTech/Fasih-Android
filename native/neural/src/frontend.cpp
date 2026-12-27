#include "frontend.h"
#include "../espeak/english.h"
#include <sstream>
#include <cstring>
#include <cstdlib>
#include <mutex>
namespace fneural {
namespace {
typedef std::u32string S;
const char32_t kA = 0x64E, kU = 0x64F, kI = 0x650, kShadda = 0x651, kSukun = 0x652, kDagger = 0x670, kAn = 0x64B, kWasl = 0x671;

bool in(char32_t c, const char32_t* set) { for (; *set; ++set) if (*set == c) return true; return false; }
bool mark(char32_t c) { return (c >= 0x64B && c <= 0x652) || c == kDagger; }
bool letter(char32_t c) { return c >= 0x621 && c <= 0x64A; }
bool punct(char32_t c) { return in(c, U".,!?،؛؟;:"); }
bool space(char32_t c) {
  return (c >= 9 && c <= 13) || (c >= 0x1C && c <= 0x20) || c == 0x85 || c == 0xA0 || c == 0x1680 || (c >= 0x2000 && c <= 0x200A) ||
         c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F || c == 0x3000;
}
bool starts(const S& s, const char32_t* p) { return s.compare(0, std::char_traits<char32_t>::length(p), p) == 0; }
bool ends(const S& s, const char32_t* p) { const size_t n = std::char_traits<char32_t>::length(p); return s.size() >= n && s.compare(s.size() - n, n, p) == 0; }

S bare(const S& w) {
  S o;
  for (char32_t c : w) if (!mark(c)) o += c == kWasl ? U'ا' : c;
  return o;
}
S ending_dropped(S w) {
  while (!w.empty() && w.back() >= 0x64B && w.back() <= 0x650) w.pop_back();
  return w;
}

struct Token { S before, word, after; bool blank; S raw; };            // punctuation, word, punctuation
std::vector<Token> tokens(const S& t) {
  std::vector<Token> v;
  for (size_t i = 0; i < t.size();) {
    size_t j = i;
    const bool sp = space(t[i]);
    while (j < t.size() && space(t[j]) == sp) ++j;
    Token k;
    k.blank = sp;
    k.raw = t.substr(i, j - i);
    if (!sp) {
      size_t a = i, z = j;
      while (a < j && punct(t[a])) ++a;
      while (z > a && punct(t[z - 1])) --z;
      k.before = t.substr(i, a - i); k.word = t.substr(a, z - a); k.after = t.substr(z, j - z);
    }
    v.push_back(k);
    i = j;
  }
  return v;
}

// The name of God in any of its written forms -> a spelling that is read right.
S god(const S& w, bool first) {
  for (int p = in(w.empty() ? 0 : w[0], U"وفتب") ? 1 : 0; p >= 0; --p) {
    size_t i0 = 0;
    if (p) { i0 = 1; if (i0 < w.size() && (w[i0] == kA || w[i0] == kI)) ++i0; }
    for (int l = i0 < w.size() && w[i0] == U'ل' ? 1 : 0; l >= 0; --l) {
      size_t i1 = i0;
      if (l) { ++i1; if (i1 < w.size() && w[i1] == kI) ++i1; }
      const size_t core = i1;
      if (i1 < w.size() && (w[i1] == U'ا' || w[i1] == kWasl)) ++i1;
      size_t n = 0;
      while (n < 2 && i1 < w.size() && w[i1] == U'ل') { ++i1; ++n; }
      if (!n) continue;
      while (i1 < w.size() && (w[i1] == kShadda || w[i1] == kA || w[i1] == kDagger)) ++i1;
      if (i1 < w.size() && w[i1] == U'ا') ++i1;
      if (i1 >= w.size() || w[i1] != U'ه') continue;
      const size_t e = ++i1;
      while (i1 < w.size() && w[i1] >= 0x64B && w[i1] <= 0x652) ++i1;
      if (i1 != w.size()) continue;
      const S pre = w.substr(0, i0), end = w.substr(e);
      const S name = {U'ل', U'ل', kShadda, kA, U'ا', U'ه'};
      if (l) return pre + S{U'ل', kI, U'ل', kShadda, kA, U'ا', U'ه'} + end;
      if (w.find(U"لل", core) == S::npos) return w;
      if (!pre.empty()) return pre + name + end;
      return (first ? S{U'أ', kA} : S{kWasl}) + name + end;
    }
  }
  return w;
}

// Words whose written form hides a long vowel or shows a letter that is not said, as they are said. The shadda is written
// before its vowel here (as fix_text puts it), so that a pause can drop the vowel.
const std::map<S, S>& said_words() {
  static const std::map<S, S> t = {
      {U"هذا", U"هَاذَا"}, {U"هذ", U"هَاذَ"}, {U"هذه", U"هَاذِهِ"}, {U"هذان", U"هَاذَانِ"}, {U"هذين", U"هَاذَيْنِ"},
      {U"هؤلاء", U"هَاؤُلَاءِ"}, {U"ذلك", U"ذَالِكَ"}, {U"ذلكم", U"ذَالِكُمْ"}, {U"ذلكما", U"ذَالِكُمَا"},
      {U"أولئك", U"أُلَائِكَ"}, {U"أولو", U"أُلُو"}, {U"أولي", U"أُلِي"}, {U"الرحمن", U"الرَّحْمَانِ"},
      {U"رحمن", U"رَحْمَانُ"}, {U"إله", U"إِلَاهٌ"}, {U"الإله", U"الْإِلَاهُ"}, {U"اللهم", U"اللَّاهُمَّ"},
      {U"طه", U"طَاهَا"}, {U"داود", U"دَاوُودُ"}, {U"عمرو", U"عَمْرٌ"}, {U"مائة", U"مِئَةٌ"}};
  return t;
}
S said(const S& w, bool pause) {
  const S b = bare(w);
  if (b == U"أولو" && starts(w, U"أَوَ")) return w;                    // "even if", another word
  const auto& t = said_words();
  auto hit = t.find(b);
  S pre;
  size_t k = 0;
  for (size_t n = 1; n <= 2; ++n) {                                    // up to two one-letter prefixes
    if (hit != t.end() || b.size() <= n + 1 || !in(b[n - 1], U"وفبكل")) break;
    ++k;
    while (k < w.size() && mark(w[k])) ++k;
    hit = t.find(b.substr(n));
    if (hit == t.end()) continue;
    for (size_t i = 0; i < k;) {
      const char32_t c = w[i++];
      if (mark(c)) continue;
      pre += c;
      const size_t m = i;
      while (i < k && mark(w[i])) pre += w[i++];
      if (i == m) pre += in(c, U"بل") ? kI : kA;
    }
  }
  if (hit == t.end()) {                                                // لكن and its forms: a long a after the lam
    size_t i = 0;
    if (!w.empty() && in(w[0], U"وف")) { ++i; while (i < w.size() && mark(w[i])) ++i; }
    const size_t p = i;
    if (i >= w.size() || w[i] != U'ل') return w;
    ++i;
    while (i < w.size() && mark(w[i])) ++i;
    if (i < w.size() && w[i] == U'ك' && starts(bare(w.substr(i)), U"كن")) return w.substr(0, p) + S{U'ل', kA, U'ا'} + w.substr(i);
    return w;
  }
  const S out = pre + hit->second;
  return pause && hit->second.back() != U'ا' ? ending_dropped(out) : out;
}

// hamzat al-wasl at the start of speech or after a pause is said
S wasl_said(const S& w) {
  if (w.size() > 2 && (w[0] == kWasl || w[0] == U'ا')) {
    if (w[1] == U'ل') return S{U'أ', kA} + w.substr(1);
    if (w[1] == kU) return S{U'أ'} + w.substr(1);
    if (w[2] == kSukun || w[2] == kShadda) return S{U'إ', kI} + w.substr(1);
  }
  return w;
}

// the article before a sun letter, as the letter voices were trained to read it: a bare lam, then the letter doubled
S sun_article(const S& w) {
  size_t i = 0;
  if (!w.empty() && in(w[0], U"وفبك")) { ++i; if (i < w.size() && (w[i] == kA || w[i] == kI)) ++i; }
  const size_t p = i;
  if (i >= w.size() || (w[i] != kWasl && w[i] != U'ا')) return w;
  if (++i >= w.size() || w[i] != U'ل') return w;
  ++i;
  bool sukun = false;
  if (i < w.size() && w[i] == kSukun) { sukun = true; ++i; }
  if (i >= w.size() || !in(w[i], U"تثدذرزسشصضطظلن")) return w;
  const char32_t sun = w[i++];
  S marks;
  bool doubled = false;
  for (; i < w.size() && w[i] >= 0x64B && w[i] <= 0x652; ++i) {
    if (w[i] == kShadda) doubled = true;
    else if (w[i] != kSukun) marks += w[i];
  }
  if (sukun && !doubled) return w;                                     // ٱلْتَقَى: no article
  return w.substr(0, p) + S{U'ا', U'ل', sun} + marks + S{kShadda} + w.substr(i);
}
}  // namespace

std::u32string from_utf8(const char* s) {
  S o;
  if (!s) return o;
  const unsigned char* p = reinterpret_cast<const unsigned char*>(s);
  while (*p) {
    char32_t c = *p++;
    const int n = c < 0x80 ? 0 : c >= 0xC2 && c < 0xE0 ? 1 : c >= 0xE0 && c < 0xF0 ? 2 : c >= 0xF0 && c < 0xF5 ? 3 : -1;
    if (n < 0) continue;
    if (n) c &= 0x3Fu >> n;
    int k = 0;
    for (; k < n && (*p & 0xC0) == 0x80; ++k) c = (c << 6) | (*p++ & 0x3Fu);
    if (k < n || (n == 2 && c < 0x800) || (n == 3 && c < 0x10000) || c > 0x10FFFF || (c >= 0xD800 && c < 0xE000)) continue;
    o += c;
  }
  return o;
}
std::string to_utf8(const std::u32string& s) {
  std::string o;
  for (char32_t c : s) {
    if (c < 0x80) o += char(c);
    else if (c < 0x800) { o += char(0xC0 | (c >> 6)); o += char(0x80 | (c & 63)); }
    else if (c < 0x10000) { o += char(0xE0 | (c >> 12)); o += char(0x80 | ((c >> 6) & 63)); o += char(0x80 | (c & 63)); }
    else { o += char(0xF0 | (c >> 18)); o += char(0x80 | ((c >> 12) & 63)); o += char(0x80 | ((c >> 6) & 63)); o += char(0x80 | (c & 63)); }
  }
  return o;
}

// A consonant that ends a word at a pause with no mark on it (بِوُضُوح.) came out 5 to 30 dB too weak, some not at all:
// the voice expects its sukun, and says it clearly with one. Long vowels and ta marbuta are left as they are.
static bool wants_sukun(const S& w) { return w.size() > 2 && letter(w.back()) && !in(w.back(), U"اىآةويـ"); }

std::u32string fix_chars(const std::u32string& text, bool final_sukun) {
  S out;
  bool first = true;
  const std::vector<Token> v = tokens(text);
  size_t last = v.size();
  for (size_t i = 0; i < v.size(); ++i) if (!v[i].blank) last = i;
  for (size_t i = 0; i < v.size(); ++i) {
    const Token& k = v[i];
    if (k.blank) { out += k.raw; continue; }
    if (!k.before.empty()) first = true;
    S w = k.word;
    const S b = bare(w);
    if (b == U"هؤلاء" || b == U"أولئك") w = said(w, !k.after.empty());
    w = sun_article(w);
    if (first) w = wasl_said(w);
    if ((!k.after.empty() || i == last) && final_sukun && wants_sukun(w)) w += kSukun;
    out += k.before + w + k.after;
    first = !k.after.empty();
  }
  return out;
}

std::u32string fix_text(const std::u32string& text) {
  S t;
  for (size_t i = 0; i < text.size(); ++i) {                           // shadda before the vowel
    if (text[i] >= 0x64B && text[i] <= 0x650 && i + 1 < text.size() && text[i + 1] == kShadda) { t += kShadda; t += text[i++]; }
    else t += text[i];
  }
  S o;
  auto at_end = [](const S& s, size_t i) { return i >= s.size() || (i + 1 == s.size() && s[i] == U'\n') || punct(s[i]); };
  for (size_t i = 0; i < t.size(); ++i) {                              // ذَهَبُوا: its alif is not read
    if (t[i] == kU && i + 1 < t.size() && t[i + 1] == U'و') {
      size_t j = i + 2;
      if (j < t.size() && t[j] == kSukun) ++j;
      if (j < t.size() && t[j] == U'ا' && (at_end(t, j + 1) || space(t[j + 1]))) { o += kU; o += U'و'; i = j; continue; }
    }
    o += t[i];
  }
  // -an written with an alif (then with an alif maqsura): a long a at a pause, -an inside
  for (const char32_t seat : {U'ا', U'ى'}) {
    t.swap(o); o.clear();
    for (size_t i = 0; i < t.size(); ++i) {
      const bool pair = i + 1 < t.size() && ((t[i] == kAn && t[i + 1] == seat) || (t[i] == seat && t[i + 1] == kAn));
      if (pair && at_end(t, i + 2)) { o += kA; o += seat; ++i; }
      else o += t[i];
    }
    if (seat == U'ا') {
      for (const S& p : {S{kAn, seat}, S{seat, kAn}})
        for (size_t i = 0; (i = o.find(p, i)) != S::npos; ++i) o.replace(i, 2, S{kAn});
    } else {
      t.swap(o); o.clear();
      for (size_t i = 0; i < t.size(); ++i) {
        const bool pair = i + 1 < t.size() && ((t[i] == kAn && t[i + 1] == seat) || (t[i] == seat && t[i + 1] == kAn));
        o += pair ? kAn : t[i];
        if (pair) ++i;
      }
    }
  }
  t.clear();
  for (char32_t c : o) {                                               // the dagger alif is a long a
    if (c != kDagger) { t += c; continue; }
    if (t.empty() || t.back() != kA) t += kA;
    t += U'ا';
  }
  const std::vector<Token> v = tokens(t);
  size_t last = v.size();
  for (size_t i = 0; i < v.size(); ++i) if (!v[i].blank) last = i;
  S out;
  bool first = true;
  for (size_t i = 0; i < v.size(); ++i) {
    const Token& k = v[i];
    if (k.blank) { out += k.raw; continue; }
    if (!k.before.empty()) first = true;
    const bool pause = !k.after.empty() || i == last;
    S w = said(god(k.word, first), pause);
    if (first) w = wasl_said(w);
    if (pause && w.size() > 2 && w.back() == U'ة') w.back() = U'ه';
    else if (!pause && w.size() > 2 && w.back() == U'ه' && !ends(bare(w), U"له")) w += w[w.size() - 2] == kI || w[w.size() - 2] == U'ي' ? kI : kU;
    for (char32_t& c : w) if (c == kWasl) c = U'ا';
    out += k.before + w + k.after;
    first = !k.after.empty();
  }
  return out;
}

static bool stop_mark(const std::string& s) { return s.size() == 1 && std::strchr(".,?!", s[0]); }

std::vector<std::string> arabic_tokens(const std::u32string& text, const SoundRules& rules) {
  S t;
  for (char32_t c : fix_text(text)) {
    if (c == U'،' || c == U'؛' || c == U';' || c == U':') c = U',';
    else if (c == U'؟') c = U'?';
    else if (!((c >= 0x621 && c <= 0x652) || c == kDagger || c == U'.' || c == U',' || c == U'!' || c == U'?')) c = U' ';
    if (c == U' ' && (t.empty() || t.back() == U' ')) continue;
    t += c;
  }
  while (!t.empty() && t.back() == U' ') t.pop_back();
  if (t.empty()) return {};
  size_t e = t.size();
  while (e && mark(t[e - 1])) --e;
  if (e && letter(t[e - 1])) t += U" .";                               // a clean ending; its silence is cut later
  std::vector<std::string> tk = rules.read(t);

  // The phonetiser takes ka- or wa- and an alif for a prefix and an article: كَانَ and وَاحِدٌ get their long a back.
  std::vector<S> words;
  for (size_t i = 0; i < t.size();) {
    size_t j = t.find(U' ', i);
    if (j == S::npos) j = t.size();
    bool any = false;
    for (size_t k = i; k < j; ++k) any |= !in(t[k], U".,!?");
    if (any) words.push_back(t.substr(i, j - i));
    i = j + 1;
  }
  std::vector<std::vector<size_t>> groups(1);
  for (size_t i = 0; i < tk.size(); ++i) { if (tk[i] == "_+_") groups.emplace_back(); else groups.back().push_back(i); }
  std::vector<std::vector<size_t>> real;
  for (const auto& g : groups) {
    bool any = false;
    for (size_t i : g) any |= !stop_mark(tk[i]) && tk[i] != "_eos_";
    if (any) real.push_back(g);
  }
  if (real.size() == words.size())
    for (size_t k = 0; k < words.size(); ++k) {
      const S& w = words[k];
      size_t i = 1;
      if (!in(w[0], U"كو")) continue;
      if (i < w.size() && w[i] == kA) ++i;
      if (i + 2 < w.size() && w[i] == U'ا' && letter(w[i + 1]) && w[i + 2] >= 0x64B && w[i + 2] <= 0x651 && real[k].size() > 1 && tk[real[k][1]] == "a")
        tk[real[k][1]] = "aa";
    }

  std::vector<std::string> out;                                        // -na before another word, and a long a at a pause, came out short
  for (size_t i = 0; i < tk.size(); ++i) {
    out.push_back(tk[i]);
    if (tk[i] != "aa") continue;
    const std::string next = i + 1 < tk.size() ? tk[i + 1] : std::string();
    if (i && tk[i - 1] == "n" && next == "_+_" && i + 2 < tk.size() && tk[i + 2] != "_eos_") out.push_back("aa");
    else if (stop_mark(next)) out.push_back("aa");
  }
  return out;
}

FrontEnd::FrontEnd(const ModelFile& f) {
  const char* k = f.text("frontend");
  if (!k || !*k) return;
  kind_ = !std::strcmp(k, "chars") ? chars : !std::strcmp(k, "arabic") ? arabic : !std::strcmp(k, "english") ? english : !std::strcmp(k, "ipa") ? ipa : none;
  if (kind_ == none) throw file_error(f.path() + ": a way of reading this engine does not know");
  sukun_ = f.integer("final_sukun", 0, 1, 1) != 0;
  lead_space_ = f.integer("lead_space", 0, 1, 1) != 0;
  if (kind_ == arabic) {
    const char* r = f.text("rules");
    if (!r) throw file_error(f.path() + ": this voice came without its reading rules");
    try { rules_.reset(new SoundRules(r)); } catch (const std::runtime_error& e) { throw file_error(f.path() + ": " + e.what()); }
  }
  if (kind_ == english) {
    auto bytes = [&](const char* name, size_t least) -> const Tensor& {
      const Tensor& t = f.tensor(name);
      if (t.type != DType::i8 || t.nd != 1 || t.bytes < least || t.bytes > (1u << 24)) throw file_error(f.path() + ": wrong shape of " + name);
      return t;
    };
    const Tensor &d = bytes("es.dict", 8192), &t = bytes("es.tables", 64), &p = bytes("es.programs", 64);
    dict_.assign(d.data, d.data + d.bytes);
    tables_.resize(t.bytes / 4 + 1);
    std::memcpy(tables_.data(), t.data, tables_size_ = t.bytes);
    programs_.resize(p.bytes / 4 + 1);
    std::memcpy(programs_.data(), p.data, programs_size_ = p.bytes);
    to_ipa("a");                                                       // a damaged reader is found now, not at the first word
  }
  const char* s = f.text("symbols");
  const int n = f.integer("tokens", 1, 65536);
  if (!s) throw file_error(f.path() + ": no symbols");
  while (*s) {                                                         // "id symbol" lines
    char* e = nullptr;
    const long id = std::strtol(s, &e, 10);
    if (e == s || *e != ' ' || id < 0 || id >= n) throw file_error(f.path() + ": wrong symbols");
    const char* z = std::strchr(e + 1, '\n');
    const std::string name = z ? std::string(e + 1, size_t(z - e - 1)) : std::string(e + 1);
    symbol_[name] = int32_t(id);
    s = z ? z + 1 : e + 1 + name.size();
  }
}

// eSpeak NG keeps its state in one place for the whole program: one voice at a time, and the last to read owns it
static std::mutex es_lock;
static const void* es_owner = nullptr;
static std::string es_language;
static void es_release(const void* owner) {
  std::lock_guard<std::mutex> l(es_lock);
  if (es_owner == owner) { fn_es_close(); es_owner = nullptr; }
}
FrontEnd::~FrontEnd() { es_release(this); }
std::string FrontEnd::to_ipa(const std::string& text) const {
  std::lock_guard<std::mutex> l(es_lock);
  if (es_owner != this) {
    es_owner = nullptr;
    const fn_es_dictionary d{"en", dict_.data(), int(dict_.size())};
    if (fn_es_open("en-us", &d, 1, reinterpret_cast<const unsigned char*>(tables_.data()), int(tables_size_),
                   reinterpret_cast<const unsigned short*>(programs_.data()), int(programs_size_)))
      throw file_error("the English reader could not start");
    es_owner = this;
  }
  std::unique_ptr<char, decltype(&std::free)> p(fn_es_ipa(text.c_str()), std::free);
  return p ? std::string(p.get()) : std::string();
}

Sounds::Sounds(const ModelFile& f) : file_(f) {}
Sounds::~Sounds() { es_release(this); }
std::string Sounds::of(const std::string& language, const std::string& text, bool names) const {
  std::lock_guard<std::mutex> l(es_lock);
  if (es_owner != this || es_language != language) {
    es_owner = nullptr;
    fn_es_dictionary d[FN_ES_DICTIONARIES] = {};
    int n = 0;
    auto bytes = [&](const std::string& name) -> const Tensor& {
      const Tensor& t = file_.tensor(name);
      if (t.type != DType::i8 || t.nd != 1 || t.bytes < 64 || t.bytes > (1u << 26)) throw file_error(file_.path() + ": wrong shape of " + name);
      return t;
    };
    const char* list = file_.text("es.dicts");                         // "ru en"
    std::istringstream names_of(list ? list : "");
    for (std::string k; n < FN_ES_DICTIONARIES && names_of >> k; ++n) {
      if (k.size() >= sizeof d[n].name) throw file_error(file_.path() + ": a wrong dictionary");
      std::memcpy(d[n].name, k.c_str(), k.size() + 1);
      const Tensor& t = bytes("es.dict." + k);
      d[n].data = t.data;
      d[n].size = int(t.bytes);
    }
    const Tensor &t = bytes("es.tables"), &p = bytes("es.programs");
    if (n == 0 || fn_es_open(language.c_str(), d, n, t.data, int(t.bytes), reinterpret_cast<const unsigned short*>(p.data), int(p.bytes)))
      throw file_error("the reader of this language could not start");
    es_owner = this;
    es_language = language;
  }
  std::unique_ptr<char, decltype(&std::free)> p(fn_es_sounds(text.c_str(), names), std::free);
  return p ? std::string(p.get()) : std::string();
}

std::vector<int32_t> FrontEnd::ids(const char* text) const {
  std::vector<int32_t> v;
  S t = from_utf8(text);
  if (kind_ == arabic) {
    for (const std::string& k : arabic_tokens(t, *rules_)) { const auto it = symbol_.find(k); if (it != symbol_.end()) v.push_back(it->second); }
    return v;
  }
  if (kind_ == english) {
    // the marks of an Arabic text that go along with the English words in it, as English ones
    for (char32_t& c : t) c = c == U'،' ? U',' : c == U'؟' ? U'?' : c == U'؛' ? U';' : c == U'٫' ? U'.' : c == U'٬' ? U',' : c;
    t = from_utf8(to_ipa(to_utf8(t)).c_str());
  }
  if (kind_ == chars) {
    t = fix_chars(t, sukun_);
    for (char32_t& c : t) c = c == U'،' ? U',' : c == U'؟' ? U'?' : c == U'؛' ? U';' : c;
  }
  size_t a = 0, z = t.size();
  while (a < z && space(t[a])) ++a;
  while (z > a && space(t[z - 1])) --z;
  t = t.substr(a, z - a);
  if (t.empty()) return v;
  if (!in(t.back(), U".!?")) t += U'.';                                // a clean ending
  if (kind_ == chars && lead_space_) t.insert(t.begin(), U' ');                       // without it the first sound came cut short
  for (char32_t c : t) { const auto it = symbol_.find(to_utf8(S(1, c))); if (it != symbol_.end()) v.push_back(it->second); }
  return v;
}
}  // namespace fneural
