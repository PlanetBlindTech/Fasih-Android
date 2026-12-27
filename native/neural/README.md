# Fasih Neural

A small C++17 engine that runs neural voices on phones without any other library: MixerTTS and FastPitch models with a
Vocos vocoder. It speaks piece by piece, so the first sound comes while the rest is still being made.

- `include/fasih_neural.h`: the C interface. `fn_plan` turns what a listener chooses (speed, pitch, volume) into the
  parameters that fit the voice; `fn_text_ids` reads the text; `fn_speak` gives the sound.
- `src/`: the models (`acoustic`, `vocoder`, `layers`), the kernels for each processor (scalar, NEON, dot product),
  the text (`frontend`, `sound_rules`), and the last steps of the sound (`shape`: speed without a change of pitch, the
  output rate, the limiter).
- `espeak/`: the parts of eSpeak NG 1.52.0 that turn English text into IPA, and nothing else of it; `reduce.py` makes
  them, and their data, from eSpeak NG's own sources. GPL 3 or later.
- `jni/`: the Java side (org.pbt.fasih.NeuralEngine).
- `tools/convert.py`: an ONNX model -> a voice file. `test/`: what must hold whatever the phone.
- `build_android.sh <ndk> <out>`: the libraries of the app, for 64- and 32-bit ARM. On a computer: `make`, `make build/voices_test`.

A voice file holds the weights, the symbols, the voice's own measured level and pitch, and whatever it needs to read text:
the reading rules of the Arabic models, or eSpeak NG's English dictionary. None of that is part of the engine. The rules for
the models of nipponjo come with those voices, under their own licence (CC BY-NC 4.0).
