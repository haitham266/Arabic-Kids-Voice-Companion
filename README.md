# Arabic Kids Voice Companion (لولو)

An Android app: a friendly virtual character (Lulu) that talks with a child in Arabic by voice, **fully offline** (no cloud, no API keys, no tracking). Everything runs on the phone: speech recognition, a local LLM, and neural text-to-speech.

**Status: phase 1 prototype (voice engine).** Not a finished product. See [docs/LIMITATIONS.md](docs/LIMITATIONS.md) for what is and is not proven.

## What the child sees
A full-screen cartoon character and one big talk button. Nothing else: no settings, sliders, download buttons, model names, or error text. First run downloads the models automatically on Wi-Fi with a friendly progress screen; on mobile data the character asks the child to get a parent to turn on Wi-Fi.

## Parent area
Everything technical is behind a gate: long-press the top-left corner, then answer a simple sum question. Inside: model status and manual download buttons, voice speaker/pitch/speed controls, transcript, and real diagnostics measured on the device.

## Pipeline (all local)
mic -> platform echo cancel + noise suppression -> Silero VAD -> Moonshine Arabic ASR (sherpa-onnx) -> Gemma-3 1B via llama.cpp -> sentence splitter -> Supertonic-3 TTS (sherpa-onnx) -> speaker. If the child speaks while the character talks, playback stops and generation is cancelled (barge-in). Playback pitch/speed are adjustable (default: slightly raised pitch, an adult voice made smaller, NOT a real child voice).

## Build
APKs are built by GitHub Actions (`.github/workflows/build.yml`) and published as pre-releases. Locally: `./scripts/fetch-deps.sh` then `cd android && ./gradlew :app:assembleRelease` (needs Android SDK, NDK 29.0.13113456, CMake 3.31.6, JDK 17).

## Models
Not inside the APK. See [docs/MODELS.md](docs/MODELS.md). Downloaded automatically on first run over Wi-Fi, from a button in the parent area, or copied by hand. After that no internet is used.

## The character
The avatar is our own flat 2D drawing (`AvatarView.kt`), animated from live mic/playback levels. It is intentionally NOT a copy of any reference image or studio style.

## Docs
[ARCHITECTURE](docs/ARCHITECTURE.md), [MODELS](docs/MODELS.md), [LIMITATIONS](docs/LIMITATIONS.md)
