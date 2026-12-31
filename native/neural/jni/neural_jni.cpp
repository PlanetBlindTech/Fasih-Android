// org.pbt.fasih.NeuralEngine: a thin layer over fasih_neural.h.
#include <jni.h>
#include <string>
#include <vector>
#include "fasih_neural.h"
namespace {
struct Text {                                                   // a Java string as true UTF-8 (or null when it cannot be read)
  std::string s;
  Text(JNIEnv* env, jstring j) {
    if (!j) return;
    const jsize n = env->GetStringLength(j);
    std::vector<jchar> c(size_t(n) + 1);
    env->GetStringRegion(j, 0, n, c.data());
    for (jsize i = 0; i < n; ++i) {
      uint32_t u = c[size_t(i)];
      if (u >= 0xD800 && u < 0xDC00 && i + 1 < n && c[size_t(i) + 1] >= 0xDC00 && c[size_t(i) + 1] < 0xE000) u = 0x10000 + ((u - 0xD800) << 10) + (c[size_t(++i)] - 0xDC00);
      else if (u >= 0xD800 && u < 0xE000) continue;
      if (u < 0x80) s += char(u);
      else if (u < 0x800) { s += char(0xC0 | (u >> 6)); s += char(0x80 | (u & 63)); }
      else if (u < 0x10000) { s += char(0xE0 | (u >> 12)); s += char(0x80 | ((u >> 6) & 63)); s += char(0x80 | (u & 63)); }
      else { s += char(0xF0 | (u >> 18)); s += char(0x80 | ((u >> 12) & 63)); s += char(0x80 | ((u >> 6) & 63)); s += char(0x80 | (u & 63)); }
    }
  }
};
struct Call { JNIEnv* env; jobject to; jmethodID method; bool failed; };
int sound(void* user, const float* x, int n) {
  Call* c = static_cast<Call*>(user);
  std::vector<jshort> s(static_cast<size_t>(n));
  for (int i = 0; i < n; ++i) { const float v = x[i] * 32767.0f; s[size_t(i)] = jshort(v > 32767 ? 32767 : v < -32768 ? -32768 : v); }
  jshortArray a = c->env->NewShortArray(n);
  if (!a) { c->failed = true; return 1; }                       // out of memory: the exception waits for Java
  c->env->SetShortArrayRegion(a, 0, n, s.data());
  const jboolean on = c->env->CallBooleanMethod(c->to, c->method, a);
  if (c->env->ExceptionCheck()) { c->failed = true; return 1; }
  c->env->DeleteLocalRef(a);
  return on ? 0 : 1;
}
fn_engine* of(jlong h) { return reinterpret_cast<fn_engine*>(uintptr_t(h)); }
}  // namespace
#define FN(type, name) extern "C" JNIEXPORT type JNICALL Java_org_pbt_fasih_NeuralEngine_##name
FN(jlong, create)(JNIEnv* env, jclass, jstring voice, jstring vocoder, jobjectArray error) {
  char err[512] = "";
  fn_engine* e = nullptr;
  try { e = fn_create(Text(env, voice).s.c_str(), vocoder ? Text(env, vocoder).s.c_str() : nullptr, nullptr, err, sizeof err); } catch (...) {}
  if (!e && error) { jstring s = env->NewStringUTF(err); if (s) env->SetObjectArrayElement(error, 0, s); }
  return jlong(reinterpret_cast<uintptr_t>(e));
}
FN(void, destroy)(JNIEnv*, jclass, jlong h) { fn_destroy(of(h)); }
FN(void, cancel)(JNIEnv*, jclass, jlong h) { fn_cancel(of(h)); }
// Phonon voices: takes the speaker in ahead of time; not to be called on the screen's own thread
FN(jint, ready)(JNIEnv*, jclass, jlong h, jint speaker) { return fn_ready(of(h), speaker); }
// one letter held longer (null: none), see fn_hold_letter
FN(jint, holdLetter)(JNIEnv* env, jclass, jlong h, jstring letter, jfloat times, jfloat frames) {
  try { return letter ? fn_hold_letter(of(h), Text(env, letter).s.c_str(), times, frames) : fn_hold_letter(of(h), nullptr, 1, 0); } catch (...) { return FN_E_MEMORY; }
}
// Phonon voices: a voice from outside the file; its speaker number, or an fn_status
FN(jint, guest)(JNIEnv* env, jclass, jlong h, jfloatArray frames, jfloat gain_db) {
  try {
    if (!frames) return FN_E_ARG;
    std::vector<float> x(size_t(env->GetArrayLength(frames)));
    env->GetFloatArrayRegion(frames, 0, jsize(x.size()), x.data());
    return fn_guest(of(h), x.data(), int(x.size()), gain_db);
  } catch (...) {
    return FN_E_MEMORY;
  }
}
FN(jstring, lastError)(JNIEnv* env, jclass, jlong h) { return env->NewStringUTF(fn_last_error(of(h))); }
FN(jstring, kernels)(JNIEnv* env, jclass, jlong h) { return env->NewStringUTF(fn_kernels(of(h))); }
FN(jint, verify)(JNIEnv* env, jclass, jstring path) { try { return fn_verify(Text(env, path).s.c_str(), nullptr, 0); } catch (...) { return FN_E_MEMORY; } }
// Tiny Voca voices: what a text sounds like, by the reader in the voice's file, as UTF-8; null when it has none
FN(jbyteArray, sounds)(JNIEnv* env, jclass, jlong h, jstring language, jstring text, jboolean names) {
  try {
    const Text l(env, language), t(env, text);
    std::vector<char> out(t.s.size() * 8 + 1024);
    int n = fn_sounds(of(h), l.s.c_str(), t.s.c_str(), names, out.data(), out.size());
    if (n >= int(out.size())) { out.resize(size_t(n) + 1); n = fn_sounds(of(h), l.s.c_str(), t.s.c_str(), names, out.data(), out.size()); }
    if (n < 0) return nullptr;
    jbyteArray a = env->NewByteArray(n);
    if (a) env->SetByteArrayRegion(a, 0, n, reinterpret_cast<const jbyte*>(out.data()));
    return a;
  } catch (...) {
    return nullptr;
  }
}
// Tiny Voca voices with a reader of letters: the scores of each letter, one after the other; null when there are none
FN(jfloatArray, letters)(JNIEnv* env, jclass, jlong h, jintArray ids) {
  try {
    const jsize n = ids ? env->GetArrayLength(ids) : 0;
    if (n < 1) return nullptr;
    std::vector<jint> in(static_cast<size_t>(n));
    env->GetIntArrayRegion(ids, 0, n, in.data());
    const int each = fn_letters(of(h), reinterpret_cast<const int32_t*>(in.data()), n, nullptr, 0);
    if (each < 1) return nullptr;
    std::vector<float> out(size_t(each) * size_t(n));
    if (fn_letters(of(h), reinterpret_cast<const int32_t*>(in.data()), n, out.data(), int(out.size())) != each) return nullptr;
    jfloatArray a = env->NewFloatArray(jsize(out.size()));
    if (a) env->SetFloatArrayRegion(a, 0, jsize(out.size()), out.data());
    return a;
  } catch (...) {
    return nullptr;
  }
}
// Speaks `text` and gives its sound to sink.sound(short[]); the fn_status, or -10 when Java threw an exception
FN(jint, speak)(JNIEnv* env, jclass, jlong h, jstring text, jint speaker, jfloat speed, jfloat pitch, jfloat max_pace, jfloat denoise, jint rate, jint hold, jobject sink) {
  Call c{env, sink, nullptr, false};
  c.method = env->GetMethodID(env->GetObjectClass(sink), "sound", "([S)Z");
  if (!c.method) return -10;
  try {
    const Text t(env, text);
    std::vector<int32_t> ids(t.s.size() * 4 + 256);
    int n = fn_text_ids(of(h), t.s.c_str(), ids.data(), int(ids.size()));
    if (n > int(ids.size())) n = int(ids.size());
    if (n < 0) return n;
    fn_wish w;
    fn_wish_init(&w);
    w.speaker = speaker; w.speed = speed; w.pitch = pitch; w.max_pace = max_pace; w.denoise = denoise; w.rate = rate; w.hold = hold;
    fn_params p;
    fn_status st = fn_plan(of(h), &w, &p);
    // the engine takes at most 20000 tokens at once; the app cuts its text long before that
    for (int at = 0; st == FN_OK && at < n; at += 20000) st = fn_speak(of(h), ids.data() + at, n - at < 20000 ? n - at : 20000, &p, sound, &c);
    return c.failed ? -10 : st;
  } catch (...) {
    return FN_E_MEMORY;
  }
}
