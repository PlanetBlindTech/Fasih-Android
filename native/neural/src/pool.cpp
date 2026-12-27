#include "pool.h"
#include <algorithm>
#include <system_error>
namespace fneural {

Pool::Pool(int threads) {
  try {
    for (int i = 1; i < threads; ++i) workers_.emplace_back([this, i] { worker(i); });
  } catch (const std::system_error&) {
    // the phone gives no more threads: those that started are enough
  }
}
Pool::~Pool() {
  { std::lock_guard<std::mutex> l(m_); quit_ = true; }
  go_.notify_all();
  for (auto& t : workers_) t.join();
}
void Pool::take(int id) {
  try {
    for (;;) {
      const int a = next_.fetch_add(grain_, std::memory_order_relaxed);
      if (a >= n_) break;
      (*f_)(a, std::min(n_, a + grain_), id);
    }
  } catch (...) {
    std::lock_guard<std::mutex> l(m_);
    if (!error_) error_ = std::current_exception();
    next_.store(n_, std::memory_order_relaxed);
  }
}
// Work comes in many short rounds close together; falling asleep and being woken would take longer than some of them.
template <class F>
static bool soon(F ready) {
  for (int i = 0; i < 2000; ++i) {
    if (ready()) return true;
#if defined(__aarch64__) || (defined(__arm__) && __ARM_ARCH >= 7)
    __asm__ __volatile__("yield");
#elif defined(__x86_64__)
    __builtin_ia32_pause();
#endif
  }
  return false;
}
void Pool::worker(int id) {
  uint64_t seen = 0;
  std::unique_lock<std::mutex> l(m_, std::defer_lock);
  for (;;) {
    soon([&] { return round_.load(std::memory_order_acquire) != seen; });
    l.lock();
    go_.wait(l, [&] { return quit_ || round_ != seen; });
    if (quit_) return;
    seen = round_.load(std::memory_order_relaxed);
    l.unlock();
    take(id);
    l.lock();
    if (--busy_ == 0) done_.notify_one();
    l.unlock();
  }
}
void Pool::help(int id) {
  std::unique_lock<std::mutex> l(m_);
  if (closed_) return;
  uint64_t seen = open_ ? round_.load() - 1 : round_.load();
  ++guests_;
  for (;;) {
    if (!closed_ && round_ == seen) {
      l.unlock();
      soon([&] { return round_.load(std::memory_order_acquire) != seen; });
      l.lock();
      go_.wait(l, [&] { return closed_ || round_ != seen; });
    }
    if (closed_) break;
    seen = round_;
    if (!open_) continue;                               // that round ended without us
    ++busy_;
    l.unlock();
    take(id);
    l.lock();
    if (--busy_ == 0) done_.notify_one();
  }
  --guests_;
}
void Pool::dismiss() {
  { std::lock_guard<std::mutex> l(m_); closed_ = true; ++round_; }
  go_.notify_all();
}
void Pool::rows(int n, int grain, const std::function<void(int, int, int)>& f) {
  if (n <= 0) return;
  if (n <= grain || threads() == 1) {
    for (int a = 0; a < n; a += grain) f(a, std::min(n, a + grain), 0);
    return;
  }
  {
    std::lock_guard<std::mutex> l(m_);
    f_ = &f; n_ = n; grain_ = grain; error_ = nullptr;
    next_.store(0, std::memory_order_relaxed);
    busy_ = int(workers_.size());
    open_ = true;
    ++round_;
  }
  go_.notify_all();
  take(0);
  { std::lock_guard<std::mutex> l(m_); open_ = false; }  // whoever is not here yet need not come
  soon([&] { return busy_.load(std::memory_order_acquire) == 0; });
  std::unique_lock<std::mutex> l(m_);
  done_.wait(l, [&] { return busy_ == 0; });
  if (error_) std::rethrow_exception(error_);
}

}  // namespace fneural
