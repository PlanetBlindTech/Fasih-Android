# Tiny Voca voices for Fasih: Sanskrit

Small neural voices built on [Tiny Voca](https://github.com/n4ze3m/tiny-voca), the architecture by n4ze3m (Apache License 2.0).

- `san.fnr` (san1 to san2): by 77ethers. Licence: Apache License 2.0. A female and a male voice.
- Model: https://huggingface.co/77ethers/alpa/resolve/10f84e71ab6bf40f00859e1fa763156a44541763/onnx/alpa-v0.2.onnx (SHA-256 `a4602849514fb0a08553b8728b6ca0e8595124c774d2355cd9568b261af69046`)
- Voice file: 18638340 bytes, SHA-256 `d638aa38f1142b10ea01bb35cf3c98c3c3f27b47db9de8ef0038acef48381518`.

Fasih downloads the model from the address above and writes the voice file on the phone from it and the small `.fnr` file here, which says where each number goes and brings what reading the text needs. `samples` has each voice as Fasih speaks it.

The rules that read the text follow the front ends of [Tiny Voca Fast for Android](https://github.com/Smit-TV/TinyVocaAndroid) by Smit TV (Apache License 2.0) and of the model's author; words in other languages are read with [eSpeak NG](https://github.com/espeak-ng/espeak-ng) (GPL 3.0 or later). The names of signs and emoji come from [Unicode CLDR](https://cldr.unicode.org) (Unicode License v3).

## بالعربية

أصوات Tiny Voca السنسكريتية لتطبيق فصيح: تضم صوتين: أحدهما نسائي والآخر رجالي. وهي أصوات عصبية صغيرة الحجم مبنية على معمارية Tiny Voca من n4ze3m، وصاحب النموذج وترخيصه مذكوران أعلاه.
