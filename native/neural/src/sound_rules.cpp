#include "sound_rules.h"
#include <stdexcept>
#include "frontend.h"
namespace fneural {
namespace {
typedef std::vector<std::string> Words;
Words split(const std::string& s) {
  Words v;
  for (size_t i = 0; i < s.size();) {
    size_t j = s.find(' ', i);
    if (j == std::string::npos) j = s.size();
    if (j > i) v.push_back(s.substr(i, j - i));
    i = j + 1;
  }
  return v;
}
bool has(const std::string& set, char c) { return set.find(c) != std::string::npos; }
// in a rule "_" is a space and a lone "-" is nothing
std::string plain(std::string s) {
  if (s == "-") return std::string();
  for (char& c : s) if (c == '_') c = ' ';
  return s;
}
}  // namespace

SoundRules::SoundRules(const std::string& text) {
  auto set = [](std::string s) {
    Set r;
    if (s == ".") { r.other = true; return r; }
    if (s.size() > 1 && s[0] == '!') { r.other = true; s.erase(0, 1); }
    r.in = plain(s);
    return r;
  };
  size_t line = 0;
  for (size_t i = 0; i < text.size();) {
    size_t j = text.find('\n', i);
    if (j == std::string::npos) j = text.size();
    ++line;
    const std::string l = text.substr(i, j - i);
    i = j + 1;
    const Words w = split(l);
    if (w.empty() || w[0][0] == '#') continue;
    const std::string& k = w[0];
    const size_t n = w.size();
    bool good = true;
    if (k == "letter" && n == 3 && w[2].size() == 1) {
      const std::u32string c = from_utf8(w[1].c_str());
      if (c.size() == 1) letter_[c[0]] = w[2][0]; else good = false;
    } else if (k == "sub" && n == 3) {
      sub_.emplace_back(plain(w[1]), plain(w[2]));
      good = !sub_.back().first.empty();
    } else if (k == "pass" && n == 1) {
      passes_.emplace_back();
    } else if (k == "edit" && (n == 5 || (n == 6 && w[5] == "next")) && !passes_.empty()) {
      passes_.back().push_back({set(w[1]), set(w[2]), set(w[3]), plain(w[4]), n == 6});
    } else if (k == "marks" && n == 2) { marks_ = w[1];
    } else if (k == "skipped" && n == 2) { skipped_ = w[1];
    } else if (k == "dark" && n == 2) { dark_ = w[1];
    } else if (k == "darkbefore" && n == 2) { dark_before_ = w[1];
    } else if (k == "light" && n == 2) { light_ = w[1];
    } else if ((k == "word" || k == "always") && n >= 3) {
      auto& r = words_[w[1]];
      r.emplace_back();
      for (size_t a = 2; a < n; ++a) { if (w[a] == "/") r.emplace_back(); else r.back().push_back(w[a]); }
      for (const Words& x : r) good &= !x.empty();
      if (k == "always") always_[w[1]] = true;
    } else if (k == "last" && n >= 3 && w[1].size() == 1) {
      last_[w[1][0]] = Words(w.begin() + 2, w.end());
    } else if (k == "rule" && n >= 9) {
      // rule <letters> <two before> <before> <after> <two after> <least letters> <sounds> <sounds near a dark letter> [open]
      Rule r;
      r.p2 = set(w[2]); r.p1 = set(w[3]); r.n1 = set(w[4]); r.n2 = set(w[5]);
      r.least = size_t(w[6].size() == 1 && w[6][0] >= '0' && w[6][0] <= '9' ? w[6][0] - '0' : 0);
      r.twice = w[7] == "twice";
      r.open = n == 10 && w[9] == "open";
      good = n == 9 || r.open;
      auto sounds = [](const std::string& s) {
        Words v;
        if (s == "none" || s == "twice") return v;
        if (s == "-") return Words(1);
        for (size_t a = 0;;) { const size_t z = s.find('+', a); v.push_back(s.substr(a, z == std::string::npos ? z : z - a)); if (z == std::string::npos) return v; a = z + 1; }
      };
      r.plain = sounds(w[7]);
      r.dark = w[8] == "same" ? r.plain : sounds(w[8]);
      for (char c : w[1]) {
        Rule q = r;
        for (Words* v : {&q.plain, &q.dark}) for (std::string& s : *v) if (s == "itself") s = std::string(1, c);
        rules_[c].push_back(q);
      }
    } else if (k == "join" && n == 5 && (w[4] == "first" || w[4] == "second")) {
      joins_.push_back({w[1], w[2], w[3], w[4] == "second"});
    } else if (k == "out" && n >= 3) {
      out_[w[1]] = Words(w.begin() + 2, w.end());
    } else if (k == "lower" && n == 3) { lower_ = w[1]; dropped_end_ = w[2];
    } else if (k == "between" && n == 2) { between_ = w[1];
    } else if (k == "end" && n == 2) { end_ = w[1];
    } else {
      good = false;
    }
    if (!good) throw std::runtime_error("reading rules, line " + std::to_string(line) + ": " + l.substr(0, 60));
  }
  if (letter_.empty() || rules_.empty() || between_.empty() || end_.empty()) throw std::runtime_error("the reading rules are not complete");
}

std::string SoundRules::letters(const std::u32string& text) const {
  std::string s, o;
  for (char32_t c : text) {
    if (c < 128) { s += char(c); continue; }
    const auto it = letter_.find(c);
    if (it != letter_.end()) s += it->second;
  }
  for (const auto& r : sub_)
    for (size_t i = 0; (i = s.find(r.first, i)) != std::string::npos; i += r.second.size()) s.replace(i, r.first.size(), r.second);
  // each pass goes over the text once; "[" stands before its first letter and "]" after its last
  for (const auto& pass : passes_) {
    o.clear();
    for (size_t i = 0; i < s.size(); ++i) {
      const char p = i ? s[i - 1] : '[', n = i + 1 < s.size() ? s[i + 1] : ']';
      const Edit* e = nullptr;
      for (const Edit& x : pass) if (x.at.has(s[i]) && x.before.has(p) && x.after.has(n)) { e = &x; break; }
      o += s[i];
      if (!e) continue;
      o += e->put;
      if (e->take_next && i + 1 < s.size()) o += s[++i];
    }
    s.swap(o);
  }
  return s;
}

// a word whose spelling does not show its sounds; the reading depends on its last letter
bool SoundRules::known(const std::string& w, Words& out) const {
  std::string bare;
  for (char c : w) if (!has(skipped_, c)) bare += c;
  const auto it = words_.find(bare);
  if (it == words_.end()) return false;
  if (always_.count(bare)) { out = it->second[0]; return true; }
  if (w.empty()) return false;
  const auto l = last_.find(w.back());
  const Words ends = l != last_.end() ? l->second : Words(1, std::string(1, w.back()));
  for (const Words& r : it->second)
    for (const std::string& e : ends) if (r.back() == e) { out = r; return true; }
  return false;
}

Words SoundRules::word(const std::string& w) const {
  Words out;
  if (known(w, out)) return out;
  std::vector<Sound> ph;
  const std::string x = "bb" + w + "ee";
  bool dark = false;
  for (size_t i = 2; i + 2 < x.size(); ++i) {
    const char c = x[i];
    if (has(light_, c)) dark = false;
    if (has(dark_, c) || has(dark_before_, x[i + 1])) dark = true;
    const auto it = rules_.find(c);
    if (it == rules_.end()) continue;
    for (const Rule& r : it->second) {
      if (w.size() < r.least || !r.p2.has(x[i - 2]) || !r.p1.has(x[i - 1]) || !r.n1.has(x[i + 1]) || !r.n2.has(x[i + 2])) continue;
      if (r.twice) { if (!ph.empty() && !ph.back().open) ph.back().s += ph.back().s; }
      else for (const std::string& s : dark ? r.dark : r.plain) ph.push_back({s, r.open});
      break;
    }
  }
  for (const Sound& s : ph) if (!s.s.empty()) out.push_back(s.s);
  std::vector<size_t> gone;
  std::string prev;
  for (size_t i = 0; i < out.size(); ++i) {
    const std::string s = out[i];
    if (i)
      for (const Join& j : joins_)
        if (j.a == prev && j.b == s) {
          if (j.keep_second) { gone.push_back(i - 1); out[i] = j.z; } else { out[i - 1] = j.z; gone.push_back(i); }
          break;
        }
    prev = s;
  }
  for (size_t i = gone.size(); i-- > 0;) if (gone[i] < out.size()) out.erase(out.begin() + ptrdiff_t(gone[i]));
  return out;
}

Words SoundRules::read(const std::u32string& text) const {
  std::vector<Words> words;
  const std::string s = letters(text);
  for (size_t i = 0;;) {
    size_t j = s.find(' ', i);
    if (j == std::string::npos) j = s.size();
    const std::string w = s.substr(i, j - i);
    if (w.size() == 1 && has(marks_, w[0])) {
      if (words.empty()) words.emplace_back();
      words.back().push_back(w);
    } else {
      words.push_back(word(w));
    }
    if (j == s.size()) break;
    i = j + 1;
  }
  Words out;
  for (size_t k = 0; k < words.size(); ++k) {
    if (k) out.push_back(between_);
    for (const std::string& p : words[k]) {
      if (p.size() >= 2 && has(lower_, p[0])) {
        std::string q = p;
        for (char& c : q) if (c >= 'A' && c <= 'Z') c = char(c + 32);
        if (has(dropped_end_, q.back())) q.pop_back();
        out.push_back(q);
        continue;
      }
      const auto it = out_.find(p);
      if (it == out_.end()) out.push_back(p); else out.insert(out.end(), it->second.begin(), it->second.end());
    }
  }
  out.push_back(between_);
  out.push_back(end_);
  return out;
}
}  // namespace fneural
