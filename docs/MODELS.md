# Models, sources, licenses

| Role | Model | Source | License (as stated by the source) |
|---|---|---|---|
| VAD | Silero VAD | https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models | MIT (Silero) |
| ASR | Moonshine base Arabic, quantized (2026-02-27) | https://k2-fsa.github.io/sherpa/onnx/moonshine/models-v2.html | see the LICENSE file inside the archive; verify before shipping |
| TTS | Supertonic-3 int8 (10 preset voices) | https://huggingface.co/Supertone/supertonic-3 | model: OpenRAIL-M, sample code: MIT. Read its use restrictions before distribution |
| LLM (default) | Gemma 3 1B IT, Q4_K_M GGUF | https://huggingface.co/unsloth/gemma-3-1b-it-GGUF | Gemma Terms of Use (not Apache; read https://ai.google.dev/gemma/terms before distributing) |
| LLM (alternative) | Qwen3 1.7B, Q4_K_M GGUF | https://huggingface.co/unsloth/Qwen3-1.7B-GGUF | Apache-2.0 per Qwen (verify on the model card) |
| Runtime | sherpa-onnx 2.0.3 | https://github.com/k2-fsa/sherpa-onnx | Apache-2.0 |
| Runtime | llama.cpp (pinned c1d3746) | https://github.com/ggml-org/llama.cpp | MIT |

Files go in `Android/data/com.haitham.kidsvoice/files/models/` (see `Models.kt` for exact names).

Checked and rejected for now: Kokoro-Nabra and Piper Arabic voices (need an espeak phonemizer that sherpa-onnx 2.0.3 no longer bundles).
