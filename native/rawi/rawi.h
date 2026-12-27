/* Rawi diacritizer inference without ONNX Runtime (Fasih for Android).
 * Model: character embedding -> 2-layer bidirectional LSTM (256 per direction) -> presence head (sigmoid)
 * and value head (softmax over the diacritic classes).
 * class = presence > 0 ? argmax(value) : 0
 * conf  = presence > 0 ? min(sigmoid(presence), max softmax) : 1 - sigmoid(presence)
 * Based on rawi_native.c by Riad Assoum (Fasih for NVDA, GPL-2.0). */
#ifndef FASIH_RAWI_H
#define FASIH_RAWI_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct rawi rawi;

/* Loads a .rawn weights file. threads: 1 runs everything on the calling thread, 2 or more runs the two
 * directions of each layer side by side. Returns NULL when the file is missing or not a Rawi model. */
rawi *rawi_open(const char *path, int threads);

/* Number of input symbols (the vocabulary size) and of diacritic classes. */
uint32_t rawi_vocab_size(const rawi *m);
uint32_t rawi_class_count(const rawi *m);

/* Diacritizes one sequence of n symbol ids. cls receives n classes; conf (may be NULL) n confidences.
 * Returns 0, or a negative value: -1 bad arguments, -2 an id outside the vocabulary, -3 out of memory. */
int rawi_run(rawi *m, const int64_t *ids, uint32_t n, int32_t *cls, float *conf);

/* The same, given up as soon as rawi_stop() is called: it then returns 1 and cls and conf mean nothing. stops is what
 * rawi_stops() answered before the caller found that its text was still wanted, so that no stop is missed; negative: it
 * is not to be stopped. */
int rawi_run_until(rawi *m, const int64_t *ids, uint32_t n, int32_t *cls, float *conf, int32_t stops);
int32_t rawi_stops(void);
void rawi_stop(void);

void rawi_close(rawi *m);

#ifdef __cplusplus
}
#endif

#endif
