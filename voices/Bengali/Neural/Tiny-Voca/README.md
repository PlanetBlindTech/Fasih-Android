# Tiny Voca voices for Fasih: Bengali

Small neural voices built on [Tiny Voca](https://github.com/n4ze3m/tiny-voca), the architecture by n4ze3m (Apache License 2.0).

- `bn.fnr` (bn1 to bn2): by Xeven7. Licence: Apache License 2.0. A female and a male voice.
- Model: https://huggingface.co/Xeven7/tiny-swara/resolve/9432a340c46249c8acae4ff4b062d46b9cbd1991/onnx/tiny-swara.onnx (SHA-256 `cef829cff4b6cb38554e32d8f96b9b51f96a4c0e9cb2e406b53ac79d5923d630`)
- Voice file: 18892852 bytes, SHA-256 `af0e3cc1bee26cd26f5e857e0c54e5950631530367a4789d13e3dab6c945ddc0`.

Fasih downloads the model from the address above and writes the voice file on the phone from it and the small `.fnr` file here, which says where each number goes and brings what reading the text needs. `samples` has each voice as Fasih speaks it.

The rules that read the text follow the front ends of [Tiny Voca Fast for Android](https://github.com/Smit-TV/TinyVocaAndroid) by Smit TV (Apache License 2.0) and of the model's author; words in other languages are read with [eSpeak NG](https://github.com/espeak-ng/espeak-ng) (GPL 3.0 or later). The names of signs and emoji come from [Unicode CLDR](https://cldr.unicode.org) (Unicode License v3).

## بالعربية

أصوات Tiny Voca البنغالية لتطبيق فصيح: تضم صوتين: أحدهما نسائي والآخر رجالي. وهي أصوات عصبية صغيرة الحجم مبنية على معمارية Tiny Voca من n4ze3m، وصاحب النموذج وترخيصه مذكوران أعلاه.
