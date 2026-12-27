// Which kernels this processor can run.
#include <cstdio>
#include <cstring>
#include <string>
#include "kernels.h"
#if defined(__linux__) && (defined(__aarch64__) || defined(__arm__))
#include <sys/auxv.h>
#endif
#ifdef __ANDROID__
#include <sys/system_properties.h>
#endif
namespace fneural {
// The big cores of Samsung's Exynos 9810 (Galaxy S9, S9+ and Note 9 of 2018) lack instructions that the small ones have, and
// the system says that all have them: the thread would die on the first one. The big cores may be asleep and unlisted, so
// the processor's name counts too.
bool uneven_cores(const std::string& cpuinfo, const std::string& chip) {
  if (chip.find("9810") != std::string::npos) return true;
  bool samsung = false;
  for (size_t a = 0; a < cpuinfo.size();) {
    size_t e = cpuinfo.find('\n', a);
    if (e == std::string::npos) e = cpuinfo.size();
    const std::string line = cpuinfo.substr(a, e - a);
    a = e + 1;
    const size_t colon = line.find(':');
    if (colon == std::string::npos) continue;
    const std::string value = line.substr(colon + 1);
    if (!line.compare(0, 15, "CPU implementer")) samsung = value.find("0x53") != std::string::npos;
    else if (!line.compare(0, 8, "CPU part")) { if (samsung && (value.find("0x001") != std::string::npos || value.find("0x002") != std::string::npos)) return true; }
    else if (!line.compare(0, 8, "Hardware") && value.find("9810") != std::string::npos) return true;
  }
  return false;
}
#if defined(__linux__) && (defined(__aarch64__) || defined(__arm__))
static bool uneven() {
  static const bool is = [] {
    std::string chip, info;
#ifdef __ANDROID__
    for (const char* name : {"ro.hardware", "ro.board.platform", "ro.hardware.chipname", "ro.soc.model"}) {
      char v[PROP_VALUE_MAX + 1] = {0};
      if (__system_property_get(name, v) > 0) chip += std::string(v) + ' ';
    }
#endif
    if (FILE* f = std::fopen("/proc/cpuinfo", "re")) {
      char part[4096];
      for (size_t n; (n = std::fread(part, 1, sizeof part, f)) > 0 && info.size() < 1 << 20;) info.append(part, n);
      std::fclose(f);
    }
    return uneven_cores(info, chip);
  }();
  return is;
}
#endif
static bool can_run(const Kernels* k) {
  if (!k) return false;
  if (k == kernels_scalar()) return true;
#if defined(__x86_64__) || defined(__i386__)
  if (k == kernels_avx2()) return __builtin_cpu_supports("avx2") && __builtin_cpu_supports("fma") && __builtin_cpu_supports("f16c");
#elif defined(__linux__) && defined(__aarch64__)
  if (k == kernels_neon()) return true;                                 // part of every 64-bit ARM
  const unsigned long cap = getauxval(AT_HWCAP);
  if (k == kernels_dotprod()) return (cap >> 20) & 1 && !uneven();           // HWCAP_ASIMDDP
  if (k == kernels_fp16()) return (cap >> 20) & (cap >> 10) & 1 && !uneven();      // and HWCAP_ASIMDHP
#elif defined(__linux__) && defined(__arm__)
  if (k == kernels_neon()) return (getauxval(AT_HWCAP) >> 12) & 1;       // HWCAP_NEON
  if (k == kernels_dotprod()) return (getauxval(AT_HWCAP) >> 24) & 1 && !uneven();    // HWCAP_ASIMDDP of a 32-bit program
#endif
  return false;
}
const Kernels* pick_kernels(const char* name) {
  const Kernels* all[] = {kernels_fp16(), kernels_dotprod(), kernels_neon(), kernels_avx2(), kernels_scalar()};
  for (const Kernels* k : all)
    if (can_run(k) && (!name || !*name || !std::strcmp(name, k->name))) return k;
  return name && *name ? nullptr : kernels_scalar();
}
}  // namespace fneural
