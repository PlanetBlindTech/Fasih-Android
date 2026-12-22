# Vocos vocoder, 22.05 kHz

The part that turns the output of Fasih's neural voices into sound. All of them share it, and Fasih downloads it once with the first neural voice.

- `Vocos22.fnv`: the vocoder.
- Source: https://huggingface.co/BSC-LT/vocos-mel-22khz, by the Language Technologies Unit of the Barcelona Supercomputing Center, through https://github.com/nipponjo/tts_arabic. Apache License 2.0: `LICENSE-Apache-2.0.txt`.
- Changes: converted to the file format of Fasih's own neural engine, with lighter weights so that it runs well on phones. The model was not trained again.
