# Linda (neural)

An English (United States) neural voice for Fasih.

- `Linda.fnv`: the voice. `Linda.mp3`: a sample.
- Author: nipponjo (https://github.com/nipponjo/mixer-tts-pytorch), model `mixertts-en_us-ljspeech-128-espeak`, trained on LJ Speech (https://keithito.com/LJ-Speech-Dataset/), which is in the public domain.
- The author states no licence for the weights of this model; all rights to them remain his. Ask him before any use outside Fasih.
- Changes: converted from the original ONNX model to the file format of Fasih's own neural engine, with lighter weights, and with values for loudness, speed and pitch. The model was not trained again. The name Linda was given by Fasih.
- The voice needs the vocoder in `voices/Neural/Vocos22`.

## Other parts

- Model graph: based on NVIDIA NeMo, Copyright (c) 2021, NVIDIA CORPORATION: `LICENSE-Apache-2.0.txt` and `LICENSE-BSD-3-Clause.txt`.
- The file holds the English dictionary and phoneme data of eSpeak NG 1.52.0 (https://github.com/espeak-ng/espeak-ng), Copyright (C) Jonathan Duddington, Reece H. Dunn and contributors, reduced by Fasih to what English needs: GNU General Public License version 3 or later, `LICENSE-GPL-3.0.txt`.
