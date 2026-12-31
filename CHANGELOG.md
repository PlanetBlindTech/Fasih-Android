# Changelog

## 1.3 (2027-01-01)

### New voices and languages

- The Arabic female voice Nada in Compact and Premium quality, trained by the Planet Blind Tech team on about 11.8 hours of recordings generated with Gemini TTS. For non-commercial use.
- The Arabic male voice Omar in Compact quality, trained by Omar Ahmad from Jordan on his own voice. For non-commercial use.
- The Kabyle (Amazigh) voice Aghiles in Compact and Premium quality, for texts in Latin letters. It reads numbers in Kabyle words, and the names of many emojis and flags in Kabyle.
- 28 new Tiny Voca voices for fifteen languages: Kurdish (Sorani and Badini), Hebrew, Kazakh, Bengali, Gujarati, Malayalam, Telugu, Sanskrit, Malagasy, Indonesian, Tamil, Kannada, Marathi, Punjabi and Odia. Each language has its own names of emojis and signs, which are downloaded with the voice.
- When a voice for a language with an alphabet of its own is installed, such as Hebrew or Bengali, an option for it appears in **Voice customization**.

### Managing voices

- New voices, packages and languages appear in **Manage voices** as soon as they are published, without updating the app.
- When an update of a downloaded package is available, it says so next to it. Update it from the package's page, from the screen reader's actions or with a long press.
- **Download voices from Telegram**, at the end of the "More options" menu of Manage voices.
- The voices of packages appear in every list with their name, language and kind, such as "Ammar, Arabic, Phonon".
- The advanced settings of Tiny Voca voices, and the source of the vowels in the Arabic Phonon voices, are separate for each voice when **Use independent settings for each voice** is on.
- **Restore default settings** at the end of each voice's settings.
- Any Arabic voice can be deleted as long as another Arabic voice is installed, even one from a package.

### Screen readers and other apps

- The Arabic voice can be changed from the screen reader itself. The last choice is the one used, whether made in the screen reader or in Fasih.
- Fasih tells other apps the languages of all the installed voices, not only Arabic and the language of the phone.

### Stability and speed

- Fixed lost sentences, or several seconds of silence, in the middle of long texts. When a part of a text cannot be spoken, it is read again instead of being skipped.
- Fixed the engine stopping when an app asked for the sound in a way that the system refuses, and speech lost in some texts sent as SSML.
- When a rule of the text fails, Fasih goes on reading without it.
- A text in a language that the chosen voice cannot read is announced instead of being silent.
- Phonon voices start speaking sooner, and Tiny Voca voices are faster.
- The voices of packages are freed from memory about a minute after moving to another voice, and speech takes less work from the processor.
- The app is smaller.

### Sound quality

- Premium voices: removed a click before some doubled letters and a faint hum at the end of words with ta marbuta, and fixed short vowels and tanween that disappeared at the end of a sentence and the cut-off endings of some words.
- A lighter ending of ta marbuta after an alif at a pause, as in "الحياة".
- **Improve the sound of some letters**, a new option in the advanced settings of the Khaled voices, off by default.
- Fixed the repeated S at the end of some English words in Phonon voices, and H in the French Tiny Voca voices.

### Qur'anic text

- Verses are read on without a pause at the marks "pausing allowed" and "better to pause", unless **Pause at Qur'anic pause marks** is on. Fasih always pauses at "pausing required" and at the saktah, and never at the marks that ask to go on.
- Fixed the options for the names of the marks, which did not work inside verses, and two names that were exchanged.

### Diacritization and Arabic reading

- The Barq diacritizer is updated to its latest version, at about half its former size. Rawi alone is now weak compared with Barq: we recommend Barq or Rawi + Barq, and Rawi may be removed in a later version.
- The vowels written by the user are kept.
- **Merge letters when words are joined (idgham)**, a new option, on by default: dal before ta as in "أردت", the idgham written in the Uthmani script, and five common phrases such as "أن لا".
- Tanween before a hamzat wasl takes a kasra in connected speech, as in "رجلٌ استقال".
- Better reading of texts written without hamzas, with a ha for a ta marbuta or with repeated letters, of genitive phrases, and of abbreviations and slashes between words.
- A letter is read with its vowel when moving between letters.

### Numbers, time and dates

- A full review of the rules of numbers: gender, dual, case, ordinals, match results, hours and units.
- **Reading of ordinary numbers**, a new option: as sent by the screen reader, which is the default, digit by digit, digit by digit for numbers of four digits or more, or in pairs.
- **Reading of phone and account numbers** now covers long and grouped numbers too, and can read them as sent by the screen reader. **Read verification codes digit by digit** alone decides how codes are read.
- **Names of the Gregorian months**, a new option: as written, the Arabic names or the English names.
- The voice chosen for numbers reads them in its own language in all texts, with the rules of dates, negative numbers and ranges.
- Fixed years with a tatweel between them, such as "1998 ـ 2000", billions such as "2 مليار", and the time beside the battery level.

### Dictionary and conversion to audio

- A **Listen** button in the dictionary window, to hear a word before saving it.
- NVDA dictionaries can be imported into Fasih's dictionary.
- Fixed parts that were missing when long texts were converted to an audio file, and opening large books takes less memory.

## 1.2 (2026-12-27)

### New voices

- Neural voices: a new kind of voice with natural and smooth speech, working on the phone without internet once downloaded from **Manage voices**. Among them are the Arabic voice Khaled by Riad Assoum, the Mixer TTS package of Arabic voices (Nawwar, Qais, Ruqayya and Zaynab), and the English voice Linda. They may be slow on some weaker devices.
- Phonon neural voice packages by Gradium: one for each of 15 languages, including Arabic with six voices (Ammar, Bilal, Suhaib, Asma, Zainab and Tala). Their speech is close to human speech. They are larger than the other packages and may be slow on weaker devices or at high speeds. They are for non-commercial use, except English.
- Your own Phonon voices: a voice that you designed or cloned on Gradium's site and downloaded there, or one that another Fasih user exported for you. Open its file from **Import data** or **Manage voices**, type its name and choose its gender and languages, and it appears among the other voices. You can edit its details, delete it and export it.
- Tiny Voca neural voices, based on the Tiny Voca architecture by n4ze3m: 124 small and fast voices, in packages kept under one item in each language. Among them are Standard Arabic with multi-style, narrator and bilingual voices, and the Saudi, Levantine and Egyptian dialects.
- Twenty new languages in **Manage voices**, among them German, Italian, Turkish, Persian, Urdu, Hindi, Chinese, Japanese and Korean. A Persian or Urdu voice can be the primary voice.

### New options

- **Advanced settings** for Premium voices, for each voice:
  - **Voice improvements**: the pieces of sound are chosen more precisely and joined more smoothly, and some letters are said more correctly. On by default.
  - **Phrase intonation**: the voice rises at the end of a question and falls at the end of a sentence. Off by default, so the voices keep the melody of their recordings.
  - **Prepare the whole sentence before speaking it**: a long sentence starts a moment later, but it does not break in the middle on slower phones.
- **Advanced settings** for the neural voices, among them noise reduction, the top speed of the model itself, the liveliness of the voice, reading in the dialect, where the vowels of the words come from (Fasih's diacritizer or the voice itself), and reading English with the same voice.
- A **Voice customization** section in the settings: the preferred voices for reading numbers, emojis, and symbols and punctuation, and for other letters such as Cyrillic, Korean, Japanese and Chinese once a voice for them is installed.
- **Longest piece of a sentence** in General settings: a sentence longer than this is read in parts, and 0 reads every sentence whole, however long.
- In Customize pronunciation rules: **Word endings in the middle of a sentence** (full, light or sukoon), **Numbers take the case of their place in the sentence**, **Read verification codes digit by digit**, and the pause at a bracket or quotation mark.
- A **Search** button at the top of each language's voice list: type a voice's name or part of it, in Arabic or in Latin letters.
- Voice packages can now go on downloading in the background, with a notification that shows the name of the package, its progress and a cancel button, as voices do.
- **Import data** in the main menu: it recognizes the file by itself, whether a backup, a voice pack, an NVDA add-on, a pronunciation rules file or a dictionary file, and opens it in the right place.

### Sound quality and speed

- We greatly reduced the crackling and breaks in the middle of speech, and fixed the causes of the voice going silent after the phone starts, when switching between apps, and after a period without use.
- Premium voices are clearer and smoother, with the engine improvements of Riad Assoum's Fasih add-on 3.1, with no need to download the voices again.
- We fixed errors in how some letters are said, such as extra puffs of air, doubled consonants heard twice, odd sounds at the end of words, and a ta marbuta heard as an h.
- We fixed how Arthur says h at the start of speech, and how Arthur Premium says the name of the letter on the keyboard.
- The volume is now steady from the first word, and no longer rises or drops suddenly while reading.
- The top speed of the voices is now five times the normal speed instead of three. If the speed you chose was above the old limit, speech will be faster.
- Voices start speaking sooner, and the app is smaller and uses less memory.
- Training in **Voice networks** is now more accurate and takes longer. Networks trained by an earlier version need training again, which starts as soon as they are turned on.

### Reading texts

- The Barq diacritizer is updated to its latest version: more accurate diacritization, less memory and faster loading.
- We fixed grammatical errors in the case endings of numbers, years and article numbers, such as "دفعتُ مئتين وخمسين دينارًا" instead of "دفعتُ مئتان وخمسون دينارًا".
- We fixed errors in the diacritization of many words, including short words, words written without hamzas or with only some of their vowels, and words common on buttons and menus.
- We fixed errors in reading numbers, dates, times, durations and decimals, including Hijri dates written in numbers.
- We fixed errors in reading abbreviations, letters standing alone, the letters of the keyboard and the dial pad, and the star and hash in service codes such as "*100#".
- We fixed signs that were not read or were read wrongly, such as currency signs beside an amount (₪50 and ₺50), the check mark ✓, the fraction ½, and the small digits in CO₂.
- Verses of the Qur'an in Uthmani script are read more correctly, including the separate letters that open some chapters, the pause signs and the verse numbers.
- Pauses are closer to natural ones: the last word before a comma, a colon, a bracket or an automatic pause ends in sukoon.
- A new update is available for the French voice Elise in Compact quality. You can download it from **Manage voices** through your screen reader's actions, or by long-pressing the voice and choosing **Update voice**.
- English and French voices read numbers, abbreviations and words spelled alike more correctly, and French voices link words as French speakers do.

### Reading in more than one language

- Symbols and punctuation are now read in the language of the text around them, such as "Rawi + Barq", read "Rawi plus Barq" by the English voice.
- Emojis are now always read in the language of the device, or in that of the voice you choose for them.
- The time of a message and the length of a recording, in WhatsApp and elsewhere, are read in the language of the interface, even when the message or the sender's name is Arabic.
- The secondary voice you chose reads all non-Arabic text, whatever the language of the phone or the screen reader, unless you chose another voice in the screen reader.

### Other fixes

- We fixed errors in the dictionary. Its search no longer depends on diacritics and hamzas, and large dictionaries can be imported.
- We fixed errors in **Convert text to audio**, and the clip duration is now written in words, such as "12 minutes, 58 seconds" instead of "12:58".
- We fixed errors in downloading voices and cancelling downloads, in the Cadence voices, and in loading the two diacritization models.
- We fixed an error that removed the SLT voice when the app was updated and put BDL in its place.
- The app now prepares a report about the problem when the engine produces no sound. It reaches us only if you send it yourself.
- We fixed writing errors and other small errors, and improved the wording and explanations of some options.

## 1.1 (2026-12-18)

- **Bilingual voices**: Bassam and Ahmed (Compact and Premium) and Riad (Premium) read Arabic and English themselves, without a secondary voice. While the main voice is bilingual, the secondary voice and its settings are hidden, and the language data the voice needs is downloaded with it.
- **New voices**: Khaled in Arabic (Compact and Premium), Arthur and Amy in English (Compact and Premium) and Gilles in French (Premium).
- **Cadence voice packages**: very light voices by the Jumping Fridge team, made for the weakest phones: Tariq and Layla in Arabic, Daniel and Claire in English. Each package is one row in the voice list, and its voices then work with the other Fasih voices.
- **Voice networks**: for Premium voices, a neural network trains on the characteristics of the voice from its recordings to improve how its segments are joined, so the reading comes closer to the original speaker. Training takes a few minutes the first time and can continue in the background; the network can then be turned on and off at any time.
- **Premium voices**: long sentences start sooner, a slow phone no longer stops after the first syllables, the heavy lam and long vowel of the word Allah come only from the voice's own recordings of the word, and a damaged voice file is refused instead of being read past its end.
- **Voice downloads**: faster, over several connections at once, and an interrupted download resumes where it stopped.
- **Rawi**: the model runs directly inside the app, without the ONNX Runtime library, and its weights take 2.5 MB instead of 9.7 MB, with the same diacritization as the Fasih add-on for NVDA.
- **Rawi + Barq**: a third choice in **Select Diacritization Model**, combining both models, and the most accurate.
- **When a model cannot run**: Barq takes Rawi's place, or Rawi takes Barq's, and the error report opens so you can send it to us in one tap.
- **The word Allah**: its shadda and long vowel are restored when the model drops them, and it joins the word before it as it is said (مِنَ اللَّه، عَلَى اللَّه). تالله، وبالله، أبالله، ولله and فلله are vowelled too.
- **Diacritize Arabic text**: a screen to diacritize text you type, paste or import from a text or Word file: full diacritization, partial diacritization that keeps your own harakat, case endings only, or sukoon on word endings, with copy and share.
- **Reading Arabic**: Fasih reads Arabic as the Fasih add-on for NVDA does: hamzat al-wasl (ووالله، فبالله، الِاسْتِخْدَام), the pausal sukoon, tanween, short pauses in long sentences, and joined names such as عبدالله and وعبدالرحمن read apart. لِذَلِكَ and لِهَذَا keep their long vowel, a sukoon written on a long vowel (يَقُوْلُ) no longer shortens it, words such as سِيَاسَة and يُوَافِق are read with their glide, and words in the Qur'anic (Uthmani) spelling are read correctly, such as مُوسَىٰ، الصَّلَوٰة، فِى، ٱلَّذِى and هِىَ. A question ending in «؟» is read with a rising tone by the Fasih Arabic voices.
- **Numbers and counted nouns**: «2 رسالتان» and «1 رسالة واحدة» are read without the repetition, and the noun after 11 to 99 is read in the accusative.
- **Numbers and symbols**: arithmetic, dates in their different forms, percentages with % or ٪ before or after the number, temperatures, Roman numerals, currency codes such as USD and SAR, amounts such as 2.50 يورو, fractions such as ½, powers such as ², and units of area, volume and speed are read correctly.
- **Pronunciation rules**: Fasih reads with its basic rules. Turn on **Use custom pronunciation rules** in **Text Preprocessing and Diacritization Settings**, and **Customize pronunciation rules** lets you choose the pause or joining at each punctuation mark and its length, case endings, hamzat al-wasl, and every rule for numbers, dates, symbols and Quranic marks, each with an example under it, including the Hijri date added after a Gregorian one (Android 7 and later). Rules can be exported and imported.
- **Time reading**: literal or natural, among the pronunciation rules, with **Phone number reading**. «الساعة 13» and «الساعة 0» say their part of the day, and a written ص that a 24-hour time contradicts (15:30 ص) gives way to it.
- **English**: ordinals such as 21st, and short weekday and month names such as Mon, 5 Jan, are read in full, and with the bilingual voices a time ending in AM. or p.m. at the end of a sentence keeps its full stop.
- **Dictionary**: three kinds of entry: replace one word with another, a regular expression, or do not pronounce. The **Default dictionary** lets you edit, turn off or restore the built-in entries, without touching your own.
- **Convert text to audio**: any text or file (Word, OpenDocument, EPUB, FB2, web pages, Markdown, RTF and plain text) becomes an MP3, M4A, WAV or Opus file, read with your voices and settings or with independent settings. You choose the pause between sentences and between paragraphs, or keep the voice's own pauses, and a sentence is not cut at a dot after a number, so an ordinal such as «21. století» stays in its sentence. Conversion can continue in the background with a progress notification, and the result page shows the audio clip duration, with play, save and share.
- **Filter voices**: by download state, gender, quality and bilingual voices, all together.
- **Voice packs**: import voice packs of every kind, NVDA add-ons included, and export one voice, all voices, or a pack of the voices you choose.
- **Independent settings for each voice**: every installed voice can have its own settings.
- **Double the speech rate**: for those who need speech faster than the speed bar allows.
- **Backup and restore**: settings, the dictionary, pronunciation rules and voices in one file, and **Restore default settings** for each of them.
- **Stop battery optimization**: a button for when Fasih suddenly stops speaking because the phone restricts it in the background.
- **Apps that ask for a voice**: an app that asks Fasih for a particular voice reads with it, without changing the voice of your screen reader or of other apps.
- **Settings**: the punctuation level, emoji reading and the preferred voices for numbers and emojis are in **Text Preprocessing and Diacritization Settings**, with diacritization.
- **Keyboard on Android 15 and later**: the main screen and the diacritization screen make room for the keyboard, so it no longer covers the bottom of the screen.
- **Performance and stability**: many improvements to speed, memory use and stability, and a very long run of digits no longer slows speech.

## 1.0 (2026-12-03)

First public release of Fasih for Android.
