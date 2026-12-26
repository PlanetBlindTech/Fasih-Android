# Matrices for voices that people add

A Phonon voice downloaded from [Gradium](https://gradium.ai) ("Download for Phonon") is not yet in the form a model takes: each model multiplies it by a matrix of its own. The voices inside Fasih's packages were multiplied when the packages were made; for a voice that a person adds, Fasih downloads the matrix of its language from here once and keeps it with the package.

Each file is the tensor `flow_lm.condition_provider.conditioners.speaker_wavs.output_proj.weight` (512 x 512, BF16) of one model, unchanged: first the upper byte of every number, then the lower ones, compressed with xz. `multi.xz` is for French, German, Spanish and Brazilian Portuguese.

Licence: `en.xz` Apache License 2.0; the others Creative Commons Attribution-NonCommercial 4.0 International ([CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/)): they may not be used commercially.

## بالعربية

ملفات صغيرة من نماذج Phonon لشركة Gradium، ملف لكل نموذج، يحمّلها فصيح مرة واحدة عندما يضيف المستخدم صوت Phonon خاصًا به. الترخيص: الإنجليزية Apache 2.0، والباقي CC BY-NC 4.0 (للاستخدام غير التجاري).
