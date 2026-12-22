# Mixer TTS voices package

Four Arabic neural voices for Fasih: Nawwar, Qais, Ruqayya and Zaynab.

- `Mixer-TTS.fnv`: the four voices. The `.mp3` files are their samples.
- **For non-commercial use only.**
- Author: nipponjo (https://github.com/nipponjo/tts_arabic), model `mixer128`.
- Changes: converted from the original ONNX model to the file format of Fasih's own neural engine, with lighter weights so that it runs well on phones, and with values for loudness and pitch. The model was not trained again. The names of the voices were given by Fasih.
- The voices need the vocoder in `voices/Neural/Vocos22`.

## Sources and terms

- One training voice is the Arabic Speech Corpus by Nawar Halabi (https://en.arabicspeechcorpus.com/), CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). No endorsement by its author is implied.
- The three other training voices are synthetic speech made with Coqui XTTS-v2 (https://huggingface.co/coqui/XTTS-v2), under the Coqui Public Model License 1.0.0, a non-commercial licence: `CPML.txt`.
- The reading rules inside the file are adapted from Arabic-Phonetiser by Nawar Halabi (https://github.com/nawarhalabi/Arabic-Phonetiser), CC BY-NC 4.0 (https://creativecommons.org/licenses/by-nc/4.0/). Changes: rewritten as a table of rules.
- Model graph: https://github.com/nipponjo/mixer-tts-pytorch, based on NVIDIA NeMo, Copyright (c) 2021, NVIDIA CORPORATION: `LICENSE-Apache-2.0.txt` and `LICENSE-BSD-3-Clause.txt`.
