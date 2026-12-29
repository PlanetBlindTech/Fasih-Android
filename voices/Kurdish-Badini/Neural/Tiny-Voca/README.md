# Tiny Voca voices for Fasih: Kurdish-Badini

Small neural voices built on [Tiny Voca](https://github.com/n4ze3m/tiny-voca), the architecture by n4ze3m (Apache License 2.0).

- `ku.fnr` (ku1 to ku3): by Smit TV. Licence: CC BY-NC-ND 4.0. Two female voices and a male one, any of which can be chosen as the main voice. Recordings by BadiniSpeechNLP, CC BY-NC-ND 4.0; for non-commercial use only.
- Model: https://raw.githubusercontent.com/Smit-TV/TinyVocaAndroid/0045cceaa8a40752acbd4f81868f670b3a1da415/voices/ku-badini/model.onnx (SHA-256 `dda71d8123c51b44d873f92bb3b40b898d52cb7d75b778de93c7cf9f4dcc7038`)
- Voice file: 18735156 bytes, SHA-256 `92c20e6c7ba0c05b27748a937d4b0bd40260f79c854e1cef1b9cab5f738616b9`.

Fasih downloads the model from the address above and writes the voice file on the phone from it and the small `.fnr` file here, which says where each number goes and brings what reading the text needs. `samples` has each voice as Fasih speaks it.

The rules that read the text follow the front ends of [Tiny Voca Fast for Android](https://github.com/Smit-TV/TinyVocaAndroid) by Smit TV (Apache License 2.0) and of the model's author; words in other languages are read with [eSpeak NG](https://github.com/espeak-ng/espeak-ng) (GPL 3.0 or later). The names of signs and emoji come from [Unicode CLDR](https://cldr.unicode.org) (Unicode License v3); those of emoji in this language were written for Fasih, and corrections are welcome.

## بالعربية

أصوات Tiny Voca الكردية البادينية لتطبيق فصيح: تضم صوتين نسائيين وصوتًا رجاليًا، ويمكن اختيار أحدها صوتًا أساسيًا. تسجيلاتها من BadiniSpeechNLP برخصة CC BY-NC-ND 4.0، للاستعمال غير التجاري فقط. وهي أصوات عصبية صغيرة الحجم مبنية على معمارية Tiny Voca من n4ze3m، وصاحب النموذج وترخيصه مذكوران أعلاه.
