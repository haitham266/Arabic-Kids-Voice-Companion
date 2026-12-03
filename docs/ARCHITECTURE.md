# Architecture (phase 1)

Modules: `:app` (UI + engine), `:llmlib` (llama.cpp JNI wrapper, from llama.cpp `examples/llama.android`, MIT).

Engines are separate classes behind simple calls so they can be swapped later:
- `VoiceEngine` owns the conversation state machine `Idle, Listening, Processing, Thinking, Speaking, Interrupted, Error`.
- ASR: sherpa-onnx `OfflineRecognizer` (Moonshine base Arabic, per utterance, not token-streaming).
- VAD: sherpa-onnx Silero VAD, 32 ms windows.
- LLM: llama.cpp through `llmlib`, Qwen3 GGUF, the persona is a system prompt (`Persona.kt`), `/no_think` is appended to each user turn and any `<think>` block is stripped.
- TTS: sherpa-onnx `OfflineTts` (Supertonic-3), called per sentence with a callback so audio is written as it is produced.
- Barge-in: 320 ms of continuous VAD speech while Processing/Thinking/Speaking cancels the turn and flushes the `AudioTrack`.
- Echo: capture uses `VOICE_COMMUNICATION` and the platform `AcousticEchoCanceler`/`NoiseSuppressor` when the phone has them. Playback uses `USAGE_VOICE_COMMUNICATION`. No custom AEC yet.
- Diagnostics: ASR time, LLM first token and tokens/s, TTS first audio, end-to-first-audio, interrupt stop time, RAM (PSS), battery temp, thermal status. CPU/GPU load is not measured.

Not built yet (later phases): memory (Room), child-safety engine, parental settings, character/lip-sync, activities, Lite/Smart/Ultra auto-selection.
