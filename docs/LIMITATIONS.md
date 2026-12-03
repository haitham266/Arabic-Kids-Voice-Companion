# Limitations and honest status

Updated at each milestone. Only measured things are listed as facts.

## Measured (on a 2-core cloud server CPU, NOT on a phone)
- Supertonic-3 Arabic TTS: about 1 s to synthesize 8 s of speech (RTF about 0.13).
- Moonshine Arabic ASR: about 1 s for 8 s of speech, 2.6 s for 15 s; it transcribed 3 synthetic test sentences correctly and a real 15 s Yemeni-dialect voice note plausibly (the transcript was read by the project owner's agent, not scored).
- Gemma-3 1B (Q4_K_M) produced noticeably better Arabic chat replies than Qwen3 1.7B in a small side-by-side test at about 16 tok/s on 2 cores. Gemma is the default for that reason; the comparison was small and subjective.

## Not yet measured / not proven
- Anything on a real Android phone: latency, RAM, heat, battery. The 0.2.0 build (kid screen, parent gate, Wi-Fi auto-download, resumable downloads, avatar) is code-reviewed and CI-built but not yet run on a device by the developer.
- Echo cancellation and barge-in reliability on speaker. The app relies on the phone's built-in AEC; if it is weak, the character may hear itself.
- The voice is an adult speaker preset with raised playback pitch (default 1.2). It is NOT a real child voice and is not presented as one.
- Voice cloning: no free offline Arabic cloning model exists in the shipped toolchain (see project notes).
- Child safety layer, parental controls beyond the gate, memory, activities: not built yet.

## Known design limits
- ASR is per utterance (VAD segment), not token-streaming.
- Models are large (LLM 0.4 to 0.8 GB, TTS 0.13 GB, ASR 0.12 GB), downloaded once on Wi-Fi or copied by hand.
- The parent gate (long-press + sum) deters toddlers, not older children.
- Licenses pending final review before any non-personal use: Supertonic-3 (OpenRAIL-M), Gemma (Gemma Terms of Use).
