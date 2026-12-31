#include "tashkeel/cpu_check.hpp"
#include "tashkeel/diacritizer.hpp"
#include "tashkeel/tashkeel.h"
#include <cstdlib>
#include <cstring>
#include <algorithm>
#include <exception>
#include <memory>
#include <new>
#include <string>
#include <vector>

#ifdef _WIN32
#define BARQ_API __declspec(dllexport)
#else
#define BARQ_API __attribute__((visibility("default")))
#endif

namespace {

// Plain memory: the reason has to survive running out of it.
thread_local char tls_error[256];

void set_error(const char* msg) {
    const size_t n = std::min(std::strlen(msg), sizeof(tls_error) - 1u);
    std::memcpy(tls_error, msg, n);
    tls_error[n] = '\0';
}

// Runs fn; nothing it throws may leave the library.
template <class R, class F>
R guarded(R on_error, size_t* out_len, F&& fn) {
    try {
        tls_error[0] = '\0';
        return fn();
    } catch (const std::bad_alloc&) {
        set_error("Out of memory");
    } catch (const std::exception& e) {
        set_error(e.what());
    } catch (...) {
        set_error("Unknown error");
    }
    if (out_len) *out_len = 0;
    return on_error;
}

template <class T>
T* new_buffer(size_t count) {
    T* const p = static_cast<T*>(std::malloc(count * sizeof(T)));
    if (!p) throw std::bad_alloc();
    return p;
}

bool bad_arguments(const void* handle, const void* text, size_t len, size_t* out_len) {
    if (handle && (text || len == 0)) return false;
    set_error(handle ? "No text given" : "No engine handle given");
    if (out_len) *out_len = 0;
    return true;
}

// Buffers that live as long as the thread are given back after an exceptionally long text.
template <class T>
struct ReleaseIfLarge {
    T& v;
    ~ReleaseIfLarge() { if (v.capacity() > size_t(256) << 10) T().swap(v); }
};

inline tashkeel::Diacritizer::RunOptions resolve_run_options(
    const tashkeel::Diacritizer* engine, const BarqOptions* opts) {
    tashkeel::Diacritizer::RunOptions ro = engine->default_run_options();
    if (opts && opts->struct_size >= sizeof(BarqOptions)) {
        ro.restore_spelling = (opts->opt_flags & BARQ_OPT_RESTORE_SPELLING) != 0u;
        ro.preserve_input_diac = (opts->opt_flags & BARQ_OPT_PRESERVE_INPUT_DIAC) != 0u;
        ro.style_flags = opts->style_flags;
    }
    return ro;
}

// Conversion buffers of barq_diacritize_utf16()
thread_local std::string tls_in_u8;
thread_local std::vector<uint16_t> tls_u16;

BARQ_KEEP_OUT_OF_LINE void* create_engine(const char* model_path) {
    return guarded<void*>(nullptr, nullptr, [&]() -> void* {
        if (!model_path) {
            set_error("No model path given");
            return nullptr;
        }
        std::unique_ptr<tashkeel::Diacritizer> engine(new tashkeel::Diacritizer());
        std::string err;
        if (!engine->load(model_path, &err)) {
            set_error(err.c_str());
            return nullptr;
        }
        return engine.release();
    });
}

} // namespace

extern "C" {

BARQ_API const char* barq_last_error(void) {
    return tls_error;
}

BARQ_API void* barq_create(const char* model_path) {
    if (!tashkeel::cpu_supported()) {
        const char* m = tashkeel::cpu_message();
        size_t i = 0;
        for (; m[i] && i + 1u < sizeof(tls_error); ++i) const_cast<volatile char*>(tls_error)[i] = m[i];      // no wide copies here
        const_cast<volatile char*>(tls_error)[i] = '\0';
        return nullptr;
    }
    return create_engine(model_path);
}

BARQ_API void barq_destroy(void* handle) {
    delete static_cast<tashkeel::Diacritizer*>(handle);
}

BARQ_API char* barq_diacritize(void* handle, const char* utf8_text, size_t len, size_t* out_len) {
    return barq_diacritize_ex(handle, utf8_text, len, nullptr, out_len);
}

BARQ_API char* barq_diacritize_ex(void* handle, const char* utf8_text, size_t len,
                                   const BarqOptions* opts, size_t* out_len) {
    if (bad_arguments(handle, utf8_text, len, out_len)) return nullptr;
    return guarded<char*>(nullptr, out_len, [&]() {
        auto* engine = static_cast<tashkeel::Diacritizer*>(handle);
        const std::string out = engine->diacritize(utf8_text ? utf8_text : "", len, resolve_run_options(engine, opts));
        char* buf = new_buffer<char>(out.size() + 1);
        if (!out.empty()) std::memcpy(buf, out.data(), out.size());
        buf[out.size()] = '\0';
        if (out_len) *out_len = out.size();
        return buf;
    });
}

BARQ_API int barq_diacritize_into(void* handle, const char* utf8_text, size_t len,
                                  char* out_buf, size_t out_cap, size_t* out_len) {
    return barq_diacritize_into_ex(handle, utf8_text, len, nullptr, out_buf, out_cap, out_len);
}

BARQ_API int barq_diacritize_into_ex(void* handle, const char* utf8_text, size_t len,
                                     const BarqOptions* opts, char* out_buf, size_t out_cap, size_t* out_len) {
    if (bad_arguments(handle, utf8_text, len, out_len)) return 0;
    return guarded<int>(0, out_len, [&]() {
        auto* engine = static_cast<tashkeel::Diacritizer*>(handle);
        const std::string out = engine->diacritize(utf8_text ? utf8_text : "", len, resolve_run_options(engine, opts));
        if (out_len) *out_len = out.size();
        if (!out_buf || out.size() + 1 > out_cap) {
            set_error("The output buffer is too small");
            return 0;
        }
        if (!out.empty()) std::memcpy(out_buf, out.data(), out.size());
        out_buf[out.size()] = '\0';
        return 1;
    });
}

BARQ_API char* barq_diacritize_batch(void* handle, const char* utf8_lines, size_t len,
                                     int num_threads, size_t* out_len) {
    return barq_diacritize_batch_ex(handle, utf8_lines, len, num_threads, nullptr, out_len);
}

BARQ_API char* barq_diacritize_batch_ex(void* handle, const char* utf8_lines, size_t len,
                                        int num_threads, const BarqOptions* opts, size_t* out_len) {
    if (bad_arguments(handle, utf8_lines, len, out_len)) return nullptr;
    return guarded<char*>(nullptr, out_len, [&]() {
        if (len == 0) {
            char* empty = new_buffer<char>(1);
            empty[0] = '\0';
            if (out_len) *out_len = 0;
            return empty;
        }
        auto* engine = static_cast<tashkeel::Diacritizer*>(handle);
        std::vector<std::string> in_lines;
        size_t start = 0;
        for (size_t i = 0; i < len; ++i) {
            if (utf8_lines[i] == '\n') {
                in_lines.emplace_back(utf8_lines + start, i - start);
                start = i + 1;
            }
        }
        in_lines.emplace_back(utf8_lines + start, len - start);

        const size_t n = in_lines.size();
        std::vector<std::string> out_lines(n);
        engine->diacritize_lines(in_lines.data(), out_lines.data(), n, num_threads, resolve_run_options(engine, opts));

        size_t total = (n > 0) ? (n - 1) : 0;
        for (const auto& s : out_lines) total += s.size();
        char* buf = new_buffer<char>(total + 1);
        size_t off = 0;
        for (size_t i = 0; i < n; ++i) {
            if (i > 0) buf[off++] = '\n';
            if (!out_lines[i].empty()) {
                std::memcpy(buf + off, out_lines[i].data(), out_lines[i].size());
                off += out_lines[i].size();
            }
        }
        buf[off] = '\0';
        if (out_len) *out_len = off;
        return buf;
    });
}

BARQ_API void barq_free_str(char* str) {
    std::free(str);
}

BARQ_API uint32_t barq_vocab_size(void* handle) {
    if (!handle) return 0;
    return static_cast<tashkeel::Diacritizer*>(handle)->vocab_size();
}

BARQ_API int32_t barq_get_weight(void* handle, uint32_t id) {
    if (!handle) return 0;
    return static_cast<tashkeel::Diacritizer*>(handle)->weight(id);
}

BARQ_API int barq_set_weight(void* handle, uint32_t id, int32_t value) {
    if (!handle) return 0;
    return static_cast<tashkeel::Diacritizer*>(handle)->set_weight(id, value) ? 1 : 0;
}

BARQ_API void barq_set_restore_spelling(void* handle, int enabled) {
    if (!handle) return;
    static_cast<tashkeel::Diacritizer*>(handle)->set_restore_spelling(enabled != 0);
}

BARQ_API void barq_set_preserve_input_diac(void* handle, int enabled) {
    if (!handle) return;
    static_cast<tashkeel::Diacritizer*>(handle)->set_preserve_input_diac(enabled != 0);
}

BARQ_API void barq_set_style_flags(void* handle, uint32_t style_flags) {
    if (!handle) return;
    static_cast<tashkeel::Diacritizer*>(handle)->set_style_flags(style_flags);
}

BARQ_API uint32_t barq_get_style_flags(void* handle) {
    if (!handle) return 0;
    return static_cast<tashkeel::Diacritizer*>(handle)->style_flags();
}

BARQ_API uint16_t* barq_diacritize_utf16(void* handle, const uint16_t* in_utf16, size_t code_units, size_t* out_code_units) {
    if (bad_arguments(handle, in_utf16, code_units, out_code_units)) return nullptr;
    return guarded<uint16_t*>(nullptr, out_code_units, [&]() {
        auto* engine = static_cast<tashkeel::Diacritizer*>(handle);
        ReleaseIfLarge<std::string> rel_in{tls_in_u8};
        ReleaseIfLarge<std::vector<uint16_t>> rel_u16{tls_u16};
        tashkeel::utf16_to_utf8_into(in_utf16, code_units, tls_in_u8);
        if (tls_in_u8.empty()) tls_u16.clear();
        else tashkeel::utf8_to_utf16_into(engine->diacritize(tls_in_u8), tls_u16);
        uint16_t* buf = new_buffer<uint16_t>(tls_u16.size() + 1);
        if (!tls_u16.empty()) std::memcpy(buf, tls_u16.data(), tls_u16.size() * sizeof(uint16_t));
        buf[tls_u16.size()] = 0;
        if (out_code_units) *out_code_units = tls_u16.size();
        return buf;
    });
}

BARQ_API void barq_free_utf16(uint16_t* str) {
    std::free(str);
}

BARQ_API const char* tashkeel_last_error(void) { return barq_last_error(); }
BARQ_API void* tashkeel_create(const char* model_path) { return barq_create(model_path); }
BARQ_API void tashkeel_destroy(void* handle) { barq_destroy(handle); }
BARQ_API char* tashkeel_diacritize(void* handle, const char* utf8_text, size_t len, size_t* out_len) {
    return barq_diacritize(handle, utf8_text, len, out_len);
}
BARQ_API char* tashkeel_diacritize_ex(void* handle, const char* utf8_text, size_t len,
                                      const BarqOptions* opts, size_t* out_len) {
    return barq_diacritize_ex(handle, utf8_text, len, opts, out_len);
}
BARQ_API int tashkeel_diacritize_into(void* handle, const char* utf8_text, size_t len,
                                       char* out_buf, size_t out_cap, size_t* out_len) {
    return barq_diacritize_into(handle, utf8_text, len, out_buf, out_cap, out_len);
}
BARQ_API int tashkeel_diacritize_into_ex(void* handle, const char* utf8_text, size_t len,
                                          const BarqOptions* opts, char* out_buf, size_t out_cap, size_t* out_len) {
    return barq_diacritize_into_ex(handle, utf8_text, len, opts, out_buf, out_cap, out_len);
}
BARQ_API char* tashkeel_diacritize_batch(void* handle, const char* utf8_lines, size_t len,
                                         int num_threads, size_t* out_len) {
    return barq_diacritize_batch(handle, utf8_lines, len, num_threads, out_len);
}
BARQ_API char* tashkeel_diacritize_batch_ex(void* handle, const char* utf8_lines, size_t len,
                                            int num_threads, const BarqOptions* opts, size_t* out_len) {
    return barq_diacritize_batch_ex(handle, utf8_lines, len, num_threads, opts, out_len);
}
BARQ_API void tashkeel_free_str(char* str) { barq_free_str(str); }
BARQ_API uint32_t tashkeel_vocab_size(void* handle) { return barq_vocab_size(handle); }
BARQ_API int32_t tashkeel_get_weight(void* handle, uint32_t id) { return barq_get_weight(handle, id); }
BARQ_API int tashkeel_set_weight(void* handle, uint32_t id, int32_t value) { return barq_set_weight(handle, id, value); }
BARQ_API void tashkeel_set_restore_spelling(void* handle, int enabled) { barq_set_restore_spelling(handle, enabled); }
BARQ_API void tashkeel_set_preserve_input_diac(void* handle, int enabled) { barq_set_preserve_input_diac(handle, enabled); }
BARQ_API void tashkeel_set_style_flags(void* handle, uint32_t style_flags) { barq_set_style_flags(handle, style_flags); }
BARQ_API uint32_t tashkeel_get_style_flags(void* handle) { return barq_get_style_flags(handle); }
BARQ_API uint16_t* tashkeel_diacritize_utf16(void* handle, const uint16_t* in_utf16, size_t code_units, size_t* out_code_units) {
    return barq_diacritize_utf16(handle, in_utf16, code_units, out_code_units);
}
BARQ_API void tashkeel_free_utf16(uint16_t* str) { barq_free_utf16(str); }

}
