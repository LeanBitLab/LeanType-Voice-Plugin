# LeanType Voice Plugin

Offline voice input plugin for [LeanType Keyboard](https://github.com/LeanBitLab/LeanType).

## Overview
This plugin provides fast, on-device offline speech-to-text capabilities using [TinyASR](https://github.com/dkaraush/tinyasr) and [whisper.cpp](https://github.com/ggerganov/whisper.cpp) for the LeanType Keyboard via an IPC AIDL contract (`IVoiceEngine`).

## Architecture
- **Engines**: TinyASR (Rust) and whisper.cpp with ARM64 NEON optimizations, behind one JNI bridge. The imported model decides which one runs
- **AIDL Interface**: `com.leanbitlab.leantype.voice.IVoiceEngine`
- **Service Action**: `com.leanbitlab.leantype.voice.offline.ENGINE`

## ✨ Features

- **🎙️ 100% On-Device Speech Recognition**: Fast, private speech-to-text powered by TinyASR and `whisper.cpp` with ARM NEON acceleration.
- **🌍 99+ Languages Supported**: Multi-lingual transcription with auto-detection and language-specific Whisper models.
- **🛡️ Complete Privacy & Zero Internet**: Speech audio never leaves your device. Operates 100% offline.
- **⚡ Real-Time Audio Visualizer**: Live waveform visualization, silence threshold sliders, and background keep-alive.
- **🔄 Universal Compatibility**: Compatible across **all 4 LeanType flavors** (`Standard Full`, `Standard`, `Offline`, and `Offline Lite`).

## 📋 System Requirements

- **Operating System**: Android 5.0 (API 21) or higher
- **Supported CPU Architectures**: `arm64-v8a`, `armeabi-v7a`, `x86_64`
- **CPU feature requirement (`arm64-v8a`)**: The standard 64-bit build (`voice_plugin-arm64-v8a.apk`, and the universal APK on 64-bit devices) is compiled for ARMv8.2 with dot-product and FP16 instructions (`-march=armv8.2-a+dotprod+fp16`) for speed. This needs a CPU from roughly 2018 on (Cortex-A55/A75 class and newer). On older 64-bit CPUs (for example Cortex-A53, A57, A72 or A73 only devices) the plugin detects this and shows a message instead of crashing; install **`voice_plugin-arm64-v8a-compat.apk`** from the releases there. It runs on every ARMv8 CPU, a little slower. whisper.cpp itself has no Android version requirement beyond the plugin's minimum.
- **Host Keyboard**: [LeanType](https://github.com/LeanBitLab/LeanType) v4.1.0+ (All flavors); v4.3.3+ for the **Transcribe while speaking** option
- **Permissions**: Microphone permission (`RECORD_AUDIO`)

---

## 📥 Installation & Setup Guide

### 1. Install the Voice Plugin APK
1. Download the latest release APK (`voice_plugin-arm64-v8a.apk`, `voice_plugin-armeabi-v7a.apk`, or universal) from [GitHub Releases](https://github.com/LeanBitLab/LeanType-Voice-Plugin/releases/latest).
2. **Install the APK on your Android device** (Unlike dynamic plugin libraries, the Voice Plugin runs as an IPC AIDL service and is installed as an app).
3. Grant **Microphone permission** when prompted (or in Android Settings → Apps → LeanType Voice Plugin → Permissions).

### 2. Download Voice Models in LeanType
1. Open LeanType keyboard settings.
2. Navigate to **Settings → Plugins → Voice Input**.
3. Tap **Manage & Download Models**:
   - **Online Flavors (`Standard` / `Standard Full`)**: Download models directly inside the app with 1 tap.
   - **Offline Flavors (`Offline` / `Offline Lite`)**: Download a model in your browser (TinyASR `.tzf.gz` or Whisper `.bin`), then tap **Import** on **Custom Model** and select the file from device storage.

### 3. TinyASR Models (LeanType v4.4.7-beta5+)

> [!IMPORTANT]
> TinyASR models need [LeanType v4.4.7-beta5](https://github.com/LeanBitLab/LeanType/releases/tag/beta-447-5) or newer. With older versions, including the stable v4.4.6, use Whisper models.

[TinyASR](https://github.com/dkaraush/tinyasr) models are 30 to 40 MB each and know one to six languages. In our test with 160 recordings (English, German, French, Spanish) they made fewer errors than Whisper Base and were about 2 to 3 times faster on a mid-range phone. LeanType lists the ones for your keyboard languages first.

They don't detect the language: with **Auto-detect**, LeanType uses the keyboard language. For a language that no TinyASR model has, use Whisper. All packs are listed in the [Voice Models Catalog](docs/MODELS.md). You can install several packs: dictation uses the one that has the keyboard language.

### Whisper Models

LeanType provides official, optimized Whisper speech models with verifiable build provenance and quantization via [leantype-whisper-models](https://github.com/LeanBitLab/leantype-whisper-models). Third-party GGML models, including FUTO ACFT (Audio-Context Fine-Tuned) models, are also supported.

For direct download links and full comparisons across English and Multilingual variants, see the [Voice Models Catalog](docs/MODELS.md).

| Model | Size | Speed | RAM Usage | Best For |
| :--- | :---: | :---: | :---: | :--- |
| **LeanType Base (English)** | ~57 MB | ⚡ Fast | ~215 MB | High-accuracy English dictation |
| **LeanType Base (Multilingual)** | ~57 MB | ⚡ Fast | ~220 MB | Balanced multilingual accuracy across 99 languages |
| **LeanType Tiny (English)** | ~31 MB | ⚡ Ultra-Fast | ~130 MB | Low-end devices & fast English typing |
| **LeanType Tiny (Multilingual)** | ~31 MB | ⚡ Ultra-Fast | ~130 MB | Quick multilingual typing on entry devices |
| **LeanType Small (English / Multilingual)** | ~182 MB | 🟡 Moderate | ~435-440 MB | Maximum accuracy for complex terminology |
| **FUTO Base (ACFT)** | ~78 MB | ⚡ Fast | ~250 MB | Mobile dictation fine-tuned on variable audio contexts |
| **FUTO Tiny (ACFT)** | ~42 MB | ⚡ Ultra-Fast | ~150 MB | Quick mobile voice typing on entry devices |
| **FUTO Small (ACFT)** | ~252 MB | 🟡 Moderate | ~650 MB | High accuracy on modern devices |

See [docs/MODELS.md](docs/MODELS.md) for direct download links.

### 4. Start Voice Typing
1. Bring up LeanType keyboard in any text field.
2. Tap the **Microphone icon** on the keyboard toolbar.
3. Speak clearly: the text is inserted into the active input field when you stop or pause.
4. Tap the microphone again to stop, or the cancel button on the strip to discard the recording. While the text is being processed, tapping the microphone does not cancel it.

### 5. Voice Input Options
These options are in **Settings → Plugins → Voice Input** in LeanType:

- **Silence Timeout**: How long a pause ends the recording automatically (default 3 seconds).
- **Transcribe while speaking** *(LeanType v4.3.3+, off by default)*: Transcribes each part of a long dictation at every pause in speech, so less is left to process when you stop. Silence at the end of each part is cut before it is transcribed, which avoids invented trailing words. If the text field changes while you dictate, the rest is not inserted and a message is shown. With a TinyASR model, Voice Plugin v1.1.1 and LeanType v4.4.7-beta5 or newer, the words appear while you speak and are corrected as the sentence goes on; ✕ removes the text of that dictation.
- **Keep screen on**: Prevents the screen timeout while voice typing is active.
- **Keep model in memory**: Keeps the model loaded for a chosen time (1, 5 or 15 minutes, or always) to avoid the reload delay, or unloads it right after the session.
- **Language**: Follow the keyboard language, auto-detect (Whisper only), or pick a language that your model supports.

### 6. Battery & Background Behavior
The plugin is an on-demand service. LeanType connects to it when you start voice typing or import a model and releases it again when voice typing is idle or when the screen turns off, so it does not keep running in the background. If the plugin is busy (for example while copying a model), the release is retried later instead of being skipped.

### 7. Troubleshooting
- **"Voice plugin is not installed"**: Install the plugin APK from the [releases](https://github.com/LeanBitLab/LeanType-Voice-Plugin/releases/latest) page.
- **"Failed to import model into voice plugin"**: Update the plugin to the latest release and import the model file again.
- **"This device's CPU lacks the ARMv8.2 dot-product and FP16 instructions"**: Install `voice_plugin-arm64-v8a-compat.apk` from the releases page over the current plugin.
- **No text or only a part of it**: Choose a larger model, check the microphone permission of the plugin, and try a longer **Silence Timeout**.

---

## 🏗️ Building From Source
The TinyASR library needs [Rust](https://rustup.rs) with the Android targets:
```bash
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
./gradlew assembleDebug
```
The compat arm64 APK is built with `./gradlew :app:assembleRelease -PcompatCpu=true` (output in `app/build-compat`). It differs only in the compiler architecture of the native code.

Debug builds use the package `com.leanbitlab.leantype.voice.offline.debug`, so they can be installed next to the release plugin. LeanType debug builds connect to the debug plugin when it is installed.

## License
Licensed under the [GNU General Public License v3.0](LICENSE). It contains [TinyASR](https://github.com/dkaraush/tinyasr) (Apache-2.0), [Silero VAD](https://github.com/snakers4/silero-vad) (MIT) and [whisper.cpp](https://github.com/ggerganov/whisper.cpp) (MIT).

## 💖 Support the Development

If you find this project helpful, consider supporting the continuous development of the LeanType ecosystem:

<div align="left">
  <a href="https://github.com/sponsors/LeanBitLab" target="_blank">
    <img src="https://img.shields.io/badge/Sponsor-GitHub%20Sponsors-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white" alt="GitHub Sponsors" />
  </a>
  <a href="https://opencollective.com/leanbitlab-org" target="_blank">
    <img src="https://img.shields.io/badge/Donate-Open%20Collective-7B93FE?style=for-the-badge&logo=opencollective&logoColor=white" alt="Open Collective" />
  </a>
</div>
