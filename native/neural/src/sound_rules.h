// Spelling -> the sounds a voice was trained on, by rules read from the voice file ("rules"), so that a voice brings its
// own reading and the engine holds none. The rules are plain text, one a line; rules/README.md describes them.
#pragma once
#include <map>
#include <string>
#include <vector>
namespace fneural {
class SoundRules {
 public:
  explicit SoundRules(const std::string& text);        // throws std::runtime_error when a line is wrong
  // the text -> the voice's symbols ("b", "aa", "_dbl_", the space between words, the end)
  std::vector<std::string> read(const std::u32string& text) const;
 private:
  struct Set {                                         // letters, all but some letters, or any
    std::string in;
    bool other{false};
    bool has(char c) const { return (in.find(c) != std::string::npos) != other; }
  };
  struct Edit { Set before, at, after; std::string put; bool take_next; };
  struct Sound { std::string s; bool open; };          // open: a reading among others; not doubled
  struct Rule { Set p2, p1, n1, n2; size_t least; std::vector<std::string> plain, dark; bool open, twice; };
  struct Join { std::string a, b, z; bool keep_second; };
  std::string letters(const std::u32string& text) const;
  bool known(const std::string& w, std::vector<std::string>& out) const;
  std::vector<std::string> word(const std::string& w) const;
  std::map<char32_t, char> letter_;
  std::vector<std::pair<std::string, std::string>> sub_;
  std::vector<std::vector<Edit>> passes_;
  std::string marks_, skipped_, dark_, dark_before_, light_;
  std::map<std::string, std::vector<std::vector<std::string>>> words_;
  std::map<std::string, bool> always_;
  std::map<char, std::vector<std::string>> last_;
  std::map<char, std::vector<Rule>> rules_;
  std::vector<Join> joins_;
  std::map<std::string, std::vector<std::string>> out_;
  std::string lower_, dropped_end_, between_, end_;
};
}  // namespace fneural
