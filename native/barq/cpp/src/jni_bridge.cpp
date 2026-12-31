#include <jni.h>
#include "tashkeel/cpu_check.hpp"
#include "tashkeel/diacritizer.hpp"
#include "tashkeel/tashkeel.h"
#include <cstdio>
#include <memory>
#include <new>
#include <stdexcept>
#include <string>
#include <vector>

#ifndef BARQ_JNI_EXPORT
#define BARQ_JNI_EXPORT extern "C" __attribute__((visibility("default"))) JNIEXPORT
#endif

namespace {

// Runs fn. A C++ exception must not cross into the virtual machine: it becomes a Java one.
template <class R, class F>
R guarded(JNIEnv* env, R on_error, F&& fn) {
    const char* cls_name = "java/lang/RuntimeException";
    char msg[160] = "Unknown error in the BARQ engine";
    try {
        return fn();
    } catch (const std::bad_alloc&) {
        cls_name = "java/lang/OutOfMemoryError";
        std::snprintf(msg, sizeof(msg), "BARQ: out of memory");
    } catch (const std::exception& e) {
        std::snprintf(msg, sizeof(msg), "BARQ: %s", e.what());
    } catch (...) {
    }
    if (!env->ExceptionCheck()) {
        if (jclass cls = env->FindClass(cls_name)) {
            env->ThrowNew(cls, msg);
            env->DeleteLocalRef(cls);
        }
    }
    return on_error;
}

// Buffers that live as long as the thread are given back after an exceptionally long text.
template <class T>
struct ReleaseIfLarge {
    T& v;
    ~ReleaseIfLarge() { if (v.capacity() > size_t(256) << 10) T().swap(v); }
};

inline bool jstring_to_utf8(JNIEnv* env, jstring s, std::string& out) {
    out.clear();
    if (!s) return false;
    jsize len = env->GetStringLength(s);
    if (len <= 0) return true;
    const size_t n_u16 = static_cast<size_t>(len);
    if (n_u16 > out.max_size() / 3u) return false;
    out.reserve(n_u16 * 3u);
    const jchar* chars = env->GetStringCritical(s, nullptr);
    if (!chars) return false;
    struct Release {
        JNIEnv* env;
        jstring s;
        const jchar* chars;
        ~Release() { env->ReleaseStringCritical(s, chars); }
    } release{env, s, chars};
    tashkeel::utf16_to_utf8_into(reinterpret_cast<const uint16_t*>(chars), n_u16, out);
    return true;
}

inline jstring utf8_to_jstring(JNIEnv* env, const std::string& utf8,
                               std::vector<uint16_t>& tmp_u16) {
    if (utf8.empty()) {
        const jchar empty_jc = 0;
        return env->NewString(&empty_jc, 0);
    }
    tashkeel::utf8_to_utf16_into(utf8, tmp_u16);
    return env->NewString(reinterpret_cast<const jchar*>(tmp_u16.data()),
                          static_cast<jsize>(tmp_u16.size()));
}

BARQ_KEEP_OUT_OF_LINE jlong create_engine(JNIEnv* env, jstring modelPath) {
    return guarded<jlong>(env, 0, [&]() -> jlong {
        std::string path;
        if (!jstring_to_utf8(env, modelPath, path) || path.empty()) return 0;
        std::unique_ptr<tashkeel::Diacritizer> engine(new tashkeel::Diacritizer());
        if (!engine->load(path)) return 0;
        return reinterpret_cast<jlong>(engine.release());
    });
}

jstring diacritize_one(JNIEnv* env, jlong handle, jstring text, const tashkeel::Diacritizer::RunOptions* ro) {
    return guarded<jstring>(env, nullptr, [&]() -> jstring {
        auto* engine = reinterpret_cast<tashkeel::Diacritizer*>(handle);
        thread_local std::string tls_in;
        thread_local std::vector<uint16_t> tls_u16;
        ReleaseIfLarge<std::string> rel_in{tls_in};
        ReleaseIfLarge<std::vector<uint16_t>> rel_u16{tls_u16};
        if (!jstring_to_utf8(env, text, tls_in)) return nullptr;
        if (tls_in.empty()) return text;
        return utf8_to_jstring(env, ro ? engine->diacritize(tls_in, *ro) : engine->diacritize(tls_in), tls_u16);
    });
}

} // namespace

extern "C" {

BARQ_JNI_EXPORT jlong JNICALL
Java_com_planetblindtech_barq_barq_nativeCreate(JNIEnv* env, jclass, jstring modelPath) {
    if (!modelPath || !tashkeel::cpu_supported()) return 0;
    return create_engine(env, modelPath);
}

BARQ_JNI_EXPORT void JNICALL
Java_com_planetblindtech_barq_barq_nativeDestroy(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<tashkeel::Diacritizer*>(handle);
}

BARQ_JNI_EXPORT jstring JNICALL
Java_com_planetblindtech_barq_barq_nativeDiacritize(JNIEnv* env, jclass, jlong handle, jstring text) {
    if (!handle || !text) return text;
    return diacritize_one(env, handle, text, nullptr);
}

BARQ_JNI_EXPORT jstring JNICALL
Java_com_planetblindtech_barq_barq_nativeDiacritizeEx(JNIEnv* env, jclass, jlong handle, jstring text,
                                                      jint optFlags, jint styleFlags) {
    if (!handle || !text) return text;
    tashkeel::Diacritizer::RunOptions ro;
    ro.restore_spelling = (static_cast<uint32_t>(optFlags) & BARQ_OPT_RESTORE_SPELLING) != 0u;
    ro.preserve_input_diac = (static_cast<uint32_t>(optFlags) & BARQ_OPT_PRESERVE_INPUT_DIAC) != 0u;
    ro.style_flags = static_cast<uint32_t>(styleFlags);
    return diacritize_one(env, handle, text, &ro);
}

BARQ_JNI_EXPORT jobjectArray JNICALL
Java_com_planetblindtech_barq_barq_nativeDiacritizeBatchThreaded(JNIEnv* env, jclass, jlong handle,
                                                                jobjectArray texts, jint numThreads) {
    if (!handle || !texts) return nullptr;
    return guarded<jobjectArray>(env, nullptr, [&]() -> jobjectArray {
        jclass str_cls = env->FindClass("java/lang/String");
        if (!str_cls) return nullptr;
        const jsize n = env->GetArrayLength(texts);
        if (n < 0) {
            env->DeleteLocalRef(str_cls);
            return nullptr;
        }
        jobjectArray out_arr = env->NewObjectArray(n, str_cls, nullptr);
        if (!out_arr) {
            env->DeleteLocalRef(str_cls);
            return nullptr;
        }

        std::vector<std::string> in_lines;
        std::vector<size_t> orig_indices;
        in_lines.reserve(static_cast<size_t>(n));
        orig_indices.reserve(static_cast<size_t>(n));

        std::string tmp_u8;
        for (jsize i = 0; i < n; ++i) {
            auto item = static_cast<jstring>(env->GetObjectArrayElement(texts, i));
            if (!item) continue;
            jsize u16_len = env->GetStringLength(item);
            if (u16_len == 0) {
                env->SetObjectArrayElement(out_arr, i, item);
                env->DeleteLocalRef(item);
                continue;
            }
            if (!jstring_to_utf8(env, item, tmp_u8)) {
                env->DeleteLocalRef(item);
                env->DeleteLocalRef(out_arr);
                env->DeleteLocalRef(str_cls);
                return nullptr;
            }
            env->DeleteLocalRef(item);
            orig_indices.push_back(static_cast<size_t>(i));
            in_lines.push_back(std::move(tmp_u8));
        }

        if (!in_lines.empty()) {
            auto* engine = reinterpret_cast<tashkeel::Diacritizer*>(handle);
            std::vector<std::string> out_lines(in_lines.size());
            int nt = static_cast<int>(numThreads);
            if (nt < 0) nt = 0;
            engine->diacritize_lines(in_lines.data(), out_lines.data(), in_lines.size(), nt);
            std::vector<uint16_t> tmp_u16;
            for (size_t k = 0; k < out_lines.size(); ++k) {
                jstring res = utf8_to_jstring(env, out_lines[k], tmp_u16);
                if (!res) {
                    env->DeleteLocalRef(out_arr);
                    env->DeleteLocalRef(str_cls);
                    return nullptr;
                }
                env->SetObjectArrayElement(out_arr, static_cast<jsize>(orig_indices[k]), res);
                env->DeleteLocalRef(res);
            }
        }

        env->DeleteLocalRef(str_cls);
        return out_arr;
    });
}

BARQ_JNI_EXPORT jobjectArray JNICALL
Java_com_planetblindtech_barq_barq_nativeDiacritizeBatch(JNIEnv* env, jclass cls, jlong handle, jobjectArray texts) {
    return Java_com_planetblindtech_barq_barq_nativeDiacritizeBatchThreaded(env, cls, handle, texts, 0);
}

BARQ_JNI_EXPORT jint JNICALL
Java_com_planetblindtech_barq_barq_nativeVocabSize(JNIEnv*, jclass, jlong handle) {
    if (!handle) return 0;
    return static_cast<jint>(reinterpret_cast<tashkeel::Diacritizer*>(handle)->vocab_size());
}

BARQ_JNI_EXPORT jboolean JNICALL
Java_com_planetblindtech_barq_barq_nativeHasNeuralIrab(JNIEnv*, jclass, jlong handle) {
    if (!handle) return JNI_FALSE;
    return reinterpret_cast<tashkeel::Diacritizer*>(handle)->has_v9_neural() ? JNI_TRUE : JNI_FALSE;
}

BARQ_JNI_EXPORT jint JNICALL
Java_com_planetblindtech_barq_barq_nativeGetWeight(JNIEnv*, jclass, jlong handle, jint id) {
    if (!handle || id < 0) return 0;
    return static_cast<jint>(
        reinterpret_cast<tashkeel::Diacritizer*>(handle)->weight(static_cast<uint32_t>(id)));
}

BARQ_JNI_EXPORT jboolean JNICALL
Java_com_planetblindtech_barq_barq_nativeSetWeight(JNIEnv*, jclass, jlong handle, jint id, jint value) {
    if (!handle || id < 0) return JNI_FALSE;
    return reinterpret_cast<tashkeel::Diacritizer*>(handle)->set_weight(
               static_cast<uint32_t>(id), static_cast<int32_t>(value))
               ? JNI_TRUE
               : JNI_FALSE;
}

BARQ_JNI_EXPORT void JNICALL
Java_com_planetblindtech_barq_barq_nativeSetRestoreSpelling(JNIEnv*, jclass, jlong handle, jboolean enabled) {
    if (!handle) return;
    reinterpret_cast<tashkeel::Diacritizer*>(handle)->set_restore_spelling(enabled == JNI_TRUE);
}

BARQ_JNI_EXPORT void JNICALL
Java_com_planetblindtech_barq_barq_nativeSetPreserveInputDiac(JNIEnv*, jclass, jlong handle, jboolean enabled) {
    if (!handle) return;
    reinterpret_cast<tashkeel::Diacritizer*>(handle)->set_preserve_input_diac(enabled == JNI_TRUE);
}

BARQ_JNI_EXPORT void JNICALL
Java_com_planetblindtech_barq_barq_nativeSetStyleFlags(JNIEnv*, jclass, jlong handle, jint styleFlags) {
    if (!handle) return;
    reinterpret_cast<tashkeel::Diacritizer*>(handle)->set_style_flags(static_cast<uint32_t>(styleFlags));
}

BARQ_JNI_EXPORT jint JNICALL
Java_com_planetblindtech_barq_barq_nativeGetStyleFlags(JNIEnv*, jclass, jlong handle) {
    if (!handle) return 0;
    return static_cast<jint>(reinterpret_cast<tashkeel::Diacritizer*>(handle)->style_flags());
}

}
