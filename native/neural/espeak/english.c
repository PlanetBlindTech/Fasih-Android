/* The little that is left of eSpeak NG's set-up (speech.c, voices.c) once there is no sound: the values that its voices
 * (espeak-ng-data/lang) give, for the languages the neural voices speak. GPL 3 or later, as eSpeak NG. */
#include "config.h"
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <wctype.h>
#include <espeak-ng/espeak_ng.h>
#include <espeak-ng/speak_lib.h>
#include <espeak-ng/encoding.h>
#include "translate.h"
#include "common.h"
#include "compiledict.h"
#include "dictionary.h"
#include "phoneme.h"
#include "readclause.h"
#include "synthdata.h"
#include "synthesize.h"
#include "voice.h"
#include "speech.h"
#include "ssml.h"
#include "english.h"

/* what the parts taken look for in the parts left out */
char path_home[N_PATH_HOME];
static voice_t the_voice;
voice_t *voice = &the_voice;
PHONEME_LIST phoneme_list[N_PHONEME_LIST+1];
int n_phoneme_list;
int embedded_value[N_EMBEDDED_VALUES];
int n_soundicon_tab;
const int embedded_default[N_EMBEDDED_VALUES] = { 0 };
static espeak_VOICE no_voice;
espeak_VOICE *espeak_GetCurrentVoice(void) { return &no_voice; }
const char *WordToString(char buf[5], unsigned int word) { (void)word; buf[0] = 0; return buf; }
char *DecodeRule(const char *group_chars, int group_length, char *rule, int control, char *output) { (void)group_chars; (void)group_length; (void)rule; (void)control; output[0] = 0; return output; }
void print_dictionary_flags(unsigned int *flags, char *buf, int buf_len) { (void)flags; if (buf_len) buf[0] = 0; }
void SetLengthMods(Translator *tr, int value) { (void)tr; (void)value; }
int LookupSoundicon(int c) { (void)c; return -1; }
int ParseSsmlReference(char *ref, int *c1, int *c2) { (void)ref; (void)c1; (void)c2; return 0; }

void fn_es_phonemes(unsigned char *tables, unsigned short *programs);
int fn_es_known(unsigned int c);
static struct fn_es_dictionary the_dicts[FN_ES_DICTIONARIES];
static int n_dicts;
const unsigned char *fn_es_dict(const char *name, int *size)
{
	for (int i = 0; i < n_dicts; i++)
		if (strcmp(name, the_dicts[i].name) == 0) {
			*size = the_dicts[i].size;
			return the_dicts[i].data;
		}
	return NULL;
}

static espeak_ng_TEXT_DECODER *decoder;

static int phoneme_named(const char *s) { return LookupPhonemeString(s); }

/* the phoneme tables of a voice, checked: they must end where they say, or they are not read */
static int use_tables(const unsigned char *tables, int tables_size, const unsigned short *programs, int programs_size)
{
	if (tables == NULL || tables_size < 64 || programs == NULL || programs_size < 64) return 1;
	int at = 4;
	for (int i = 0; i < tables[0]; i++) {
		if (at + 4 + N_PHONEME_TAB_NAME > tables_size || tables[at + 1] > i) return 1;
		int n = tables[at];
		at += 4 + N_PHONEME_TAB_NAME;
		if (at + n * (int)sizeof(PHONEME_TAB) > tables_size) return 1;
		for (int k = 0; k < n; k++)
			if (((const PHONEME_TAB *)(const void *)(tables + at))[k].program * 2 >= programs_size) return 1;
		at += n * (int)sizeof(PHONEME_TAB);
	}
	/* eSpeak NG keeps pointers into the tables in many places, so they stay for as long as the program runs: 8 KB for Linda
	 * Neural's, 100 KB for those of every language, which all the other voices share */
	static struct { unsigned char *tables; unsigned short *programs; int size, programs_size; } kept[8];
	static int n_kept, in_use = -1;
	int k = 0;
	while (k < n_kept && (kept[k].size != tables_size || kept[k].programs_size != programs_size ||
	       memcmp(kept[k].tables, tables, tables_size) != 0 || memcmp(kept[k].programs, programs, programs_size) != 0)) k++;
	if (k == n_kept) {
		if (n_kept == (int)(sizeof(kept) / sizeof(kept[0]))) return 1;
		unsigned char *t = malloc(tables_size);
		unsigned short *p = malloc(programs_size);
		if (t == NULL || p == NULL) { free(t); free(p); return 1; }
		memcpy(t, tables, tables_size);
		memcpy(p, programs, programs_size);
		kept[k].tables = t;
		kept[k].programs = p;
		kept[k].size = tables_size;
		kept[k].programs_size = programs_size;
		n_kept++;
	}
	if (k != in_use) fn_es_phonemes(kept[k].tables, kept[k].programs);
	in_use = k;
	return 0;
}

/* a language of espeak-ng-data/lang: its file's lines that have a part in the sounds */
struct replacement { const char *old_ph, *new_ph; int type; };
struct language {
	const char *name, *translator, *phonemes;
	unsigned int rules;                                /* dictrules, as bits */
	int stress_rule;                                   /* 0: the translator's own */
	int word_gap;                                      /* "words" */
	struct replacement replace[2];
};
static const struct language languages[] = {
	{ "en-us", "en", "en-us", 1 << 3 | 1 << 6, 0, 0, { { "I", "i", 3 }, { "I2", "i", 3 } } },
	{ "fr", "fr", "fr", 1 << 1, 0, 0, { { 0 } } },
	{ "de", "de", "de", 0, 0, 0, { { 0 } } },
	{ "es", "es", "es", 1 << 1, 0, 0, { { 0 } } },
	{ "es-419", "es", "es-la", 1 << 2, 0, 0, { { 0 } } },
	{ "pt", "pt", "pt-pt", 1 << 1, 0, 0, { { 0 } } },
	{ "pt-br", "pt", "pt", 1 << 2, 0, 0, { { 0 } } },
	{ "tr", "tr", "tr", 0, 0, 0, { { 0 } } },
	{ "ru", "ru", "ru", 0, 0, 0, { { "a", "a#", 3 } } },
	{ "nl", "nl", "nl", 0, 0, 0, { { 0 } } },
	{ "da", "da", "da", 0, 0, 0, { { 0 } } },
	{ "sw", "sw", "sw", 0, 0, 0, { { 0 } } },
	{ "ms", "ms", "id", 0, 0, 0, { { 0 } } },
	{ "si", "si", "si", 0, 0, 0, { { 0 } } },
	{ "cmn", "cmn", "cmn", 0, 0, 1, { { 0 } } },
	{ "el", "el", "el", 0, 0, 0, { { 0 } } },
	{ "fa", "fa", "fa", 0, 0, 0, { { 0 } } },
	{ "ur", "ur", "ur", 0, 6, 0, { { 0 } } },
	{ "hi", "hi", "hi", 0, 0, 0, { { 0 } } },
	{ "uz", "uz", "uz", 0, 0, 0, { { 0 } } },
	{ "bn", "bn", "bn", 0, 0, 0, { { 0 } } },
	{ "ml", "ml", "ml", 0, 0, 0, { { 0 } } },
	{ "kn", "kn", "kn", 0, 0, 0, { { 0 } } },
	{ "ta", "ta", "ta", 0, 0, 0, { { 0 } } },
	{ "te", "te", "te", 0, 0, 0, { { 0 } } },
	{ "pa", "pa", "pa", 0, 0, 0, { { 0 } } },
	{ "or", "or", "or", 0, 0, 0, { { 0 } } },
	{ "gu", "gu", "gu", 0, 0, 0, { { 0 } } },
	{ "mr", "mr", "mr", 0, 0, 0, { { 0 } } },
	{ "sd", "sd", "sd", 0, 0, 0, { { 0 } } },
	{ "id", "id", "id", 0, 0, 0, { { 0 } } },
	{ "kk", "kk", "kk", 0, 0, 0, { { 0 } } },
	{ "it", "it", "it", 0, 0, 0, { { 0 } } },
	{ "pl", "pl", "pl", 0, 0, 0, { { 0 } } },
	{ "fi", "fi", "fi", 0, 0, 0, { { 0 } } },
	{ "ko", "ko", "ko", 0, 0, 0, { { 0 } } },
	{ "uk", "uk", "uk", 0, 0, 0, { { 0 } } },
	{ "be", "be", "be", 0, 0, 0, { { 0 } } },
	{ "bg", "bg", "bg", 0, 0, 0, { { 0 } } },
	{ "ne", "ne", "ne", 1 << 1, 0, 0, { { 0 } } },
	{ "sr", "sr", "sr", 1 << 2 | 1 << 4, 0, 0, { { 0 } } },
	{ "vi", "vi", "vi", 0, 0, 1, { { 0 } } },
};

int fn_es_open(const char *name, const struct fn_es_dictionary *dicts, int n, const unsigned char *tables, int tables_size, const unsigned short *programs, int programs_size)
{
	fn_es_close();
	const struct language *l = NULL;
	for (size_t i = 0; i < sizeof(languages) / sizeof(languages[0]); i++) if (strcmp(languages[i].name, name) == 0) l = &languages[i];
	if (l == NULL || n < 1 || n > FN_ES_DICTIONARIES) return 1;
	for (int i = 0; i < n; i++) if (dicts[i].data == NULL || dicts[i].size < 2048 || strlen(dicts[i].name) >= sizeof(dicts[i].name)) return 1;
	if (use_tables(tables, tables_size, programs, programs_size)) return 1;
	memcpy(the_dicts, dicts, n * sizeof(dicts[0]));
	n_dicts = n;
	memset(&the_voice, 0, sizeof(the_voice));
	SelectPhonemeTableName(l->translator);
	decoder = create_text_decoder();
	if (decoder == NULL || (translator = SelectTranslator(l->translator)) == NULL) { fn_es_close(); return 1; }
	int table = SelectPhonemeTableName(l->phonemes);
	if (table < 0) { fn_es_close(); return 1; }
	voice->phoneme_tab_ix = table;
	translator->phoneme_tab_ix = table;
	translator->dict_condition = l->rules;
	if (l->stress_rule) translator->langopts.stress_rule = l->stress_rule;
	if (l->word_gap) translator->langopts.word_gap = l->word_gap;
	if (LoadDictionary(translator, l->translator, 0) != 0) { fn_es_close(); return 1; }
	n_replace_phonemes = 0;
	for (int i = 0; i < 2 && l->replace[i].old_ph; i++) {
		int old = phoneme_named(l->replace[i].old_ph);
		if (old == 0) continue;
		replace_phonemes[n_replace_phonemes].old_ph = old;
		replace_phonemes[n_replace_phonemes].new_ph = phoneme_named(l->replace[i].new_ph);
		replace_phonemes[n_replace_phonemes++].type = l->replace[i].type;
	}
	return 0;
}

void fn_es_close(void)
{
	if (translator != NULL) { DeleteTranslator(translator); translator = NULL; }
	if (translator2 != NULL) { DeleteTranslator(translator2); translator2 = NULL; }
	if (translator3 != NULL) { DeleteTranslator(translator3); translator3 = NULL; }
	if (decoder != NULL) { destroy_text_decoder(decoder); decoder = NULL; }
	p_decoder = NULL;
	n_dicts = 0;
}

/* characters of other writings become spaces: English does not read them */
static char *known_only(const char *s)
{
	size_t n = strlen(s), k = 0;
	char *o = malloc(n + 1);
	if (o == NULL) return NULL;
	while (*s) {
		unsigned char c = (unsigned char)*s;
		int len = c < 0x80 ? 1 : c >= 0xc2 && c < 0xe0 ? 2 : c >= 0xe0 && c < 0xf0 ? 3 : c >= 0xf0 && c < 0xf5 ? 4 : 0;
		unsigned int u = len == 1 ? c : len == 2 ? c & 0x1f : len == 3 ? c & 0x0f : c & 0x07;
		int good = len > 0;
		for (int i = 1; i < len; i++) {
			if (((unsigned char)s[i] & 0xc0) != 0x80) { good = 0; len = i; break; }
			u = u << 6 | ((unsigned char)s[i] & 0x3f);
		}
		if (len == 0) len = 1;
		if (good && fn_es_known(u) && (u >= 0x20 || u == '\n' || u == '\t')) {
			memcpy(o + k, s, len);
			k += len;
		} else if (k == 0 || o[k-1] != ' ')
			o[k++] = ' ';
		s += len;
	}
	o[k] = 0;
	return o;
}

/* "Dr. Smith", "J. K. Rowling": this dot ends no sentence, though a capital follows */
static void quiet_dots(char *s)
{
	static const char *const titles[] = { "Dr", "Mr", "Mrs", "Ms", "Prof", "St", "Jr", "Sr", "Rev", "Gen", "Col", "Capt", "Lt", "Sgt", "vs", NULL };
	char *o = s;
	const char *start = s;                           /* of the word */
	for (const char *p = s; *p; p++) {
		if (*p == '.' && p[1] == ' ' && p[2] >= 'A' && p[2] <= 'Z') {
			size_t n = p - start;
			int quiet = n == 1 && *start >= 'A' && *start <= 'Z' && *start != 'I';
			for (int i = 0; titles[i] && !quiet; i++) quiet = n == strlen(titles[i]) && strncmp(start, titles[i], n) == 0;
			if (quiet) continue;
		}
		if (*p == ' ' || *p == '\n' || *p == '(' || *p == '"') start = p + 1;
		*o++ = *p;
	}
	*o = 0;
}

char *fn_es_ipa(const char *utf8)
{
	char *text, *out;
	size_t len = 0, cap;
	if (translator == NULL || utf8 == NULL || (text = known_only(utf8)) == NULL) return NULL;
	quiet_dots(text);
	cap = strlen(text) * 4 + 256;
	if ((out = malloc(cap)) == NULL) { free(text); return NULL; }
	out[0] = 0;
	const void *at = text;
	p_decoder = decoder;
	while (at != NULL && *(const char *)at != 0) {
		const void *before = at;
		if (text_decoder_decode_string_multibyte(decoder, at, translator->encoding, espeakCHARS_UTF8) != ENS_OK) break;
		int tone = 0, end = 0;
		TranslateClauseWithTerminator(translator, &tone, NULL, &end);
		at = text_decoder_get_buffer(decoder);
		const char *p = GetTranslatedPhonemeString(espeakPHONEMES_IPA);
		size_t n = strlen(p);
		if (len + n + 3 > cap) {
			char *more = realloc(out, cap = (len + n) * 2 + 256);
			if (more == NULL) break;
			out = more;
		}
		if (len) out[len++] = ' ';
		memcpy(out + len, p, n + 1);
		len += n;
		/* eSpeak NG keeps the punctuation to itself: the mark that ended the clause is put back, for the voice's pauses and tune */
		if (n > 0 && !(end & CLAUSE_TYPE_EOF) && (end & CLAUSE_PAUSE) != 0) {
			int kind = end & CLAUSE_INTONATION_TYPE;
			out[len++] = kind == CLAUSE_INTONATION_QUESTION ? '?' : kind == CLAUSE_INTONATION_EXCLAMATION ? '!' : kind == CLAUSE_INTONATION_COMMA ? ',' : '.';
			out[len] = 0;
		}
		if (at == before) break;                             /* it did not move on, so it never would */
	}
	free(text);
	return out;
}

/* As espeak_TextToPhonemes(): a text's sounds with "_" between them, a space between words; names: eSpeak's own names of
 * them instead of IPA. The marks are left to the caller. */
char *fn_es_sounds(const char *utf8, int names)
{
	size_t len = 0, cap;
	char *out;
	if (translator == NULL || utf8 == NULL) return NULL;
	cap = strlen(utf8) * 4 + 256;
	if ((out = malloc(cap)) == NULL) return NULL;
	out[0] = 0;
	const void *at = utf8;
	p_decoder = decoder;
	while (at != NULL && *(const char *)at != 0) {
		const void *before = at;
		if (text_decoder_decode_string_multibyte(decoder, at, translator->encoding, espeakCHARS_UTF8) != ENS_OK) break;
		TranslateClause(translator, NULL, NULL);
		at = text_decoder_get_buffer(decoder);
		const char *p = GetTranslatedPhonemeString((names ? 0 : espeakPHONEMES_IPA) | '_' << 8);
		size_t n = strlen(p);
		if (len + n + 2 > cap) {
			char *more = realloc(out, cap = (len + n) * 2 + 256);
			if (more == NULL) break;
			out = more;
		}
		if (len) out[len++] = ' ';
		memcpy(out + len, p, n + 1);
		len += n;
		if (at == before) break;
	}
	return out;
}
