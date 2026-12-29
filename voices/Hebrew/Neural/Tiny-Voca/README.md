# Tiny Voca voices for Fasih: Hebrew

Small neural voices built on [Tiny Voca](https://github.com/n4ze3m/tiny-voca), the architecture by n4ze3m (Apache License 2.0).

- `he.fnr` (he1): by buzagloidan. Licence: Apache License 2.0. One male voice, with the renikud model, which tells the vowels of Hebrew letters from the sentence.
- Model: https://raw.githubusercontent.com/buzagloidan/tiny-voca-he/fdc9b3080984c94768239989391fbaddcf9b5519/models/he-v3/tiny-voca-he.onnx (SHA-256 `9011edf6078fdfb9acbfc1c275f753d7f8f5fc4d741abe09007747af648f2647`)
- Model: https://huggingface.co/renikud/renikud/resolve/a59c632c8cbac0f8c63f298cad77ef3a3a2547c9/model.onnx (SHA-256 `8b881a3a8f00283d86c6d1feea44d37e09c1ea6609a4de7d820d937e7f3dbbca`)
- Voice file: 38017928 bytes, SHA-256 `4d81de0bb5a45a01866e052c05edeee10dba6c971db05d8dc4e97c9b503825dc`.

Fasih downloads the model from the address above and writes the voice file on the phone from it and the small `.fnr` file here, which says where each number goes and brings what reading the text needs. `samples` has each voice as Fasih speaks it.

The rules that read the text follow the front ends of [Tiny Voca Fast for Android](https://github.com/Smit-TV/TinyVocaAndroid) by Smit TV (Apache License 2.0) and of the model's author; words in other languages are read with [eSpeak NG](https://github.com/espeak-ng/espeak-ng) (GPL 3.0 or later). The names of signs and emoji come from [Unicode CLDR](https://cldr.unicode.org) (Unicode License v3).

## بالعربية

أصوات Tiny Voca العبرية لتطبيق فصيح: تضم صوتًا رجاليًا واحدًا، ومعه نموذج renikud الذي يعرف حركات الحروف العبرية من سياق الجملة. وهي أصوات عصبية صغيرة الحجم مبنية على معمارية Tiny Voca من n4ze3m، وصاحب النموذج وترخيصه مذكوران أعلاه.
