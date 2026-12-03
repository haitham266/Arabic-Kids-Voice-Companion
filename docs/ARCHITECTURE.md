# Architecture (phase 1)

Modules: `:app` (UI + engine), `:llmlib` (llama.cpp JNI wrapper, from llama.cpp `examples/llama.android`, MIT).

## UI
- Kid layer: full-screen `AvatarView` + one big talk button + friendly Arabic status text + a progress bar. Nothing technical is reachable from this layer.
- Parent layer: hidden until a long-press on the top-left corner plus a random sum question. Holds model status/downloads, voice controls (speaker id, pitch, speed, presets), transcript, and diagnostics.
- First run: models download automatically on unmetered networks only (checked via `ConnectivityManager`), with overall progress mapped from per-model byte counts. Downloads resume via HTTP Range into `.part` files. On mobile data the child is asked to get a parent to enable Wi-Fi.
- The mic is stopped in `onStop`; it never stays on in the background.

## Engines
Engines are separate classes behind simple calls so they can be swapped later:
- `VoiceEngine` owns the conversation state machine `Idle, Listening, Processing, Thinking, Speaking, Interrupted, Error`.
- ASR: sherpa-onnx `OfflineRecognizer` (Moonshine base Arabic, per utterance, not token-streaming).
- VAD: sherpa-onnx Silero VAD, 32 ms windows.
- LLM: llama.cpp through `llmlib`, Gemma-3 1B GGUF (Qwen3 1.7B available as an alternative in the parent area), the persona is a system prompt (`Persona.kt`).
- TTS: sherpa-onnx `OfflineTts` (Supertonic-3), called per sentence with a callback so audio is written as it is produced. Playback pitch/speed set via `AudioTrack` `PlaybackParams` (default pitch 1.2).
- Barge-in: 320 ms of continuous VAD speech while Processing/Thinking/Speaking cancels the turn and flushes the `AudioTrack`.
- Echo: capture uses `VOICE_COMMUNICATION` and the platform `AcousticEchoCanceler`/`NoiseSuppressor` when the phone has them. Playback uses `USAGE_VOICE_COMMUNICATION`. No custom AEC yet.
- Diagnostics: ASR time, LLM first token and tokens/s, TTS first audio, end-to-first-audio, interrupt stop time, RAM (PSS), battery temp, thermal status. CPU/GPU load is not measured.

## Avatar
`AvatarView` is a hand-drawn flat 2D cartoon girl, original artwork in code. Mouth/eyebrow state follows the conversation state and live audio level. It is not derived from any external image.

Not built yet (later phases): memory (Room), child-safety engine, parental controls beyond the gate, activities, Lite/Smart/Ultra auto-selection.
