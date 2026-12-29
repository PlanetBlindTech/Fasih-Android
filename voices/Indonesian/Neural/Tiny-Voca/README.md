# Tiny Voca voices for Fasih: Indonesian

Small neural voices built on [Tiny Voca](https://github.com/n4ze3m/tiny-voca), the architecture by n4ze3m (Apache License 2.0).

- `id.fnr` (id1 to id4): by kudaliar. Licence: Apache License 2.0. Four voices; a girl and a boy among them.
- Model: https://huggingface.co/kudaliar/tiny-voca-id/resolve/337fd3010c18eec705265ad768805a0e9db6f19f/model-fp16.onnx (SHA-256 `14bb6be433017345a961b0749f58c337767c833a96f328326aa7378bb58cc7f8`)
- Voice file: 14466816 bytes, SHA-256 `00aa1b2cf3027ecf82a337d2c176825b0eeb835aefb2b46d1f90d01db86cf383`.

Fasih downloads the model from the address above and writes the voice file on the phone from it and the small `.fnr` file here, which says where each number goes and brings what reading the text needs. `samples` has each voice as Fasih speaks it.

The rules that read the text follow the front ends of [Tiny Voca Fast for Android](https://github.com/Smit-TV/TinyVocaAndroid) by Smit TV (Apache License 2.0) and of the model's author; words in other languages are read with [eSpeak NG](https://github.com/espeak-ng/espeak-ng) (GPL 3.0 or later). The names of signs and emoji come from [Unicode CLDR](https://cldr.unicode.org) (Unicode License v3).

## بالعربية

أصوات Tiny Voca الإندونيسية لتطبيق فصيح: تضم أربعة أصوات، بينها صوت بنت وصوت ولد. وهي أصوات عصبية صغيرة الحجم مبنية على معمارية Tiny Voca من n4ze3m، وصاحب النموذج وترخيصه مذكوران أعلاه.
