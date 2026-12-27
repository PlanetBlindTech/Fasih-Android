/* Unpacks one part of a packed data file (".fz", made by AssetPacker, described in PackedData.java). */
#ifndef FASIH_UNPACK_H
#define FASIH_UNPACK_H
#include <stddef.h>
#include <stdint.h>

/* Writes part `part` of the packed file data[0..size) to its place in the open file `fd`; different parts can be
   unpacked at the same time. 0 when the part is in place and its checksum is right, a negative number otherwise. */
int fz_unpack(const uint8_t *data, size_t size, int part, int fd);

#endif
