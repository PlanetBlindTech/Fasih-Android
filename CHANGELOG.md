# Changelog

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
