# Arabic Kids Voice Companion (لولو)

An Android app: a friendly virtual character that talks with a child in Arabic by voice, **fully offline** (no cloud, no API keys, no tracking). Everything runs on the phone: speech recognition, a local LLM, and neural text-to-speech.

**Status: phase 1 prototype (voice engine).** Not a finished product. See [docs/LIMITATIONS.md](docs/LIMITATIONS.md) for what is and is not proven.

## Pipeline (all local)
mic -> platform echo cancel + noise suppression -> Silero VAD -> Moonshine Arabic ASR (sherpa-onnx) -> Qwen3 via llama.cpp -> sentence splitter -> Supertonic-3 TTS (sherpa-onnx) -> speaker. If the child speaks while the character talks, playback stops and generation is cancelled (barge-in).

## Build
APKs are built by GitHub Actions (`.github/workflows/build.yml`) and published as pre-releases. Locally: `./scripts/fetch-deps.sh` then `cd android && ./gradlew :app:assembleRelease` (needs Android SDK, NDK 29.0.13113456, CMake 3.31.6, JDK 17).

## Models
Not inside the APK. See [docs/MODELS.md](docs/MODELS.md). One-time download button in the app, or copy the files by hand. After that no internet is used.

## Docs
[ARCHITECTURE](docs/ARCHITECTURE.md), [MODELS](docs/MODELS.md), [LIMITATIONS](docs/LIMITATIONS.md)
