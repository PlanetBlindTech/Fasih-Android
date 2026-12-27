// fnsay <voice.fnv> <vocoder.fnv> <ids file: one sentence a line> <out prefix or -> [threads] [kernels] [speaker] [pace] [trim] [denoise] [tempo] [pitch] [rate] [limit] [hold] [pitch_add]
// Writes raw 32-bit float sound per line, and prints times.
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>
#include "fasih_neural.h"
#if defined(__ANDROID__)
// Android refuses a static program whose thread-local block is not aligned like this (the library itself is not concerned)
__asm__(".section .tdata,\"awT\",%progbits\n.p2align 6\n.globl fn_tls_pad\nfn_tls_pad:\n.zero 64\n.previous\n");
#endif
struct Out { std::vector<float> x; double first = -1; std::chrono::steady_clock::time_point t0; int blocks = 0; };
static double since(std::chrono::steady_clock::time_point t) { return std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t).count(); }
static int sound(void* u, const float* s, int n) {
  Out* o = static_cast<Out*>(u);
  if (o->first < 0) o->first = since(o->t0);
  o->x.insert(o->x.end(), s, s + n);
  ++o->blocks;
  return 0;
}
int main(int c, char** v) {
  if (c < 5) { std::fprintf(stderr, "fnsay voice vocoder ids out [threads] [kernels] [speaker] [pace] [trim] [denoise]\n"); return 2; }
  fn_options o;
  fn_options_init(&o);
  o.threads = c > 5 ? std::atoi(v[5]) : 1;
  o.kernels = c > 6 && *v[6] != '-' ? v[6] : nullptr;
  char err[512];
  const auto t = std::chrono::steady_clock::now();
  fn_engine* e = fn_create(v[1], v[2], &o, err, sizeof err);
  if (!e) { std::fprintf(stderr, "%s\n", err); return 1; }
  std::printf("%s kernels, loaded in %.0f ms\n", fn_kernels(e), since(t));
  fn_params p;
  fn_params_init(&p);
  if (c > 7) p.speaker = std::atoi(v[7]);
  if (c > 8) p.pace = float(std::atof(v[8]));
  if (c > 9) p.trim = std::atoi(v[9]);
  if (c > 10) p.denoise = float(std::atof(v[10]));
  if (c > 11) p.tempo = float(std::atof(v[11]));
  if (c > 12) p.pitch = float(std::atof(v[12]));
  if (c > 13) p.rate = std::atoi(v[13]);
  if (c > 14) p.limit = std::atoi(v[14]);
  if (c > 15) p.hold = std::atoi(v[15]);
  if (c > 16) p.pitch_add = float(std::atof(v[16]));
  std::ifstream in(v[3]);
  std::string line;
  double ms = 0, sec = 0;
  for (int k = 1; std::getline(in, line); ++k) {
    std::istringstream s(line);
    std::vector<int32_t> ids;
    for (int32_t i; s >> i;) ids.push_back(i);
    Out out;
    out.t0 = std::chrono::steady_clock::now();
    const fn_status st = fn_speak(e, ids.data(), int(ids.size()), &p, sound, &out);
    const double all = since(out.t0), len = double(out.x.size()) / (p.rate ? p.rate : fn_sample_rate(e));
    std::printf("%d: status %d %s, %zu tokens, %.2f s of sound, first after %.1f ms, all %.1f ms, %.1f x real time\n", k, st, fn_last_error(e), ids.size(), len, out.first, all, len * 1000 / all);
    ms += all; sec += len;
    if (*v[4] != '-') std::ofstream(std::string(v[4]) + std::to_string(k) + ".f32", std::ios::binary).write(reinterpret_cast<const char*>(out.x.data()), std::streamsize(out.x.size() * 4));
  }
  std::printf("total %.2f s, %.1f x real time\n", sec, sec * 1000 / ms);
  fn_destroy(e);
}
