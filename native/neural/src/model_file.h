// The voice file: a header, named values, a table of tensors, then the tensors, each on a 64-byte boundary.
// It is mapped, not read; every number in it is checked before use, so a cut or altered file is refused.
#pragma once
#include <cstdint>
#include <map>
#include <stdexcept>
#include <string>
#include <vector>

namespace fneural {

struct file_error : std::runtime_error { using std::runtime_error::runtime_error; };

enum class DType : uint32_t { f32 = 0, f16 = 1, i8 = 2 };

struct Tensor {
  DType type{DType::f32};
  int nd{0};
  int dim[3]{1, 1, 1};
  const uint8_t* data{nullptr};
  size_t count{0}, bytes{0};
};

class ModelFile {
 public:
  explicit ModelFile(const std::string& path);
  ~ModelFile();
  ModelFile(const ModelFile&) = delete;
  ModelFile& operator=(const ModelFile&) = delete;

  int integer(const std::string& key, int lo, int hi) const;          // must be there and in range
  int integer(const std::string& key, int lo, int hi, int def) const;
  const char* text(const std::string& key) const;                     // null when missing
  bool has(const std::string& name) const { return tensors_.count(name) != 0; }
  const Tensor& tensor(const std::string& name) const;
  // a tensor of float or half values with exactly these dimensions (d1, d2 = 0: fewer dimensions)
  std::vector<float> floats(const std::string& name, int d0, int d1 = 0, int d2 = 0) const;
  void release_pages() const;
  void release(const Tensor& t) const;                                 // its pages are not needed any more                                         // the weights were copied: give the memory back
  void check_sum() const;                                             // reads everything; throws when altered
  const std::string& path() const { return path_; }

 private:
  std::string path_;
  const uint8_t* base_{nullptr};
  size_t size_{0}, data_at_{0};
  uint32_t crc_{0};
  std::map<std::string, std::string> meta_;
  std::map<std::string, Tensor> tensors_;
  void parse();
};

void half_to_float(const uint8_t* src, float* dst, size_t n);         // src may be unaligned

}  // namespace fneural
