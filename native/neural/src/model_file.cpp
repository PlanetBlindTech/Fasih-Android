#include "model_file.h"
#include <cmath>
#include <cstring>
#include <cerrno>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

namespace fneural {
namespace {

const uint32_t kVersion = 1;
const size_t kMaxFile = size_t(1) << 30;

class Reader {
 public:
  Reader(const uint8_t* p, size_t n) : p_(p), n_(n) {}
  uint32_t u32() { uint32_t v; std::memcpy(&v, take(4), 4); return v; }
  uint64_t u64() { uint64_t v; std::memcpy(&v, take(8), 8); return v; }
  std::string str(size_t max) {
    const uint32_t n = u32();
    if (n > max) throw file_error("a text in it is too long");
    const uint8_t* q = take(n);
    return std::string(reinterpret_cast<const char*>(q), n);
  }
 private:
  const uint8_t* take(size_t n) {
    if (n > n_ - at_) throw file_error("it is cut short");
    const uint8_t* q = p_ + at_;
    at_ += n;
    return q;
  }
  const uint8_t* p_;
  size_t n_, at_{0};
};

uint32_t crc32(const uint8_t* p, size_t n) {
  static const std::vector<uint32_t> t = [] {
    std::vector<uint32_t> v(256);
    for (uint32_t i = 0; i < 256; ++i) {
      uint32_t c = i;
      for (int k = 0; k < 8; ++k) c = (c >> 1) ^ (0xEDB88320u & (0u - (c & 1)));
      v[i] = c;
    }
    return v;
  }();
  uint32_t c = 0xFFFFFFFFu;
  for (size_t i = 0; i < n; ++i) c = t[(c ^ p[i]) & 255] ^ (c >> 8);
  return ~c;
}

}  // namespace

void half_to_float(const uint8_t* src, float* dst, size_t n) {
  for (size_t i = 0; i < n; ++i) {
    const uint32_t h = uint32_t(src[2 * i]) | uint32_t(src[2 * i + 1]) << 8;
    const uint32_t s = (h & 0x8000u) << 16, e = (h >> 10) & 31, m = h & 1023;
    uint32_t v;
    if (e == 31) v = s | 0x7F800000u | (m << 13);
    else if (e) v = s | ((e + 112) << 23) | (m << 13);
    else {
      const float f = float(m) * 5.9604644775390625e-8f;
      std::memcpy(&v, &f, 4);
      v |= s;
    }
    std::memcpy(dst + i, &v, 4);
  }
}

ModelFile::ModelFile(const std::string& path) : path_(path) {
  int fd;
  do fd = ::open(path.c_str(), O_RDONLY | O_CLOEXEC); while (fd < 0 && errno == EINTR);
  if (fd < 0) throw file_error(path + ": " + std::strerror(errno));
  struct stat st;
  if (::fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size < 48 || uint64_t(st.st_size) > kMaxFile) {
    ::close(fd);
    throw file_error(path + ": not a voice file");
  }
  size_ = size_t(st.st_size);
  void* m = ::mmap(nullptr, size_, PROT_READ, MAP_PRIVATE, fd, 0);
  ::close(fd);
  if (m == MAP_FAILED) throw file_error(path + ": cannot be mapped");
  base_ = static_cast<const uint8_t*>(m);
  try {
    parse();
  } catch (const file_error& e) {
    ::munmap(const_cast<uint8_t*>(base_), size_);
    throw file_error(path + ": " + e.what());
  } catch (...) {
    ::munmap(const_cast<uint8_t*>(base_), size_);
    throw;
  }
}

ModelFile::~ModelFile() { ::munmap(const_cast<uint8_t*>(base_), size_); }

// header: "FNRL", version, sum of everything after it, 0, size of the file, where the data starts;
// then: number of values, (key, value)...; number of tensors, (name, type, nd, dims[3], offset in the data, bytes)...
void ModelFile::parse() {
  if (std::memcmp(base_, "FNRL", 4) != 0) throw file_error("not a voice file");
  Reader r(base_ + 4, size_ - 4);
  if (r.u32() != kVersion) throw file_error("made for another version of the engine");
  crc_ = r.u32();
  if (r.u32() != 0) throw file_error("its header is wrong");
  if (r.u64() != size_) throw file_error("it is incomplete");
  const uint64_t at = r.u64();
  if (at > size_ || at % 64) throw file_error("its table is wrong");
  data_at_ = size_t(at);
  Reader t(base_ + 32, data_at_ > 32 ? data_at_ - 32 : 0);
  uint32_t n = t.u32();
  if (n > 256) throw file_error("its table is wrong");
  while (n--) {
    std::string k = t.str(256);
    std::string v = t.str(1 << 20);
    meta_[k] = v;
  }
  n = t.u32();
  if (n > 4096) throw file_error("its table is wrong");
  while (n--) {
    const std::string name = t.str(256);
    Tensor x;
    const uint32_t type = t.u32(), nd = t.u32();
    if (type > 2 || nd < 1 || nd > 3) throw file_error("its table is wrong");
    x.type = DType(type);
    x.nd = int(nd);
    uint64_t count = 1;
    for (int i = 0; i < 3; ++i) {
      const uint32_t d = t.u32();
      if (d < 1 || d > (1u << 24)) throw file_error("its table is wrong");
      x.dim[i] = int(d);
      count *= d;
      if (count > kMaxFile) throw file_error("its table is wrong");
    }
    const uint64_t off = t.u64(), bytes = t.u64();
    const uint64_t each = x.type == DType::f32 ? 4 : x.type == DType::f16 ? 2 : 1;
    if (bytes != count * each || off % 64 || off > size_ - data_at_ || bytes > size_ - data_at_ - off)
      throw file_error("its table is wrong");
    x.count = size_t(count);
    x.bytes = size_t(bytes);
    x.data = base_ + data_at_ + size_t(off);
    if (!tensors_.emplace(name, x).second) throw file_error("its table is wrong");
  }
}

int ModelFile::integer(const std::string& key, int lo, int hi) const {
  const auto it = meta_.find(key);
  if (it == meta_.end()) throw file_error(path_ + ": no value " + key);
  char* end = nullptr;
  errno = 0;
  const long v = std::strtol(it->second.c_str(), &end, 10);
  if (errno || end == it->second.c_str() || *end || v < lo || v > hi) throw file_error(path_ + ": wrong value " + key);
  return int(v);
}
int ModelFile::integer(const std::string& key, int lo, int hi, int def) const {
  return meta_.count(key) ? integer(key, lo, hi) : def;
}
const char* ModelFile::text(const std::string& key) const {
  const auto it = meta_.find(key);
  return it == meta_.end() ? nullptr : it->second.c_str();
}
const Tensor& ModelFile::tensor(const std::string& name) const {
  const auto it = tensors_.find(name);
  if (it == tensors_.end()) throw file_error(path_ + ": no tensor " + name);
  return it->second;
}
std::vector<float> ModelFile::floats(const std::string& name, int d0, int d1, int d2) const {
  const Tensor& t = tensor(name);
  const int nd = d2 ? 3 : d1 ? 2 : 1;
  if (t.nd != nd || t.dim[0] != d0 || (d1 && t.dim[1] != d1) || (d2 && t.dim[2] != d2) || t.type == DType::i8)
    throw file_error(path_ + ": wrong shape of " + name);
  std::vector<float> v(t.count);
  if (t.type == DType::f32) std::memcpy(v.data(), t.data, t.bytes);
  else half_to_float(t.data, v.data(), t.count);
  for (float x : v)
    if (!std::isfinite(x)) throw file_error(path_ + ": a wrong number in " + name);
  return v;
}
void ModelFile::release_pages() const { ::madvise(const_cast<uint8_t*>(base_), size_, MADV_DONTNEED); }
void ModelFile::release(const Tensor& t) const {
  const uintptr_t page = uintptr_t(::sysconf(_SC_PAGESIZE)), a = (uintptr_t(t.data) + page - 1) / page * page, e = uintptr_t(t.data + t.bytes) / page * page;
  if (e > a) ::madvise(reinterpret_cast<void*>(a), e - a, MADV_DONTNEED);
}
void ModelFile::check_sum() const {
  if (crc32(base_ + 12, size_ - 12) != crc_) throw file_error(path_ + ": it was altered or badly downloaded");
}

}  // namespace fneural
