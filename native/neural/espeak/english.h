/* Text -> its sounds, by the parts of eSpeak NG that do only that. One reader for the whole program; the caller sees to it
 * that no two threads use it at once. */
#ifndef FN_ENGLISH_H
#define FN_ENGLISH_H
#ifdef __cplusplus
extern "C" {
#endif
enum { FN_ES_DICTIONARIES = 8 };
struct fn_es_dictionary { char name[8]; const unsigned char *data; int size; };
/* language: "en-us", "fr", "es-419"...; dicts: the dictionaries it needs (its own, and English for the English words in it);
 * tables, programs: eSpeak NG's phontab and phonindex. The dictionaries must stay until fn_es_close, the others are copied.
 * 0: ready. */
int fn_es_open(const char *language, const struct fn_es_dictionary *dicts, int n, const unsigned char *tables, int tables_size, const unsigned short *programs, int programs_size);
void fn_es_close(void);
/* American English for one clause or more, as eSpeak NG's en-us voice says it. The answer is the caller's to free. */
char *fn_es_ipa(const char *utf8);
/* The sounds of a text of the open language, "_" between them (names: by eSpeak's own names, not IPA). To be freed. */
char *fn_es_sounds(const char *utf8, int names);
#ifdef __cplusplus
}
#endif
#endif
