# Tiny Voca voices for Fasih: Kazakh

Small neural voices built on [Tiny Voca](https://github.com/n4ze3m/tiny-voca), the architecture by n4ze3m (Apache License 2.0).

- `kk.fnr` (kk1 to kk2): by Smit TV. Licence: CC BY 4.0. A female and a male voice; recordings by ISSAI.
- Model: https://raw.githubusercontent.com/Smit-TV/TinyVocaAndroid/b3dd6dd2f34221943cfa57710aa3ae01aa867a72/voices/kk-tinyvoca/model.onnx (SHA-256 `70c22dc4b11ba60460f82226b53a41ecf4089bbbb8a3f334ae91b0a027761193`)
- Voice file: 18502080 bytes, SHA-256 `ad5ffe7d21927b0b17ba7995bb9683ff8fa9e863e1d58c9e49ae72ec1addf46f`.

Fasih downloads the model from the address above and writes the voice file on the phone from it and the small `.fnr` file here, which says where each number goes and brings what reading the text needs. `samples` has each voice as Fasih speaks it.

The rules that read the text follow the front ends of [Tiny Voca Fast for Android](https://github.com/Smit-TV/TinyVocaAndroid) by Smit TV (Apache License 2.0) and of the model's author; words in other languages are read with [eSpeak NG](https://github.com/espeak-ng/espeak-ng) (GPL 3.0 or later). The names of signs and emoji come from [Unicode CLDR](https://cldr.unicode.org) (Unicode License v3).

## بالعربية

أصوات Tiny Voca الكازاخية لتطبيق فصيح: تضم صوتين: أحدهما نسائي والآخر رجالي، من تسجيلات ISSAI. وهي أصوات عصبية صغيرة الحجم مبنية على معمارية Tiny Voca من n4ze3m، وصاحب النموذج وترخيصه مذكوران أعلاه.
