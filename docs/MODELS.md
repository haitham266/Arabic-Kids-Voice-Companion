# Models, sources, licenses

| Role | Model | Source | License (as stated by the source) |
|---|---|---|---|
| VAD | Silero VAD | https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models | MIT (Silero) |
| ASR | Moonshine base Arabic, quantized (2026-02-27) | https://k2-fsa.github.io/sherpa/onnx/moonshine/models-v2.html | see the LICENSE file inside the archive; verify before shipping |
| TTS | Supertonic-3 int8 (10 preset voices) | https://huggingface.co/Supertone/supertonic-3 | model: OpenRAIL-M, sample code: MIT. Read its use restrictions before distribution |
| LLM | Qwen3 1.7B / 0.6B, Q4_K_M GGUF | https://huggingface.co/unsloth/Qwen3-1.7B-GGUF , https://huggingface.co/unsloth/Qwen3-0.6B-GGUF | Apache-2.0 (Qwen3 base license; verify on the model card) |
| Runtime | sherpa-onnx 2.0.3 | https://github.com/k2-fsa/sherpa-onnx | Apache-2.0 |
| Runtime | llama.cpp (pinned c1d3746) | https://github.com/ggml-org/llama.cpp | MIT |

Files go in `Android/data/com.haitham.kidsvoice/files/models/` (see `Models.kt` for exact names).

Checked and rejected for now: Kokoro-Nabra and Piper Arabic voices (need an espeak phonemizer that sherpa-onnx 2.0.3 no longer bundles).
