/* Fasih Neural: runs neural voices (MixerTTS and FastPitch models with a Vocos vocoder) on phones, without any other
 * library; Phonon models (Gradium) and Tiny Voca models (n4ze3m), which need no vocoder. Plain C interface; UTF-8 text; mono float sound.
 *
 * One fn_engine holds one voice model and one vocoder. fn_speak is called from one thread at a time; fn_cancel may be
 * called from any thread. Nothing here throws, and a damaged or foreign file is refused with a message, never run. */
#ifndef FASIH_NEURAL_H
#define FASIH_NEURAL_H
#include <stddef.h>
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
#if defined(__GNUC__)
#define FN_API __attribute__((visibility("default")))
#else
#define FN_API
#endif

typedef struct fn_engine fn_engine;

typedef enum {
  FN_OK = 0,
  FN_STOPPED = 1,     /* fn_cancel, or the callback asked to stop */
  FN_E_ARG = -1,      /* a value out of range */
  FN_E_FILE = -2,     /* a file is missing, damaged, or not one of ours */
  FN_E_MEMORY = -3,
  FN_E_INTERNAL = -4
} fn_status;

typedef struct {
  uint32_t size;        /* sizeof(fn_options), set by fn_options_init */
  int threads;          /* 1 to 4; 0: chosen for this phone */
  const char* kernels;  /* tests: "scalar", "neon", "dotprod", "avx2"; NULL: the best this processor runs */
} fn_options;

typedef struct {
  uint32_t size;        /* sizeof(fn_params), set by fn_params_init */
  int speaker;          /* 0 .. fn_speakers - 1 */
  float pace;           /* 1 = the voice's own speed; 0.25 to 4 (clear up to about 1.5) */
  float pitch_mul;      /* range of the tune, 1 = as made (models that have it) */
  float pitch_add;      /* 0 = as made (Tiny Voca: the logarithm of how much higher) */
  float denoise;        /* vocoder's noise removal, 0 to 1; 0.025 is usual */
  float gain;           /* linear */
  int trim;             /* 1: the silence before the first sound and after the last one is cut short */
  float tempo;          /* faster still, by the sound itself, its pitch kept: 0.25 to 8; 1 = off */
  float pitch;          /* higher or lower by the sound itself: 0.25 to 4; 1 = off */
  int rate;             /* samples a second of the sound that is given; 0 = the vocoder's own */
  int limit;            /* 1: peaks are brought down smoothly below full scale */
  int hold;             /* 0: sound is given as it is made; 1: as soon as it can no longer run dry at the speed this phone
                           shows; 2: only once the whole text is made */
  float temperature;    /* Phonon voices: how freely it speaks, 0 to 2; -1 = the voice's own */
  uint32_t seed;        /* Phonon voices: another number, another way of saying the same text */
} fn_params;

/* What a listener chooses, turned by fn_plan into the parameters that fit the voice. */
typedef struct {
  uint32_t size;        /* sizeof(fn_wish), set by fn_wish_init */
  int speaker;
  float speed;          /* 1 = the speed of Fasih's other voices; 0.1 to 10 */
  float pitch;          /* 1 = the voice's own height, 2 = an octave up; 0.25 to 4 */
  float volume;         /* linear, 1 = the level of Fasih's other voices */
  float max_pace;       /* how much faster the model itself may speak, 1 to 2 (usual 1.5); the rest is done by the sound */
  float denoise;        /* 0 to 100; 10 is usual. Tiny Voca has no noise to remove: how lively its tune is, 50 = as made, 0 = flat */
  int rate, hold;       /* as in fn_params */
} fn_wish;

/* Sound as it is made. Return 0 to go on, anything else to stop. */
typedef int (*fn_sound)(void* user, const float* samples, int count);

FN_API void fn_options_init(fn_options* o);
FN_API void fn_params_init(fn_params* p);
FN_API void fn_wish_init(fn_wish* w);

/* A Phonon or a Tiny Voca voice has no vocoder: vocoder_path is NULL. Its file is read where it lies, so it must stay in place.
 * NULL when it cannot be made; the reason is written to err (may be NULL). */
FN_API fn_engine* fn_create(const char* voice_path, const char* vocoder_path, const fn_options* o, char* err, size_t err_size);
FN_API void fn_destroy(fn_engine* e);

FN_API int fn_sample_rate(const fn_engine* e);
FN_API int fn_speakers(const fn_engine* e);
FN_API int fn_tokens(const fn_engine* e);          /* token ids are 0 .. fn_tokens - 1; 0 is padding */
FN_API const char* fn_kernels(const fn_engine* e);
FN_API const char* fn_last_error(const fn_engine* e);
/* A text value stored in the voice file ("name", "frontend", "symbols"...); NULL when it is not there. */
FN_API const char* fn_voice_info(const fn_engine* e, const char* key);

/* Text -> token ids, the way this voice reads (diacritized Arabic; for an "ipa" voice, IPA made by eSpeak NG;
 * a Tiny Voca voice: the ids themselves, written as numbers with spaces between, token + tokens / 3 * stress). Writes at
 * most max ids and returns how many there are; negative: an fn_status. Safe to call while another thread speaks. */
FN_API int fn_text_ids(const fn_engine* e, const char* utf8, int32_t* ids, int max);

/* Tiny Voca voices: the sounds of a text in a language whose reader the voice's file brings ("en-us", "ru", "cmn"...),
 * "_" between them and a space between words; names: eSpeak's own names of them, not IPA. How long it is, or a fn_status;
 * what does not fit in `size` bytes is left out. From any thread. */
FN_API int fn_sounds(const fn_engine* e, const char* language, const char* utf8, int names, char* out, size_t size);
/* Tiny Voca voices that bring a reader of letters (Hebrew): what each letter is, by its numbers in the file's "letters.alphabet"; the
 * scores of the consonants, the vowels and the stress, one letter after the other. How many scores a letter has, whether they
 * fitted in max or not; 0 when fn_cancel stopped it; or an fn_status. */
FN_API int fn_letters(fn_engine* e, const int32_t* ids, int count, float* out, int max);
/* Fills p for this voice: its own measured speed, level and pitch are taken into account. */
FN_API fn_status fn_plan(const fn_engine* e, const fn_wish* w, fn_params* p);

/* Speaks token ids. Blocks until the last sound was given to the callback, the callback stops it, or fn_cancel. */
FN_API fn_status fn_speak(fn_engine* e, const int32_t* ids, int count, const fn_params* p, fn_sound cb, void* user);
/* Ends the fn_speak that is running now, if any, within a few milliseconds. */
FN_API void fn_cancel(fn_engine* e);
/* Phonon voices: the text as the voice is given it, numbers and signs written out; its length in bytes, or an error. */
FN_API int fn_text_words(fn_engine* e, const char* utf8, char* out, size_t size);
/* Phonon voices: takes in the voice's recorded frames ahead of time, so that the first text does not wait for it.
 * Tiny Voca voices: reads the weights in. */
FN_API fn_status fn_ready(fn_engine* e, int speaker);
/* A voice that reads letters (Khaled Neural): one letter is held `times` as long, and at least so many frames of the model
 * at its own pace; from the next text on, until it is called again. utf8 NULL: none, as at first. */
FN_API fn_status fn_hold_letter(fn_engine* e, const char* utf8, float times, float frames);

/* Phonon voices: a voice from outside the file, as Gradium gives a cloned or designed one ("speaker_wavs"): rows of numbers,
 * one row for each step of its recording, values: how many in all, rows * fn_guest_width. It takes the place of the guest
 * before it. gain_db: its level, as "gain_db" of the file's voices. Its speaker number for fn_wish and fn_params, or an
 * error: FN_E_FILE for numbers that no voice has. The engine keeps a copy. */
FN_API int fn_guest(fn_engine* e, const float* frames, int values, float gain_db);
FN_API int fn_guest_width(const fn_engine* e);     /* 0: this voice file takes no guests */

/* After fn_speak: how many samples each token of it lasts (before trimming; 0 for Phonon, which does not know). Returns the number of tokens. */
FN_API int fn_token_samples(const fn_engine* e, int32_t* out, int max);

/* Reads a whole file and checks it against the sum stored in it (after a download). FN_OK when it is intact. */
FN_API fn_status fn_verify(const char* path, char* err, size_t err_size);

FN_API const char* fn_version(void);
#ifdef __cplusplus
}
#endif
#endif
