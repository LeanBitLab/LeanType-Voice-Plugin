# Voice Models for LeanType Voice Plugin

The LeanType Offline Voice Plugin runs two kinds of models on the device: [TinyASR](https://github.com/dkaraush/tinyasr) packs (`.tzf` or `.tzf.gz`) and, with [whisper.cpp](https://github.com/ggerganov/whisper.cpp), any quantized Whisper model in GGML format (`.bin`). Only one model is in memory at a time.

---

## TinyASR Models (Default)

Small, fast and accurate for the languages they contain. **They need [LeanType v4.4.7-beta5](https://github.com/LeanBitLab/LeanType/releases/tag/beta-447-5) or newer** with the latest voice plugin, and about 85 to 100 MB of memory. They don't detect the language: with **Auto-detect**, LeanType uses the keyboard language. You can install several packs: dictation uses the one that has the keyboard language.

| Languages | File Size | Direct Download |
| :--- | :---: | :--- |
| Amharic | 35 MB | [am.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/am.tzf.gz) |
| Arabic | 30 MB | [ar.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/ar.tzf.gz) |
| Belarusian | 35 MB | [be.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/be.tzf.gz) |
| Bengali | 34 MB | [bn.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/bn.tzf.gz) |
| Bulgarian, Serbian, Croatian, Bosnian, Slovenian, Macedonian | 35 MB | [bg-sr-hr-bs-sl-mk.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/bg-sr-hr-bs-sl-mk.tzf.gz) |
| Burmese | 34 MB | [my.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/my.tzf.gz) |
| Cantonese | 38 MB | [yue.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/yue.tzf.gz) |
| Chinese (Simplified and Traditional) | 36 MB | [zh.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/zh.tzf.gz) |
| Dutch, Swedish, Norwegian, Danish, Icelandic, Afrikaans | 37 MB | [nl-sv-no-da-is-af.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/nl-sv-no-da-is-af.tzf.gz) |
| English, Khmer | 29 MB | [en-km.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/en-km.tzf.gz) |
| English, Persian | 29 MB | [en-fa.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/en-fa.tzf.gz) |
| English, Russian, Ukrainian | 32 MB | [en-ru-uk.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/en-ru-uk.tzf.gz) |
| English, Spanish, Italian, Portuguese | 31 MB | [en-es-it-pt.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/en-es-it-pt.tzf.gz) |
| French, German | 31 MB | [fr-de.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/fr-de.tzf.gz) |
| Georgian, Armenian | 35 MB | [ka-hy.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/ka-hy.tzf.gz) |
| Greek | 34 MB | [el.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/el.tzf.gz) |
| Gujarati, Bengali, Punjabi, Sinhala, Odia, Assamese | 37 MB | [gu-bn-pa-si-or-as.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/gu-bn-pa-si-or-as.tzf.gz) |
| Hebrew | 36 MB | [he.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/he.tzf.gz) |
| Hindi, Marathi, Urdu | 30 MB | [hi-mr-ur.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/hi-mr-ur.tzf.gz) |
| Hungarian, Finnish, Estonian | 36 MB | [hu-fi-et.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/hu-fi-et.tzf.gz) |
| Indonesian, Malay | 30 MB | [id-ms.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/id-ms.tzf.gz) |
| Japanese | 37 MB | [ja.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/ja.tzf.gz) |
| Kazakh, Kyrgyz | 36 MB | [kk-ky.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/kk-ky.tzf.gz) |
| Korean | 36 MB | [ko.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/ko.tzf.gz) |
| Kurdish | 35 MB | [ku.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/ku.tzf.gz) |
| Lithuanian, Latvian | 35 MB | [lt-lv.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/lt-lv.tzf.gz) |
| Mongolian | 35 MB | [mn.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/mn.tzf.gz) |
| Persian | 34 MB | [fa.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/fa.tzf.gz) |
| Polish, Czech, Slovak | 30 MB | [pl-cs-sk.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/pl-cs-sk.tzf.gz) |
| Romanian, Albanian | 35 MB | [ro-sq.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/ro-sq.tzf.gz) |
| Tajik | 35 MB | [tg.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/tg.tzf.gz) |
| Tamil, Telugu, Kannada, Malayalam | 37 MB | [ta-te-kn-ml.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/ta-te-kn-ml.tzf.gz) |
| Tatar, Bashkir | 36 MB | [tt-ba.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/tt-ba.tzf.gz) |
| Thai, Lao | 35 MB | [th-lo.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/th-lo.tzf.gz) |
| Turkish, Azerbaijani | 30 MB | [tr-az.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/tr-az.tzf.gz) |
| Turkmen | 35 MB | [tk.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/tk.tzf.gz) |
| Uzbek | 33 MB | [uz.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/uz.tzf.gz) |
| Vietnamese | 35 MB | [vi.tzf.gz](https://github.com/dkaraush/tinyasr/raw/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/vi.tzf.gz) |

---

## 🎙️ LeanType Whisper Models (Built-in & Direct Download)

Official models built, quantized (Q5_1), and verified with quality gates via [LeanBitLab/leantype-whisper-models](https://github.com/LeanBitLab/leantype-whisper-models). These models are available as built-in 1-tap downloads within LeanType keyboard (`Standard` flavor) or via direct download below. RAM is the peak private memory measured on a POCO M2 Pro (Snapdragon 720G, 4 threads), see the [benchmarks](https://github.com/LeanBitLab/leantype-whisper-models/tree/main/bench).

### English-Only Models
Best for users who dictate exclusively in English. Because all attention heads and embeddings are dedicated to English acoustics, these provide higher accuracy and faster inference.

| Model Variant | File Size | Speed | RAM | Best For | Direct Download |
| :--- | :---: | :---: | :---: | :--- | :---: |
| **Tiny (English)** (`whisper-tiny.en-q5_1`) | ~31 MB | ⚡ Ultra-Fast | ~130 MB | Low-end devices & quick voice typing | [Download .bin](https://github.com/LeanBitLab/leantype-whisper-models/releases/download/v1.0.0/leantype-whisper-tiny.en-q5_1.bin) |
| **Base (English)** (`whisper-base.en-q5_1`) | ~57 MB | ⚡ Fast | ~215 MB | High accuracy English dictation | [Download .bin](https://github.com/LeanBitLab/leantype-whisper-models/releases/download/v1.0.0/leantype-whisper-base.en-q5_1.bin) |
| **Small (English)** (`whisper-small.en-q5_1`) | ~182 MB | 🟡 Moderate | ~435 MB | Maximum English accuracy for complex terminology | [Download .bin](https://github.com/LeanBitLab/leantype-whisper-models/releases/download/v1.0.0/leantype-whisper-small.en-q5_1.bin) |

### Multilingual Models
Supports 99 languages with automatic language detection or explicit language selection.

| Model Variant | File Size | Speed | RAM | Best For | Direct Download |
| :--- | :---: | :---: | :---: | :--- | :---: |
| **Tiny (Multilingual)** (`whisper-tiny-q5_1`) | ~31 MB | ⚡ Ultra-Fast | ~130 MB | Quick multilingual typing on entry devices | [Download .bin](https://github.com/LeanBitLab/leantype-whisper-models/releases/download/v1.0.0/leantype-whisper-tiny-q5_1.bin) |
| **Base (Multilingual)** (`whisper-base-q5_1`) | ~57 MB | ⚡ Fast | ~220 MB | Balanced multilingual accuracy across 99 languages | [Download .bin](https://github.com/LeanBitLab/leantype-whisper-models/releases/download/v1.0.0/leantype-whisper-base-q5_1.bin) |
| **Small (Multilingual)** (`whisper-small-q5_1`) | ~182 MB | 🟡 Moderate | ~440 MB | Superior accuracy across 99 languages | [Download .bin](https://github.com/LeanBitLab/leantype-whisper-models/releases/download/v1.0.0/leantype-whisper-small-q5_1.bin) |

---

## ⚡ FUTO ACFT Models

FUTO's **Audio-Context Fine-Tuning (ACFT)** Whisper models are fine-tuned using self-distillation on variable-length audio contexts.

### English-Only Models
Best for users who dictate exclusively in English.

| Model Variant | File Size | Speed | RAM | Best For | Direct Download |
| :--- | :---: | :---: | :---: | :--- | :---: |
| **English-39 (Tiny)** | ~42 MB | ⚡ Ultra-Fast | ~150 MB | Low-end devices & quick voice typing | [Download .bin](https://dl.keyboard.futo.org/voice-input-english-39.bin) |
| **English-74 (Base)** | ~78 MB | ⚡ Fast | ~250 MB | Great balance of speed & accuracy | [Download .bin](https://dl.keyboard.futo.org/voice-input-english-74.bin) |
| **English-244 (Small)** | ~252 MB | 🟡 Moderate | ~650 MB | Highest English accuracy on modern devices | [Download .bin](https://dl.keyboard.futo.org/voice-input-english-244.bin) |

### Multilingual Models
Supports 99+ languages with automatic language detection or explicit language selection.

| Model Variant | File Size | Speed | RAM | Best For | Direct Download |
| :--- | :---: | :---: | :---: | :--- | :---: |
| **Multilingual-39 (Tiny)** | ~42 MB | ⚡ Ultra-Fast | ~160 MB | Quick multilingual typing on entry devices | [Download .bin](https://dl.keyboard.futo.org/voice-input-multilingual-39.bin) |
| **Multilingual-74 (Base)** | ~78 MB | ⚡ Fast | ~260 MB | Balanced multilingual typing | [Download .bin](https://dl.keyboard.futo.org/voice-input-multilingual-74.bin) |
| **Multilingual-244 (Small)** | ~252 MB | 🟡 Moderate | ~700 MB | Best accuracy for international languages | [Download .bin](https://dl.keyboard.futo.org/voice-input-multilingual-244.bin) |

---

## 📥 How to Import a Model into LeanType

1. Tap one of the download links above to download the model file to your Android device (usually saved to your `Downloads` folder).
2. Open **LeanType Settings → Plugins → Voice Input**.
3. Tap **Manage & Download Models**.
4. Tap **Import** on **Custom Model**.
5. Select the downloaded file from your device storage.
6. The model is imported into the plugin and ready to use ("Imported & Ready"). Use **Replace** to import another file or remove the custom model.
