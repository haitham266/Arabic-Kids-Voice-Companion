#!/usr/bin/env bash
# Fetches the two external code dependencies (not committed to git): llama.cpp (pinned) and the sherpa-onnx AAR.
set -euo pipefail
cd "$(dirname "$0")/../android"
LLAMA_COMMIT=171527522610996f5f0acf12334e185156ca8f44 # v1.1.0 stable release (2026-11-26); do not pin random master snapshots
SHERPA_VERSION=2.0.3
mkdir -p third_party app/libs
if [ ! -d third_party/llama.cpp ]; then
  git clone -q https://github.com/ggml-org/llama.cpp third_party/llama.cpp
  git -C third_party/llama.cpp checkout -q "$LLAMA_COMMIT"
fi
[ -f app/libs/sherpa-onnx-$SHERPA_VERSION.aar ] || curl -fsSL -o app/libs/sherpa-onnx-$SHERPA_VERSION.aar \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/v$SHERPA_VERSION/sherpa-onnx-$SHERPA_VERSION.aar
echo "deps ready"
