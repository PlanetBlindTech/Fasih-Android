// A few worker threads that share the rows of a layer. The caller works too. With one thread nothing is started.
#pragma once
#include <atomic>
#include <condition_variable>
#include <functional>
#include <mutex>
#include <thread>
#include <vector>

namespace fneural {

class Pool {
 public:
  explicit Pool(int threads);
  ~Pool();
  Pool(const Pool&) = delete;
  Pool& operator=(const Pool&) = delete;
  int threads() const { return int(workers_.size()) + 1 + guests_.load(std::memory_order_acquire); }
  // A thread of someone else that has nothing to do for now may help whoever calls rows() here, until dismiss().
  void welcome() { closed_ = false; }                  // before anyone may come; nobody is inside
  void help(int id);                                    // `id`: its number for f, apart from everyone else's
  void dismiss();
  // f(begin, end, thread) over [0, n) in pieces of `grain`; returns when all are done; the first exception is rethrown
  void rows(int n, int grain, const std::function<void(int, int, int)>& f);

 private:
  void worker(int id);
  void take(int id);
  std::vector<std::thread> workers_;
  std::mutex m_;
  std::condition_variable go_, done_;
  const std::function<void(int, int, int)>* f_{nullptr};
  int n_{0}, grain_{1};
  std::atomic<int> busy_{0};
  std::atomic<uint64_t> round_{0};
  bool quit_{false}, open_{false}, closed_{true};
  std::atomic<int> guests_{0};
  std::atomic<int> next_{0};
  std::exception_ptr error_;
};

}  // namespace fneural
