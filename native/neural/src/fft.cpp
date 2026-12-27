#include "fft.h"
#include <cmath>
#include <utility>
namespace fneural {
InverseRealFft::InverseRealFft(int n) : n_(n), m_(n / 2) {
  const double pi = 3.14159265358979323846;
  for (int l = m_ / 2; l >= 1; l /= 2)
    for (int j = 0; j < l; ++j) { cr_.push_back(float(std::cos(pi * j / l))); ci_.push_back(float(std::sin(pi * j / l))); }
  for (int k = 0; k < m_; ++k) { wr_.push_back(float(std::cos(2 * pi * k / n))); wi_.push_back(float(std::sin(2 * pi * k / n))); }
  for (auto* v : {&ar_, &ai_, &br_, &bi_}) v->assign(size_t(m_), 0.0f);
}
void InverseRealFft::run(float* re, float* im, float* out) {
  // a real signal of n values as m = n/2 complex ones: z[k] = (X[k] + X*[m-k]) + i w^k (X[k] - X*[m-k])
  im[0] = im[m_] = 0.0f;                                          // they have no sine part
  const float g = 1.0f / float(n_);
  for (int k = 0; k < m_; ++k) {
    const float xr = re[k], xi = im[k], yr = re[m_ - k], yi = -im[m_ - k];
    const float dr = xr - yr, di = xi - yi;
    const float tr = dr * wr_[size_t(k)] - di * wi_[size_t(k)], ti = dr * wi_[size_t(k)] + di * wr_[size_t(k)];
    ar_[size_t(k)] = (xr + yr - ti) * g;
    ai_[size_t(k)] = (xi + yi + tr) * g;
  }
  // Stockham, radix 2, decimation in frequency: in order at the end
  float *xr = ar_.data(), *xi = ai_.data(), *yr = br_.data(), *yi = bi_.data();
  const float *cr = cr_.data(), *ci = ci_.data();
  for (int l = m_ / 2, s = 1; l >= 1; l /= 2, s *= 2) {
    for (int j = 0; j < l; ++j) {
      const float c = cr[j], d = ci[j];
      const float *ur = xr + j * s, *ui = xi + j * s, *vr = ur + l * s, *vi = ui + l * s;
      float *pr = yr + 2 * j * s, *pi = yi + 2 * j * s, *qr = pr + s, *qi = pi + s;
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
  for (int k = 0; k < m_; ++k) { out[2 * k] = xr[k]; out[2 * k + 1] = xi[k]; }
}
}  // namespace fneural
