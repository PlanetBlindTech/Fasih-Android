"""frontend_texts.py <folder> [lines the app gives its engine]: real.txt and rnd.txt for frontend_check.py"""
import random, sys
out = sys.argv[1]
if len(sys.argv) > 2:
    s = set()
    for l in open(sys.argv[2], encoding="utf-8", errors="ignore"):
        if l.startswith("ENGINE"): s.add(l.rstrip("\n").split("\t")[2])
    s = sorted(x for x in s if x.strip()); open(out + "/real.txt", "w", encoding="utf-8").write("\n".join(s) + "\n")
random.seed(5); let = "ءآأؤإئابةتثجحخدذرزسشصضطظعغفقكلمنهويىٱ"; mk = "\u064b\u064c\u064d\u064e\u064f\u0650\u0651\u0652\u0670"
words = "هذا ذَٰلِكَ لكن وَلَٰكِنَّهُمْ ٱللَّهِ بِٱللَّهِ لِلَّهِ وَلِلَّهِ اللهم كَانَ وَاحِدٌ كَاتِبٌ أولئك هَؤُلَاءِ ٱلشَّمْسُ وَٱلدِفَاعِ ٱلْتَقَى ذَهَبُوا كِتَابًا هُدًى مُسْتَشْفًى طه داود عمرو مائة وَلِذَلِكَ أَوَلَوْ سَأَلْتُه عَلَيْه لَه لَنَا إِنَّنَا لندن فيديو نَشَرَتْ المدرسةِ ٱذْهَبُوا ٱنْظُرْ رَأْي بُنِّيّ وَوُجُوه سُوريَّا قَوْلُهُ يَوْمَ يُيَسِّر".split()
o = []
for i in range(20000):
    w = []
    for _ in range(random.randint(1, 6)):
        if random.random() < .4: x = random.choice(words)
        else: x = "".join(random.choice(let) + (random.choice(mk) if random.random() < .75 else "") + (random.choice(mk) if random.random() < .15 else "") for _ in range(random.randint(1, 7)))
        if random.random() < .1: x = random.choice(".,،؟!؛:«\"(") + x
        if random.random() < .25: x += random.choice([".", ",", "،", "؟", "!", "؛", ":", "..", "?!", " ،", ")", "\"", "-", "ـ"])
        w.append(x)
    o.append(random.choice([" ", " ", " ", "  ", "\t", "\u00a0"]).join(w))
open(out + "/rnd.txt", "w", encoding="utf-8").write("\n".join(o) + "\n")
