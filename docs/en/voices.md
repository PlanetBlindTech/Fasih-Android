# Voices trained by Planet Blind Tech

This page lists all the voices our team has trained, and all of them are available in Fasih for Android. Zayd, Aseel, Reem and Aisha are also available, in Compact quality, in the [Fasih add-on](https://github.com/riadassoum/Fasih) for the NVDA screen reader on Windows and in the [Fasih app for iOS](https://testflight.apple.com/join/TT6pD5be), where Zayd comes in a version that Riad Assoum retrained with the Fasih recipe.

The Arabic voices Reem, Hamza, Amer and Nada, the English voices Adam and Amy, and the French voice Yves come in both Compact and Premium quality. We trained Zayd, Aseel and Aisha in Compact quality.

The other Fasih voices were trained by Riad Assoum and are documented in the [Fasih repository](https://github.com/riadassoum/Fasih/blob/main/docs/ar/02-voices.md). We only host their Android packages.

## 1. Zayd

A male voice in Modern Standard Arabic, trained with the official standard RHVoice architecture, following RHVoice's [official guide to creating a new voice](https://github.com/RHVoice/RHVoice/wiki/Creating-a-new-voice-for-RHVoice). Arabic is not one of the languages RHVoice officially supports, so we built its support ourselves.

- **How it works:** the voice is based on [statistical parametric synthesis](https://en.wikipedia.org/wiki/Speech_synthesis#HMM-based_synthesis), using the open-source [HTS](https://hts.sp.nitech.ac.jp) toolkit and related tools.
- **Dataset:** trained on a synthetic dataset of 10,026 audio clips with fully diacritized reference transcripts, collected from the internet and AI tools.
- **Grapheme-to-phoneme (G2P):** the G2P layer for Arabic letters was written in Foma, based on the Buckwalter transliteration with some modifications.
- **Training environment:** training took a full week on a modest computer with an eight-core processor and 16 GB of RAM.

[Listen to a sample of Zayd](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Zayd/Zayd.mp3)

## 2. Fasih voices

These voices were trained with Riad Assoum's Fasih training recipe.

### Aseel

A male voice in Modern Standard Arabic, trained on synthetic data generated with a voice-cloning model, after obtaining the necessary consent from the voice's owner. The data has 10,000 audio clips, about 12 hours.

[Listen to a sample of Aseel](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Aseel/Aseel.mp3)

### Reem

A female voice in Modern Standard Arabic, trained on synthetic data generated with the open-source SILMA Arabic TTS v1 model (Apache 2.0). The data has 5,495 audio clips, about 6.1 hours.

The voice comes in Compact and Premium quality, both trained on this data. The Premium package is about 117 MB and is on [the releases page](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[Listen to a sample of Reem (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Reem/Reem.mp3)

[Listen to a sample of Reem (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Premium/Reem-Premium.mp3)

### Aisha

A calm, composed female voice, trained on synthetic data generated with the open-source SILMA Arabic TTS v1 model (Apache 2.0). The data has 5,693 audio clips, about 8.55 hours.

[Listen to a sample of Aisha](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Aisha/Aisha.mp3)

### Hamza

A male voice in Modern Standard Arabic, calm and warm.

- **Dataset:** trained on about 12.4 hours of cleaned recordings: 9,648 audio clips we generated with Gemini TTS from fully diacritized Modern Standard Arabic sentences.
- **Compact:** its Android package is about 35 MB.
- **Premium:** its package is about 195 MB.

The Compact Android package is in [the voice's folder](../../voices/Arabic/Hamza), and the computer packages (Compact for the Fasih add-on, and Premium for computers and Android) are on [the releases page](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[Listen to a sample of Hamza (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Hamza/Hamza.mp3)

[Listen to a sample of Hamza (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Premium/Hamza-Premium.mp3)

### Amer

A male voice in Modern Standard Arabic, clear and calm.

- **Dataset:** trained on about 12.3 hours of cleaned recordings: 9,648 audio clips we generated with Gemini TTS from fully diacritized Modern Standard Arabic sentences.
- **Compact:** its Android package is about 33 MB.
- **Premium:** its package is about 199 MB.

The Compact Android package is in [the voice's folder](../../voices/Arabic/Amer), and the computer packages (Compact for the Fasih add-on, and Premium for computers and Android) are on [the releases page](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[Listen to a sample of Amer (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Amer/Amer.mp3)

[Listen to a sample of Amer (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Premium/Amer-Premium.mp3)

### Nada

A calm female voice in Modern Standard Arabic, trained on about 11.8 hours of speech generated with Gemini TTS. For non-commercial use.

- **Dataset:** 9,543 cleaned audio clips, which we generated from fully diacritized Modern Standard Arabic sentences.
- **Compact:** its package is about 15 MB.
- **Premium:** its package is about 203 MB.

Both packages work on Android and in the Fasih add-on on computers, and are on [the releases page](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[Listen to a sample of Nada (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Nada/Nada.mp3)

[Listen to a sample of Nada (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Premium/Nada-Premium.mp3)

## 3. Adam (English)

A male voice in American English, with a conversational tone suited to dialogue and everyday text.

- **Dataset:** trained on recordings from [RyanSpeech](https://arxiv.org/abs/2106.08468) by Rohola Zandie et al., studio recordings of a single professional voice actor, through the [idrak_ryanspeech](https://huggingface.co/datasets/m-aliabbas/idrak_ryanspeech) copy.
- **Processing:** after cleaning the audio, resampling it to 24 kHz, and removing duplicate and low-quality clips, 7,851 clips remained, about 6.83 hours.
- **Compact:** a statistical voice trained with the Fasih architecture, small and fast. Its Android package is about 35 MB.
- **Premium:** a unit-selection voice assembled from the speaker's real recordings, with 371,284 units after pruning, compressed with Opus, with pitch and level matching. Its package is about 129 MB.

The Compact Android package is in [the voice's folder](../../voices/English/Adam), and the computer packages (Compact for the Fasih add-on, and Premium for computers and Android) are on [the releases page](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[Listen to a sample of Adam (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/English/Adam/Adam.mp3)

[Listen to a sample of Adam (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/English/Premium/Adam-Premium.mp3)

## 4. Amy (English)

A female voice in American English, with a clear conversational tone suited to conversations, everyday text and reading articles.

- **Dataset:** trained on 12.02 hours of cleaned recordings: 6,770 audio clips we generated with the high-quality Gemini TTS engine from sentences of the [LJ Speech](https://keithito.com/LJ-Speech-Dataset/) dataset (public domain).
- **Compact:** a statistical voice trained with the Fasih architecture, small and fast. Its Android package is about 35 MB.
- **Premium:** a unit-selection voice assembled from the real recordings, compressed with Opus. Its package is about 211 MB.

The Compact Android package is in [the voice's folder](../../voices/English/Amy), and the computer packages (Compact for the Fasih add-on, and Premium for computers and Android) are on [the releases page](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[Listen to a sample of Amy (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/English/Amy/Amy.mp3)

[Listen to a sample of Amy (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/English/Premium/Amy-Premium.mp3)

## 5. Yves (French)

A male voice in standard French, calm and clear.

- **Dataset:** trained on about 13.2 hours of cleaned recordings: 9,750 audio clips we generated with Gemini TTS from French sentences of the [SIWIS](https://datashare.ed.ac.uk/handle/10283/2353) database (CC BY 4.0).
- **Compact:** its Android package is about 39 MB.
- **Premium:** its package is about 205 MB.

The Compact Android package is in [the voice's folder](../../voices/French/Yves), and the computer packages (Compact for the Fasih add-on, and Premium for computers and Android) are on [the releases page](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[Listen to a sample of Yves (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/French/Yves/Yves.mp3)

[Listen to a sample of Yves (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/French/Premium/Yves-Premium.mp3)

## Premium versions of Zayd and Aseel

Riad Assoum trained Premium versions of Zayd and Aseel from our team's data. They are documented in the [Fasih repository](https://github.com/riadassoum/Fasih/blob/main/docs/ar/02-voices.md).

## License

All these voices are licensed under the same license as the app, the [GNU General Public License version 3](../../LICENSE), except Adam, which is licensed under [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/), the license under which the author of its training data (RyanSpeech) publishes it. Adam is for personal, research and educational non-commercial use only, and is not covered by the GPL. See [its license file](../../voices/English/Adam/LICENSE.md).

Amy is also for non-commercial use only, and is not covered by the GPL. See [its license file](../../voices/English/Amy/LICENSE.md).

Hamza, Amer, Nada and Yves are for non-commercial use only as well, and are not covered by the GPL. See the license files of [Hamza](../../voices/Arabic/Hamza/LICENSE.md), [Amer](../../voices/Arabic/Amer/LICENSE.md), [Nada](../../voices/Arabic/Nada/LICENSE.md) and [Yves](../../voices/French/Yves/LICENSE.md).
