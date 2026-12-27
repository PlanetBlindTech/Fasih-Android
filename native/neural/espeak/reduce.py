"""reduce.py <eSpeak NG 1.52.0 source> <its built espeak-ng-data> <out: sources> <out: data>
Takes from eSpeak NG only what turns text into sounds (IPA, or its own names): no voices, no sound, no SSML, no compiler.
Every language's rules are there; the dictionaries and the phoneme tables come with the voice that needs them (the small tables
written here, English only, are Linda Neural's).
The sources that are left are eSpeak NG's own (GPL 3 or later); what is taken out is taken out whole, function by function."""
import re, struct, sys, os
src, data, out, dout = sys.argv[1:5]; S = src + "/src/libespeak-ng/"
os.makedirs(out, exist_ok=True); os.makedirs(dout, exist_ok=True)
read = lambda f: open(S + f, encoding="utf-8").read()
def cut(t, *names):
    """a function (or a table) out, from its first line to the brace that closes it at the start of a line"""
    for n in names:
        m = re.search(r"^[A-Za-z_][^;\n{}()]*\b%s ?(\([^;{]*\)|(\[[^\]]*\])+ =)\s*\{.*?^\}\s*;?[ \t]*\n" % re.escape(n), t, re.M | re.S)
        if not m: raise SystemExit("not found: " + n)
        t = t[:m.start()] + t[m.end():]
    return t
def swap(t, a, b, count=1):
    if t.count(a) < 1: raise SystemExit("not found: " + a[:60])
    return t.replace(a, b) if count == 0 else t.replace(a, b, count)
def keep(name, t):
    open(out + "/" + name, "w", encoding="utf-8").write("// From eSpeak NG 1.52.0, reduced to text -> IPA for Fasih (see reduce.py).\n" + t)

for f in "encoding.c mnemonics.c phoneme.c phonemelist.c numbers.c translateword.c".split(): keep(f, read(f))
t = read("dictionary.c")
i = t.index("\tsprintf(fname, \"%s%c%s_dict\""); j = t.index("\tpw = (int *)(tr->data_dictlist);")
t = t[:i] + """	// it is read where it lies in the voice's file, which stays open for as long as the translator lives
	extern const unsigned char *fn_es_dict(const char *name, int *size);
	const unsigned char *given = fn_es_dict(name, &size);
	tr->data_dictlist = NULL;
	if (given == NULL || size <= 0)
		return 1;
	tr->data_dictlist = (char *)given;

""" + t[j:]
t = swap(t, "\tFILE *f;\n\tint size;\n\tchar fname[sizeof(path_home)+20];\n", "\tint size;\n")
t = re.sub(r'\n[ \t]*fprintf\(stderr, [^;]*;', '\n\t\t{}', t)
t = swap(t, "if (memcmp(p, &word_end[1-len], len) == 0)", "if (word_end + 1 - len >= word && memcmp(p, &word_end[1-len], len) == 0)", 0)   # it read before the start of a short word
keep("dictionary.c", t)
t = read("translate.c"); t = swap(t, "\tif (tr->data_dictlist != NULL)\n\t\tfree(tr->data_dictlist);\n", ""); keep("translate.c", t)
t = read("readclause.c")
i = t.index("\t\t\t\t\tif (base_voice.identifier)"); j = t.index("\t\t\t\t\tif (terminator != 0) {", i)
t = t[:i] + "\t\t\t\t\tterminator = 0; // SSML is never on here\n\n" + t[j:]
keep("readclause.c", t)
t = read("tr_languages.c"); keep("tr_languages.c", t)
t = read("synthdata.c"); t = cut(t, "ReadPhFile", "FreePhData", "LookupSpect", "GetEnvelope")
i = t.index("espeak_ng_STATUS LoadPhData("); j = t.index("\t// set up phoneme tables", i); k = t.index("\tif (phoneme_tab_number >= n_phoneme_tables)", j)
t = t[:i] + "void fn_es_phonemes(unsigned char *tables, unsigned short *programs)\n{\n\tint ix;\n\tunsigned char *p;\n\n\tphoneme_tab_data = tables;\n\tphoneme_index = programs;\n\tcurrent_phoneme_table = -1; // other tables: none is selected any more\n" + t[j:k] + "}\n" + t[t.index("\n}\n", k) + 3:]
keep("synthdata.c", t)
t = read("common.c"); t = cut(t, "GetFileLength", "Read4Bytes", "espeak_rand", "espeak_srand")
t = re.sub(r"^#pragma GCC visibility.*\n", "", t, flags=re.M); t = re.sub(r"^ESPEAK_NG_API[^\n]*\n?espeak_ng_SetRandSeed.*?^\}\n", "", t, flags=re.M | re.S)
keep("common.c", t)

# headers: those the sources above include, all the way down
seen = set()
def heads(t):
    for q, h in re.findall(r'#include ([<"])([\w/.-]+)[>"]', t):
        for base, to in ((S, ""), (src + "/src/include/", "")):
            p = base + h
            if os.path.exists(p) and h not in seen:
                seen.add(h); u = open(p, encoding="utf-8").read(); os.makedirs(os.path.dirname(out + "/" + h) or ".", exist_ok=True); open(out + "/" + h, "w", encoding="utf-8").write(u); heads(u); break
for f in os.listdir(out):
    if f.endswith(".c"): heads(open(out + "/" + f, encoding="utf-8").read())

# data: the phoneme tables of English and those they build on, and the programs of their phonemes
b = open(data + "/phontab", "rb").read(); prog = open(data + "/phonindex", "rb").read(); P = struct.unpack("<%dH" % (len(prog) // 2), prog)
n = b[0]; at = 4; tabs = []
for _ in range(n):
    c, inc = b[at], b[at + 1]; name = b[at + 4:at + 36]; rows = [bytearray(b[at + 36 + 16 * r:at + 52 + 16 * r]) for r in range(c)]
    tabs.append((name.split(b"\0")[0].decode(), inc, name, rows)); at += 36 + 16 * c
names = [x[0] for x in tabs]; want = []
def need(i):
    if tabs[i][1]: need(tabs[i][1] - 1)
    if i not in want: want.append(i)
for l in ("en", "en-us"): need(names.index(l))
def size(p):                                          # NumInstnWords() of synthdata.c
    w = P[p]; k = w >> 12
    fixed = (0, 1, 0, 0, 1, 1, 0, 1, 1, 2, 4, 0, 0, 0, 0, 0)[k]
    if fixed: return fixed
    if k == 0: return ((w & 0xff) + 1) // 2 + 1 if (w & 0xf00) >> 8 == IPA_NAME else 1
    if k == 6: return 12 if (w & 0xf00) >> 9 in (5, 6) else 1
    if k in (2, 3): return 2 if w & 0xf00 in (0x600, 0xd00) else 1
    return 4 if P[p + 2] >> 12 == 0xf else 3 if P[p + 2] == CONTINUE else 2
hh = read("synthesize.h"); IPA_NAME = int(re.search(r"#define i_IPA_NAME\s+(\w+)", hh).group(1), 0); CONTINUE = int(re.search(r"#define INSTN_CONTINUE\s+(\w+)", hh).group(1), 0)
at = 2; calls = []                                    # every instruction, to know where programs call one another
while at < len(P):
    if P[at] & 0xff00 == 0x9100: calls.append((at, ((P[at] & 0xf) << 16) + P[at + 1]))
    at += size(at)
starts = sorted({struct.unpack_from("<H", r, 8)[0] for x in tabs for r in x[3]} | {t for _, t in calls} | {len(P)})
new = list(P[:2]); moved = {0: 0}                     # number 0: no program, and what ends it
def move(s):
    if s in moved: return
    e = starts[starts.index(s) + 1]; moved[s] = len(new); new.extend(P[s:e])
    for a, t in calls:
        if s <= a < e:
            move(t); b = moved[s] + a - s; new[b] = 0x9100 | moved[t] >> 16; new[b + 1] = moved[t] & 0xffff
for i in want:
    for r in tabs[i][3]:
        s = struct.unpack_from("<H", r, 8)[0]; move(s); struct.pack_into("<H", r, 8, moved[s])
o = bytes([len(want), 0, 0, 0])
for i in want: o += bytes([len(tabs[i][3]), want.index(tabs[i][1] - 1) + 1 if tabs[i][1] else 0, 0, 0]) + tabs[i][2] + b"".join(map(bytes, tabs[i][3]))
open(dout + "/phontab", "wb").write(o); open(dout + "/phonindex", "wb").write(struct.pack("<%dH" % len(new), *new)); open(dout + "/en_dict", "wb").write(open(data + "/en_dict", "rb").read())
print("tables", [names[i] for i in want], {f: os.path.getsize(dout + "/" + f) for f in os.listdir(dout)})

# the letters: what Unicode says of every character, from eSpeak NG's own ucd-tools, in pages of 64 of which most are alike
U = src + "/src/ucd-tools/src"; tmp = dout + "/ucd_gen"
open(tmp + ".c", "w").write('#include <stdio.h>\n#include "ucd/ucd.h"\nint main(void){for(int c=0;c<0x110000;c++){int k=ucd_lookup_category(c);printf("%llx %d %d %d\\n",(unsigned long long)ucd_properties(c,k),k,(int)ucd_tolower(c)-c,(int)ucd_toupper(c)-c);}return 0;}\n')
if os.system("gcc -w -I%s/include %s.c %s/*.c -o %s" % (U, tmp, U, tmp)): raise SystemExit("ucd")
rows = os.popen(tmp).read().split("\n")[:-1]; os.remove(tmp); os.remove(tmp + ".c")
kinds, pages, index = {}, {}, []
for a in range(0, 0x110000, 64):
    index.append(pages.setdefault(tuple(kinds.setdefault(x, len(kinds)) for x in rows[a:a + 64]), len(pages)))
last = max(i for i, x in enumerate(index) if x != index[-1]) + 1       # after it every page is the last one
def table(kind, name, v): return "static const %s %s[] = {\n" % (kind, name) + "".join("\t" + ", ".join(map(str, v[i:i + 32])) + ",\n" for i in range(0, len(v), 32)) + "};\n"
assert len(kinds) < 65536 and len(pages) < 65536
ct = open(U + "/ctype.c", encoding="utf-8").read()
os.makedirs(out + "/ucd", exist_ok=True); open(out + "/ucd/ucd.h", "w", encoding="utf-8").write(open(U + "/include/ucd/ucd.h", encoding="utf-8").read())
open(out + "/wctype.h", "w").write(open(src + "/src/include/compat/wctype.h", encoding="utf-8").read())
keep("ucd.c", '#include "ucd/ucd.h"\n#include <stddef.h>\n#include <stdint.h>\n// what a character is, how far its small and its capital letter are from it\nstatic const struct { uint64_t props; int category, lower, upper; } kinds[] = {\n' +
     "".join("\t{ 0x%sULL, %s, %s, %s },\n" % tuple(k.split()) for k in kinds) + "};\n" + table("uint16_t", "pages", [k for p in pages for k in p]) + table("uint16_t", "index_of", index[:last] + [index[-1]]) + "enum { last_page = %d };\n" % last + r"""static int at(codepoint_t c) { uint32_t p = c >> 6; return pages[index_of[p < last_page ? p : last_page] * 64 + (c & 63)]; }
// the characters English is given: U+0000 to U+024F, U+2000 to U+206F, U+20A0 to U+20CF, U+2100 to U+214F
int fn_es_known(unsigned int c) { return c < 0x250 || (c >= 0x2000 && c < 0x2070) || (c >= 0x20a0 && c < 0x20d0) || (c >= 0x2100 && c < 0x2150); }
ucd_category ucd_lookup_category(codepoint_t c) { return (ucd_category)kinds[at(c)].category; }
ucd_property ucd_properties(codepoint_t c, ucd_category category) { (void)category; return (ucd_property)kinds[at(c)].props; }
codepoint_t ucd_tolower(codepoint_t c) { return c + kinds[at(c)].lower; }
codepoint_t ucd_toupper(codepoint_t c) { return c + kinds[at(c)].upper; }
""" + ct[ct.index("int ucd_isalnum"):])
print("ucd: kinds", len(kinds), "pages", len(pages), "index", last)
