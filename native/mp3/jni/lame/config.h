/* Minimal configuration for building libmp3lame (encoder only) with the Android NDK. */
#ifndef FASIH_LAME_CONFIG_H
#define FASIH_LAME_CONFIG_H
#define STDC_HEADERS 1
#define HAVE_STDINT_H 1
#define HAVE_INTTYPES_H 1
#define HAVE_LIMITS_H 1
#define HAVE_STRING_H 1
#define HAVE_STDLIB_H 1
#define HAVE_ERRNO_H 1
#define HAVE_FCNTL_H 1
#define HAVE_UNISTD_H 1
#define HAVE_STRCHR 1
#define HAVE_MEMCPY 1
#define PROTOTYPES 1
/* IEEE 754 single-precision float, as on every Android ABI. */
#define HAVE_IEEE754_FLOAT32_T 1
typedef float ieee754_float32_t;
#endif
