# BARQ — High-Speed Hybrid Arabic Diacritization Engine
# Copyright (C) 2026 Planet BlindTech
#
# This program is free software: you can redistribute it and/or modify
# it under the terms of the GNU General Public License as published by
# the Free Software Foundation, either version 3 of the License, or
# (at your option) any later version.
#
# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
# GNU General Public License for more details.
#
# You should have received a copy of the GNU General Public License
# along with this program.  If not, see <https://www.gnu.org/licenses/>.

import hashlib
import os
import pathlib
import struct
import subprocess
import sys
import zlib

import pytest

ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "python"))

from tashkeel_py import BarqEngine, TashkeelEngine  # noqa: E402

MODEL_PATH = ROOT / "models" / "barq.tash"
HARAKAT = set("\u064b\u064c\u064d\u064e\u064f\u0650\u0651\u0652")

SAMPLE_LINES = [
    "ذهب الطالب إلى المدرسة صباحا",
    "إن الله يحب إذا عمل أحدكم عملا أن يتقنه",
    "أطلقت الشركة تحديثا جديدا لنظام التشغيل برقم 2026.",
    "يقرأ المستخدم النص العربي عبر قارئ الشاشة بسرعة عالية.",
    "قال الشاعر في قصيدته كلاما جميلا عن العلم والعمل.",
    "كتب المهندس الكود بلغة C++17 واختبره على Linux و Windows.",
    "هل وصلت الرسالة التي أرسلناها أمس؟ نعم، وصلت!",
    "كان الجو معتدلا والرياح هادئة في معظم المناطق.",
    "لم يذهب أحمد إلى المكتبة لأنها كانت مغلقة.",
    "سوف نبدأ الاختبارات العملية فور الانتهاء من البناء.",
]


def find_cli() -> pathlib.Path:
    candidates = (
        [
            ROOT / "windows" / "barq.exe",
            ROOT / "build" / "windows" / "barq.exe",
        ]
        if sys.platform == "win32"
        else [
            ROOT / "build" / "linux" / "barq",
            ROOT / "linux" / "barq",
            ROOT / "build_linux" / "barq",
        ]
    )
    for p in candidates:
        if p.exists():
            return p
    pytest.skip("Built barq CLI binary not found")


def strip_harakat(s: str) -> str:
    return "".join(ch for ch in s if ch not in HARAKAT)


def test_model_container_integrity():
    data = MODEL_PATH.read_bytes()
    assert len(data) == 5_374_727
    magic, method, flags, raw_size, crc = struct.unpack_from("<IHHII", data, 0)
    assert magic == 0x48535A54  # "TSZH"
    assert method == 4
    assert flags == 9
    assert raw_size == 12_503_684
    assert crc == 0x3658CD07
    pos = 16
    chunks = []
    for _ in range(flags):
        csz, usz = struct.unpack_from("<II", data, pos)
        pos += 8
        chunks.append((csz, usz))
    for csz, usz in chunks:
        dec = zlib.decompress(data[pos : pos + csz], -15)
        assert len(dec) == usz
        pf_magic, pf_raw_size, _ = struct.unpack_from("<III", dec, 0)
        assert pf_magic == 0x32465054  # "TPF2"
        assert pf_raw_size == raw_size
        pos += csz
    assert pos == len(data)
    with BarqEngine(str(MODEL_PATH)) as eng:
        assert eng.vocab_size == 372_732


def test_python_api_and_aliases():
    assert BarqEngine is TashkeelEngine
    with BarqEngine(str(MODEL_PATH)) as eng:
        assert eng.vocab_size > 300_000
        w0 = eng.get_weight(0)
        assert eng.set_weight(0, w0)
        assert eng.get_weight(0) == w0
        eng.set_restore_spelling(True)
        eng.set_preserve_input_diac(True)
        assert eng.diacritize("كُتِبَ الدرس") == "كُتِبَ الدَّرْسُ"
        eng.set_preserve_input_diac(False)

        assert eng.diacritize("") == ""
        assert eng.diacritize("   ") == "   "
        assert eng.diacritize("Hello World 123!") == "Hello World 123!"

        out = eng.diacritize(SAMPLE_LINES[0])
        assert any(ch in HARAKAT for ch in out)
        assert strip_harakat(out) == SAMPLE_LINES[0]


def test_mixed_text_preservation():
    with BarqEngine(str(MODEL_PATH)) as eng:
        src = "اختبار NVDA 2026 و API عبر https://example.com في النظام"
        out = eng.diacritize(src)
        assert "NVDA" in out
        assert "2026" in out
        assert "API" in out
        assert "https://example.com" in out


def test_python_multithread_determinism():
    lines = SAMPLE_LINES * 20
    with BarqEngine(str(MODEL_PATH)) as eng:
        res_1t = eng.diacritize_lines(lines, threads=1)
        h1 = hashlib.sha256("\n".join(res_1t).encode("utf-8")).hexdigest()
        for t in (2, 4, 8):
            res_nt = eng.diacritize_lines(lines, threads=t)
            hn = hashlib.sha256("\n".join(res_nt).encode("utf-8")).hexdigest()
            assert hn == h1, f"Mismatch at threads={t}"


def test_closed_engine_raises_runtime_error():
    eng = BarqEngine(str(MODEL_PATH))
    eng.close()
    with pytest.raises(RuntimeError):
        eng.diacritize("ذهب الطالب")
    with pytest.raises(RuntimeError):
        _ = eng.vocab_size


def test_unicode_emoji_and_utf16_parity():
    src = "مرحبا 😀 في 🕌 عام 2026"
    with BarqEngine(str(MODEL_PATH)) as eng:
        out_u8 = eng.diacritize(src)
        out_u16 = eng.diacritize_utf16(src)
        assert out_u16 == out_u8
        assert "😀" in out_u8 and "🕌" in out_u8 and "2026" in out_u8
        assert strip_harakat(out_u8) == src


def test_style_flags_and_diptotes():
    with BarqEngine(str(MODEL_PATH)) as eng:
        s_al = "المدرسة والولد إلى الكتاب"
        f_out = eng.diacritize(s_al, style_flags=BarqEngine.STYLE_LUNAR_SUKUN_FORCE)
        s_out = eng.diacritize(s_al, style_flags=BarqEngine.STYLE_LUNAR_SUKUN_STRIP)
        assert "الْمَدْرَسَةِ" in f_out or "الْمَدْرَسَةُ" in f_out
        assert not s_out.split()[0].startswith("ال\u0652")
        assert not s_out.split()[1].startswith("وَال\u0652")
        assert eng.get_style_flags() == BarqEngine.STYLE_DEFAULT

        hi = eng.diacritize("إلا أن إنما", style_flags=BarqEngine.STYLE_HAMZA_I_KASRA)
        for tok in hi.split():
            if tok.startswith("إ"):
                assert tok.startswith("إ\u0650")

        ilt = "من البيت عن العمل"
        msa = eng.diacritize(ilt, style_flags=BarqEngine.STYLE_ILTIQA_MSA)
        suk = eng.diacritize(ilt, style_flags=BarqEngine.STYLE_ILTIQA_KEEP_SUKUN)
        assert msa.startswith("مِنَ ") and " عَنِ " in msa
        assert suk.startswith("مِنْ ") and " عَنْ " in suk

        # Fixed diptote surface & vocalized stem forms (هريرة / صفية / رقية / سمية vs common nouns)
        d1 = eng.diacritize("عن أبي هريرة")
        d2 = eng.diacritize("عن صفية")
        d3 = eng.diacritize("عن رقية وعن سمية")
        assert d1.endswith("ةَ")
        assert d2.endswith("ةَ")
        assert d3 == "عَنْ رُقَيَّةَ وَعَنْ سُمَيَّةَ" or "رُقَيَّةَ" in d3 and "سُمَيَّةَ" in d3
        assert "رُقْيَةٌ" in eng.diacritize("إنها رقية")
        assert "بَرْقِيَّةً" in eng.diacritize("أرسلت برقية لموسى")

        # Clause-level Dual agreement & Clause-start لَا الناهية jussive + regression guards
        dual_out = eng.diacritize("إن المهندسين البارعين حاضران.")
        assert "الْمُهَنْدِسَيْنِ" in dual_out
        assert ("الْبَارِعَيْنِ" in dual_out or "البَارِعَيْنِ" in dual_out)
        juss_out = eng.diacritize("لا تؤجل عمل اليوم إلى الغد.")
        assert juss_out.startswith("لَا تُؤَجِّلْ عَمَلَ ")
        assert "تُقْبَلُ" in eng.diacritize("ولا تقبل شهادته")
        arb_out = eng.diacritize("الدورة الخامسة والأربعين لمهرجان قرطاج")
        assert ("وَالْأَرْبَعِينَ" in arb_out or "وَالأَرْبَعِينَ" in arb_out)
        assert "وَسِتِّينَ" in eng.diacritize("سنة اثنتين وستين")


def test_per_call_options_thread_safety():
    from concurrent.futures import ThreadPoolExecutor

    src_marked = "كُتِبَ الدرس"
    expected_marked = "كُتِبَ الدَّرْسُ"
    with BarqEngine(str(MODEL_PATH)) as eng:
        expected_unmarked = eng.diacritize("كتب الدرس")

        def worker(idx: int):
            if idx % 2 == 0:
                got = eng.diacritize(src_marked, preserve_input_diac=True)
                assert got == expected_marked
            else:
                got = eng.diacritize(src_marked, preserve_input_diac=False)
                assert got == expected_unmarked

        with ThreadPoolExecutor(max_workers=8) as ex:
            list(ex.map(worker, range(200)))
        assert eng.diacritize("كتب الدرس") == expected_unmarked


def test_cli_modes_and_determinism(tmp_path):
    cli = find_cli()

    # --text
    p_text = subprocess.run(
        [str(cli), str(MODEL_PATH), "--text", SAMPLE_LINES[0]],
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=True,
    )
    out_text = p_text.stdout.strip()
    assert any(ch in HARAKAT for ch in out_text)
    assert strip_harakat(out_text) == SAMPLE_LINES[0]

    # stdin
    p_stdin = subprocess.run(
        [str(cli), str(MODEL_PATH)],
        input=SAMPLE_LINES[0] + "\n",
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=True,
    )
    assert p_stdin.stdout.strip() == out_text

    # --file with --threads 1 vs 4
    in_file = tmp_path / "in.txt"
    out_1t = tmp_path / "out_1t.txt"
    out_4t = tmp_path / "out_4t.txt"
    in_file.write_text("\n".join(SAMPLE_LINES * 10) + "\n", encoding="utf-8")

    subprocess.run(
        [str(cli), str(MODEL_PATH), "--file", str(in_file), "--out", str(out_1t), "--threads", "1"],
        check=True,
        capture_output=True,
    )
    subprocess.run(
        [str(cli), str(MODEL_PATH), "--file", str(in_file), "--out", str(out_4t), "--threads", "4"],
        check=True,
        capture_output=True,
    )
    h1 = hashlib.sha256(out_1t.read_bytes()).hexdigest()
    h4 = hashlib.sha256(out_4t.read_bytes()).hexdigest()
    assert h1 == h4

    # --bench
    p_bench = subprocess.run(
        [str(cli), str(MODEL_PATH), "--bench", str(in_file), "--iters", "2", "--threads", "1"],
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=True,
    )
    assert "words/sec" in p_bench.stdout


def test_morphological_and_preserve_diac_regressions():
    with BarqEngine(str(MODEL_PATH)) as eng:
        # 1. Inna + pronoun suffixes (liannaha / biannaha / wabiannahu)
        s_inna = eng.diacritize("ذهب لأنه مريض وبأنه قال بأنها جميلة")
        assert "لِأَنَّهُ" in s_inna
        assert "وَبِأَنَّهُ" in s_inna
        assert "بِأَنَّهَا" in s_inna

        # 2. Dual agreement on -ان not blocked as diptote (سهمان)
        assert "سَهْمَانِ" in eng.diacritize("له سهمان في الشركة")

        # 3. بعد/قبل with pronoun suffix (no damma)
        s_bq = eng.diacritize("جاء بعده ومن بعده وجلس قبله")
        assert "بَعْدَهُ" in s_bq and "بَعْدُهُ" not in s_bq
        assert "بَعْدِهِ" in s_bq
        assert "قَبْلَهُ" in s_bq and "قَبْلُهُ" not in s_bq

        # 4. Pronoun vowel harmony (-ه/-هم/-هن)
        s_harm = eng.diacritize("والتزمه الطالب فالتقطه المعلم")
        assert "وَالْتَزَمَهُ" in s_harm
        assert "فَالْتَقَطَهُ" in s_harm
        assert "بِهِمْ" in eng.diacritize("مر بهم")

        # 5. Form VIII التـ vs true sun-ال nouns
        assert "الْتَزَمَ" in eng.diacritize("التزم الطالب بالموعد")
        assert "التَّحْقِيقُ" in eng.diacritize("بدأ التحقيق في القضية")
        assert "التُّهْمَةُ" in eng.diacritize("ثبتت التهمة عليه")

        # 6. Defective 3sg past ending in ي (نسي) vs imperfect 1sg (أعطي)
        assert "نَسِيَ" in eng.diacritize("نسي الطالب الكتاب")
        assert "أُعْطِي" in eng.diacritize("لا أعطي أحدا شيئا")

        # 7. No sukun on long waw/yeh after homorganic vowel
        for phrase in ("الطالب الكسول يقرأ تاريخا طويلا", "سعيد وجميل ومسرور"):
            out = eng.diacritize(phrase)
            assert "\u064F\u0648\u0652" not in out
            assert "\u0650\u064A\u0652" not in out

        # 8. preserve_input_diac respects shadda + tanween
        eng.set_preserve_input_diac(True)
        out_sh = eng.diacritize("حَقًّا")
        assert "حَقًّا" in out_sh
        eng.set_preserve_input_diac(False)

        # 9. Long >48-letter token preserves original text verbatim (diacritics + tatweel)
        long_tok = "ك\u064eــــت\u064e" + ("ا" * 50) + "ب"
        out_long = eng.diacritize(f"قرأ {long_tok} أمس")
        assert long_tok in out_long

        # 10. Stage 12 regression fixes & positive checks
        s_pct = eng.diacritize("سوى 30 % - 50 % من الأطعمة")
        assert ("مِنْ" in s_pct or "مِنَ" in s_pct) and "مَنْ" not in s_pct
        assert "مِنْ" in eng.diacritize("في 15 من يناير")
        assert "مِنْ مَشْهَدِ" in eng.diacritize("أحب إلى من مشهد الشاب")
        assert "مِنْ مِيرَكَ" in eng.diacritize("عرض من ميرك")
        assert "سْتُونْ" in eng.diacritize("يقول الباحث آد ستون مدير")
        assert "الرُّوسِيَّةِ" in eng.diacritize("رئيس أركان القوات الروسية في سوريا")
        assert "يَوْمِي" in eng.diacritize("قوله ( ولك يومي )") and "يَوْمِيٌّ" not in eng.diacritize("قوله ( ولك يومي )")
        assert "جَعْفَرٍ" in eng.diacritize("وعن وكيع وابن جعفر وعفان ثلاثتهم")
        assert "فِلَسْطِينَ" in eng.diacritize("في فلسطين")
        assert "لُبْنَانَ" in eng.diacritize("في لبنان")
        assert "الْقُوَّاتِ" in eng.diacritize("إن القوات")
        assert "اللَّهُمَّ" in eng.diacritize("اللهم اغفر لنا")
        assert "سِتِّينَ" in eng.diacritize("ستين عاما")


