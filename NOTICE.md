# Fasih for Android — notices

Fasih is free software, distributed under the GNU General Public License version 3 (see LICENSE).

It is based on, and includes, the following work:

- **RHVoice** and the RHVoice Android client — Copyright (C) Olga Yakovleva and contributors.
  GNU Lesser General Public License version 2.1 or later / version 3 (see the headers of the source files).
- **Fasih voices, engine additions and NVDA add-on** — Riad Assoum (https://github.com/riadassoum/Fasih), GPL-3.0.
- **Barq diacritizer** — PlanetBlindTech (native/barq), see native/barq/LICENSE.
- **Rawi diacritizer** — the Rawi model by TigreGotico; Fasih runs it with its own native inference (native/rawi), based on rawi_native.c from Fasih for NVDA by Riad Assoum, GPL-2.0.
- **WORLD vocoder** — Masanori Morise, modified BSD licence (native/rhvoice-world-unit/world/LICENSE-WORLD.txt).
- **Opus** — Xiph.Org Foundation and contributors, BSD licence.
- **LAME** (libmp3lame, the MP3 encoder of "Convert text to audio", built as its own library libfasih_mp3.so from native/mp3) — the LAME project and contributors, GNU Library/Lesser General Public License (native/mp3/jni/lame/COPYING).
- **LZMA SDK** (the LZMA2 decoder in native/unpack/lzma, built into libfasih_unpack.so) — Igor Pavlov (https://www.7-zip.org/sdk.html), public domain.
- **Sonic** — Bill Cox, Apache License 2.0.
- **miniz** — Rich Geldreich and contributors, MIT licence.
- **XZ for Java** — the XZ for Java authors and contributors (https://tukaani.org/xz/java.html), BSD Zero Clause licence (0BSD).
- **Cadence Pulse 7.2** (library and Java interface in the app; the Tariq, Layla, Daniel and Claire voices downloaded on request) — the Jumping Fridge team (الثلاجة القافزة), https://github.com/notex29/cadence-pulse-android-sdk, used in Fasih with their permission.
- **eSpeak NG 1.52.0** — Copyright (C) Jonathan Duddington, Reece H. Dunn and contributors, GNU General Public License version 3 or later (native/neural/espeak/COPYING). Only the parts that turn text into phonemes are used, by the Linda neural voice and the Tiny Voca voices; its dictionaries and phoneme tables come with these voices.
- **Phonon text rules** (native/neural/text_rules) — Copyright (C) Gradium, from xn-ptts (https://github.com/gradium-ai/xn-ptts), MIT or Apache License 2.0 (native/neural/text_rules/LICENSE-MIT, LICENSE-APACHE), used unchanged. They write out prices, dates, addresses and signs for the Phonon voices.
- **Recordings behind some downloaded voices** (not part of the app) — Saleh: Iraqi Dialect TTS Corpus (Hayder Kharrufa, Adam Taha, Mohammed Baraq), read by Hayder, CC BY 4.0. Elise: SIWIS French Speech Synthesis Database (Honnet, Lazaridis, Garner, Yamagishi; Idiap), CC BY 4.0. Nadine: LibriVox readings by Nadine Eckert-Boulet (public domain), from the Blizzard Challenge 2023 French data prepared by GIPSA-lab, CC BY 4.0.
- **Neural voices** (downloaded on request, not part of the app; their files carry their own licences) — Khaled: Riad Assoum. Mixer TTS (Nawwar, Qais, Ruqayya, Zaynab): nipponjo (https://github.com/nipponjo/tts_arabic), for non-commercial use only. Linda: nipponjo (https://github.com/nipponjo/mixer-tts-pytorch), trained on LJ Speech. Vocos vocoder: BSC-LT (https://huggingface.co/BSC-LT/vocos-mel-22khz), Apache License 2.0. They are spoken by Fasih's own engine (native/neural).
- **Phonon neural voices** (downloaded on request, not part of the app) — the models and voices of Phonon by Gradium (https://gradium.ai, https://huggingface.co/gradium). English (phonon-31m-en) and all the voices: Apache License 2.0. Every other language (phonon-40m): Creative Commons Attribution-NonCommercial 4.0 International, for non-commercial use only. The phone takes the parts that speak out of the published model and puts them in the order the neural library reads; no weight is rounded. The language packs of OnjLouis (https://github.com/OnjLouis/phononNVDA, https://github.com/OnjLouis/phononAndroid) are the source of every language but English.
- **Tiny Voca** (native/neural/src/tiny.cpp runs its models) — Copyright (C) n4ze3m and contributors (https://github.com/n4ze3m/tiny-voca), Apache License 2.0. The program that runs the models here was written anew for the neural library.
- **Tiny Voca neural voices** (downloaded on request, not part of the app) — each model belongs to its author and has its own licence, both told in voices/<language>/Neural/Tiny-Voca/README.md of the Fasih-Android repository. The phone puts the numbers of the published model in the order the neural library reads; none is rounded.
- **Text for the Tiny Voca voices** (TinyArabic, TinyText) and the word lists of the Arabic dialects — from Fasih for NVDA by Riad Assoum (https://github.com/riadassoum/Fasih), GNU General Public License 3.0.
- **Kurdish text** (TinyKurdish) — after the Kurdish front ends of Tiny Voca Fast for Android by Smit TV (https://github.com/Smit-TV/TinyVocaAndroid), Apache License 2.0, and AsoSoft's grapheme-to-phoneme converter, Copyright (C) 2019 Aso Mahmudi and Hadi Veisi, MIT License.
- **Reading rules of the other Tiny Voca languages** (in the voices' own files, read by TinyRules) — after the front ends of Tiny Voca Fast for Android by Smit TV (https://github.com/Smit-TV/TinyVocaAndroid), Apache License 2.0, and those of the models' authors; numbers in Indian languages after indic-numtowords, MIT License; Indian letters to sounds after Epitran, Copyright (C) David R. Mortensen, MIT License.
- **Names of signs and emoji in the voices' own files** — Unicode CLDR, Unicode License v3; Kurdish and Malagasy names of emoji were written for Fasih.
- **Hebrew text** (TinyHebrew, native/neural/src/letters.cpp) — how the answers of renikud (https://github.com/thewh1teagle/renikud) are read follows renikud-onnx; the model itself is CC BY 4.0 and is downloaded with the Hebrew voice, not part of the app. The numbers follow num2words (https://github.com/savoirfairelinux/num2words), GNU Lesser General Public License 2.1 or later. The Hebrew names of signs are from the Unicode CLDR.
- **Unicode CLDR 49** — the names of signs and emoji in the languages of the foreign voices (assets/symbols) — Copyright (C) 1991-2026 Unicode, Inc., Unicode License v3 (https://www.unicode.org/license.txt).
- **AndroidX, Material Components** — Apache License 2.0.
