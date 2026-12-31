# Fasih for Android user guide

Fasih is a text-to-speech engine for Android. It runs the voices of Riad Assoum's [Fasih](https://github.com/riadassoum/Fasih) project and is developed by the [Planet Blind Tech](https://github.com/PlanetBlindTech) team. It grew out of our earlier app, [RHVoice Arabic](https://github.com/PlanetBlindTech/rhvoice-arabic). This guide explains everything in the app: the voices, managing them, the settings, how texts are read, the dictionary, the app's tools, updates, and solutions to common problems.

You can also watch the [video tutorial on YouTube](https://youtu.be/DQAPEc34_gU) (in Arabic).

---

## Contents

1. [What is Fasih](#1-what-is-fasih)
2. [Getting started](#2-getting-started)
3. [Voices](#3-voices)
4. [Managing voices](#4-managing-voices)
5. [Settings](#5-settings)
6. [Reading Arabic text](#6-reading-arabic-text)
7. [Mixed text and other languages](#7-mixed-text-and-other-languages)
8. [Pronunciation dictionary](#8-pronunciation-dictionary)
9. [App tools](#9-app-tools)
10. [Updates](#10-updates)
11. [Frequently asked questions and troubleshooting](#11-frequently-asked-questions-and-troubleshooting)
12. [Known limits](#12-known-limits)
13. [Credits and contact](#13-credits-and-contact)

---

## 1. What is Fasih

Fasih is a speech engine that works at the system level, so any app that uses Android's text-to-speech service can speak with it: screen readers such as TalkBack and Jieshuo, book readers, automatic language-switching apps and others.

What sets it apart:

- **Automatic diacritization** of Arabic text before it is spoken, keeping any harakat you typed yourself, with the Rawi model, Barq, or both together.
- **Several kinds of Arabic voices:** standard voices, Fasih voices in two qualities, Compact and Premium, bilingual voices that read Arabic and English themselves, neural voices with natural and smooth speech, and the two light Cadence voice packages.
- **Bilingual reading:** the Arabic voice reads the Arabic part and a secondary voice reads the part written in another language, within the same sentence.
- **Careful processing of Arabic text:** numbers, dates, times, currencies, units, durations, phone numbers, symbols, punctuation and lone letters, with pronunciation rules you can customize.
- **It reads what you wrote:** it expands numbers, symbols and abbreviations, but never corrects your words.
- **Tools inside the app:** diacritizing Arabic text, converting text or files to an audio file, and backing up the settings, dictionary, pronunciation rules and voices.
- **It works offline:** all speech is produced on the phone. The internet is used only to download voices and app updates.

---

## 2. Getting started

### Requirements

- Android 5.0 or later.
- A phone with an ARM processor, 32-bit or 64-bit.

### Download and installation

1. Get Fasih from [Google Play](https://play.google.com/store/apps/details?id=org.pbt.fasih), or download the latest version from the [Releases page](https://github.com/PlanetBlindTech/Fasih-Android/releases) on GitHub.
2. If you downloaded it from GitHub, install the file like any other app.
3. Choose Fasih as the preferred engine in your phone's text-to-speech settings. The **Go to Text-to-Speech settings** button at the top of the app's Settings screen takes you there directly.

If you prefer watching, the [video tutorial on YouTube](https://youtu.be/DQAPEc34_gU) gives a full tour of the app.

### Included voices

The app comes with two voices, ready without any download:

- **Zayd (Compact):** the Arabic voice.
- **BDL:** the English voice, used as the secondary voice for Latin text.

You can download the other voices from **Manage voices**.

### The main screen

The main screen has:

- **The "Type text here..." box:** type any text in it to try the voices.
- **Select Primary Voice:** the Arabic voice that reads Arabic text. It opens the list of installed Arabic voices to choose from, with the Persian and Urdu voices if you installed them.
- **Select Secondary Voice:** the voice that reads text written in another language. It is hidden while the primary voice is bilingual, because that voice reads both languages itself.
- **The Listen button:** reads the typed text, and becomes **Stop** while reading. It does nothing when the text box is empty.

From the options menu at the top of the screen you reach: **Import data**, **Manage voices**, **Settings**, **Dictionary**, **Diacritize Arabic text**, **Convert text to audio**, **Check for updates** and **About**.

On Android 15 and later, the main screen and the diacritization screen make room for the keyboard, so it does not cover the bottom of the screen.

---

## 3. Voices

**Manage voices** has 448 voices in 46 languages, of several kinds: standard voices, Fasih voices in both their qualities, neural voices and Cadence voices. Fasih also uses neural networks to diacritize Arabic text, and to improve Premium voices through [Voice networks](#voice-networks).

The voices our team trained (Zayd, Aseel, Reem, Aisha, Hamza, Amer, Nada, Adam, Amy and Yves) are described in [Voices trained by Planet Blind Tech](voices.md).

### Standard RHVoice voices

Statistical voices built with the standard RHVoice architecture. They are small and very fast.

- **Arabic:** Zayd (Compact), the Planet Blind Tech team's voice, included in the app.
- **Other languages:** 72 voices in 24 languages from the official RHVoice project, such as BDL and SLT in English, plus the English voice Jenny (see [Voices from other sources](#voices-from-other-sources)). Any of them can be used as the secondary voice.

### Fasih voices

Voices built with Riad Assoum's Fasih architecture, in two qualities: 58 Arabic voices (five of them bilingual), eight English voices and seven French voices.

#### Compact

Voices trained with the Fasih architecture, Riad Assoum's modified version of RHVoice: statistical models voiced by the WORLD vocoder, for a clearer sound. They are small (about 5 to 45 MB for the Arabic voices, and about 96 MB for the French voice Elise) and fast.

- **Arabic (36 voices):** Khaled, Aisha, Amani, Amer, Amjad, Aseel, Bassel, Faris, Hadi, Hamza, Haytham, Huda, Jameel, Jameela, Jamal, Jana, Karim, Lamees, Leen, Murad, Nada, Nabil, Nour, Omar, Rana, Rawan, Reem, Riad, Rima, Saleh, Sami, Samar, Shahrazad and Tameem, plus the bilingual voices Bassam and Ahmed.
- **English:** Evan, Adam, Amy and Arthur.
- **French:** Elise, Nadine and Yves.

These voices have **Advanced settings** of their own, such as clarity and breathiness (see [General Settings](#general-settings)).

#### Premium

Unit-selection voices. Instead of being generated by a model, speech is assembled from pieces of the source recordings themselves, chosen and joined unit by unit. They sound closest to the original speaker, at the cost of a larger download (about 82 to 388 MB). Long sentences start quickly.

- **Arabic (22 voices):** Amani, Amer, Aseel, Hamza, Haytham, Jamal, Jameel, Jameela, Jana, Khaled, Leen, Murad, Nada, Rawan, Reem, Saleh, Samar, Tameem and Zayd, plus the bilingual voices Bassam, Ahmed and Riad.
- **English:** Adam, Amy, Arthur, and Linda (see [Voices from other sources](#voices-from-other-sources)).
- **French:** Elise, Gilles, Nadine and Yves.

Premium voices can be improved by training a [voice network](#voice-networks) for each of them, and each voice has its own **Advanced settings** (see [General Settings](#general-settings)).

#### Bilingual voices

Bassam and Ahmed (in Compact and Premium) and Riad (Premium) read Arabic and English themselves, so they need no secondary voice.

- The voice's name gives its two languages after the quality, as in "Bassam, Premium, Arabic - English".
- While the primary voice is bilingual, the secondary voice selection and its settings are hidden.
- These voices are not offered in the secondary voice list.
- The language data a voice needs is downloaded with it automatically.

### Neural voices

Voices whose speech is generated by a neural network that runs on the phone itself, without internet, with natural and smooth speech. There are 295 of them in 28 languages, and they may be slow on some weaker devices. They appear in the voice list under the Neural quality, and work with the other Fasih voices like any voice. Most of them come in packages, see [Voice packages in the voice list](#voice-packages-in-the-voice-list).

#### Khaled, Linda and the Mixer TTS package

- **Khaled (Neural):** an Arabic voice by Riad Assoum.
- **Linda (Neural):** an English voice by nipponjo.
- **Mixer TTS voice package:** by nipponjo, in a lighter version that we prepared to run well on phones. It includes four Arabic voices: Nawwar, Qais, Ruqayya and Zaynab.

Each of them takes about 27 MB.

#### Phonon packages

Packages by Gradium, with natural speech that is close to human speech. Each language has one package. They are larger than the other packages (about 111 to 126 MB), and may be slow on weaker devices or at high speeds.

- **Arabic (six voices):** Ammar, Bilal, Suhaib, Asma, Zainab and Tala.
- **Other languages:** English, French, German, Spanish, Brazilian Portuguese, Italian, Dutch, Polish, Swedish, Norwegian, Finnish, Hindi, Korean and Japanese.

The packages are for non-commercial use, except the English one.

**Adding your own Phonon voice:** you can add a voice that you designed or cloned on Gradium's site and downloaded there, or one that another Fasih user exported for you. Open its file from **Import data** or **Manage voices**, type its name, choose its gender and languages, and tap **Add**. The voice needs the Phonon package of each language you choose, and you can edit its details, export it and delete it later. Do not add a person's voice without their consent.

#### Tiny Voca voices

Packages based on the Tiny Voca architecture by n4ze3m, notable for their small size and speed. They have 124 voices, and the packages of each language are kept in one row named **Tiny Voca voices**.

- **Arabic (25 voices in seven packages):**
  - **Standard Arabic voices:** four voices that read Standard Arabic.
  - **Multi-style voices:** eight voices in four styles: assistant, news, story and promo.
  - **Narrator voices:** two voices suited to books and long texts, one calm and one brisk.
  - **Bilingual voices:** two voices that read Standard Arabic and English with the same voice.
  - **Saudi Arabic voices, Levantine Arabic voices and Egyptian Arabic voices:** say the words of the dialect and their endings as people speak, and read English with the same voice. The Saudi package has a fifth voice that reads Standard Arabic only.
- **Other languages:** English, French, German, Spanish, Portuguese, Brazilian Portuguese, Turkish, Russian, Dutch, Danish, Greek, Uzbek, Hindi, Persian, Urdu, Chinese, Swahili, Malay, Sinhala and Luganda.

A Persian or Urdu voice can be chosen as the primary voice. Tiny Voca voices are named with the code of the language or dialect and a number. The authors of some of these packages have not stated a clear license, as their descriptions say, so use them only for personal purposes.

### Cadence voice packages

Two optional packages by the Jumping Fridge team, compressed and light, made to run on the weakest devices, without focusing on quality:

- **Arabic Cadence voice package:** two voices, Tariq and Layla.
- **English Cadence voice package:** Daniel and Claire, and an older version of each.

Once a package is downloaded, its voices appear in the voice list under the Cadence quality, and work with the other Fasih voices like any voice. Downloading and deleting them is described in [Voice packages in the voice list](#voice-packages-in-the-voice-list).

### Voices from other sources

Voices that were not trained by our team or by Riad Assoum, and are not published by the official RHVoice project:

- **Jenny (English):** a standard RHVoice voice, taken from [its add-on](https://nvda.ru/nvda-rhvoice) in the Russian NVDA add-on store, [nvda.ru](https://nvda.ru). The add-on names its author only as one of the contributors to the RHVoice project.
- **Linda (Premium, English):** a Premium voice trained by the jff team on [LJ Speech](https://keithito.com/LJ-Speech-Dataset/), a public-domain reading by Linda Johnson for LibriVox. Hosted in [our voices release](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).
- **Omar (Compact, Arabic):** a Compact voice trained by Omar Ahmad from Jordan on his own voice, from 500 clips (about 98 minutes) that he generated from it with [Chatterbox Multilingual TTS](https://github.com/resemble-ai/chatterbox), reading fully diacritized Modern Standard Arabic sentences. For non-commercial use. Hosted in [our voices release](https://github.com/PlanetBlindTech/Fasih-Android/releases/tag/voices).

### How to choose

- **For speed and small size:** Fasih Compact voices or Zayd (Compact). Good for fast navigation with a screen reader.
- **For the most human-sounding voice:** Fasih Premium voices. Good for long reading, but they need more storage and may take a moment to start speaking the first time.
- **For natural, smooth speech:** the neural voices. The Phonon packages are close to human speech and suit powerful phones, and the Tiny Voca voices are smaller and faster.
- **For Arabic dialects:** the Saudi, Levantine or Egyptian Tiny Voca voices.
- **For very weak devices:** the Cadence voices.
- **For Arabic and English text with one voice:** one of the bilingual voices.
- **For English, French or other text:** choose a voice of that language as the secondary voice.

Listen to a sample of each voice in **Manage voices** before you download it. The sources and training of each Arabic voice are described in the [Fasih documentation](https://github.com/riadassoum/Fasih/blob/main/docs/ar/02-voices.md).

---

## 4. Managing voices

Open **Manage voices** from the options menu.

### Choosing a language

The list of languages appears first. Choose a language to see its voices.

### The voice list

Each voice is shown with its name, quality and state:

- Not downloaded.
- Downloaded.
- Downloaded, with an update available.
- Waiting to download or to update, when another voice is being downloaded before it.
- Downloading or updating, with the percentage.
- Installing the voice.

To work with a voice:

- **To download a voice:** tap it.
- **To update a voice that has an update available:** tap it as well.
- **For the other options:** long-press the voice, or use your screen reader's actions menu. The options available for that voice appear:
  - **Listen to sample:** plays a short sample, and becomes **Stop sample** while it plays.
  - **Use voice:** makes the installed voice the default voice for its language at once.
  - **Update voice.**
  - **Export voice:** saves it as a voice pack, see [Importing and exporting voices](#importing-and-exporting-voices).
  - **Delete:** asks before deleting.
  - **Cancel download** while downloading, and **Cancel update** while updating.

### Searching for a voice

The **Search** button at the top of the voice list, before the filter button, opens the **Search for a voice** box. Type a voice's name or part of it, in Arabic or in Latin letters, and the results appear as you type, including the packages that hold the voice. If no voice matches what you typed, the message "No results" appears.

### Filtering voices

The **Filter voices** button opens one window with:

- **Download status:** All, Downloaded or Not downloaded.
- **Type:** All, Male or Female.
- **Quality:** All, Compact, Premium or Neural. This group appears when the language has voices in more than one quality.
- **The Bilingual switch:** shows only the bilingual voices.

The chosen conditions apply together, so choosing **Female** and **Premium** shows the female Premium voices. Press **Apply** to use the selection, or **All** to clear the conditions; going back closes the window without changes. The button then says what you chose, as in "Filter voices: Female, Premium". If no voice matches, the message "No voices match the selected filter" appears.

### While downloading

- A **Downloading voice** window shows the percentage and the downloaded MB out of the total size.
- You can press **Download in background** to keep using the app; progress is shown in a notification.
- You can download several voices; the next ones wait their turn.
- A voice is downloaded over several connections at once, and an interrupted download resumes where it stopped.
- When a voice needs language data that is not installed, as the bilingual voices do, it is downloaded with it.
- Each file is checked after download, and free storage is checked before installing. If there is not enough storage, the app tells you about how much is needed.

### Voice packages in the voice list

Each Cadence, Mixer TTS and Phonon package appears in the voice list of its language as a single row with its name and state (**Downloaded** or **Not downloaded**). The Tiny Voca packages are kept in the **Tiny Voca voices** row; tap it to see the packages of the language. Then tap a package to see its details:

- The package's description, size and state.
- The **Download the package** button, which becomes **Delete the package** once it is downloaded. While it downloads there are two buttons: **Download in background** and **Cancel download**. In the background, a notification shows the name of the package, its progress and a cancel button.
- **Export the package**, once it is downloaded.
- **Voices**, with their number, each with a button that plays its sample. The Cadence and Mixer TTS samples are part of the app, so they work offline; the Phonon and Tiny Voca samples need the internet.

The package's actions are also available by long-pressing its row, or from your screen reader's actions. When you delete a package whose voice is in use, Fasih goes back to its default voice.

### Importing and exporting voices

From the options menu of the languages screen:

- **Import a voice pack:** imports many kinds of voice packs: the app's own packs, official voices, NVDA add-ons and packs from the training tools. You can also open an NVDA add-on file with the app directly from your file manager.
  - The app reads the pack's index at once, lists the voices in it for you to choose from, and unpacks only what you chose.
  - It shows real progress, with a line that says what is happening now.
  - It works out the storage needed before it starts.
  - If a voice needs a language that is not installed and the pack contains it, it is installed offline; otherwise its data is downloaded.
  - If you already have the voice, it asks whether to replace it; if you have it with the same version and quality, it asks you to delete it first.
  - It recognizes the quality of the imported voice, and a message such as "The Arabic voice "Zayd" was imported in Premium quality" appears.
- **Export all voices.**
- **Create a voice pack:** you choose its voices yourself, with a **Select all** button.
- **Export a single voice** from its options, as above.

When exporting, the app first asks: **Save to device**, where you choose the place and name and the file is written directly, or **Share**.

### Importing data

**Import data**, in the options menu of the main screen, imports any file that Fasih supports: a backup, a voice pack, a Phonon voice, an NVDA add-on, a pronunciation rules file or a dictionary file. Pick the file, and the app recognizes its kind by itself and opens it in the right place. You can also open any of these files with Fasih directly from your file manager.

### Deleting the last Arabic voice

The only installed Arabic voice cannot be deleted, because the engine needs at least one Arabic voice. A bilingual voice also needs an Arabic voice that is not bilingual installed with it.

---

## 5. Settings

Open **Settings** from the options menu. At the top is the **Go to Text-to-Speech settings** button, followed by the settings sections:

- **General Settings**, named **Primary Voice Settings** when the secondary voice has separate settings.
- **Secondary Voice Settings:** shown when **Use separate settings for secondary voice** is on.
- **Voice settings:** shown when **Use independent settings for each voice** is on.
- **Voice customization.**
- **Text Preprocessing and Diacritization Settings.**
- **Voice networks.**
- **Backup and restore.**

All settings apply as soon as you change them, without a restart.

### General Settings

If you turn on **Use separate settings for secondary voice**, this section is renamed **Primary Voice Settings** and applies to the Arabic voice only.

- **Allow screen readers to control speech rate and pitch** (on by default): your screen reader controls the speed and pitch of speech. While it is on, the speed and pitch sliders are hidden here.
- **Speed** and **Pitch:** shown when the previous option is off.
- **Double the speech rate:** appears after the speed slider, and multiplies the speed by 2.5, for those who need speech faster than the slider allows.
- **Volume.**
- **High-pass filter:** reduces the boominess of voices to make them clearer and more consistent with other engines. Raise the slider to turn it on, and set it to 0 to turn it off (0 by default). Set too high, it can reduce the quality of some voices.
- **Advanced settings:** depend on the kind of the selected voice, and are not shown for a voice that has none. If the primary and the secondary voice have settings of different kinds, the app asks which voice's settings you want.
  - **Fasih Compact voices:**
    - **Clarity.**
    - **Breathiness:** Natural (recommended), Less, Low or Very low.
    - **Modulation postfilter:** restores part of the voice's natural movement, so it sounds livelier and less muffled. Turn it off to hear the voices as trained.
    - **Consonant sound repair:** only for the voices that include it. It reduces the breathy bursts on letters such as ق ط ش, and can make the voice sound slightly muffled.
  - **Premium voices,** each voice with its own choice:
    - **Voice improvements** (on by default): choose the pieces of sound more precisely, join them more smoothly and correct how some letters are said.
    - **Phrase intonation** (off by default): the voice rises at the end of a question and falls at the end of a sentence. When off, the reading is steadier and keeps the melody of the recordings.
    - **Prepare the whole sentence before speaking it** (off by default): speech of a long sentence starts a moment later, but it does not break in the middle on slower phones.
  - **Neural voices,** each voice showing what suits it:
    - **Noise reduction:** removes the faint hiss from the Khaled, Linda and Mixer TTS voices. High values can make the voice a little less clear.
    - **Top speed of the model itself:** for the Khaled, Linda and Mixer TTS voices, from 1.0 to 2.0 (1.5 by default). Up to this speed the model itself speaks faster; beyond it, its sound is sped up without changing the pitch.
    - **Prepare the whole sentence before speaking it** (off by default): as in Premium voices. It is not shown for Tiny Voca voices, because they always prepare the whole sentence.
    - **Liveliness of the voice:** for Tiny Voca voices, how much the voice rises and falls. 100 is as its author made it; lower is calmer, higher is livelier.
    - **Read in the dialect** (on by default): for the dialect voices of Tiny Voca. When off, they read the text as Standard Arabic.
    - **Where the dialect's vowels come from:** shown while the previous option is on, and decides the vowels of the words you did not vowel yourself: the dialect's own words (default), the dialect's own words then Fasih's diacritizer, or Fasih's diacritizer only.
    - **Take the vowels from:** for the Arabic Phonon voices, decides the vowels of the words you did not vowel yourself: Fasih's diacritizer (default) or the voice itself.
    - **Read English with the same voice** (on by default): for the bilingual Arabic voices of Tiny Voca. When off, the secondary voice reads English.
- **Use bilingual speech (experimental)** (on by default): see [Mixed text](#7-mixed-text-and-other-languages).
- **Use separate settings for secondary voice:** gives the secondary voice its own settings.
- **Use independent settings for each voice:** gives every installed voice its own settings, in **Voice settings**. It cannot be on together with the previous option: turning one on turns the other off. While it is on, the settings each voice now has of its own are hidden here: allowing screen readers to control speech rate and pitch, speed, pitch, volume, the high-pass filter, advanced settings, 48 kHz output and volume amplification.
- **Output voices at 48 kHz:** may not work on some devices.
- **Amplify volume:** makes the voice louder, and may reduce quality.
- **Longest piece of a sentence (characters, 0 for no limit)** (400 by default): a sentence longer than this is read in parts, split at a punctuation mark or a space. This also applies to **Convert text to audio**.
- **Check for updates automatically** (on by default).
- **Stop battery optimization:** press it if Fasih suddenly stops speaking, because some devices restrict apps running in the background. It opens the system window to turn battery optimization off for Fasih, or tells you "Battery optimization is already off.".

### Secondary Voice Settings

This section appears when **Use separate settings for secondary voice** is on. It gives the secondary voice its own settings: allowing screen readers to control speech rate and pitch, speed and its doubling, pitch, volume, the high-pass filter, the punctuation level, advanced settings, 48 kHz output and volume amplification.

### Voice settings

This section appears when **Use independent settings for each voice** is on, and lists the installed voices. Tap a voice to open its screen, with the settings of that voice alone, worded for it:

- Allowing screen readers to control speech rate and pitch, speed and its doubling, pitch and volume.
- The high-pass filter and the punctuation level.
- **Advanced settings**, if the voice has any, as in [General Settings](#general-settings).
- **Output this voice at 48 kHz**, and volume amplification.
- A **Listen to sample** button, to hear the effect of what you changed.

### Voice customization

This screen sets which voice reads each kind of text:

- **Preferred voice for reading numbers:** **Read according to text context** (default), or any installed voice you choose to always read numbers.
- **Preferred voice for reading emojis:** shown while **Read emojis using the TTS engine** is on. **In the device language** (default), or any installed voice you choose, which reads them in its own language. For it to work, set your screen reader to pass emojis to the engine instead of reading them from its own dictionaries.
- **Preferred voice for reading symbols and punctuation:** **Read according to text context** (default), **Primary voice** or **Secondary voice**. It is shown when a secondary voice reads text in other languages beside the primary voice.
- **Voices for other letters:** an option for each of the Cyrillic, Devanagari, Korean, Japanese, Georgian, Greek, Sinhala and Chinese letters, such as **Preferred voice for reading Cyrillic letters**. The option appears once a voice that reads these letters is installed and the secondary voice does not read them. It lists the installed voices that read them, and **None** if you want no voice for them.

### Text Preprocessing and Diacritization Settings

This screen controls what is done to the text before it is spoken:

- **Automatically diacritize Arabic text before speech** (on by default).
- **Select Diacritization Model:** shown when diacritization is on.
  - **Rawi** (the default): the Rawi model by TigreGotico, running directly inside the app without external libraries.
  - **Barq (fastest):** Planet Blind Tech's model, faster and lighter.
  - **Rawi + Barq (most accurate):** combines both models.
  - If Rawi cannot run, Barq takes its place, and if Barq cannot run, Rawi takes its place; the error report appears with its send buttons (see [Frequently asked questions](#11-frequently-asked-questions-and-troubleshooting)).
- **Diacritize short texts with Barq:** shown with Rawi or Rawi + Barq. Text of fewer than eight words, such as list items and buttons, is diacritized by Barq, which is more accurate than Rawi there.
- **Punctuation level:** None, Some (default), Most or All. See the details in [Reading Arabic text](#punctuation-and-symbols). It is hidden while **Use independent settings for each voice** is on, because each voice then has its own level; the secondary voice also has its own level in its separate settings.
- **Read emojis using the TTS engine** (on by default): the engine reads emojis by their names, from its own dictionaries and the dictionaries built into the voices. To stop them being read completely, turn this option off and turn emoji reading off in your screen reader's settings too.
- **Use custom pronunciation rules** (off by default): when off, Fasih reads with the basic rules, and your changes are kept. When on, a **Customize pronunciation rules** button appears under it.

### Customize pronunciation rules

A screen opened from the **Customize pronunciation rules** button, for the details of reading. It has six sections; open a section to see its rules. Each rule has a short example under it that shows its effect.

**Pauses, joining and case endings:**

- **Sukoon on the last word at a pause** (on): as in "جاء الولدْ" instead of "جاء الولدُ", at the end of a sentence.
- **Short automatic pauses in long sentences** (on): pauses briefly where readers usually do in a long sentence without punctuation.
- **Automatic pauses:** Few, Normal (default) or Many.
- **Drop hamzat al-wasl when words are joined** (on): as in "وَسْتَمِعْ" instead of "وَ اِسْتَمِعْ". When off, the hamza is pronounced at the start of every word.
- **Merge letters when words are joined (idgham)** (on): as in «أردت», «أن لا» and «من ما» as people say them, and the idgham written in the Uthmani script.
- **Word endings in the middle of a sentence:** Full (default) as in "وصلَ طالبٌ إلى المدرسةِ مبكرًا", Light as in "وصلَ طالبْ إلى المدرسةِ مبكرًا", or Sukoon as in "وصلْ طالبْ إلى المدرسة مبكرًا".
- **Proofreading: read the harakat exactly as written** (off): for checking a vowelled text, such as a lesson, a poem or the Qur'an: none of the harakat you wrote is changed and no pausal ending is applied; the mushaf's pause signs become pauses, and a verse number is read apart.

**Punctuation marks and pause lengths:** one row per mark, stating what happens at it and the length of the pause, as in "Comma (، ,): Pause with sukoon for 200 ms". The marks are: comma, period, question mark, exclamation mark, semicolon, colon, ellipsis, dash, bracket or quotation mark, end of a line, end of a paragraph, and list number. When you tap a mark:

- **What happens at this mark?**: Pause with sukoon, Pause and keep the vowel, or Join without pausing. If you turn off **Sukoon on the last word at a pause**, two choices remain: Pause, or Join without pausing.
- **Pause length:** from a list of lengths in milliseconds, which names the mark's default length, or **Custom** to type a length from 10 to 5000 ms. The length is not shown if you choose to join.
- The end of a paragraph and the list number have only a pause length.

**Dates and durations:**

- **Read dates in words** (on): as in "السابع من ديسمبر ألفين وستة وعشرين" instead of "7/12/2026".
- **Read US dates (month first) when unambiguous** (on): as in "الحادي والثلاثون من ديسمبر..." instead of "12/31/2025".
- **Read duration abbreviations (س، د، ث)** (on): as in "خمس ساعات وثلاثون دقيقة" instead of "5 س 30 د".
- **Add the Hijri date after a date** (off): as in "the fifth of March ... corresponding to the fifth of Ramadan 1447 AH", on Android 7 and later.
- **Names of the Gregorian months:** as written (default), the Arabic names such as «نيسان», or the English names such as «إبريل».
- **Time reading:** Literal (default) or Natural.

**Numbers and counted nouns:**

- **Numbers take the case of their place in the sentence** (on): as in "دفعت مئتين وخمسين" instead of "دفعت مئتان وخمسون".
- **Read 1 and 2 with the counted noun as singular and dual** (on): as in "رسالة واحدة، رسالتان" instead of "واحد رسالة، اثنان رسالة".
- **Accusative counted noun after 11 to 99** (on): as in "خمسون دولارًا" instead of "خمسون دولار"; this also applies to currencies and units.
- **Read the minus sign before a number** (on): as in "سالب خمسة" when "-5" is written.
- **Read a dash between two numbers as "to"** (on): as in "خمسة إلى عشرة" when "5-10" is written.
- **Read Roman numerals after words** (on): as in "الفصل الرابع" instead of "الفصل IV".
- **Read verification codes digit by digit** (on): as in "أربعة، ثمانية، اثنان، تسعة" when "رمز التحقق 4829" is written.
- **Reading of ordinary numbers:** As sent by the screen reader (default), Digit by digit, Digit by digit for numbers of four digits or more, or In pairs. Dates, times, percentages and amounts of money are read as usual.
- **Reading of phone and account numbers:** Digit by digit (default), In pairs, Following the number's grouping, or As sent by the screen reader.

**Symbols, units and abbreviations** (all on):

- **Read Latin currency codes (USD, EUR):** as in "مئة دولار أمريكي" when "100 USD" is written.
- **Read temperature symbols (°C, °F):** as in "ثلاثون درجة مئوية" when "30°C" is written.
- **Read abbreviated units (كم، كغ، ج.ب):** as in "خمسة كيلومترات" instead of "خمسة كم".
- **Read page and part abbreviations (ص، ج):** as in "الجزء الثاني صفحة خمسة" when "ج 2 ص 5" is written.
- **Read abbreviated titles (د.، م.، أ.):** as in "دكتور أحمد" instead of "د. أحمد".
- **Read list letters by their names:** as in "ألف، المقدمة" when "أ) المقدمة" is written.
- **Read decorated letters:** as in reading "𝐇𝐞𝐥𝐥𝐨" as "Hello". When off, decorated text is skipped.
- **Read honorific signs in full (ﷺ, (ص), (رض)):** as in "صلى الله عليه وسلم" for ﷺ.
- **Announce text in other languages:** as in saying "text in another language" for Russian or Chinese text no voice can read. When off, such text is skipped.

**Qur'anic marks** (all off):

- **Read the names of Qur'anic pause marks.**
- **Pause at Qur'anic pause marks:** pauses as at a comma, except at the "no stop" and "linked stop" marks.
- **Treat marks attached to a word like separate ones:** when off, an attached mark keeps the Uthmani rule: its name is not read, and there is a pause only at "pausing preferred is joining", "pausing permitted" and "pausing required".
- **Read the quarter-hizb and prostration signs.**

From the **More options** menu of this screen:

- **Export rules:** saves your rules to a file.
- **Import rules:** reads a rules file you exported earlier, and refuses a file that is not valid.
- **Restore defaults:** returns all the pronunciation rules to their defaults, after you confirm.

### Voice networks

A neural network trains on the characteristics of each Premium voice from its original recordings, so it joins the voice's pieces better and brings its reading closer to the original speaker.

- The screen lists the downloaded Premium voices, each with a switch. If you have no Premium voice, the message "No Premium voices are downloaded." appears.
- When you turn a switch on for the first time, training starts, and a "Training the neural network for..." window shows the percentage, with **Train in the background** and **Cancel**. Training takes from a few minutes to half an hour, depending on the phone; in the background its progress is shown in a notification that names the voice, and the voice's row says **Training** with the percentage.
- One voice is trained at a time.
- After training, the network is kept with the voice, taking up to about 25 MB, and can then be turned on and off at any time, without waiting.

### Backup and restore

A section of the settings with three options:

- **Create a backup:** choose what to include: settings, the dictionary, custom pronunciation rules, and voices (an option that shows their number and opens a window for choosing the voices). Settings, dictionary and rules are selected beforehand; voices are not, so the file does not grow unintentionally. After **Create** you choose **Save to device** or **Share**. The file is an archive named "Fasih Backup" with the date; its voices are arranged like voice packs, so you can also import it from the voices screen if you want its voices only.
- **Restore a backup:** pick the file and only what it contains is listed, all selected. Settings and the dictionary become identical to the backup, pronunciation rules are restored as they were, and the voices you choose from it are restored, then the voices chosen in the backup are selected again. If the file is an ordinary voice pack, its voices are restored with the same steps; if it is neither, "This file is not compatible." is shown.
- **Restore default settings:** choose what to reset: settings, the dictionary (deletes your entries and restores the default dictionary) or custom pronunciation rules. Nothing is selected beforehand, and the **Reset** button stays disabled until you select something. Installed voices are not affected.

After restoring or resetting, the new values apply at once, without a restart.

---

## 6. Reading Arabic text

### The principle

Fasih reads what you wrote. It expands numbers, symbols and known abbreviations, but never corrects your words. For example, «2 ساعة» is read exactly as written.

It reads Arabic text as the Fasih add-on for NVDA reads it, with the basic rules described in this section. You can change them in [Customize pronunciation rules](#customize-pronunciation-rules).

### Diacritization

- Text is diacritized automatically before it is spoken, and any harakat you typed yourself are kept.
- If a word is diacritized wrongly, type its harakat yourself, or add it to the [pronunciation dictionary](#8-pronunciation-dictionary).
- A single word without context is harder to diacritize than a full sentence.
- The word Allah is pronounced with its correct long vowel, its diacritization is corrected when the model drops its shadda or long vowel, and it joins the word before it as it is said («مِنَ اللَّه»، «عَلَى اللَّه»). Premium voices take its heavy lam and long vowel only from their own recordings of the word.
- Words written in the Uthmani spelling are read correctly, such as «مُوسَىٰ», «الصَّلَوٰة», «فِى» and «هِىَ».

### Pauses, joining and hamza

- The end of a sentence is read with sukoon at a pause, and a word written with ta marbuta ends in the vowel before it, without an audible h, as in «مدرسة» and «رسالة».
- Short pauses are added in long sentences without punctuation, where readers usually pause.
- Hamzat al-wasl is dropped when words are joined and after the article's lam («الِاسْتِخْدَام»), and is read correctly after two prefix letters («ووالله»، «فبالله»), while «وَالِد», «بَالِغ», «لِذَلِكَ» and «لِهَذَا» keep their long vowel.
- Tanween is pronounced, and joined names such as «عبدالله» and «وعبدالرحمن» are read apart.
- Questions ending in «؟» are read with a rising tone by the Fasih Arabic voices.

### Numbers, dates, times and currencies

- Numbers, dates, times, currencies and percentages are read in Arabic.
- Decimals are read with «فاصلة»; version numbers such as 2.5.1 keep «نقطة».
- Data units such as ك.ب، م.ب، غ.ب and ت.ب are read in full.
- Durations such as «3 س 16 د 27 ث» and «03:16:27» are read as hours, minutes and seconds.
- Number words from 3 upwards agree in gender with the noun after them: «3 ساعات» is read «ثلاث ساعات».
- Numbers with counted nouns: «2 رسالتان» without repeating the dual, «1 رسالة واحدة» without repeating «واحدة», and the accusative noun after the numbers 11 to 99.
- A number takes the case of its place in the sentence: «دفعت 250» is read «دفعت مئتين وخمسين».
- Verification codes are read digit by digit, as in «رمز التحقق 4829».
- Hijri dates written in numbers are read with the names of their months, as in «15/3/1446هـ».
- Arithmetic such as «1+1=2», dates with a dash or slash, after «و» and with the year first, percentages with % and ٪ before or after the number, temperatures in °C, Roman numerals after words («الفصل IV»), currency codes such as USD, SAR and JD, negative numbers and ranges are read correctly.
- Ready-made fractions are read in words («3½» ثلاثة ونصف), superscript numbers as powers («10²» عشرة أُس اثنان), units such as م² وكم² وسم³ by their names, and «كم/س» as «في الساعة».
- Abbreviated titles such as «أ.» «د.» «م.» and the data unit «ج.ب» are read at every punctuation level: «أ. محمد» as أستاذ محمد, and «2 ج.ب» as اثنان غيغابايت.
- Known abbreviations are read in full, such as «ج.م.ع» and «سنة 11 هـ», and others such as «ش.ق.ز» by the names of their letters.
- The time is read literally; you can choose the natural reading in **Time reading** in the pronunciation rules.

### Phone numbers

Phone numbers are read digit by digit; you can choose another way in **Reading of phone and account numbers** in the pronunciation rules: in pairs, following the number's grouping, or as sent by the screen reader.

### Lone letters

Any Arabic letter that stands alone is read by its name, just as when exploring the keyboard. This includes what screen readers send while typing and deleting, such as «ل، تمّ حذف», which is read «لام، تمّ حذف».

The letter is left as written in these cases, so that normal text is not affected:

- **The conjunctions «و» and «ف» before a word:** «أحمد و محمد».
- **A letter next to a number:** «2024 م»، «10 ص»، «3 س 16 د».
- **Abbreviations with a dot:** «د. محمد»، «ق.م»، «ص.ب».
- **Prefixes written with tatweel before their word:** «لـ أحمد».
- **A letter with a diacritic:** «لَ».

### Punctuation and symbols

What is read of the symbols depends on the **Punctuation level** setting:

- **None:** no symbol is named, and a mention (@) or hashtag (#) is read as its word only.
- **Some (default):** symbols such as # @ & * + = / are named; punctuation only pauses.
- **Most:** brackets, quotation marks and dashes are named too.
- **All:** sentence punctuation is named as well, and still pauses.

At every level:

- URLs, e-mail addresses, phone numbers, and symbols between digits (dates, times, arithmetic) are left to their own readers.
- A symbol attached to a word is read in the language of that word: «@ahmed» in English, «#رمضان_كريم» in Arabic.
- Other symbols are read in the language of the text around them: «Rawi + Barq» is read "Rawi plus Barq" by the English voice. With no text around them, as with a key you press, they are read in the device language. You can change this in [Voice customization](#voice-customization).
- A symbol that is the whole message is always read by its name, such as the ellipsis «...».

The length of the pause at each mark, and whether Fasih pauses or joins there, are set in **Punctuation marks and pause lengths** in the pronunciation rules.

### Emojis

Emojis are read by their names (about 4,000) in the device language, or in the language of the voice you choose for them in [Voice customization](#voice-customization), when **Read emojis using the TTS engine** is on. Your screen reader must pass them to the engine as they are, rather than converting them to descriptions itself.

### Decorated text and invisible characters

- Names and text written in decorated Unicode letters are read as normal text.
- Invisible characters (direction marks, the zero-width non-joiner, the zero-width space...) are removed inside text, and read by their names when they stand alone.

### The built-in dictionary

Fasih comes with a built-in pronunciation dictionary that corrects common words and names. You can add your own words in the [pronunciation dictionary](#8-pronunciation-dictionary), and edit, turn off or restore the built-in entries in the [Default dictionary](#default-dictionary).

---

## 7. Mixed text and other languages

### Bilingual reading

When **Use bilingual speech** is on, text is split by script:

- The Arabic voice reads the Arabic part.
- The secondary voice reads the Latin part.
- Speech moves between them within the same sentence, without a pause.

The secondary voice is BDL by default; you can choose any installed voice from **Select Secondary Voice** on the main screen.

### Other scripts

Text in letters that neither the primary nor the secondary voice reads, such as Cyrillic or Korean, is read by another installed voice of its language. Choose that voice in [Voice customization](#voice-customization). If no voice can read it, Fasih announces "text in another language".

### Bilingual voices

If the primary voice is bilingual (Bassam, Ahmed or Riad, or one of the bilingual Tiny Voca voices), it reads Arabic and English itself, so the secondary voice is not used, and its selection and settings are hidden. See [Bilingual voices](#bilingual-voices) in the Voices section.

### Numbers next to Latin text

- A number just before a Latin word goes with it to the secondary voice, as in «5 PM» and «1.4 GB».
- Other numbers are read in the language of the text around them.
- You can change this in **Preferred voice for reading numbers** in [Voice customization](#voice-customization).

### Language rules for English, French, Spanish and Brazilian Portuguese

Voices of these languages read correctly what their own engines drop, spell out or misread:

- Units, currencies, percentages, durations, times and dates.
- Ordinals, decimals and large numbers.
- Titles and common abbreviations, such as Dr., Mr., Sr., M., Mme and etc.
- Arithmetic signs.
- In English: ordinals such as 21st, and short day and month names such as Mon, 5 Jan and Mon-Fri.
- In French: words linked as French speakers do, such as les amis, and words with two readings, such as je lis and un lis.

Voices of other languages read numbers and abbreviations the way their RHVoice or neural voices do.

### Automatic language-switching apps

When another app asks for a non-Arabic voice, as automatic language switchers do, that voice reads the whole text with its own processing, and your dictionary still applies.

And when an app asks Fasih for a particular voice, that app alone reads with it, without changing the voice of your screen reader or of other apps.

### Compatibility with screen readers

- Fasih accepts requests in any language, so screen readers do not reject it whatever the phone's language.
- Each installed voice is listed once, under its own language.

---

## 8. Pronunciation dictionary

Open **Dictionary** from the options menu to set how any word or phrase is pronounced.

### Adding an entry

1. Press **Add**.
2. Choose the kind of entry in **What do you want to add?**:
   - **Replace one word with another.**
   - **Regular expression (regex):** an advanced search pattern.
   - **Do not pronounce:** a text that is never spoken.
3. In **Original phrase**, type the word or phrase as it is written; or **Pattern** for a regular expression; or **The text that will never be pronounced**.
4. In **Replacement**, type how it should be pronounced. This field is not there for **Do not pronounce**.
5. Save.

An entry is not accepted if a field is empty, if the replacement is the same as the original phrase, or if the original phrase is already in the dictionary.

### Regular expressions

- The pattern is a search pattern, matched exactly as you wrote it, diacritics included.
- In the replacement, ‎$1‎ inserts what the pattern's first group captured, and an empty replacement removes the match.
- The pattern is checked before it is saved, and refused if it is not valid, if it could make reading very slow, or if the replacement uses a group that the pattern does not have.
- In the list, the entry shows "Pattern:" before the pattern, "(removed)" when its replacement is empty, and "Not pronounced" for do-not-pronounce entries.

### How the dictionary matches text

- **Matching:** an entry matches whole words only, never part of a longer word. Latin entries ignore letter case.
- **An original phrase written without diacritics:** matches the word however it is diacritized in the text, or stretched with tatweel.
- **An original phrase written with diacritics:** matches only that exact diacritization.
- **A diacritized replacement:** is spoken exactly as you wrote it.
- **A replacement without diacritics:** is diacritized like the rest of the text.

Tip: diacritize the replacement as much as you need to get the pronunciation you want.

### Managing the dictionary

- **Search:** search your entries with **Search…**. The search does not depend on diacritics and hamzas: a search for «احمد» finds «أَحْمَد».
- **Edit and delete:** each entry has **Edit** and **Delete**.
- **Delete All:** deletes all entries after confirmation.
- **Export Dictionary:** saves your dictionary to a file, to keep a copy or move it to another phone.
- **Import Dictionary:** adds the entries of a previously exported dictionary file.
- **Default dictionary:** opens the built-in dictionary, as in the next section.

### Default dictionary

**Default dictionary**, in the dictionary's options menu, shows the entries of the dictionary built into Fasih, and lets you change them without touching your own words:

- **Search…:** to search the entries.
- **For each entry**, by long-pressing it or from your screen reader's actions: **Edit**, **Turn off** so that it is not applied, and **Restore original** if you edited or turned it off. The entry shows its state: "edited" or "off".
- **Restore default dictionary:** returns every entry you edited or turned off to its original, after you confirm.

---

## 9. App tools

Two tools in the options menu use Fasih's own engine, outside your screen reader.

### Diacritize Arabic text

1. Open **Diacritize Arabic text** from the options menu.
2. Type or paste the text in **Enter text to diacritize**, or press **Import a text file** to choose a text file or a Word file. The file's name is shown, and **Remove file** takes you back to typing.
3. Choose in **Select diacritization type**:
   - **Full diacritization.**
   - **Partial diacritization:** keeps the harakat you wrote.
   - **Diacritize word endings.**
   - **Sukoon on word endings.**
4. Choose in **Select Diacritization Model**: Rawi + Barq (most accurate, the default on this screen), Rawi, or Barq (fastest).
5. Press **Diacritize**. The button works only when there is an Arabic word, and "Diacritizing the text" is shown while it works.

The result appears in **Text diacritized** (or **File diacritized**) with **Copy** and **Share**; large files are shared as a text file. The type and model are kept for this screen alone, and do not change the reading settings.

### Convert text to audio

Fasih reads the text with its voices and settings and saves it as an audio file where you choose.

1. Open **Convert text to audio** from the options menu.
2. Type the text in **Enter text to convert**, or press **Import file**. Supported files: plain text, Word (.docx), OpenDocument (.odt), EPUB, FictionBook (.fb2), web pages, Markdown and RTF.
   - Footnotes, comments and text deleted under tracked changes are not read.
   - PDF files and old Word files (.doc) are not accepted: save them as text or .docx first.
   - The file's name is shown, and you can **Remove file**.
3. Choose the **File format**: MP3 (the default), M4A, WAV or Opus.
4. Choose **Pause between sentences** and **Pause between paragraphs**: **As the voice pauses when it speaks**, or a length from 100 milliseconds to 3 seconds. The default is the voice's own pause between sentences, and 600 milliseconds between paragraphs.
5. Turn on **Convert with independent settings** if you want settings for converting that do not change the reading settings: speed and its doubling, pitch, volume, 48 kHz output and the high-pass filter.
6. Press **Convert**. The button does nothing while the box is empty.

While converting:

- The button shows **Converting** with the percentage, and you can use **Convert in the background**, with a progress notification and a cancel button.
- The app asks once to turn off battery optimization, so that it can finish in the background.
- If a piece of the text fails, the app tries again and then splits it, and lists anything that still cannot be converted in a report.

When it finishes, the **Conversion complete** page opens, with the **Audio clip duration** in words, such as "12 minutes, 58 seconds", and **Play** (**Pause** while playing), **Save** and **Share**. The default file name is "Fasih audio". The format, pauses and independent settings are kept between uses.

---

## 10. Updates

Updates come from the place you installed the app from:

- **Google Play version:** updated from Google Play.
- **GitHub version:** updated from inside the app, or by downloading the new version from the [Releases page](https://github.com/PlanetBlindTech/Fasih-Android/releases).

The steps below are for the GitHub version.

### Automatic checks

When **Check for updates automatically** is on, the app looks for a new version once a day when it is opened. If it finds one, a **New update available** window shows the version number and "What's new:", with three buttons:

- **Download update.**
- **Cancel:** reminds you next time.
- **Ignore this update:** never reminds you of this version again.

### Manual checks

Choose **Check for updates** from the options menu. If you have the latest version, the message "You are using the latest version." appears; otherwise the update window appears with two buttons: **Download update** and **Cancel**.

### Installation

- A **Downloading update** window shows the percentage and a **Cancel** button.
- After the download, the file's size and SHA-256 checksum are verified.
- The app then opens the system package installer directly.
- The first time, Android may ask you to allow the app to install updates.

---

## 11. Frequently asked questions and troubleshooting

**I have a question or a problem that is not covered here.**
Message us on the [technical support account on Telegram](https://t.me/PlanetBlindTech).

**A word is pronounced wrongly. What can I do?**
Type its harakat yourself, or add it to the pronunciation dictionary with a diacritized replacement.

**My screen reader does not change the speech rate.**
Make sure **Allow screen readers to control speech rate and pitch** is on in General Settings, or in the voice's own settings if you use independent settings for each voice.

**Emojis are not read, are read twice, or in another language.**
Turn on **Read emojis using the TTS engine** in Text Preprocessing and Diacritization Settings, and set your screen reader to pass emojis to the engine instead of reading them from its own dictionaries.

**English text is read by the Arabic voice.**
Make sure **Use bilingual speech** is on, and that an installed secondary voice is selected on the main screen. Or choose a bilingual primary voice.

**I cannot find Select Secondary Voice on the main screen.**
Your primary voice is bilingual, so it reads English itself. Choose another Arabic voice if you want a secondary voice.

**A Premium voice is slow on its first sentence.**
This is normal the first time it is loaded, because of its large size. After that it responds quickly.

**Speech breaks in the middle of long sentences.**
Turn on **Prepare the whole sentence before speaking it** in the voice's **Advanced settings**, if it is a Premium or a neural voice. If a neural voice still breaks, choose a lighter one, such as a Tiny Voca or Compact voice.

**Fasih suddenly stops speaking.**
Press **Stop battery optimization** in General Settings, and turn optimization off for Fasih.

**The window "An error occurred in the Rawi diacritization model" or "An error occurred in the Barq diacritization model" appeared.**
One of the two models could not run on your phone, so the other took its place without stopping diacritization: either by switching to it, or for the time being until the first model works. The error report has been copied to the clipboard: send it to us with one of the window's buttons so we can fix it.

**Converting text to audio fails or stops midway.**
Use **Convert in the background** and turn off battery optimization for Fasih. If an error appears, copy its report and send it to us.

**"This file could not be read." in Convert text to audio.**
The file is not in a supported format, such as PDF and old Word (.doc) files, or it has no text. Save it as text or .docx and try again.

**I hear no sound, or distortion, after turning on 48 kHz output.**
Turn off **Output voices at 48 kHz**. This option may not work on some devices.

**The voice sounds distorted or harsh.**
Turn off **Amplify volume**, or lower the **High-pass filter**.

**I cannot delete an Arabic voice.**
The only installed Arabic voice cannot be deleted. Download another Arabic voice first, then delete it.

**A voice failed to install for lack of storage.**
Free the storage the app mentions, then try again.

**The window "An error occurred in the Fasih app" appeared.**
An error happened and the app recorded it and copied its report to the clipboard. Send it to us so we can fix it, with one of two buttons; both write the report for you:
- **Send by email:** opens your email app with the message ready.
- **Support on Telegram:** opens a chat with the support account with the message already written.

In both cases you press send yourself, and you can write at the start of the message what you were doing when the error happened. If the report is longer than one message, paste the rest from the clipboard. If the error happens while you are in another app, a notification with the same title appears, and tapping it opens the window. The window appears only once for each error.

---

## 12. Known limits

- **Diacritization can be wrong,** most often on a single word read without context, as when moving word by word.
- **Bilingual reading with two separate voices is still experimental.** The bilingual voices, such as Bassam, Ahmed and Riad, read both languages themselves.
- **Premium voices are large,** and can take a moment to start speaking the first time they are loaded.
- **Neural voices may be slow on weaker devices,** above all the Phonon packages at high speeds.
- **Cadence voices are light at the cost of quality.**
- **Some sound options don't suit every voice:** 48 kHz output may not work on some devices, and volume amplification may reduce quality.
- **Advanced settings depend on the kind of voice,** and the standard RHVoice voices and the Cadence voices have none. Consonant sound repair is only for the voices that include it.
- **Language rules cover only English, French, Spanish and Brazilian Portuguese.**
- **Convert text to audio does not read PDF files or old Word files (.doc).**

---

## 13. Credits and contact

### Credits

- **[Riad Assoum](https://github.com/riadassoum):** developer of the Fasih project, who made its voices, its Arabic language rules and its engine changes, and released them as open source.
- **[Olga Yakovleva](https://github.com/Olga-Yakovleva) and the contributors to [RHVoice](https://github.com/RHVoice/RHVoice):** the engine Fasih is built on.
- **[Jarbas](https://github.com/JarbasAl) of [TigreGotico](https://huggingface.co/TigreGotico):** for the Rawi diacritization model.
- **[mush42](https://github.com/mush42):** for making [mantoq](https://github.com/mush42/mantoq) available, from which the phoneme set that Zayd's Arabic rules rely on is taken.
- **The Jumping Fridge team:** for the [Cadence Pulse](https://github.com/notex29/cadence-pulse-android-sdk) engine and its voices, and for allowing us to use them in Fasih.
- **[nipponjo](https://github.com/nipponjo):** for the Arabic [Mixer TTS](https://github.com/nipponjo/tts_arabic) voices and the neural voice Linda.
- **[Gradium](https://gradium.ai):** for the Phonon models and voices, and [OnjLouis](https://github.com/OnjLouis/phononNVDA) for their language packs.
- **[n4ze3m](https://github.com/n4ze3m/tiny-voca):** for the Tiny Voca architecture, and the authors of the models built on it, named in the description of each package.
- **Mr. Aseel Bashir:** for allowing us to use his voice to train the Aseel voice.
- **The app's testers:** for trying it on many phones and Android versions.

### Contact us

From the **About** screen, or directly:

- [The app's repository on GitHub](https://github.com/PlanetBlindTech/Fasih-Android)
- [Our YouTube channel](https://youtube.com/@planetblindtech?si=PLR4cp13TihMeBNH)
- [Our Telegram channel](https://t.me/mohammad_loay222)
- [Technical support account on Telegram](https://t.me/PlanetBlindTech): for any question or problem with the app.
- [Email](mailto:planetblindtec@gmail.com)

If you would like to contribute to the project, with code, translations, pronunciation fixes or anything else, see the [contribution guide](../../CONTRIBUTING.md).
