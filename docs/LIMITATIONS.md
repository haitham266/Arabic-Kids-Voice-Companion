# Limitations and honest status

Updated at each milestone. Only measured things are listed as facts.

## Measured (on a 2-core cloud server CPU, NOT on a phone)
- Supertonic-3 Arabic TTS: about 1 s to synthesize 8 s of speech (RTF about 0.13).
- Moonshine Arabic ASR: about 1 s for 8 s of speech, 2.6 s for 15 s; it transcribed 3 synthetic test sentences correctly and a real 15 s Yemeni-dialect voice note plausibly (the transcript was read by the project owner's agent, not scored).

## Not yet measured / not proven
- Anything on a real Android phone: latency, RAM, heat, battery.
- Arabic chat quality of Qwen3 1.7B/0.6B (no systematic test yet).
- Echo cancellation and barge-in reliability on speaker. The app relies on the phone's built-in AEC; if it is weak, the character may hear itself.
- Child-like voice quality: the voices are adult presets.
- Voice cloning: no free offline Arabic cloning model exists in the shipped toolchain (see project notes).
- Child safety layer, parental controls, memory, character animation, activities: not built yet.

## Known design limits
- ASR is per utterance (VAD segment), not token-streaming.
- Models are large (LLM 0.4 to 1.1 GB, TTS 0.13 GB, ASR 0.12 GB) and are downloaded once or copied by hand.
