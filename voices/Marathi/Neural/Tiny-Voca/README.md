# Tiny Voca voices for Fasih: Marathi

Small neural voices built on [Tiny Voca](https://github.com/n4ze3m/tiny-voca), the architecture by n4ze3m (Apache License 2.0).

- `mr.fnr` (mr1): by RL10x. Licence: CC BY 4.0. One female voice, from the AI4Bharat Rasa recordings. A large model, which may be slow on weaker phones.
- Model: https://raw.githubusercontent.com/Smit-TV/TinyVocaAndroid/3fd6653f845bcb3dc2184224d4fbc6c5d1e14614/voices/indic-30m/model.onnx (SHA-256 `c3516acfd69279164f7d323f38f3761b7dcfb4b6a0141e93a221a244ee04bd40`)
- Voice file: 59882548 bytes, SHA-256 `7a133461376d60ee45f5c198e8a3637179320b5a44948a1a7ef8ddf74ba77c4d`.

Fasih downloads the model from the address above and writes the voice file on the phone from it and the small `.fnr` file here, which says where each number goes and brings what reading the text needs. `samples` has each voice as Fasih speaks it.

The rules that read the text follow the front ends of [Tiny Voca Fast for Android](https://github.com/Smit-TV/TinyVocaAndroid) by Smit TV (Apache License 2.0) and of the model's author; words in other languages are read with [eSpeak NG](https://github.com/espeak-ng/espeak-ng) (GPL 3.0 or later). The names of signs and emoji come from [Unicode CLDR](https://cldr.unicode.org) (Unicode License v3).

## بالعربية

أصوات Tiny Voca الماراثية لتطبيق فصيح: تضم صوتًا نسائيًا واحدًا، من تسجيلات AI4Bharat Rasa. نموذجها كبير، وقد يكون بطيئًا على الهواتف الضعيفة. وهي أصوات عصبية صغيرة الحجم مبنية على معمارية Tiny Voca من n4ze3m، وصاحب النموذج وترخيصه مذكوران أعلاه.
