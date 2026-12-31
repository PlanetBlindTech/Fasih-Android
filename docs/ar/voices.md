# أصوات فريق كوكب المكفوفين التقني

تحتوي هذه الصفحة على جميع الأصوات التي قمنا بتدريبها، وكلها متاحة في تطبيق فصيح لأندرويد. وأصوات زيد وأصيل وريم وعائشة بجودة Compact متاحة كذلك في [إضافة فصيح](https://github.com/riadassoum/Fasih) لقارئ الشاشة NVDA على ويندوز، وفي [تطبيق فصيح على iOS](https://testflight.apple.com/join/TT6pD5be)، ويتوفر زيد فيهما بنسخة أعاد رياض أسوم تدريبها بطريقة فصيح.

أصوات ريم وحمزة وعامر وندى العربية، وآدم وإيمي الإنجليزيين، وYves الفرنسي، متاحة بجودتي Compact وPremium. أما زيد وأصيل وعائشة فدرّبناها بجودة Compact.

أما باقي أصوات فصيح فدرّبها رياض أسوم، وشرحها في [مستودع فصيح](https://github.com/riadassoum/Fasih/blob/main/docs/ar/02-voices.md)، ونحن نستضيف نسخها المجهزة لأندرويد فقط.

## أولاً: صوتُ "زَيْد"

صوت رجالي بالعربية الفصحى، دُرِّب وفق معمارية RHVoice القياسية الرسمية، باتباع [تعليمات تدريب الأصوات الرسمية في RHVoice](https://github.com/RHVoice/RHVoice/wiki/Creating-a-new-voice-for-RHVoice). ولأن العربية ليست من اللغات التي يدعمها RHVoice رسمياً، فقد بنينا دعمها بأنفسنا.

- آليةُ العمل: يعتمدُ الصوتُ في جوهرِهِ على آليةٍ تُدعى التركيبُ الإحصائيُّ [statistical parametric synthesis](https://en.wikipedia.org/wiki/Speech_synthesis#HMM-based_synthesis) عبرَ التقنيةِ مفتوحةِ المصدرِ [HTS](https://hts.sp.nitech.ac.jp) بالإضافةِ للأدواتِ ذاتِ صلة.
- مجموعةُ البيانات: دُرِّبَ الصوتُ على مجموعةِ بياناتٍ اصطناعيةٍ تتكونُ من 10026 مقطعٍ صوتيٍّ مع نصوصٍ مرجعيةٍ مَشكُولةٍ جُمِعَت مِنَ الإنترنت وأدواتِ الذكاءِ الاصطناعي.
- التمثيلُ الصوتيُّ (G2P): كُتِبَت طبقةُ التمثيلِ الصوتيِّ للحروفِ العربيةِ (G2P) بلغةِ Foma بالاعتمادِ على أبجديَّةِ Buckwalter مع بعضِ التعديلات.
- بيئةُ التدريب: استغرقت عمليةُ التدريبِ أسبوعاً كاملاً على حاسوبٍ مُتَواضِعٍ بمعالِجٍ ثُمانِيِّ النواة، وذاكِرةٍ عشوائيةٍ تبلغُ سِتَّةَ عَشَرَ جيجابايت.

[استمع إلى عينة من زيد](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Zayd/Zayd.mp3)

## ثانياً: أصواتُ فصيح

دُرِّبت هذه الأصوات بطريقة تدريب أصوات فصيح التي وضعها رياض أسوم.

### أَصيل

صوتٌ رجاليٌّ بالعربيةِ الفصحى، دُرِّبَ على بياناتٍ اصطناعيةٍ وُلِّدَت بأحدِ نماذجِ استنساخِ الأصواتِ بعدَ أخذِ الموافقةِ اللازمةِ مِن صاحبِهِ على استخدامِه، وتضمُّ 10000 مقطعٍ صوتيٍّ بنحو 12 ساعةً.

[استمع إلى عينة من أصيل](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Aseel/Aseel.mp3)

### ريم

صوتٌ نسائيٌّ بالعربيةِ الفصحى، دُرِّبَ على بياناتٍ اصطناعيةٍ وُلِّدَت عبرَ نموذجِ SILMA Arabic TTS v1 مفتوحِ المصدرِ (Apache 2.0)، وتضمُّ 5495 مقطعاً صوتيّاً بنحو 6.1 ساعاتٍ.

الصوت متاح بجودتي Compact وPremium، وكلتاهما مدرَّبة على هذه البيانات. حجم حزمة Premium نحو 117 ميجابايت، وهي في [صفحة الإصدارات](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[استمع إلى عينة من ريم (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Reem/Reem.mp3)

[استمع إلى عينة من ريم (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Premium/Reem-Premium.mp3)

### عائِشَة

صوتٌ نسائيٌّ هادئٌ ورصين، دُرِّبَ على بياناتٍ اصطناعيةٍ وُلِّدَت عبرَ نموذجِ SILMA Arabic TTS v1 مفتوحِ المصدرِ (Apache 2.0)، وتضمُّ 5693 مقطعاً صوتيّاً بنحو 8.55 ساعاتٍ.

[استمع إلى عينة من عائشة](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Aisha/Aisha.mp3)

### حمزة

صوت رجالي بالعربية الفصحى، هادئ ودافئ النبرة.

- مجموعة البيانات: دُرِّب على نحو 12.4 ساعة من التسجيلات المنقاة، وهي 9648 مقطعًا ولّدناها بمحرك Gemini TTS من جمل فصحى مشكولة.
- جودة Compact: حجم حزمتها لأندرويد نحو 35 ميجابايت.
- جودة Premium: حجم حزمتها نحو 195 ميجابايت.

حزمة Compact لأندرويد في [مجلد الصوت](../../voices/Arabic/Hamza)، وحزمتا الكمبيوتر (Compact لإضافة فصيح، وPremium للكمبيوتر وأندرويد) في [صفحة الإصدارات](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[استمع إلى عينة من حمزة (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Hamza/Hamza.mp3)

[استمع إلى عينة من حمزة (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Premium/Hamza-Premium.mp3)

### عامر

صوت رجالي بالعربية الفصحى، واضح وهادئ.

- مجموعة البيانات: دُرِّب على نحو 12.3 ساعة من التسجيلات المنقاة، وهي 9648 مقطعًا ولّدناها بمحرك Gemini TTS من جمل فصحى مشكولة.
- جودة Compact: حجم حزمتها لأندرويد نحو 33 ميجابايت.
- جودة Premium: حجم حزمتها نحو 199 ميجابايت.

حزمة Compact لأندرويد في [مجلد الصوت](../../voices/Arabic/Amer)، وحزمتا الكمبيوتر (Compact لإضافة فصيح، وPremium للكمبيوتر وأندرويد) في [صفحة الإصدارات](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[استمع إلى عينة من عامر (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Amer/Amer.mp3)

[استمع إلى عينة من عامر (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Premium/Amer-Premium.mp3)

### ندى

صوت نسائي هادئ بالعربية الفصحى، دُرِّب على نحو 11.8 ساعة من التسجيلات المولَّدة بمحرك Gemini TTS. مخصص للاستخدام غير التجاري.

- مجموعة البيانات: 9543 مقطعًا منقًّى، ولّدناها من جمل فصحى مشكولة.
- جودة Compact: حجم حزمتها نحو 15 ميجابايت.
- جودة Premium: حجم حزمتها نحو 203 ميجابايت.

تعمل الحزمتان على أندرويد وفي إضافة فصيح على الكمبيوتر، وهما في [صفحة الإصدارات](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[استمع إلى عينة من ندى (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Nada/Nada.mp3)

[استمع إلى عينة من ندى (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Arabic/Premium/Nada-Premium.mp3)

## ثالثاً: صوت آدم (الإنجليزية)

صوت رجالي بالإنجليزية الأمريكية، بنبرة حوارية تناسب قراءة المحادثات والنصوص اليومية.

- مجموعة البيانات: دُرِّب على تسجيلات مجموعة [RyanSpeech](https://arxiv.org/abs/2106.08468) لـ Rohola Zandie وآخرين، وهي تسجيلات استوديو لمؤدٍّ صوتي محترف واحد، عبر نسخة [idrak_ryanspeech](https://huggingface.co/datasets/m-aliabbas/idrak_ryanspeech).
- المعالجة: بعد تنقية الصوت، وتوحيد التردد إلى 24 كيلوهرتز، وحذف المقاطع المكررة والمنخفضة الجودة، بقي 7851 مقطعاً صوتياً بنحو 6.83 ساعات.
- جودة Compact: صوت إحصائي مدرَّب بمعمارية فصيح، صغير وسريع. حجم حزمته لأندرويد نحو 35 ميجابايت.
- جودة Premium: صوت تجميعي يُركَّب من التسجيلات الحقيقية للمتحدث، فيه 371284 وحدة صوتية بعد التقليم، مضغوطة بترميز Opus مع مواءمة النبرة ومستوى الصوت. حجم حزمته نحو 129 ميجابايت.

حزمة Compact لأندرويد في [مجلد الصوت](../../voices/English/Adam)، وحزمتا الكمبيوتر (Compact لإضافة فصيح، وPremium للكمبيوتر وأندرويد) في [صفحة الإصدارات](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[استمع إلى عينة من آدم (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/English/Adam/Adam.mp3)

[استمع إلى عينة من آدم (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/English/Premium/Adam-Premium.mp3)

## رابعاً: صوت إيمي (الإنجليزية)

صوت نسائي بالإنجليزية الأمريكية، بنبرة حوارية واضحة تناسب المحادثات والنصوص اليومية وقراءة المقالات.

- مجموعة البيانات: دُرِّب على 12.02 ساعة من التسجيلات المنقّاة، أنشأناها بتوليد 6770 مقطعاً صوتياً بمحرك Gemini TTS عالي الجودة، اعتماداً على جمل من مجموعة بيانات [LJ Speech](https://keithito.com/LJ-Speech-Dataset/) (Public Domain).
- جودة Compact: صوت إحصائي مدرَّب بمعمارية فصيح، صغير وسريع. حجم حزمته لأندرويد نحو 35 ميجابايت.
- جودة Premium: صوت تجميعي يُركَّب من التسجيلات الحقيقية، مضغوط بترميز Opus. حجم حزمته نحو 211 ميجابايت.

حزمة Compact لأندرويد في [مجلد الصوت](../../voices/English/Amy)، وحزمتا الكمبيوتر (Compact لإضافة فصيح، وPremium للكمبيوتر وأندرويد) في [صفحة الإصدارات](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[استمع إلى عينة من إيمي (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/English/Amy/Amy.mp3)

[استمع إلى عينة من إيمي (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/English/Premium/Amy-Premium.mp3)

## خامساً: صوت Yves (الفرنسية)

صوت رجالي بالفرنسية القياسية، هادئ وواضح النطق.

- مجموعة البيانات: دُرِّب على نحو 13.2 ساعة من التسجيلات المنقاة، وهي 9750 مقطعًا ولّدناها بمحرك Gemini TTS من جمل فرنسية من قاعدة بيانات [SIWIS](https://datashare.ed.ac.uk/handle/10283/2353) (رخصة CC BY 4.0).
- جودة Compact: حجم حزمتها لأندرويد نحو 39 ميجابايت.
- جودة Premium: حجم حزمتها نحو 205 ميجابايت.

حزمة Compact لأندرويد في [مجلد الصوت](../../voices/French/Yves)، وحزمتا الكمبيوتر (Compact لإضافة فصيح، وPremium للكمبيوتر وأندرويد) في [صفحة الإصدارات](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

[استمع إلى عينة من Yves (Compact)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/French/Yves/Yves.mp3)

[استمع إلى عينة من Yves (Premium)](https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/French/Premium/Yves-Premium.mp3)

## نسختا Premium من زيد وأصيل

درّب رياض أسوم نسختي Premium من زيد وأصيل من بيانات فريقنا، وشرحهما في [مستودع فصيح](https://github.com/riadassoum/Fasih/blob/main/docs/ar/02-voices.md).

## الترخيص

جميع هذه الأصوات مرخّصة بالترخيص نفسه الذي يُرخَّص به التطبيق: [رخصة GNU العمومية العامة، الإصدار 3](../../LICENSE)، ما عدا آدم: فهو مرخّص برخصة المشاع الإبداعي غير التجارية [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/deed.ar)، وهي رخصة بيانات تدريبه (RyanSpeech) كما ينشرها صاحبها. لذلك صوت آدم مخصص للاستخدام الشخصي والبحثي والتعليمي غير التجاري فقط، ولا يشمله ترخيص GPL. التفاصيل في [ملف ترخيصه](../../voices/English/Adam/LICENSE.md).

وكذلك صوت إيمي مخصص للاستخدام غير التجاري فقط، ولا يشمله ترخيص GPL. التفاصيل في [ملف ترخيصه](../../voices/English/Amy/LICENSE.md).

وأصوات حمزة وعامر وندى وYves مخصصة كذلك للاستخدام غير التجاري فقط، ولا يشملها ترخيص GPL. التفاصيل في ملفات ترخيصها: [حمزة](../../voices/Arabic/Hamza/LICENSE.md)، و[عامر](../../voices/Arabic/Amer/LICENSE.md)، و[ندى](../../voices/Arabic/Nada/LICENSE.md)، و[Yves](../../voices/French/Yves/LICENSE.md).
