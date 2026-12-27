"""frontend_check.py <fnids> <voice.fnv> <vocoder.fnv> <chars|arabic> <text file>: ids of the engine against the add-on's own."""
import sys, subprocess, warnings
warnings.filterwarnings("ignore"); sys.path.insert(0, "neural/py")
from ids import khaled, arabic
import neural, re
P = "[.,!?،؛؟;:]"
_fix = neural.fix_chars
def fix_chars(t):
    """the add-on's rules, then ours: a bare consonant at a pause gets its sukun"""
    k = re.split("(\\s+)", _fix(t)); last = max([i for i, x in enumerate(k) if x.strip()], default=-1)
    for i, x in enumerate(k):
        m = re.match("^(" + P + "*)(.*?)(" + P + "*)$", x)
        if x.strip() and (m.group(3) or i == last) and len(m.group(2)) > 2 and re.search("[ء-ي]$", m.group(2)) and m.group(2)[-1] not in "اىآةويـ":
            k[i] = m.group(1) + m.group(2) + "\u0652" + m.group(3)
    return "".join(k)
neural.fix_chars = fix_chars
exe, voice, voc, kind, path = sys.argv[1:6]
L = open(path, encoding="utf-8").read().split("\n"); L = L[:-1] if L and not L[-1] else L
got = subprocess.run([exe, voice, voc, path], capture_output=True, text=True).stdout.split("\n")
f = khaled if kind == "chars" else arabic; bad = 0
for i, l in enumerate(L):
    w = " ".join(map(str, f(l)))
    if w != got[i]:
        bad += 1
        if bad <= 6: print(repr(l)[:300], ascii(l)[:0], "\n  add-on ", w[:260], "\n  engine ", got[i][:260])
print(kind, len(L), "lines,", bad, "different")
