// fnids <voice.fnv> <vocoder.fnv> <text file>: the ids of each line (for tools/frontend_check.py)
#include <cstdio>
#include <fstream>
#include <string>
#include <vector>
#include "fasih_neural.h"
int main(int c, char** v) {
  if (c < 4) return 2;
  char err[512];
  fn_engine* e = fn_create(v[1], v[2], nullptr, err, sizeof err);
  if (!e) { std::fprintf(stderr, "%s\n", err); return 1; }
  std::ifstream in(v[3]);
  std::string l;
  std::vector<int32_t> x(20000);
  while (std::getline(in, l)) {
    const int n = fn_text_ids(e, l.c_str(), x.data(), int(x.size()));
    for (int i = 0; i < n; ++i) std::printf(i ? " %d" : "%d", x[size_t(i)]);
    std::printf(n < 0 ? "error %d\n" : "\n", n);
  }
  fn_destroy(e);
}
