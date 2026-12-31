// Text -> the token ids a voice reads. The Arabic text comes diacritized. Three ways, named in the voice file:
//   chars   the vowelled letters themselves (Khaled Neural)
//   arabic  phonemes of the Arabic models by nipponjo (MixerTTS, FastPitch), by the rules in the voice file; see sound_rules.h
//   english English text, turned into IPA by the parts of eSpeak NG in ../espeak with the data in the voice file
//   ipa     the symbols of an IPA text made elsewhere (eSpeak NG), for the English models
// The rules are those of the Fasih add-on for NVDA by Riad Assoum (addon_src/synthDrivers/fasih/neural.py), so a sentence
// is read the same on the phone and on the computer; tools/frontend_check.py compares the two.
#pragma once
#include <map>
#include <memory>
#include <string>
#include <vector>
#include "model_file.h"
#include "sound_rules.h"
namespace fneural {
std::u32string from_utf8(const char* s);      // wrong bytes are left out
std::string to_utf8(const std::u32string& s);
class FrontEnd {
 public:
  explicit FrontEnd(const ModelFile& f);
  ~FrontEnd();
  std::vector<int32_t> ids(const char* text) const;
  // the id of one letter, for a voice that reads letters; -1 when it does not
  int32_t letter(const std::string& utf8) const {
    const auto at = symbol_.find(utf8);
    return kind_ == chars && at != symbol_.end() ? at->second : -1;
  }
 private:
  enum { none, chars, arabic, english, ipa } kind_{none};
  std::map<std::string, int32_t> symbol_;
  std::string to_ipa(const std::string& text) const;
  std::unique_ptr<SoundRules> rules_;
  std::vector<uint8_t> dict_;
  std::vector<uint32_t> tables_, programs_;            // aligned
  size_t tables_size_{0}, programs_size_{0};
  bool sukun_{true}, lead_space_{true};
};
// The sounds of a text in a language whose reader (eSpeak NG's dictionaries and tables) the voice file brings: what the
// Tiny Voca voices are given, once the app has written them in the voice's own symbols.
class Sounds {
 public:
  explicit Sounds(const ModelFile& f);
  ~Sounds();
  Sounds(const Sounds&) = delete;
  Sounds& operator=(const Sounds&) = delete;
  std::string of(const std::string& language, const std::string& text, bool names) const;
 private:
  const ModelFile& file_;
};
std::u32string fix_chars(const std::u32string& text, bool final_sukun = true);
std::u32string fix_text(const std::u32string& text);
std::vector<std::string> arabic_tokens(const std::u32string& text, const SoundRules& rules);
}  // namespace fneural
